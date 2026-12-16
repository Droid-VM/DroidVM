package cn.classfun.droidvm.ui.vm.display.nativedisplay.input;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public class EvdevEncoderTouchTest {
    private static final short EV_ABS = 0x03;
    private static final short ABS_MT_POSITION_X = 0x35;
    private static final short ABS_MT_POSITION_Y = 0x36;
    private static final float SCALE = 32.767f; // 1000px view -> 32767 ABS

    private static int findAbs(byte[] data, short code) {
        var buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        while (buf.remaining() >= 8) {
            short type = buf.getShort();
            short c = buf.getShort();
            int val = buf.getInt();
            if (type == EV_ABS && c == code) return val;
        }
        return -1;
    }

    @Test
    public void pressAndHoldMicroJitterIsSuppressedAndKeepaliveStaysPinned() {
        var enc = new EvdevEncoder(30f);
        byte[] down = enc.encodeTouchDown(0, 500f, 400f, SCALE, SCALE, 100L, true);
        assertNotNull(down);
        int downX = findAbs(down, ABS_MT_POSITION_X);
        int downY = findAbs(down, ABS_MT_POSITION_Y);

        // 15px fingertip roll while holding still: suppressed so Windows press-and-hold succeeds.
        assertNull(enc.encodeTouchMove(new int[]{0}, new float[]{512f}, new float[]{409f},
            SCALE, SCALE));
        assertNull(enc.encodeTouchMove(new int[]{0}, new float[]{488f}, new float[]{392f},
            SCALE, SCALE));

        byte[] keepalive = enc.encodeTouchKeepalive();
        assertNotNull(keepalive);
        assertEquals(downX, findAbs(keepalive, ABS_MT_POSITION_X));
        assertEquals(downY, findAbs(keepalive, ABS_MT_POSITION_Y));
    }

    @Test
    public void movingPastSlopUnlocksAnchorForRawOneToOneTracking() {
        var enc = new EvdevEncoder(30f);
        assertNotNull(enc.encodeTouchDown(0, 500f, 400f, SCALE, SCALE, 100L, true));

        // 35px intentional drag breaks the anchor immediately.
        byte[] move1 = enc.encodeTouchMove(new int[]{0}, new float[]{535f}, new float[]{400f},
            SCALE, SCALE);
        assertNotNull(move1);
        assertEquals((int) (535f * SCALE), findAbs(move1, ABS_MT_POSITION_X));

        // Once unlocked, even a 1px movement streams immediately with zero deadzone.
        byte[] move2 = enc.encodeTouchMove(new int[]{0}, new float[]{536f}, new float[]{400f},
            SCALE, SCALE);
        assertNotNull(move2);
        assertEquals((int) (536f * SCALE), findAbs(move2, ABS_MT_POSITION_X));
    }

    @Test
    public void bezelSlideInIsNotAnchored() {
        var enc = new EvdevEncoder(30f);
        // Finger starts off-panel (x = -20) and slides onto the panel.
        assertNull(enc.encodeTouchDown(0, -20f, 400f, SCALE, SCALE, 100L, true));
        byte[] entry = enc.encodeTouchMove(new int[]{0}, new float[]{10f}, new float[]{400f},
            SCALE, SCALE);
        assertNotNull(entry);
        assertEquals(0, findAbs(entry, ABS_MT_POSITION_X));

        // Immediate small follow-up move must NOT be suppressed.
        byte[] follow = enc.encodeTouchMove(new int[]{0}, new float[]{15f}, new float[]{400f},
            SCALE, SCALE);
        assertNotNull(follow);
        assertEquals((int) (15f * SCALE), findAbs(follow, ABS_MT_POSITION_X));
    }

    @Test
    public void multiTouchContactsAnchorIndependentlyAndResetOnLift() {
        var enc = new EvdevEncoder(30f);
        assertNotNull(enc.encodeTouchDown(0, 200f, 200f, SCALE, SCALE, 100L, true));
        assertNotNull(enc.encodeTouchDown(1, 600f, 200f, SCALE, SCALE, 110L, false));

        // Finger 0 jitters 5px (suppressed), finger 1 moves 40px (emitted).
        byte[] move = enc.encodeTouchMove(
            new int[]{0, 1}, new float[]{205f, 640f}, new float[]{202f, 200f}, SCALE, SCALE);
        assertNotNull(move);
        assertEquals((int) (640f * SCALE), findAbs(move, ABS_MT_POSITION_X));

        // Lift both fingers, then start a new touch on pointer 0: must anchor again.
        assertNotNull(enc.encodeTouchUp(1, 160L));
        assertNotNull(enc.encodeTouchUp(0, 170L));
        assertNotNull(enc.encodeTouchDown(0, 300f, 300f, SCALE, SCALE, 300L, true));
        assertNull(enc.encodeTouchMove(new int[]{0}, new float[]{310f}, new float[]{305f},
            SCALE, SCALE));
    }

    @Test
    public void doubleTapSnapsSecondTouchdownToFirstTapPosition() {
        var enc = new EvdevEncoder(30f); // double-tap snap radius = 45px
        byte[] tap1Down = enc.encodeTouchDown(0, 500f, 400f, SCALE, SCALE, 100L, true);
        assertNotNull(tap1Down);
        int tap1X = findAbs(tap1Down, ABS_MT_POSITION_X);
        int tap1Y = findAbs(tap1Down, ABS_MT_POSITION_Y);
        assertNotNull(enc.encodeTouchUp(0, 170L));

        // Tap 2 lands 25px off 150ms later -> snaps to Tap 1's exact guest ABS coordinates.
        byte[] tap2Down = enc.encodeTouchDown(0, 520f, 415f, SCALE, SCALE, 320L, true);
        assertNotNull(tap2Down);
        assertEquals(tap1X, findAbs(tap2Down, ABS_MT_POSITION_X));
        assertEquals(tap1Y, findAbs(tap2Down, ABS_MT_POSITION_Y));
        assertNotNull(enc.encodeTouchUp(0, 380L));

        // Distant tap (100px away) must NOT snap.
        byte[] farDown = enc.encodeTouchDown(0, 620f, 415f, SCALE, SCALE, 450L, true);
        assertNotNull(farDown);
        assertEquals((int) (620f * SCALE), findAbs(farDown, ABS_MT_POSITION_X));
        assertNotNull(enc.encodeTouchUp(0, 500L));

        // Slow tap (after >400ms) must NOT snap even if nearby.
        byte[] slowDown = enc.encodeTouchDown(0, 630f, 420f, SCALE, SCALE, 1000L, true);
        assertNotNull(slowDown);
        assertEquals((int) (630f * SCALE), findAbs(slowDown, ABS_MT_POSITION_X));
    }
}
