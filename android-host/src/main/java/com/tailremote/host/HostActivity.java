package com.tailremote.host;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.*;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;

import java.net.*;
import java.util.*;

public final class HostActivity extends Activity {
    private static final int GRANT = 10, NOTIFY = 11;
    private static final int MINT = 0xff69dcc4, WHITE = 0xfff5f8fc, MUTED = 0xffb5c2d2, INK = 0xff0d141c;
    private LinearLayout page;
    private String address;
    private boolean control;
    private boolean wasConnected;
    private final Runnable update = () -> {
        HostService host = HostService.active;
        boolean joined = host != null && host.connected;
        if (joined && !wasConnected && hasWindowFocus()) moveTaskToBack(true);
        wasConnected = joined;
        render();
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        // Never include the pairing code in a projection or in the recent-apps thumbnail.
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        if (state != null) {
            address = state.getString("address");
            control = state.getBoolean("control");
        }
        ScrollView scroll = new ScrollView(this);
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(24), dp(25), dp(24), dp(32));
        scroll.addView(page);
        setContentView(scroll);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("address", address);
        state.putBoolean("control", control);
    }
    @Override protected void onResume() {
        super.onResume();
        HostService.listener = update;
        wasConnected = HostService.active != null && HostService.active.connected;
        render();
    }
    @Override protected void onPause() {
        if (HostService.listener == update) HostService.listener = null;
        super.onPause();
    }

    static boolean isPrivate(InetAddress ip) {
        if (!(ip instanceof Inet4Address)) return false;
        byte[] b = ip.getAddress();
        return ip.isSiteLocalAddress() || (b[0] == 100 && (b[1] & 0xc0) == 64);
    }

    private Map<String,String> addresses() {
        Map<String,String> result = new TreeMap<>();
        try {
            for (NetworkInterface net : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!net.isUp() || net.isLoopback() || net.getName().startsWith("rmnet")) continue;
                for (InetAddress ip : Collections.list(net.getInetAddresses())) {
                    if (isPrivate(ip)) result.put(ip.getHostAddress(), net.getName());
                }
            }
        } catch (SocketException ignored) {}
        return result;
    }

    private void render() {
        page.removeAllViews();
        HostService host = HostService.active;
        text(page, "TAILREMOTE    /    ANDROID", 13, MINT, true, 0);
        text(page, host == null ? "Chia sẻ màn hình" : host.connected ? "Đã kết nối" : "Chờ kết nối", 29, WHITE, true, 10);
        if (host != null) {
            text(page, host.canControl() ? "Đã cho phép điều khiển từ xa" : "Chế độ chỉ xem", 16, MUTED, false, 6);
            HostServer server = host.server();
            if (server != null) {
                LinearLayout card = card();
                text(card, "ĐỊA CHỈ HOST", 12, MUTED, true, 0);
                text(card, server.url(), 18, WHITE, true, 5).setTextIsSelectable(true);
                if (!host.connected) {
                    ImageView qr = new ImageView(this);
                    qr.setImageBitmap(qr(server.url()));
                    qr.setContentDescription("Mã QR địa chỉ Host");
                    add(card, qr, 176, 18);
                    text(card, "MÃ TRUY CẬP", 12, MUTED, true, 18).setGravity(Gravity.CENTER);
                    TextView code = text(card, server.code, 26, MINT, true, 4);
                    code.setGravity(Gravity.CENTER);
                    code.setLetterSpacing(.12f);
                }
            }
            text(page, host.connected ? "Mở ứng dụng cần chia sẻ. Màn hình này được ẩn với người xem."
                    : "Quét QR hoặc mở địa chỉ trên trình duyệt rồi nhập mã. Mỗi lần bật Host sẽ có mã mới.", 15, MUTED, false, 16);
            button(page, "Dừng chia sẻ", 0xffffa99e, v -> {
                control = false;
                stopService(new Intent(this, HostService.class));
            });
            return;
        }

        text(page, "Kết nối từ trình duyệt hoặc ứng dụng TailRemote Viewer.", 16, MUTED, false, 8);
        LinearLayout network = card();
        text(network, "MẠNG KẾT NỐI", 12, MINT, true, 0);
        Map<String,String> choices = addresses();
        if (!choices.containsKey(address == null ? "" : address))
            address = choices.isEmpty() ? null : choices.keySet().iterator().next();
        if (address == null) text(network, "Hãy kết nối Wi-Fi hoặc VPN.", 16, WHITE, false, 12);
        RadioGroup group = new RadioGroup(this);
        network.addView(group);
        for (Map.Entry<String,String> entry : choices.entrySet()) {
            RadioButton radio = new RadioButton(this);
            radio.setText(entry.getKey() + "   ·   " + entry.getValue());
            radio.setTextSize(16);
            radio.setTextColor(WHITE);
            radio.setChecked(entry.getKey().equals(address));
            radio.setOnClickListener(v -> address = entry.getKey());
            group.addView(radio);
        }
        text(network, "Chỉ dùng trên LAN tin cậy hoặc VPN. Địa chỉ và mã xác thực được gửi qua HTTP.", 14, MUTED, false, 6);
        Button refresh = new Button(this, null, android.R.attr.borderlessButtonStyle);
        refresh.setText("Làm mới danh sách mạng");
        refresh.setAllCaps(false);
        refresh.setTextColor(MINT);
        refresh.setOnClickListener(v -> render());
        add(network, refresh, 44, 6);

        LinearLayout options = card();
        Switch toggle = new Switch(this);
        toggle.setText("Cho phép điều khiển");
        toggle.setTextSize(17);
        toggle.setTextColor(WHITE);
        toggle.setChecked(control && ControlService.current() != null);
        toggle.setOnCheckedChangeListener((button, on) -> {
            if (on && ControlService.current() == null) {
                button.setChecked(false);
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                return;
            }
            control = on;
        });
        add(options, toggle, 44, 0);
        text(options, ControlService.current() == null
                ? "Chỉ xem theo mặc định. Để chạm, vuốt và điều hướng từ xa, hãy bật TailRemote Host trong Trợ năng rồi bật công tắc này."
                : "Khi bật, người có mã có thể chạm, vuốt và điều hướng trên điện thoại trong phiên này.", 14, MUTED, false, 4);
        Button start = button(page, "Bắt đầu chia sẻ", MINT, v -> {
            control = toggle.isChecked();
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFY);
            } else askForScreen();
        });
        start.setEnabled(address != null);
        text(page, "Tắt màn hình hoặc nhấn Dừng trong thông báo để kết thúc phiên.", 14, MUTED, false, 14);
    }

    @Override public void onRequestPermissionsResult(int request, String[] names, int[] results) {
        super.onRequestPermissionsResult(request, names, results);
        if (request == NOTIFY) askForScreen();
    }

    private void askForScreen() {
        MediaProjectionManager manager = getSystemService(MediaProjectionManager.class);
        Intent request = Build.VERSION.SDK_INT >= 34
                ? manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
                : manager.createScreenCaptureIntent();
        startActivityForResult(request, GRANT);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == GRANT && result == RESULT_OK && data != null && address != null) {
            startForegroundService(new Intent(this, HostService.class).putExtra("grant", data)
                    .putExtra("address", address).putExtra("control", control));
            control = false;
        }
    }

    private Bitmap qr(String url) {
        int side = dp(176);
        BitMatrix matrix;
        try {
            matrix = new QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, side, side);
        } catch (com.google.zxing.WriterException e) {
            return null; // The address is also shown in plain text.
        }
        int[] pixels = new int[side * side];
        for (int i = 0; i < pixels.length; i++) pixels[i] = matrix.get(i % side, i / side) ? INK : Color.WHITE;
        return Bitmap.createBitmap(pixels, side, side, Bitmap.Config.ARGB_8888);
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private void add(LinearLayout parent, View view, int height, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, height < 0 ? -2 : dp(height));
        params.topMargin = dp(top);
        parent.addView(view, params);
    }
    private GradientDrawable background(int color) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(16));
        return bg;
    }
    private LinearLayout card() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(background(0xff192532));
        card.setPadding(dp(18), dp(16), dp(18), dp(16));
        add(page, card, -1, 18);
        return card;
    }
    private TextView text(LinearLayout parent, String value, int size, int color, boolean bold, int top) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextColor(color);
        t.setTextSize(size);
        t.setLineSpacing(dp(2), 1);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        add(parent, t, -1, top);
        return t;
    }
    private Button button(LinearLayout parent, String label, int color, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(17);
        b.setAllCaps(false);
        b.setTextColor(INK);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(background(color));
        b.setOnClickListener(listener);
        add(parent, b, 54, 22);
        return b;
    }
}
