package com.tailremote.host;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.os.*;
import android.util.Log;

import org.json.JSONObject;
import java.io.*;
import java.net.*;
import java.util.concurrent.*;

public final class HostService extends Service implements HostServer.Host {
    static final String STOP = "com.tailremote.host.STOP";
    private static final String CHANNEL = "sharing";
    static HostService active;
    static Runnable listener;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private ScreenStream stream;
    private volatile HostServer server;
    private volatile boolean stopping;
    boolean connected;
    private final BroadcastReceiver screenOff = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { stopSelf(); }
    };

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, "Chia sẻ màn hình", NotificationManager.IMPORTANCE_LOW));
        registerReceiver(screenOff, new IntentFilter(Intent.ACTION_SCREEN_OFF));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (active != null) return START_NOT_STICKY;
        Intent grant = intent.getParcelableExtra("grant");
        if (grant == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        boolean control = intent.getBooleanExtra("control", false) && ControlService.current() != null;
        stream = new ScreenStream(this, control, this::setConnected);
        active = this;
        if (Build.VERSION.SDK_INT >= 29)
            startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        else startForeground(1, notification());
        changed();
        worker.execute(() -> {
            try {
                InetAddress address = InetAddress.getByName(intent.getStringExtra("address"));
                if (!HostActivity.isPrivate(address)) throw new IOException("No private network");
                stream.start(grant, this::stopSelf);
                if (stopping) return;
                server = new HostServer(address, HostServer.PORT, this);
                server.start();
                main.post(this::changed);
            } catch (Exception e) {
                Log.e("TailRemoteHost", "Start failed", e);
                main.post(() -> {
                    android.widget.Toast.makeText(this, "Không thể mở Host. Kiểm tra mạng và quyền chia sẻ.",
                            android.widget.Toast.LENGTH_LONG).show();
                    stopSelf();
                });
            }
        });
        return START_NOT_STICKY;
    }

    private Notification notification() {
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, HostActivity.class),
                PendingIntent.FLAG_IMMUTABLE);
        PendingIntent stop = PendingIntent.getService(this, 1, new Intent(this, HostService.class).setAction(STOP),
                PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_host)
                .setContentTitle(connected ? "TailRemote · Đã kết nối" : "TailRemote · Đang chia sẻ màn hình")
                .setContentText(stream.canControl() ? "Cho phép điều khiển từ xa" : "Chỉ xem")
                .setOngoing(true).setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, "Dừng chia sẻ", stop).build()).build();
    }

    private void setConnected(boolean value) {
        if (stopping || connected == value) return;
        connected = value;
        getSystemService(NotificationManager.class).notify(1, notification());
        changed();
    }

    private void changed() { if (listener != null) listener.run(); }
    HostServer server() { return server; }
    boolean canControl() { return stream.canControl(); }

    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        if (server != null) worker.execute(stream::resize);
    }

    @Override public InputStream asset(String name) throws IOException { return getAssets().open(name); }
    @Override public JSONObject status() throws Exception { return stream.status(); }
    @Override public JSONObject offer(JSONObject request) throws Exception {
        if (stopping) throw new IllegalStateException();
        Future<JSONObject> result = worker.submit(() -> {
            if (stopping) throw new IllegalStateException();
            try {
                return stream.offer(request);
            } catch (Exception e) {
                Log.w("TailRemoteHost", "WebRTC negotiation failed", e);
                throw e;
            }
        });
        try {
            return result.get(20, TimeUnit.SECONDS);
        } catch (InterruptedException | TimeoutException e) {
            result.cancel(true);
            throw e;
        }
    }
    @Override public void disconnect(String id) {
        if (!stopping) worker.execute(() -> stream.disconnect(id));
    }

    @Override public void onDestroy() {
        stopping = true;
        if (stream != null) stream.stopInput();
        unregisterReceiver(screenOff);
        active = null;
        changed();
        if (server != null) server.close();
        worker.execute(() -> {
            if (server != null) server.close();
            if (stream != null) stream.close();
        });
        worker.shutdown();
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }
}
