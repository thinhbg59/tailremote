package com.tailremote.android;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import javax.net.ssl.HttpsURLConnection;

/** Android has its own version sequence and assets, independent of the Host's tag. */
final class AndroidRelease {
    private static final String BASE = "https://github.com/thinhbg59/tailremote/releases/latest/download/";
    private static final String APK = "TailRemote-android-debug.apk";
    final int versionCode;
    final String versionName;
    private final String sha256;

    AndroidRelease(String json) throws JSONException {
        JSONObject data = new JSONObject(json);
        long code = data.getLong("versionCode");
        versionName = data.getString("versionName");
        sha256 = data.getString("sha256");
        if (!BuildConfig.APPLICATION_ID.equals(data.getString("applicationId"))
                || code <= 0 || code > Integer.MAX_VALUE
                || !versionName.matches("[0-9]+(?:\\.[0-9]+){2}")
                || !sha256.matches("[a-fA-F0-9]{64}")) {
            throw new JSONException("Invalid Android release metadata");
        }
        versionCode = (int) code;
    }

    boolean isNewerThan(int installed) {
        return versionCode > installed;
    }

    static AndroidRelease latest() throws IOException, JSONException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        fetch("android.json", out, 16 * 1024);
        return new AndroidRelease(out.toString(StandardCharsets.UTF_8.name()));
    }

    void download(File file) throws IOException {
        MessageDigest hash;
        try {
            hash = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
        try (DigestOutputStream out = new DigestOutputStream(new FileOutputStream(file), hash)) {
            fetch(APK, out, 64 * 1024 * 1024);
        }
        if (!matchesDigest(hash.digest())) throw new IOException("Mã SHA-256 của APK không khớp.");
    }

    boolean matchesDigest(byte[] digest) {
        StringBuilder hex = new StringBuilder();
        for (byte b : digest) hex.append(Integer.toHexString((b & 0xff) | 0x100), 1, 3);
        return sha256.equalsIgnoreCase(hex.toString());
    }

    // Never follow an APK URL supplied by the viewer, a scanned host or the manifest.
    private static void fetch(String asset, OutputStream out, int limit) throws IOException {
        URL url = new URL(BASE + asset);
        for (int redirects = 0; redirects <= 5; redirects++) {
            if (!"https".equals(url.getProtocol()) || url.getUserInfo() != null
                    || (url.getPort() != -1 && url.getPort() != 443)
                    || !("github.com".equals(url.getHost())
                    || "release-assets.githubusercontent.com".equals(url.getHost())
                    || "objects.githubusercontent.com".equals(url.getHost()))) {
                throw new IOException("Địa chỉ tải xuống không hợp lệ.");
            }
            HttpsURLConnection conn = (HttpsURLConnection) url.openConnection();
            try {
                conn.setInstanceFollowRedirects(false);
                conn.setUseCaches(false);
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(20000);
                conn.setRequestProperty("User-Agent", "TailRemoteAndroid/" + BuildConfig.VERSION_NAME);
                int status = conn.getResponseCode();
                if (status >= 300 && status < 400 && conn.getHeaderField("Location") != null) {
                    url = new URL(url, conn.getHeaderField("Location"));
                    continue;
                }
                if (status != 200) throw new IOException("GitHub trả về HTTP " + status + ".");
                try (InputStream in = conn.getInputStream()) {
                    byte[] buffer = new byte[16384];
                    int n;
                    while ((n = in.read(buffer)) != -1) {
                        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                        limit -= n;
                        if (limit < 0) throw new IOException("Tệp cập nhật quá lớn.");
                        out.write(buffer, 0, n);
                    }
                }
                return;
            } finally {
                conn.disconnect();
            }
        }
        throw new IOException("GitHub chuyển hướng quá nhiều lần.");
    }
}
