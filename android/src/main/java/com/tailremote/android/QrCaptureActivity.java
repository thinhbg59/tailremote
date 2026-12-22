package com.tailremote.android;

import android.app.Activity;
import android.content.pm.ActivityInfo;
import android.os.Bundle;
import android.view.View;
import android.view.Window;
import android.graphics.Color;

import com.journeyapps.barcodescanner.CaptureActivity;
import com.journeyapps.barcodescanner.DecoratedBarcodeView;

/** Portrait QR scanner with a compact TailRemote shell around the camera preview. */
public final class QrCaptureActivity extends CaptureActivity {
    @Override
    protected void onCreate(Bundle state) {
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        Window window = getWindow();
        window.setStatusBarColor(Color.rgb(9, 9, 11));
        window.setNavigationBarColor(Color.rgb(9, 9, 11));
        super.onCreate(state);
    }

    @Override
    protected DecoratedBarcodeView initializeContent() {
        setContentView(R.layout.activity_qr_capture);
        View close = findViewById(R.id.qr_close);
        if (close != null) close.setOnClickListener(v -> finish());
        return findViewById(R.id.zxing_barcode_scanner);
    }
}
