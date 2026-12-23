package com.tailremote.host;

import org.junit.Test;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import static org.junit.Assert.*;

public class RemoteInputTest {
    private final RemoteInput input = new RemoteInput();

    private static ByteBuffer button(int op, int x, int y) {
        ByteBuffer bytes = ByteBuffer.allocate(11).order(ByteOrder.LITTLE_ENDIAN)
                .put((byte)op).putShort((short)0).putShort((short)x).putShort((short)y).putInt(1);
        bytes.flip();
        return bytes;
    }

    @Test public void swipeUsesReleasePositionAndDuration() {
        assertNull(input.decode(button(3, 1, 2), true, 0));
        assertNull(input.decode(button(2, 32768, 65535), true, 20));
        RemoteInput.Action action = input.decode(button(3, 0, 0), true, 330);
        assertEquals(.5, action.x, .001);
        assertEquals(1, action.y, 0);
        assertEquals(0, action.endY, 0);
        assertEquals(310, action.duration);
        assertNull(input.decode(button(3, 1, 2), true, 331));
    }

    @Test public void malformedAndUnknownMessagesAreIgnored() {
        assertNull(input.decode(ByteBuffer.wrap(new byte[]{2, 0}), true, 0));
        assertNull(input.decode(button(2, 1, 1), true, 0));
        assertNull(input.decode(button(3, 1, 1), true, 11000));
        assertNull(input.decode(StandardCharsets.UTF_8.encode("android:other"), false, 0));
        assertEquals("Home", input.decode(StandardCharsets.UTF_8.encode("android:home"), false, 0).key);
        assertEquals("Back", input.decode(ByteBuffer.wrap(new byte[]{5,0,0,6,69,115,99,97,112,101}), true, 0).key);
    }
}
