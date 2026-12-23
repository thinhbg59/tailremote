package com.tailremote.host;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.KeyguardManager;
import android.content.Intent;
import android.graphics.Path;
import android.graphics.Point;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;

public final class ControlService extends AccessibilityService {
    private static volatile ControlService connected;

    @Override protected void onServiceConnected() { connected = this; }
    @Override public boolean onUnbind(Intent intent) {
        if (connected == this) connected = null;
        return super.onUnbind(intent);
    }
    @Override public void onAccessibilityEvent(AccessibilityEvent event) {}
    @Override public void onInterrupt() {}

    static ControlService current() { return connected; }

    void apply(RemoteInput.Action action) {
        if (this != connected || getSystemService(KeyguardManager.class).isDeviceLocked()) return;
        if (action.key != null) {
            switch (action.key) {
                case "Back" -> performGlobalAction(GLOBAL_ACTION_BACK);
                case "Home" -> performGlobalAction(GLOBAL_ACTION_HOME);
                case "Recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS);
            }
            return;
        }
        Point size = new Point();
        getSystemService(WindowManager.class).getDefaultDisplay().getRealSize(size);
        Path path = new Path();
        path.moveTo(action.x * (size.x - 1), action.y * (size.y - 1));
        path.lineTo(action.endX * (size.x - 1), action.endY * (size.y - 1));
        dispatchGesture(new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, action.duration)).build(), null, null);
    }
}
