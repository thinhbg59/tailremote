package com.tailremote.host;

import android.content.Context;
import android.content.Intent;
import android.graphics.Point;
import android.media.projection.MediaProjection;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.WindowManager;

import org.json.JSONArray;
import org.json.JSONObject;
import org.webrtc.*;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** One projection per local grant. Peer replacement and resource disposal run on the host worker. */
final class ScreenStream implements AutoCloseable {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final boolean control;
    private final Consumer<Boolean> connection;
    private final Context context;
    private EglBase egl;
    private PeerConnectionFactory factory;
    private VideoSource source;
    private VideoTrack track;
    private SurfaceTextureHelper texture;
    private ScreenCapturerAndroid capturer;
    private volatile Peer current;
    private volatile boolean stopping;
    private volatile Point size;
    private JSONArray codecs;
    private int fps = 30;

    ScreenStream(Context context, boolean control, Consumer<Boolean> connection) {
        // The native factory can outlive Service.onDestroy while its worker drains.
        this.context = context.getApplicationContext();
        this.control = control;
        this.connection = connection;
    }

    void start(Intent grant, Runnable stopped) {
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context)
                .createInitializationOptions());
        egl = EglBase.create();
        DefaultVideoEncoderFactory encoders = new DefaultVideoEncoderFactory(egl.getEglBaseContext(), true, true);
        codecs = new JSONArray();
        for (VideoCodecInfo codec : encoders.getSupportedCodecs()) {
            if (codec.name.equalsIgnoreCase("H264")) {
                codecs.put("H264");
                break;
            }
        }
        codecs.put("VP8");
        // Enumerate interfaces at offer time, including the VPN. A host session is
        // bound to one chosen address and does not need WebRTC's network receiver.
        PeerConnectionFactory.Options options = new PeerConnectionFactory.Options();
        options.disableNetworkMonitor = true;
        factory = PeerConnectionFactory.builder().setOptions(options).setVideoEncoderFactory(encoders)
                .setVideoDecoderFactory(new DefaultVideoDecoderFactory(egl.getEglBaseContext()))
                .createPeerConnectionFactory();
        source = factory.createVideoSource(true);
        texture = SurfaceTextureHelper.create("Host capture", egl.getEglBaseContext());
        capturer = new ScreenCapturerAndroid(grant, new MediaProjection.Callback() {
            @Override public void onStop() { main.post(stopped); }
        });
        capturer.initialize(texture, context, source.getCapturerObserver());
        size = dimensions();
        capturer.startCapture(size.x, size.y, fps);
        track = factory.createVideoTrack("screen", source);
    }

    private Point dimensions() {
        Point real = new Point();
        context.getSystemService(WindowManager.class).getDefaultDisplay().getRealSize(real);
        double ratio = Math.min(1, Math.min(1920.0 / Math.max(real.x, real.y), 1080.0 / Math.min(real.x, real.y)));
        return new Point((int)(real.x * ratio) & ~1, (int)(real.y * ratio) & ~1);
    }

    void resize() {
        Point next = dimensions();
        if (next.equals(size)) return;
        size = next;
        capturer.changeCaptureFormat(next.x, next.y, fps);
    }

    boolean canControl() { return !stopping && control && ControlService.current() != null; }

    void stopInput() { stopping = true; }

    JSONObject status() throws Exception {
        Point p = size;
        JSONObject screen = new JSONObject().put("id", "screen").put("name", "Android")
                .put("width", p.x).put("height", p.y).put("pixelWidth", p.x).put("pixelHeight", p.y)
                .put("primary", true).put("refreshRate", 60).put("isVirtual", false);
        return new JSONObject().put("platform", "android").put("name", android.os.Build.MODEL)
                .put("virtualDisplays", false).put("screenRecording", true).put("control", canControl())
                .put("codecs", codecs).put("displays", new JSONArray().put(screen));
    }

    JSONObject offer(JSONObject body) throws Exception {
        if (current != null) disconnect(current.id);
        Peer peer = new Peer();
        current = peer;
        try {
            PeerConnection.RTCConfiguration config = new PeerConnection.RTCConfiguration(Collections.emptyList());
            config.sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN;
            config.tcpCandidatePolicy = PeerConnection.TcpCandidatePolicy.DISABLED;
            PeerConnection pc = factory.createPeerConnection(config, peer);
            if (pc == null) throw new IllegalStateException();
            peer.pc = pc;
            Sdp remote = new Sdp();
            pc.setRemoteDescription(remote, new SessionDescription(SessionDescription.Type.OFFER, body.getString("sdp")));
            remote.await();
            RtpSender sender = pc.addTrack(track, Collections.singletonList("android"));
            Sdp answer = new Sdp();
            pc.createAnswer(answer, new MediaConstraints());
            Sdp local = new Sdp();
            pc.setLocalDescription(local, answer.await());
            local.await();
            fps = Math.max(15, Math.min(60, body.optInt("fps", 30)));
            RtpParameters params = sender.getParameters();
            for (RtpParameters.Encoding e : params.encodings) {
                e.maxFramerate = fps;
                e.maxBitrateBps = Math.max(1, Math.min(12, body.optInt("maxBitrateMbps", 8))) * 1000000;
            }
            sender.setParameters(params);
            // Viewer uses a single HTTP offer/answer, without a trickle ICE endpoint.
            peer.gathered.await(3, TimeUnit.SECONDS);
            String sdp = pc.getLocalDescription().description;
            if (!sdp.contains("a=candidate:")) throw new IllegalStateException("No ICE candidates");
            return new JSONObject().put("sdp", sdp).put("sessionID", peer.id);
        } catch (Exception e) {
            disconnect(peer.id);
            throw e;
        }
    }

    void disconnect(String id) {
        Peer peer = current;
        if (peer == null || !peer.id.equals(id)) return;
        current = null;
        main.post(() -> connection.accept(false));
        if (peer.pc != null) peer.pc.dispose();
        for (DataChannel channel : peer.channels) channel.dispose();
    }

    @Override public void close() {
        if (current != null) disconnect(current.id);
        if (capturer != null) {
            if (capturer.getMediaProjection() != null) capturer.stopCapture();
            capturer.dispose();
        }
        if (track != null) track.dispose();
        if (source != null) source.dispose();
        if (texture != null) texture.dispose();
        if (factory != null) factory.dispose();
        if (egl != null) egl.release();
    }

    private static final class Sdp implements SdpObserver {
        private final CompletableFuture<SessionDescription> result = new CompletableFuture<>();
        SessionDescription await() throws Exception { return result.get(5, TimeUnit.SECONDS); }
        public void onCreateSuccess(SessionDescription sdp) { result.complete(sdp); }
        public void onSetSuccess() { result.complete(null); }
        public void onCreateFailure(String error) { result.completeExceptionally(new IllegalArgumentException(error)); }
        public void onSetFailure(String error) { onCreateFailure(error); }
    }

    private final class Peer implements PeerConnection.Observer {
        final String id = UUID.randomUUID().toString();
        final CountDownLatch gathered = new CountDownLatch(1);
        final List<DataChannel> channels = new CopyOnWriteArrayList<>();
        final RemoteInput input = new RemoteInput();
        PeerConnection pc;

        public void onDataChannel(DataChannel channel) {
            channels.add(channel);
            if (!"input".equals(channel.label())) return;
            channel.registerObserver(new DataChannel.Observer() {
                public void onBufferedAmountChange(long previous) {}
                public void onStateChange() {}
                public void onMessage(DataChannel.Buffer message) {
                    if (current != Peer.this) return;
                    if (!message.binary && message.data.remaining() == 16 &&
                            "request-keyframe".equals(java.nio.charset.StandardCharsets.UTF_8.decode(message.data.duplicate()).toString())) {
                        refreshFrame();
                        return;
                    }
                    if (!canControl()) return;
                    RemoteInput.Action action = input.decode(message.data, message.binary, SystemClock.elapsedRealtime());
                    if (action != null) main.post(() -> {
                        if (current == Peer.this && canControl()) ControlService.current().apply(action);
                    });
                }
            });
        }
        private void refreshFrame() {
            // A static display may not produce another buffer after the peer joins.
            texture.getHandler().post(() -> {
                if (current == this) texture.forceFrame();
            });
        }
        public void onConnectionChange(PeerConnection.PeerConnectionState state) {
            if (state == PeerConnection.PeerConnectionState.CONNECTED) refreshFrame();
            main.post(() -> {
                if (current == this) connection.accept(state == PeerConnection.PeerConnectionState.CONNECTED);
            });
        }
        public void onIceGatheringChange(PeerConnection.IceGatheringState state) {
            if (state == PeerConnection.IceGatheringState.COMPLETE) gathered.countDown();
        }
        public void onSignalingChange(PeerConnection.SignalingState state) {}
        public void onIceConnectionChange(PeerConnection.IceConnectionState state) {}
        public void onIceConnectionReceivingChange(boolean receiving) {}
        public void onIceCandidate(IceCandidate candidate) {}
        public void onIceCandidatesRemoved(IceCandidate[] candidates) {}
        public void onAddStream(MediaStream stream) {}
        public void onRemoveStream(MediaStream stream) {}
        public void onRenegotiationNeeded() {}
    }
}
