package com.tailremote.host;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/** Decode the reliable input channel in web/input-sender.js. No window or text access. */
final class RemoteInput {
    static final class Action {
        final float x, y, endX, endY;
        final long duration;
        final String key;

        Action(float x, float y, float endX, float endY, long duration) {
            this.x = x;
            this.y = y;
            this.endX = endX;
            this.endY = endY;
            this.duration = duration;
            key = null;
        }

        Action(String key) {
            this.key = key;
            x = y = endX = endY = 0;
            duration = 0;
        }
    }

    private float x, y;
    private long down = -1, nextScroll;

    private static float position(ByteBuffer b, int offset) {
        return (b.getShort(offset) & 65535) / 65535f;
    }

    Action decode(ByteBuffer data, boolean binary, long now) {
        ByteBuffer b = data.slice().order(ByteOrder.LITTLE_ENDIAN);
        int n = b.remaining();
        if (n < 1 || n > 64) return null;
        if (!binary) {
            return switch (StandardCharsets.UTF_8.decode(b).toString()) {
                case "android:back" -> new Action("Back");
                case "android:home" -> new Action("Home");
                case "android:recents" -> new Action("Recents");
                default -> null;
            };
        }
        int op = b.get(0);
        if ((op == 2 || op == 3) && n == 11) {
            if (b.get(2) == 2 && op == 3) return new Action("Back");
            if (b.get(2) != 0) return null;
            if (op == 2) {
                down = now;
                x = position(b, 3);
                y = position(b, 5);
            } else if (down >= 0) {
                long elapsed = now - down;
                down = -1;
                if (elapsed > 10000) return null;
                return new Action(x, y, position(b, 3), position(b, 5), Math.max(40, Math.min(1200, elapsed)));
            }
        } else if (op == 4 && n == 15 && now >= nextScroll) {
            float dy = b.getFloat(11);
            if (!Float.isFinite(dy) || dy == 0) return null;
            nextScroll = now + 170;
            float center = (b.get(2) & 2) == 0 ? .5f : Math.max(.12f, Math.min(.88f, position(b, 5)));
            float sx = (b.get(2) & 2) == 0 ? .5f : position(b, 3);
            float delta = Math.copySign(.1f, dy);
            return new Action(sx, center + delta, sx, center - delta, 150);
        } else if (op == 5 && n >= 4 && b.get(2) == 0 && b.get(3) == n - 4) {
            b.position(4);
            return switch (StandardCharsets.UTF_8.decode(b).toString()) {
                case "Escape", "BrowserBack" -> new Action("Back");
                case "Home" -> new Action("Home");
                case "F3" -> new Action("Recents");
                default -> null;
            };
        }
        return null;
    }
}
