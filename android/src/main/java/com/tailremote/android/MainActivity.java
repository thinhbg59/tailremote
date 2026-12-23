package com.tailremote.android;

import android.app.Activity;
import android.app.DownloadManager;
import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.GeolocationPermissions;
import android.webkit.JsResult;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.URLUtil;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.google.zxing.integration.android.IntentIntegrator;
import com.google.zxing.integration.android.IntentResult;
import com.tailremote.android.QrCaptureActivity;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.net.URLDecoder;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Android viewer shell for the existing TailRemote WebRTC viewer. */
public final class MainActivity extends Activity {
    private static final int FILE_CHOOSER_REQUEST = 4101;
    private static final int CAMERA_PERMISSION_REQUEST = 4102;
    private static final String LAST_URL = "last_url";
    private static final String HOST_HISTORY = "host_history";
    private static final int MAX_HOST_HISTORY = 8;
    private static final String DEFAULT_SCHEME_HINT = "https://host:7443";

    private WebView webView;
    private AppUpdater updater;
    private EditText urlInput;
    private ValueCallback<Uri[]> pendingFileCallback;
    private View fullscreenView;
    private WebChromeClient.CustomViewCallback fullscreenCallback;
    private final ExecutorService devicesExecutor = Executors.newSingleThreadExecutor();
    private int devicesLoadGeneration;
    private LinearLayout devicesRows;
    private TextView devicesStatus;
    private Button devicesRefresh;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Window window = getWindow();
        window.setStatusBarColor(Color.rgb(9, 9, 11));
        window.setNavigationBarColor(Color.rgb(9, 9, 11));
        showLauncher(getIntent() != null ? getIntent().getData() : null);
    }

    private void showLauncher(Uri incoming) {
        leaveFullscreen();
        if (webView != null) {
            ((ViewGroup) webView.getParent()).removeView(webView);
            webView.destroy();
            webView = null;
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(dp(22), dp(28), dp(22), dp(24));
        root.setBackgroundColor(Color.rgb(9, 9, 11));

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView appMark = text("T", 19, Color.rgb(9, 9, 11));
        appMark.setGravity(Gravity.CENTER);
        appMark.setTypeface(null, android.graphics.Typeface.BOLD);
        appMark.setBackground(roundBackground(Color.rgb(96, 165, 250), 15, 0, 0));
        titleRow.addView(appMark, new LinearLayout.LayoutParams(dp(38), dp(38)));
        LinearLayout titleStack = new LinearLayout(this);
        titleStack.setOrientation(LinearLayout.VERTICAL);
        TextView title = text("TailRemote", 24, Color.rgb(244, 244, 245));
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        TextView subtitle = text("Viewer  ·  Android " + BuildConfig.VERSION_NAME, 12, Color.rgb(161, 161, 170));
        titleStack.addView(title, new LinearLayout.LayoutParams(-1, -2));
        titleStack.addView(subtitle, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams titleStackParams = new LinearLayout.LayoutParams(0, -2, 1);
        titleStackParams.leftMargin = dp(12);
        titleRow.addView(titleStack, titleStackParams);
        Button update = compactButton("Cập nhật");
        update.setTextColor(Color.rgb(96, 165, 250));
        titleRow.addView(update, new LinearLayout.LayoutParams(-2, dp(42)));
        root.addView(titleRow, new LinearLayout.LayoutParams(-1, -2));
        updater = new AppUpdater(this, update);

        String saved = normalizeHostUrl(getPreferences(Context.MODE_PRIVATE).getString(LAST_URL, ""));
        ArrayList<String> history = loadHostHistory();
        if (saved != null && !saved.isEmpty() && isHttpUri(Uri.parse(saved)) && !history.contains(saved)) {
            history.add(saved);
        }

        addDevicesSection(root, history);

        LinearLayout connectionCard = new LinearLayout(this);
        connectionCard.setOrientation(LinearLayout.VERTICAL);
        connectionCard.setPadding(dp(14), dp(13), dp(14), dp(14));
        connectionCard.setBackground(roundBackground(Color.rgb(19, 19, 23), 17, Color.rgb(43, 43, 50), 1));
        LinearLayout.LayoutParams connectionCardParams = new LinearLayout.LayoutParams(-1, -2);
        connectionCardParams.topMargin = dp(16);
        root.addView(connectionCard, connectionCardParams);

        TextView instructions = text("Kết nối bằng URL", 15, Color.rgb(244, 244, 245));
        instructions.setTypeface(null, android.graphics.Typeface.BOLD);
        connectionCard.addView(instructions, new LinearLayout.LayoutParams(-1, -2));
        TextView instructionsSub = text("Dán URL TailRemote hoặc quét mã QR.", 12, Color.rgb(161, 161, 170));
        instructionsSub.setPadding(0, dp(3), 0, dp(10));
        connectionCard.addView(instructionsSub, new LinearLayout.LayoutParams(-1, -2));

        urlInput = new EditText(this);
        urlInput.setSingleLine(true);
        urlInput.setTextSize(14);
        urlInput.setTextColor(Color.rgb(244, 244, 245));
        urlInput.setHintTextColor(Color.rgb(113, 113, 122));
        urlInput.setHint(DEFAULT_SCHEME_HINT);
        urlInput.setPadding(dp(14), 0, dp(14), 0);
        urlInput.setBackground(roundBackground(Color.rgb(20, 20, 24), 12, Color.rgb(52, 52, 60), 1));
        urlInput.setSelectAllOnFocus(false);
        Uri data = incoming;
        urlInput.setText(data != null && isHttpUri(data) ? data.toString() : saved);
        LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(-1, dp(54));
        connectionCard.addView(urlInput, inputParams);

        LinearLayout inputActions = new LinearLayout(this);
        inputActions.setOrientation(LinearLayout.HORIZONTAL);
        inputActions.setGravity(Gravity.END);
        Button paste = compactButton("Dán");
        paste.setOnClickListener(v -> pasteUrl());
        Button clear = compactButton("Xóa");
        clear.setOnClickListener(v -> {
            urlInput.setText("");
            urlInput.requestFocus();
        });
        LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(0, dp(42), 1);
        actionParams.topMargin = dp(8);
        inputActions.addView(paste, actionParams);
        LinearLayout.LayoutParams clearParams = new LinearLayout.LayoutParams(0, dp(42), 1);
        clearParams.leftMargin = dp(8);
        clearParams.topMargin = dp(8);
        inputActions.addView(clear, clearParams);
        Button scan = compactButton("Quét QR");
        if (!getPackageManager().hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) {
            scan.setVisibility(View.GONE);
        }
        scan.setOnClickListener(v -> scanQr());
        LinearLayout.LayoutParams scanParams = new LinearLayout.LayoutParams(0, dp(42), 1);
        scanParams.leftMargin = dp(8);
        scanParams.topMargin = dp(8);
        inputActions.addView(scan, scanParams);
        connectionCard.addView(inputActions, new LinearLayout.LayoutParams(-1, dp(50)));

        Button connect = new Button(this);
        connect.setText("Kết nối");
        connect.setTextSize(14);
        connect.setTextColor(Color.rgb(9, 9, 11));
        connect.setAllCaps(false);
        connect.setBackground(roundBackground(Color.rgb(96, 165, 250), 12, 0, 0));
        connect.setOnClickListener(v -> connect(urlInput.getText().toString()));
        LinearLayout.LayoutParams buttonParams = new LinearLayout.LayoutParams(-1, dp(48));
        buttonParams.topMargin = dp(10);
        connectionCard.addView(connect, buttonParams);

        LinearLayout historyCard = new LinearLayout(this);
        historyCard.setOrientation(LinearLayout.VERTICAL);
        historyCard.setPadding(dp(14), dp(13), dp(14), dp(14));
        historyCard.setBackground(roundBackground(Color.rgb(19, 19, 23), 17, Color.rgb(43, 43, 50), 1));
        LinearLayout.LayoutParams historyCardParams = new LinearLayout.LayoutParams(-1, -2);
        historyCardParams.topMargin = dp(16);
        root.addView(historyCard, historyCardParams);

        TextView historyTitle = text("Host gần đây", 15, Color.rgb(244, 244, 245));
        historyTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        historyCard.addView(historyTitle, new LinearLayout.LayoutParams(-1, -2));
        if (history.isEmpty()) {
            TextView emptyHistory = text("Chưa có host nào được lưu.", 12, Color.rgb(161, 161, 170));
            emptyHistory.setPadding(0, dp(8), 0, 0);
            historyCard.addView(emptyHistory, new LinearLayout.LayoutParams(-1, -2));
        } else {
            for (String host : history) addHistoryRow(historyCard, host);
        }

        TextView note = text("WebRTC, touch controls, audio và fullscreen được giữ nguyên trong viewer.", 12, Color.rgb(113, 113, 122));
        note.setPadding(0, dp(18), 0, 0);
        root.addView(note, new LinearLayout.LayoutParams(-1, -2));
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(root, new ViewGroup.LayoutParams(-1, -1));
        setContentView(scroll);
    }

    private void addHistoryRow(LinearLayout historyCard, String host) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(8), 0, dp(6), 0);
        row.setBackground(roundBackground(Color.rgb(27, 27, 32), 11, Color.rgb(43, 43, 50), 1));
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, dp(48));
        rowParams.topMargin = dp(8);
        historyCard.addView(row, rowParams);

        Button hostButton = compactButton(host);
        hostButton.setTextSize(12);
        hostButton.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        hostButton.setSingleLine(true);
        hostButton.setEllipsize(android.text.TextUtils.TruncateAt.END);
        hostButton.setPadding(dp(4), 0, dp(4), 0);
        hostButton.setBackgroundColor(Color.TRANSPARENT);
        hostButton.setOnClickListener(v -> {
            urlInput.setText(host);
            urlInput.setSelection(urlInput.length());
        });
        row.addView(hostButton, new LinearLayout.LayoutParams(0, -1, 1));

        Button connectButton = compactButton("Kết nối");
        connectButton.setTextSize(12);
        connectButton.setTextColor(Color.rgb(96, 165, 250));
        connectButton.setOnClickListener(v -> connect(host));
        row.addView(connectButton, new LinearLayout.LayoutParams(dp(86), dp(40)));
    }

    /** Shows the same peer list exposed by the Mac and Windows hubs. */
    private void addDevicesSection(LinearLayout root, ArrayList<String> history) {
        LinearLayout section = new LinearLayout(this);
        section.setOrientation(LinearLayout.VERTICAL);
        section.setPadding(dp(14), dp(12), dp(14), dp(14));
        section.setBackground(roundBackground(Color.rgb(19, 19, 23), 17, Color.rgb(43, 43, 50), 1));

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text("My Devices", 16, Color.rgb(244, 244, 245));
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        devicesRefresh = compactButton("Làm mới");
        devicesRefresh.setTextColor(Color.rgb(96, 165, 250));
        devicesRefresh.setContentDescription("Làm mới danh sách thiết bị");
        devicesRefresh.setOnClickListener(v -> refreshDevices(loadHostHistory()));
        header.addView(devicesRefresh, new LinearLayout.LayoutParams(-2, dp(44)));
        section.addView(header, new LinearLayout.LayoutParams(-1, -2));

        devicesStatus = text("Đang tìm thiết bị…", 12, Color.rgb(161, 161, 170));
        devicesStatus.setPadding(0, dp(6), 0, dp(8));
        section.addView(devicesStatus, new LinearLayout.LayoutParams(-1, -2));

        devicesRows = new LinearLayout(this);
        devicesRows.setOrientation(LinearLayout.VERTICAL);
        section.addView(devicesRows, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams sectionParams = new LinearLayout.LayoutParams(-1, -2);
        sectionParams.topMargin = dp(18);
        root.addView(section, sectionParams);
        refreshDevices(history);
    }

    private void refreshDevices(ArrayList<String> history) {
        final int generation = ++devicesLoadGeneration;
        if (devicesRefresh != null) devicesRefresh.setEnabled(false);
        if (devicesRows != null) devicesRows.removeAllViews();
        if (history == null || history.isEmpty()) {
            updateDevices(generation, Collections.emptyList(), "Kết nối một host để tìm các thiết bị của bạn.");
            return;
        }
        if (devicesStatus != null) devicesStatus.setText("Đang tìm thiết bị…");
        devicesExecutor.execute(() -> {
            Map<String, DevicePeer> merged = new HashMap<>();
            int successfulSources = 0;
            for (String source : history) {
                try {
                    List<DevicePeer> peers = fetchPeers(source);
                    successfulSources++;
                    for (DevicePeer peer : peers) {
                        String key = peer.id.isEmpty() ? (peer.url + "|" + peer.name) : peer.id;
                        DevicePeer previous = merged.get(key);
                        if (previous == null || peer.isBetterThan(previous)) merged.put(key, peer);
                    }
                } catch (Exception error) {
                    Log.w("TailRemote", "Unable to load peers from " + source, error);
                    // Another saved host may still provide the peer list.
                }
            }
            ArrayList<DevicePeer> result = new ArrayList<>(merged.values());
            Collections.sort(result, (left, right) -> {
                if (left.available != right.available) return left.available ? -1 : 1;
                return left.name.toLowerCase(Locale.US).compareTo(right.name.toLowerCase(Locale.US));
            });
            final String status;
            if (successfulSources == 0) {
                status = "Không thể tải danh sách. Kiểm tra kết nối Tailscale và thử lại.";
            } else if (result.isEmpty()) {
                status = "Chưa tìm thấy thiết bị TailRemote nào.";
            } else {
                status = result.size() + (result.size() == 1 ? " thiết bị" : " thiết bị");
            }
            runOnUiThread(() -> updateDevices(generation, result, status));
        });
    }

    private void updateDevices(int generation, List<DevicePeer> peers, String status) {
        if (generation != devicesLoadGeneration || devicesRows == null) return;
        devicesRows.removeAllViews();
        devicesStatus.setText(status);
        if (devicesRefresh != null) devicesRefresh.setEnabled(true);
        for (DevicePeer peer : peers) devicesRows.addView(deviceRow(peer));
    }

    private View deviceRow(DevicePeer peer) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(10), dp(8), dp(10));
        row.setBackground(roundBackground(Color.rgb(27, 27, 32), 12, Color.rgb(43, 43, 50), 1));

        TextView icon = text(peer.isDesktop() ? "▣" : "▱", 21,
                peer.available ? Color.rgb(96, 165, 250) : Color.rgb(113, 113, 122));
        icon.setGravity(Gravity.CENTER);
        row.addView(icon, new LinearLayout.LayoutParams(dp(42), dp(48)));

        LinearLayout details = new LinearLayout(this);
        details.setOrientation(LinearLayout.VERTICAL);
        TextView name = text(peer.name.isEmpty() ? "Thiết bị không tên" : peer.name, 13, Color.rgb(244, 244, 245));
        name.setTypeface(null, android.graphics.Typeface.BOLD);
        name.setSingleLine(true);
        name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        details.addView(name, new LinearLayout.LayoutParams(-1, -2));
        TextView subtitle = text(peer.subtitle(), 11,
                peer.available ? Color.rgb(134, 239, 172) : Color.rgb(161, 161, 170));
        subtitle.setSingleLine(true);
        subtitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        details.addView(subtitle, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams detailsParams = new LinearLayout.LayoutParams(0, -2, 1);
        detailsParams.leftMargin = dp(8);
        row.addView(details, detailsParams);

        if (peer.available && !peer.url.isEmpty()) {
            Button connect = compactButton("Kết nối");
            connect.setTextColor(Color.rgb(96, 165, 250));
            connect.setOnClickListener(v -> connect(peer.url));
            row.addView(connect, new LinearLayout.LayoutParams(dp(92), dp(44)));
        }
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, -2);
        rowParams.bottomMargin = dp(6);
        row.setLayoutParams(rowParams);
        return row;
    }

    private List<DevicePeer> fetchPeers(String source) throws Exception {
        Uri base = Uri.parse(source);
        if (!isHttpUri(base) || base.getHost() == null) return Collections.emptyList();
        Uri endpoint = new Uri.Builder().scheme(base.getScheme()).encodedAuthority(base.getEncodedAuthority())
                .path("/api/peers").build();
        HttpURLConnection connection = (HttpURLConnection) new URL(endpoint.toString()).openConnection();
        connection.setConnectTimeout(3500);
        connection.setReadTimeout(5000);
        connection.setRequestMethod("GET");
        connection.setRequestProperty("Accept", "application/json");
        String cookies = CookieManager.getInstance().getCookie(source);
        if (cookies != null && !cookies.isEmpty()) connection.setRequestProperty("Cookie", cookies);
        try {
            if (connection.getResponseCode() < 200 || connection.getResponseCode() >= 300) {
                throw new java.io.IOException("HTTP " + connection.getResponseCode());
            }
            java.io.InputStream stream = connection.getInputStream();
            java.io.ByteArrayOutputStream output = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int count;
            while ((count = stream.read(buffer)) != -1) output.write(buffer, 0, count);
            JSONArray array = new JSONArray(output.toString(StandardCharsets.UTF_8.name()));
            ArrayList<DevicePeer> result = new ArrayList<>();
            for (int i = 0; i < array.length(); i++) {
                org.json.JSONObject item = array.optJSONObject(i);
                if (item != null) result.add(DevicePeer.from(item));
            }
            return result;
        } finally {
            connection.disconnect();
        }
    }

    private static final class DevicePeer {
        final String id;
        final String name;
        final String url;
        final String os;
        final String deviceType;
        final boolean available;
        final boolean viewing;
        final int latencyMs;

        private DevicePeer(String id, String name, String url, String os, String deviceType,
                           boolean available, boolean viewing, int latencyMs) {
            this.id = id;
            this.name = name;
            this.url = url;
            this.os = os;
            this.deviceType = deviceType;
            this.available = available;
            this.viewing = viewing;
            this.latencyMs = latencyMs;
        }

        static DevicePeer from(org.json.JSONObject object) {
            return new DevicePeer(object.optString("id", ""), object.optString("name", ""),
                    object.optString("url", ""), object.optString("os", ""),
                    object.optString("deviceType", "laptop"), object.optBoolean("available", false),
                    object.optBoolean("viewing", false), object.optInt("latencyMs", -1));
        }

        boolean isBetterThan(DevicePeer other) {
            return (available && !other.available) || (!url.isEmpty() && other.url.isEmpty());
        }

        boolean isDesktop() { return "desktop".equalsIgnoreCase(deviceType); }

        String subtitle() {
            if (viewing) return "Đang được điều khiển";
            if (!available) return "Ngoại tuyến";
            if (latencyMs >= 0) return "Trực tuyến · " + latencyMs + " ms";
            return "Trực tuyến";
        }
    }

    private void connect(String raw) {
        String value = raw == null ? "" : raw.trim();
        if (value.isEmpty()) {
            urlInput.setError("Nhập URL TailRemote");
            return;
        }
        if (!value.matches("(?i)^https?://.+")) {
            value = "https://" + value;
        }
        Uri uri = Uri.parse(value);
        if (!isHttpUri(uri) || uri.getHost() == null) {
            urlInput.setError("URL không hợp lệ");
            return;
        }
        saveHostUrl(value);
        showViewer(uri);
    }

    private void pasteUrl() {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (clipboard != null && clipboard.hasPrimaryClip()) {
            ClipData clip = clipboard.getPrimaryClip();
            if (clip != null && clip.getItemCount() > 0) {
                CharSequence text = clip.getItemAt(0).coerceToText(this);
                if (text != null) {
                    urlInput.setText(text.toString().trim());
                    urlInput.setSelection(urlInput.length());
                    return;
                }
            }
        }
        Toast.makeText(this, "Clipboard không có URL", Toast.LENGTH_SHORT).show();
    }

    private void scanQr() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, CAMERA_PERMISSION_REQUEST);
            return;
        }
        IntentIntegrator scanner = new IntentIntegrator(this);
        scanner.setDesiredBarcodeFormats(IntentIntegrator.QR_CODE);
        scanner.setPrompt("Đưa mã QR TailRemote vào khung quét");
        scanner.setBeepEnabled(true);
        scanner.setOrientationLocked(true);
        scanner.setBarcodeImageEnabled(false);
        scanner.setCaptureActivity(QrCaptureActivity.class);
        scanner.initiateScan();
    }

    private ArrayList<String> loadHostHistory() {
        ArrayList<String> history = new ArrayList<>();
        String encoded = getPreferences(Context.MODE_PRIVATE).getString(HOST_HISTORY, "[]");
        try {
            JSONArray array = new JSONArray(encoded);
            for (int i = 0; i < array.length() && history.size() < MAX_HOST_HISTORY; i++) {
                String value = normalizeHostUrl(array.optString(i, ""));
                Uri uri = Uri.parse(value);
                if (!value.isEmpty() && isHttpUri(uri) && uri.getHost() != null && !history.contains(value)) {
                    history.add(value);
                }
            }
        } catch (JSONException ignored) {
            // A malformed history is discarded and replaced on the next successful connection.
        }
        return history;
    }

    private void saveHostUrl(String value) {
        value = normalizeHostUrl(value);
        ArrayList<String> history = loadHostHistory();
        history.remove(value);
        history.add(0, value);
        while (history.size() > MAX_HOST_HISTORY) history.remove(history.size() - 1);
        JSONArray array = new JSONArray();
        for (String host : history) array.put(host);
        getPreferences(Context.MODE_PRIVATE).edit()
                .putString(LAST_URL, value)
                .putString(HOST_HISTORY, array.toString())
                .apply();
    }

    private static String normalizeHostUrl(String value) {
        String normalized = value == null ? "" : value.trim();
        while (normalized.length() > 0 && normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    private Button compactButton(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextColor(Color.rgb(244, 244, 245));
        button.setTextSize(13);
        button.setAllCaps(false);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(0);
        button.setMinWidth(0);
        button.setPadding(dp(12), 0, dp(12), 0);
        button.setBackground(roundBackground(Color.rgb(24, 24, 28), 11, Color.rgb(52, 52, 60), 1));
        return button;
    }

    private GradientDrawable roundBackground(int fillColor, int radiusDp, int strokeColor, int strokeWidthDp) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(fillColor);
        background.setCornerRadius(dp(radiusDp));
        if (strokeWidthDp > 0) background.setStroke(dp(strokeWidthDp), strokeColor);
        return background;
    }

    private void showViewer(Uri uri) {
        updater.close();
        updater = null;
        webView = new WebView(this);
        webView.setBackgroundColor(Color.BLACK);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        settings.setUserAgentString(settings.getUserAgentString() + " TailRemoteAndroid/" + BuildConfig.VERSION_NAME);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (isHttpUri(Uri.parse(url))) injectAndroidFilePicker(view);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri target = request.getUrl();
                if (isHttpUri(target)) return false;
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, target));
                } catch (ActivityNotFoundException ignored) {
                    Toast.makeText(MainActivity.this, "Không có ứng dụng mở liên kết này", Toast.LENGTH_SHORT).show();
                }
                return true;
            }
        });
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                runOnUiThread(() -> {
                    if (request.getOrigin() != null && isHttpUri(request.getOrigin())) {
                        request.grant(request.getResources());
                    } else {
                        request.deny();
                    }
                });
            }

            @Override
            public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback callback) {
                callback.invoke(origin, true, false);
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (pendingFileCallback != null) pendingFileCallback.onReceiveValue(null);
                pendingFileCallback = callback;
                try {
                    startActivityForResult(params.createIntent(), FILE_CHOOSER_REQUEST);
                } catch (ActivityNotFoundException e) {
                    pendingFileCallback = null;
                    callback.onReceiveValue(null);
                    return false;
                }
                return true;
            }

            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                if (fullscreenView != null) {
                    callback.onCustomViewHidden();
                    return;
                }
                fullscreenView = view;
                fullscreenCallback = callback;
                ((ViewGroup) webView.getParent()).addView(view, new ViewGroup.LayoutParams(-1, -1));
                hideSystemUi();
            }

            @Override
            public void onHideCustomView() {
                leaveFullscreen();
            }

            @Override
            public boolean onJsAlert(WebView view, String url, String message, JsResult result) {
                result.cancel();
                return true;
            }
        });
        webView.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String userAgent, String contentDisposition, String mimeType, long contentLength) {
                DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url));
                request.setMimeType(mimeType);
                request.addRequestHeader("User-Agent", userAgent);
                String cookies = CookieManager.getInstance().getCookie(url);
                if (cookies != null) request.addRequestHeader("Cookie", cookies);
                request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                request.setDestinationInExternalPublicDir(
                        Environment.DIRECTORY_DOWNLOADS,
                        downloadFileName(url, contentDisposition, mimeType)
                );
                ((DownloadManager) getSystemService(DOWNLOAD_SERVICE)).enqueue(request);
                Toast.makeText(MainActivity.this, "Đang tải xuống…", Toast.LENGTH_SHORT).show();
            }
        });

        setContentView(webView);
        webView.loadUrl(uri.toString());
    }

    private static String downloadFileName(String url, String contentDisposition, String mimeType) {
        String filename = null;
        if (contentDisposition != null) {
            Matcher encoded = Pattern.compile("filename\\*\\s*=\\s*UTF-8''([^;]+)", Pattern.CASE_INSENSITIVE)
                    .matcher(contentDisposition);
            if (encoded.find()) {
                try {
                    filename = URLDecoder.decode(encoded.group(1).trim(), StandardCharsets.UTF_8.name());
                } catch (Exception ignored) {
                    filename = encoded.group(1).trim();
                }
            }
            if (filename == null) {
                Matcher plain = Pattern.compile("filename\\s*=\\s*\\\"?([^;\\\"]+)\\\"?", Pattern.CASE_INSENSITIVE)
                        .matcher(contentDisposition);
                if (plain.find()) filename = plain.group(1).trim();
            }
        }
        if (filename == null || filename.isEmpty()) filename = URLUtil.guessFileName(url, contentDisposition, mimeType);
        filename = filename.replace('/', '_').replace('\\', '_').trim();
        if (filename.isEmpty() || filename.equals(".") || filename.equals("..")) filename = "download";
        return filename;
    }

    /** Adds an Android-friendly file picker to the touch viewer without changing the host web bundle. */
    private void injectAndroidFilePicker(WebView view) {
        String script = "(function(){"
                + "if(document.getElementById('tailremoteAndroidFileControls'))return;"
                + "const input=document.createElement('input');"
                + "input.id='tailremoteAndroidFileInput';input.type='file';input.multiple=true;input.hidden=true;"
                + "const controls=document.createElement('div');controls.id='tailremoteAndroidFileControls';"
                + "controls.style.cssText='position:fixed;left:18px;bottom:calc(76px + env(safe-area-inset-bottom));z-index:2147483647;"
                + "display:flex;flex-direction:column;gap:10px;align-items:center;';"
                + "const send=document.createElement('button');send.type='button';send.innerHTML='<svg viewBox=\"0 0 24 24\" aria-hidden=\"true\"><path d=\"M9 16h6v-6h4l-7-7-7 7h4v6zm-4 2h14v2H5v-2z\"/></svg>';"
                + "send.setAttribute('aria-label','Gửi file');send.title='Gửi file lên host';"
                + "const receive=document.createElement('button');receive.type='button';receive.innerHTML='<svg viewBox=\"0 0 24 24\" aria-hidden=\"true\"><path d=\"M5 20h14v-2H5v2zM19 9h-4V3H9v6H5l7 7 7-7z\"/></svg>';"
                + "receive.setAttribute('aria-label','Nhận file');receive.title='Mở file đã nhận';"
                + "for(const b of [send,receive]){b.style.cssText='width:48px;height:48px;padding:0;"
                + "border:1px solid rgba(255,255,255,.2);border-radius:50%;background:rgba(17,17,20,.94);"
                + "color:#f4f4f5;display:grid;place-items:center;box-shadow:0 4px 18px rgba(0,0,0,.35);';"
                + "b.querySelector('svg').style.cssText='width:25px;height:25px;fill:currentColor;';"
                + "b.onpointerdown=function(e){e.stopPropagation();};}"
                + "send.onclick=function(e){e.preventDefault();e.stopPropagation();input.click();};"
                + "const browser=document.createElement('div');browser.id='tailremoteAndroidFileBrowser';browser.hidden=true;"
                + "browser.style.cssText='position:fixed;inset:0;z-index:2147483646;background:rgba(9,9,11,.98);"
                + "padding:env(safe-area-inset-top) 18px env(safe-area-inset-bottom);font:16px sans-serif;color:#f4f4f5;display:flex;flex-direction:column;';"
                + "const head=document.createElement('div');head.style.cssText='display:flex;align-items:center;gap:8px;min-height:64px;padding:10px 2px;box-sizing:border-box;border-bottom:1px solid #27272a;flex:0 0 auto;';"
                + "const up=document.createElement('button');up.innerHTML='<svg viewBox=\"0 0 24 24\" aria-hidden=\"true\"><path d=\"M20 11H7.83l5.59-5.59L12 4l-8 8 8 8 1.41-1.41L7.83 13H20v-2z\"/></svg>';"
                + "const title=document.createElement('strong');title.style.cssText='flex:1;min-width:0;overflow-wrap:anywhere;word-break:break-word;white-space:normal;line-height:1.25;font-size:14px;font-weight:600;';"
                + "const close=document.createElement('button');close.innerHTML='<svg viewBox=\"0 0 24 24\" aria-hidden=\"true\"><path d=\"M18.3 5.71 12 12l6.3 6.29-1.41 1.42L10.59 13.41 4.29 19.71 2.88 18.3 9.17 12 2.88 5.7 4.29 4.29 10.59 10.59 16.89 4.29z\"/></svg>';"
                + "for(const b of [up,close]){b.style.cssText='width:44px;height:44px;flex:0 0 44px;padding:0;border:0;border-radius:50%;background:#18181b;color:#f4f4f5;display:grid;place-items:center;line-height:1;';b.querySelector('svg').style.cssText='width:24px;height:24px;fill:currentColor;';}"
                + "const sort=document.createElement('select');sort.setAttribute('aria-label','Sắp xếp file');sort.innerHTML='<option value=\"name\">Tên</option><option value=\"size-asc\">Kích thước nhỏ → lớn</option><option value=\"size-desc\">Kích thước lớn → nhỏ</option><option value=\"modified-desc\">Ngày sửa mới nhất</option><option value=\"modified-asc\">Ngày sửa cũ nhất</option><option value=\"kind\">Loại file</option>';"
                + "sort.style.cssText='width:100%;height:40px;margin:10px 0 2px;padding:0 10px;border:1px solid #3f3f46;border-radius:9px;background:#18181b;color:#f4f4f5;font:14px sans-serif;flex:0 0 auto;';"
                + "const list=document.createElement('div');list.style.cssText='overflow:auto;min-height:0;flex:1;padding:8px 0 10px;';"
                + "head.append(up,title,close);browser.append(head,sort,list);let currentPath='';let currentItems=[];"
                + "function iconKind(item){if(item.type==='directory')return 'folder';const m=(item.mime||'').toLowerCase();"
                + "if(m.startsWith('image/'))return 'image';if(m.startsWith('video/'))return 'video';"
                + "if(m.startsWith('audio/'))return 'audio';if(m.includes('zip')||m.includes('rar')||m.includes('7z')||m.includes('tar'))return 'archive';"
                + "if(m.includes('json')||m.includes('javascript')||m.includes('xml')||m.includes('text/'))return 'code';return 'file';}"
                + "function iconSvg(kind){const p={folder:'M10 4H2c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h20c1.1 0 2-.9 2-2V8c0-1.1-.9-2-2-2h-10l-2-2z',"
                + "file:'M14 2H6c-1.1 0-2 .9-2 2v16c0 1.1.9 2 2 2h12c1.1 0 2-.9 2-2V8l-6-6zm1 7V3.5L18.5 9H15z',"
                + "image:'M21 19V5c0-1.1-.9-2-2-2H5c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h14c1.1 0 2-.9 2-2zM8.5 13.5l2.5 3 3.5-4.5 4.5 6H5l3.5-4.5z',"
                + "video:'M4 6h12v12H4V6zm14 3l4-2v10l-4-2V9z',audio:'M12 3v10.55A4 4 0 1 0 14 17V7h4V3h-6z',"
                + "archive:'M4 4h16v4H4V4zm1 6h14v10H5V10zm3 2v2h8v-2H8z',code:'M8 5l-7 7 7 7 1.4-1.4L3.8 12l5.6-5.6L8 5zm8 0l-1.4 1.4 5.6 5.6-5.6 5.6L16 19l7-7-7-7z'};"
                + "return '<svg viewBox=\"0 0 24 24\" aria-hidden=\"true\"><path d=\"'+(p[kind]||p.file)+'\"/></svg>';}"
                + "function kindLabel(item){if(item.type==='directory')return 'folder';return iconKind(item)+' '+(item.kind||'');}"
                + "function renderItems(){const mode=sort.value;const items=currentItems.slice();items.sort(function(a,b){"
                + "const ad=a.type==='directory',bd=b.type==='directory';if(ad!==bd)return ad?-1:1;let c=0;"
                + "if(mode==='size-asc'||mode==='size-desc')c=(Number(a.size)||0)-(Number(b.size)||0);"
                + "else if(mode==='modified-asc'||mode==='modified-desc')c=(Number(a.modified)||0)-(Number(b.modified)||0);"
                + "else if(mode==='kind')c=kindLabel(a).localeCompare(kindLabel(b),undefined,{numeric:true,sensitivity:'base'});"
                + "if(c===0)c=(a.name||'').localeCompare(b.name||'',undefined,{numeric:true,sensitivity:'base'});"
                + "if((mode==='size-desc'||mode==='modified-desc')&&c!==0)c=-c;return c;});list.textContent='';"
                + "if(!items.length){list.textContent='Thư mục trống';return;}items.forEach(function(item){list.append(row(item));});}"
                + "function row(item){const b=document.createElement('button');b.type='button';"
                + "b.style.cssText='display:block;width:100%;padding:15px 12px;margin:4px 0;border:0;border-radius:10px;"
                + "background:#18181b;color:#f4f4f5;text-align:left;font:16px sans-serif;display:flex;align-items:center;gap:12px;';"
                + "const icon=document.createElement('span');icon.innerHTML=iconSvg(iconKind(item));icon.style.cssText='width:28px;height:28px;display:grid;place-items:center;flex:0 0 28px;color:'+(item.type==='directory'?'#f4b942':'#a8c7fa')+';';"
                + "icon.firstElementChild.style.cssText='width:28px;height:28px;fill:currentColor;';const name=document.createElement('span');name.textContent=item.name;"
                + "name.style.cssText='overflow:hidden;text-overflow:ellipsis;white-space:nowrap;';b.append(icon,name);"
                + "b.onclick=function(){if(item.type==='directory')load(item.path);else{const a=document.createElement('a');"
                + "a.href='/api/files/download?token='+encodeURIComponent(item.token);a.download=item.name;document.body.append(a);a.click();a.remove();}};return b;}"
                + "async function load(path){currentPath=path||'';title.textContent=currentPath||'Files trên host';up.disabled=!currentPath;list.textContent='Đang tải…';"
                + "try{const r=await fetch('/api/files/browse?path='+encodeURIComponent(currentPath),{cache:'no-store'});"
                + "if(!r.ok)throw new Error('browse');const data=await r.json();currentPath=data.path||'';title.textContent=currentPath||'Files trên host';"
                + "up.disabled=!currentPath;currentItems=Array.isArray(data.items)?data.items:[];renderItems();}"
                + "catch(e){list.textContent='Không thể đọc thư mục trên host';}}"
                + "sort.onchange=function(){renderItems();};"
                + "up.onclick=function(){const p=currentPath.split('/').slice(0,-1).join('/');load(p);};"
                + "close.onclick=function(){browser.hidden=true;};"
                + "receive.onclick=function(e){e.preventDefault();e.stopPropagation();browser.hidden=false;load('');};"
                + "input.onchange=async function(){const files=Array.from(input.files||[]);if(!files.length)return;"
                + "send.disabled=true;const sendIcon=send.innerHTML;send.textContent='…';"
                + "const id='android-'+Date.now().toString(36)+'-'+Math.random().toString(36).slice(2,8);"
                + "try{for(const file of files){const r=await fetch('/api/files/upload',{method:'POST',headers:{"
                + "'X-Filename':encodeURIComponent(file.name),'X-Destination':'downloads','X-Transfer-Id':id},body:file});"
                + "if(!r.ok)throw new Error('upload');}send.textContent='✓';}"
                + "catch(e){send.textContent='!';}"
                + "setTimeout(function(){send.innerHTML=sendIcon;send.querySelector('svg').style.cssText='width:25px;height:25px;fill:currentColor;';send.disabled=false;input.value='';},1600);};"
                + "controls.append(send,receive);document.body.append(input,controls,browser);"
                + "})();";
        view.evaluateJavascript(script, null);
    }

    @Override
    protected void onDestroy() {
        devicesLoadGeneration++;
        devicesExecutor.shutdownNow();
        if (updater != null) updater.close();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (fullscreenView != null) {
            leaveFullscreen();
        } else if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else if (webView != null) {
            showLauncher(null);
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == AppUpdater.INSTALL_PERMISSION) {
            if (updater != null) updater.permissionResult();
            return;
        }
        IntentResult scanResult = IntentIntegrator.parseActivityResult(requestCode, resultCode, data);
        if (scanResult != null) {
            String contents = scanResult.getContents();
            if (contents == null || contents.trim().isEmpty()) {
                Toast.makeText(this, "Đã hủy quét QR", Toast.LENGTH_SHORT).show();
            } else {
                Uri scanned = Uri.parse(contents.trim());
                if (isHttpUri(scanned) && scanned.getHost() != null) {
                    if (urlInput != null) {
                        urlInput.setText(contents.trim());
                        urlInput.setSelection(urlInput.length());
                    }
                    Toast.makeText(this, "Đã nhận URL từ QR", Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, "QR không chứa URL TailRemote hợp lệ", Toast.LENGTH_LONG).show();
                }
            }
            return;
        }
        if (requestCode == FILE_CHOOSER_REQUEST && pendingFileCallback != null) {
            Uri[] results = null;
            if (resultCode == RESULT_OK && data != null) {
                if (data.getClipData() != null) {
                    int count = data.getClipData().getItemCount();
                    results = new Uri[count];
                    for (int i = 0; i < count; i++) results[i] = data.getClipData().getItemAt(i).getUri();
                } else if (data.getData() != null) {
                    results = new Uri[]{data.getData()};
                }
            }
            pendingFileCallback.onReceiveValue(results);
            pendingFileCallback = null;
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == CAMERA_PERMISSION_REQUEST) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                scanQr();
            } else {
                Toast.makeText(this, "Cần quyền camera để quét QR", Toast.LENGTH_LONG).show();
            }
        }
    }

    private void hideSystemUi() {
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                controller.hide(WindowInsets.Type.systemBars());
                controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                return;
            }
        }
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    private void leaveFullscreen() {
        if (fullscreenView != null) {
            ViewParentHack.remove(fullscreenView);
            fullscreenView = null;
            if (fullscreenCallback != null) {
                fullscreenCallback.onCustomViewHidden();
                fullscreenCallback = null;
            }
        }
        getWindow().getDecorView().setSystemUiVisibility(0);
    }

    private TextView text(String value, int size, int color) {
        TextView result = new TextView(this);
        result.setText(value);
        result.setTextSize(size);
        result.setTextColor(color);
        return result;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static boolean isHttpUri(Uri uri) {
        if (uri == null || uri.getScheme() == null) return false;
        String scheme = uri.getScheme().toLowerCase(Locale.US);
        return "http".equals(scheme) || "https".equals(scheme);
    }

    private static final class ViewParentHack {
        static void remove(View view) {
            if (view.getParent() instanceof ViewGroup) ((ViewGroup) view.getParent()).removeView(view);
        }
    }
}
