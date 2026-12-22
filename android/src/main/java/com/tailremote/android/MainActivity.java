package com.tailremote.android;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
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
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.Locale;

/** Android viewer shell for the existing TailRemote WebRTC viewer. */
public final class MainActivity extends Activity {
    private static final int FILE_CHOOSER_REQUEST = 4101;
    private static final String LAST_URL = "last_url";
    private static final String HOST_HISTORY = "host_history";
    private static final int MAX_HOST_HISTORY = 8;
    private static final String DEFAULT_SCHEME_HINT = "https://host:7443";

    private WebView webView;
    private EditText urlInput;
    private ValueCallback<Uri[]> pendingFileCallback;
    private View fullscreenView;
    private WebChromeClient.CustomViewCallback fullscreenCallback;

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
        root.setPadding(dp(28), dp(36), dp(28), dp(24));
        root.setBackgroundColor(Color.rgb(9, 9, 11));

        TextView title = text("TailRemote", 30, Color.rgb(244, 244, 245));
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        root.addView(title, new LinearLayout.LayoutParams(-1, -2));

        TextView subtitle = text("Android viewer", 16, Color.rgb(161, 161, 170));
        LinearLayout.LayoutParams subtitleParams = new LinearLayout.LayoutParams(-1, -2);
        subtitleParams.topMargin = dp(5);
        root.addView(subtitle, subtitleParams);

        TextView instructions = text("Dán URL TailRemote của máy cần điều khiển. Ví dụ https://host:7443", 15, Color.rgb(161, 161, 170));
        instructions.setPadding(0, dp(30), 0, dp(12));
        root.addView(instructions, new LinearLayout.LayoutParams(-1, -2));

        urlInput = new EditText(this);
        urlInput.setSingleLine(true);
        urlInput.setTextSize(16);
        urlInput.setTextColor(Color.rgb(244, 244, 245));
        urlInput.setHintTextColor(Color.rgb(113, 113, 122));
        urlInput.setHint(DEFAULT_SCHEME_HINT);
        urlInput.setPadding(dp(14), 0, dp(14), 0);
        urlInput.setSelectAllOnFocus(false);
        String saved = getPreferences(Context.MODE_PRIVATE).getString(LAST_URL, "");
        Uri data = incoming;
        urlInput.setText(data != null && isHttpUri(data) ? data.toString() : saved);
        LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(-1, dp(54));
        root.addView(urlInput, inputParams);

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
        LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(dp(96), dp(44));
        actionParams.topMargin = dp(8);
        inputActions.addView(paste, actionParams);
        LinearLayout.LayoutParams clearParams = new LinearLayout.LayoutParams(dp(96), dp(44));
        clearParams.leftMargin = dp(8);
        clearParams.topMargin = dp(8);
        inputActions.addView(clear, clearParams);
        root.addView(inputActions, new LinearLayout.LayoutParams(-1, dp(52)));

        ArrayList<String> history = loadHostHistory();
        if (saved != null && !saved.isEmpty() && isHttpUri(Uri.parse(saved)) && !history.contains(saved)) {
            history.add(saved);
        }
        if (!history.isEmpty()) {
            TextView historyTitle = text("Host gần đây", 14, Color.rgb(161, 161, 170));
            historyTitle.setPadding(0, dp(18), 0, dp(6));
            root.addView(historyTitle, new LinearLayout.LayoutParams(-1, -2));
            for (String host : history) {
                Button historyButton = compactButton(host);
                historyButton.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
                historyButton.setSingleLine(true);
                historyButton.setEllipsize(android.text.TextUtils.TruncateAt.END);
                historyButton.setTextSize(14);
                historyButton.setOnClickListener(v -> {
                    urlInput.setText(host);
                    urlInput.setSelection(urlInput.length());
                });
                LinearLayout.LayoutParams historyParams = new LinearLayout.LayoutParams(-1, dp(44));
                historyParams.bottomMargin = dp(6);
                root.addView(historyButton, historyParams);
            }
        }

        Button connect = new Button(this);
        connect.setText("Connect");
        connect.setTextSize(16);
        connect.setTextColor(Color.rgb(9, 9, 11));
        connect.setAllCaps(false);
        connect.setBackgroundColor(Color.rgb(96, 165, 250));
        connect.setOnClickListener(v -> connect(urlInput.getText().toString()));
        LinearLayout.LayoutParams buttonParams = new LinearLayout.LayoutParams(-1, dp(52));
        buttonParams.topMargin = dp(16);
        root.addView(connect, buttonParams);

        TextView note = text("WebRTC, touch controls, audio và fullscreen được giữ nguyên trong viewer.", 13, Color.rgb(113, 113, 122));
        note.setPadding(0, dp(18), 0, 0);
        root.addView(note, new LinearLayout.LayoutParams(-1, -2));
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(root, new ViewGroup.LayoutParams(-1, -1));
        setContentView(scroll);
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

    private ArrayList<String> loadHostHistory() {
        ArrayList<String> history = new ArrayList<>();
        String encoded = getPreferences(Context.MODE_PRIVATE).getString(HOST_HISTORY, "[]");
        try {
            JSONArray array = new JSONArray(encoded);
            for (int i = 0; i < array.length() && history.size() < MAX_HOST_HISTORY; i++) {
                String value = array.optString(i, "").trim();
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

    private Button compactButton(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextColor(Color.rgb(244, 244, 245));
        button.setTextSize(14);
        button.setAllCaps(false);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(10), 0, dp(10), 0);
        button.setBackgroundColor(Color.rgb(24, 24, 27));
        return button;
    }

    private void showViewer(Uri uri) {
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
        settings.setUserAgentString(settings.getUserAgentString() + " TailRemoteAndroid/0.1");
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);

        webView.setWebViewClient(new WebViewClient() {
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
                request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "tailremote-download");
                ((DownloadManager) getSystemService(DOWNLOAD_SERVICE)).enqueue(request);
                Toast.makeText(MainActivity.this, "Đang tải xuống…", Toast.LENGTH_SHORT).show();
            }
        });

        setContentView(webView);
        webView.loadUrl(uri.toString());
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
        if (requestCode == FILE_CHOOSER_REQUEST && pendingFileCallback != null) {
            Uri[] results = resultCode == RESULT_OK && data != null && data.getData() != null
                    ? new Uri[]{data.getData()} : null;
            pendingFileCallback.onReceiveValue(results);
            pendingFileCallback = null;
        }
    }

    private void hideSystemUi() {
        WindowInsetsController controller = getWindow().getInsetsController();
        if (controller != null) {
            controller.hide(WindowInsets.Type.systemBars());
            controller.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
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
