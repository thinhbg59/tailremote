package com.tailremote.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Button;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import org.json.JSONException;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Lives only while the native launcher is visible. No update actions are exposed to WebView. */
final class AppUpdater {
    static final int INSTALL_PERMISSION = 4103;
    private static final String LAST_CHECK = "android_update_checked_" + BuildConfig.VERSION_CODE;
    private static final String CHECK = "Kiểm tra cập nhật";
    private final Activity activity;
    private final Button button;
    private final SharedPreferences preferences;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private AndroidRelease available;
    private File downloaded;
    private boolean waitingForPermission;

    AppUpdater(Activity activity, Button button) {
        this.activity = activity;
        this.button = button;
        preferences = activity.getPreferences(Context.MODE_PRIVATE);
        button.setOnClickListener(v -> {
            if (downloaded != null && downloaded.isFile() && canInstall()) install(downloaded);
            else if (available == null) check(true);
            else confirmDownload();
        });
        long elapsed = System.currentTimeMillis() - preferences.getLong(LAST_CHECK, 0);
        if (elapsed < 0 || elapsed >= TimeUnit.DAYS.toMillis(1)) check(false);
        else ready();
    }

    void close() {
        worker.shutdownNow();
    }

    private void busy(String label) {
        button.setEnabled(false);
        button.setText(label);
    }

    private void ready() {
        button.setEnabled(true);
        if (available == null) button.setText(CHECK);
        else button.setText(activity.getString(downloaded == null
                ? R.string.update_version : R.string.install_version, available.versionName));
    }

    private void message(String text) {
        Toast.makeText(activity, text, Toast.LENGTH_LONG).show();
    }

    private void check(boolean manual) {
        busy("Đang kiểm tra…");
        worker.execute(() -> {
            try {
                AndroidRelease latest = AndroidRelease.latest();
                activity.runOnUiThread(() -> {
                    if (worker.isShutdown()) return;
                    if (latest.isNewerThan(BuildConfig.VERSION_CODE)) {
                        available = latest;
                        if (manual && activity.hasWindowFocus()) confirmDownload();
                    } else {
                        preferences.edit().putLong(LAST_CHECK, System.currentTimeMillis()).apply();
                        if (manual) message("Bạn đang dùng bản mới nhất (" + BuildConfig.VERSION_NAME + ").");
                    }
                    ready();
                });
            } catch (IOException | JSONException e) {
                activity.runOnUiThread(() -> {
                    if (worker.isShutdown()) return;
                    ready();
                    if (manual) message(e instanceof JSONException
                            ? "Thông tin bản cập nhật không hợp lệ."
                            : "Không thể kiểm tra cập nhật. " + e.getMessage());
                });
            }
        });
    }

    private void confirmDownload() {
        new AlertDialog.Builder(activity)
                .setTitle("Cập nhật TailRemote " + available.versionName)
                .setMessage("Tải APK từ GitHub của thinhbg59/tailremote? Android sẽ yêu cầu bạn xác nhận cài đặt.")
                .setNegativeButton("Để sau", null)
                .setPositiveButton("Tải và cài đặt", (dialog, which) -> {
                    if (canInstall()) {
                        download();
                        return;
                    }
                    try {
                        waitingForPermission = true;
                        message("Bật “Cho phép từ nguồn này” cho TailRemote rồi quay lại.");
                        activity.startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:" + activity.getPackageName())), INSTALL_PERMISSION);
                    } catch (ActivityNotFoundException | SecurityException e) {
                        waitingForPermission = false;
                        message("Không mở được cài đặt quyền cài APK trên thiết bị này.");
                    }
                }).show();
    }

    private boolean canInstall() {
        return Build.VERSION.SDK_INT < 26 || activity.getPackageManager().canRequestPackageInstalls();
    }

    void permissionResult() {
        if (!waitingForPermission) return;
        waitingForPermission = false;
        if (canInstall()) download();
        else message("Chưa cấp quyền cài APK. Bạn có thể thử lại sau.");
    }

    private void download() {
        downloaded = null;
        busy("Đang tải APK…");
        AndroidRelease release = available;
        worker.execute(() -> {
            File dir = new File(activity.getCacheDir(), "updates");
            File apk = new File(dir, "TailRemote-" + java.util.UUID.randomUUID() + ".apk");
            try {
                if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Không tạo được thư mục tải.");
                release.download(apk);
                verifyPackage(apk, release);
                activity.runOnUiThread(() -> {
                    if (worker.isShutdown()) {
                        apk.delete();
                        return;
                    }
                    downloaded = apk;
                    ready();
                    if (activity.hasWindowFocus()) install(apk);
                    else message("Đã tải APK. Chọn Cài đặt khi quay lại TailRemote.");
                });
            } catch (IOException | SecurityException | PackageManager.NameNotFoundException e) {
                apk.delete();
                activity.runOnUiThread(() -> {
                    if (worker.isShutdown()) return;
                    available = null;
                    ready();
                    message("Không thể cập nhật. " + e.getMessage());
                });
            }
        });
    }

    @SuppressWarnings("deprecation")
    private void verifyPackage(File apk, AndroidRelease release)
            throws PackageManager.NameNotFoundException, IOException {
        PackageManager pm = activity.getPackageManager();
        int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES
                : PackageManager.GET_SIGNATURES;
        PackageInfo installed = pm.getPackageInfo(activity.getPackageName(), flags);
        PackageInfo candidate = pm.getPackageArchiveInfo(apk.getPath(), flags);
        if (candidate == null || !installed.packageName.equals(candidate.packageName)
                || !release.versionName.equals(candidate.versionName)
                || release.versionCode != version(candidate) || version(candidate) <= version(installed)) {
            throw new IOException("APK không đúng ứng dụng hoặc phiên bản.");
        }
        Signature[] current = signers(installed);
        if (current == null || current.length == 0 || !Arrays.equals(current, signers(candidate))) {
            throw new IOException("Chữ ký APK không khớp với bản đang cài.");
        }
    }

    @SuppressWarnings("deprecation")
    private static long version(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    }

    @SuppressWarnings("deprecation")
    private static Signature[] signers(PackageInfo info) {
        if (Build.VERSION.SDK_INT < 28) return info.signatures;
        return info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners();
    }

    private void install(File apk) {
        Uri uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".updates", apk);
        Intent installer = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            activity.startActivity(installer);
        } catch (ActivityNotFoundException | SecurityException e) {
            message("Không mở được trình cài đặt APK của Android.");
        }
    }
}
