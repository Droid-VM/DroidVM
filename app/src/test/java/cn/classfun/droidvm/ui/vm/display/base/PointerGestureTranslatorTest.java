package cn.classfun.droidvm.ui.vm.display.base;

import static org.junit.Assert.assertEquals;

import android.os.Handler;
import android.view.MotionEvent;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import cn.classfun.droidvm.ui.vm.display.base.PointerGestureTranslator.PointerSnapshot;

public class PointerGestureTranslatorTest {
    private static final float EPS = 1e-2f;

    private static final class Cap implements PointerGestureTranslator.Listener {
        final List<float[]> relativeMoves = new ArrayList<>();
        final List<float[]> leftTaps = new ArrayList<>();
        final List<float[]> rightClicks = new ArrayList<>();
        final List<int[]> scrolls = new ArrayList<>();
        int leftButtonEvents;

        @Override
        public void onRelativeMove(float dxGuest, float dyGuest) {
            relativeMoves.add(new float[]{dxGuest, dyGuest});
        }

        @Override
        public void onAbsoluteMove(float xGuest, float yGuest) {
        }

        @Override
        public void onLeftButton(boolean down, float xGuest, float yGuest) {
            leftButtonEvents++;
        }

        @Override
        public void onLeftTap(float xGuest, float yGuest) {
            leftTaps.add(new float[]{xGuest, yGuest});
        }

        @Override
        public void onRightClick(float xGuest, float yGuest) {
            rightClicks.add(new float[]{xGuest, yGuest});
        }

        @Override
        public void onScroll(int vNotches, int hNotches) {
            scrolls.add(new int[]{vNotches, hNotches});
        }

        @Override
        public void onZoomPan(float scaleFactor, float dxView, float dyView,
                              float focusX, float focusY) {
        }
    }

    private static PointerGestureTranslator makeTranslator(Cap cap, float density, boolean absolute) {
        var tr = new PointerGestureTranslator(new Handler(), cap, density);
        tr.setAbsolute(absolute);
        tr.setViewport(100f, 50f, 1100f, 650f, 1000f, 600f);
        return tr;
    }

    private static PointerSnapshot one(int action, int id, float x, float y, long t) {
        return new PointerSnapshot(action, 0, new int[]{id}, new float[]{x}, new float[]{y}, t);
    }

    private static PointerSnapshot two(int action, int actionIndex,
                                       float[] coords, long t) {
        return new PointerSnapshot(action, actionIndex,
            new int[]{0, 1},
            new float[]{coords[0], coords[2]},
            new float[]{coords[1], coords[3]}, t);
    }

    @Test
    public void mouseTwoFingerTapWorksWhenSecondFingerLiftsFirst() {
        var cap = new Cap();
        var tr = makeTranslator(cap, 3f, false);
        tr.onPointerEvent(one(MotionEvent.ACTION_DOWN, 0, 300f, 200f, 100));
        tr.onPointerEvent(two(MotionEvent.ACTION_POINTER_DOWN, 1,
            new float[]{300f, 200f, 450f, 220f}, 110));
        tr.onPointerEvent(two(MotionEvent.ACTION_POINTER_UP, 1,
            new float[]{305f, 205f, 455f, 225f}, 180));
        tr.onPointerEvent(one(MotionEvent.ACTION_UP, 0, 305f, 205f, 190));
        assertEquals(1, cap.rightClicks.size());
    }

    @Test
    public void mouseTwoFingerTapWorksWhenFirstFingerLiftsFirst() {
        var cap = new Cap();
        var tr = makeTranslator(cap, 3f, false);
        tr.onPointerEvent(one(MotionEvent.ACTION_DOWN, 0, 300f, 200f, 100));
        tr.onPointerEvent(two(MotionEvent.ACTION_POINTER_DOWN, 1,
            new float[]{300f, 200f, 450f, 220f}, 110));
        // Finger 1 lifts 10ms before finger 2: must still fire exactly one right click.
        tr.onPointerEvent(two(MotionEvent.ACTION_POINTER_UP, 0,
            new float[]{300f, 200f, 450f, 220f}, 180));
        tr.onPointerEvent(one(MotionEvent.ACTION_UP, 1, 450f, 220f, 190));
        assertEquals(1, cap.rightClicks.size());
    }

    @Test
    public void mouseTwoFingerTapSurvivesFinger1DriftBeforeFinger2Lands() {
        var cap = new Cap();
        var tr = makeTranslator(cap, 3f, false);
        tr.onPointerEvent(one(MotionEvent.ACTION_DOWN, 0, 200f, 200f, 100));
        // Finger 1 moves 80px (into DRAG_MOVE) before finger 2 arrives.
        tr.onPointerEvent(one(MotionEvent.ACTION_MOVE, 0, 280f, 200f, 130));
        tr.onPointerEvent(two(MotionEvent.ACTION_POINTER_DOWN, 1,
            new float[]{280f, 200f, 400f, 200f}, 150));
        // Tiny move after finger 2 lands must be measured from (280+400)/2, not (200+400)/2.
        tr.onPointerEvent(two(MotionEvent.ACTION_MOVE, 0,
            new float[]{282f, 201f, 402f, 201f}, 170));
        tr.onPointerEvent(two(MotionEvent.ACTION_POINTER_UP, 0,
            new float[]{282f, 201f, 402f, 201f}, 210));
        tr.onPointerEvent(one(MotionEvent.ACTION_UP, 1, 402f, 201f, 220));
        assertEquals(1, cap.rightClicks.size());
        assertEquals(0, cap.scrolls.size());
    }

    @Test
    public void highDensityTwoFingerTapToleratesSmallWobble() {
        var cap = new Cap();
        // density=3.0 -> twoTapSlop = 48px (~3mm on a 480dpi screen)
        var tr = makeTranslator(cap, 3f, false);
        tr.onPointerEvent(one(MotionEvent.ACTION_DOWN, 0, 300f, 300f, 100));
        tr.onPointerEvent(two(MotionEvent.ACTION_POINTER_DOWN, 1,
            new float[]{300f, 300f, 460f, 300f}, 110));
        // 28px midpoint wobble: previously exceeded hardcoded 18px and killed right-click.
        tr.onPointerEvent(two(MotionEvent.ACTION_MOVE, 0,
            new float[]{328f, 305f, 488f, 305f}, 150));
        tr.onPointerEvent(two(MotionEvent.ACTION_POINTER_UP, 1,
            new float[]{328f, 305f, 488f, 305f}, 190));
        tr.onPointerEvent(one(MotionEvent.ACTION_UP, 0, 328f, 305f, 200));
        assertEquals(1, cap.rightClicks.size());
        assertEquals(0, cap.scrolls.size());
    }

    @Test
    public void twoFingerPanScrollsAndDoesNotRightClick() {
        var cap = new Cap();
        var tr = makeTranslator(cap, 3f, false);
        tr.onPointerEvent(one(MotionEvent.ACTION_DOWN, 0, 300f, 200f, 100));
        tr.onPointerEvent(two(MotionEvent.ACTION_POINTER_DOWN, 1,
            new float[]{300f, 200f, 450f, 200f}, 110));
        tr.onPointerEvent(two(MotionEvent.ACTION_MOVE, 0,
            new float[]{300f, 340f, 450f, 340f}, 160));
        tr.onPointerEvent(two(MotionEvent.ACTION_POINTER_UP, 0,
            new float[]{300f, 340f, 450f, 340f}, 190));
        tr.onPointerEvent(one(MotionEvent.ACTION_UP, 1, 450f, 340f, 200));
        assertEquals(0, cap.rightClicks.size());
        assertEquals(1, cap.scrolls.size());
        assertEquals(2, cap.scrolls.get(0)[0]);
    }

    @Test
    public void twoFingerLongHoldDoesNotRightClick() {
        var cap = new Cap();
        var tr = makeTranslator(cap, 3f, false);
        tr.onPointerEvent(one(MotionEvent.ACTION_DOWN, 0, 300f, 200f, 100));
        tr.onPointerEvent(two(MotionEvent.ACTION_POINTER_DOWN, 1,
            new float[]{300f, 200f, 450f, 200f}, 110));
        tr.onPointerEvent(two(MotionEvent.ACTION_POINTER_UP, 0,
            new float[]{300f, 200f, 450f, 200f}, 600));
        tr.onPointerEvent(one(MotionEvent.ACTION_UP, 1, 450f, 200f, 620));
        assertEquals(0, cap.rightClicks.size());
    }

    @Test
    public void tabletTwoFingerTapRespectsActiveRectAndLiftOrder() {
        var cap = new Cap();
        var tr = makeTranslator(cap, 2f, true);
        // Finger 1 inside display rect (100..1100, 50..650), finger 2 in letterbox.
        tr.onPointerEvent(one(MotionEvent.ACTION_DOWN, 0, 350f, 250f, 100));
        tr.onPointerEvent(two(MotionEvent.ACTION_POINTER_DOWN, 1,
            new float[]{350f, 250f, 20f, 250f}, 115));
        tr.onPointerEvent(two(MotionEvent.ACTION_POINTER_UP, 0,
            new float[]{350f, 250f, 20f, 250f}, 180));
        tr.onPointerEvent(one(MotionEvent.ACTION_UP, 1, 20f, 250f, 190));
        assertEquals(1, cap.rightClicks.size());
        assertEquals(250f, cap.rightClicks.get(0)[0], EPS);
        assertEquals(200f, cap.rightClicks.get(0)[1], EPS);

        // Finger 1 outside display rect: must never right-click even if finger 2 is inside.
        tr.onPointerEvent(one(MotionEvent.ACTION_DOWN, 0, 20f, 250f, 300));
        tr.onPointerEvent(two(MotionEvent.ACTION_POINTER_DOWN, 1,
            new float[]{20f, 250f, 350f, 250f}, 310));
        tr.onPointerEvent(two(MotionEvent.ACTION_POINTER_UP, 0,
            new float[]{20f, 250f, 350f, 250f}, 360));
        tr.onPointerEvent(one(MotionEvent.ACTION_UP, 1, 350f, 250f, 370));
        assertEquals(1, cap.rightClicks.size());
    }

    @Test
    public void mouseTapAndDoubleTapDoNotDriftCursorOnSubSlopJitter() {
        var cap = new Cap();
        // density=3.0 -> tapSlop = 24px
        var tr = makeTranslator(cap, 3f, false);
        // Tap 1 with 12px fingertip roll before lift.
        tr.onPointerEvent(one(MotionEvent.ACTION_DOWN, 0, 400f, 300f, 100));
        tr.onPointerEvent(one(MotionEvent.ACTION_MOVE, 0, 412f, 306f, 130));
        tr.onPointerEvent(one(MotionEvent.ACTION_UP, 0, 412f, 306f, 160));
        // Tap 2 lands inside TAP_WAIT (DRAG_HELD) with 10px roll before lift.
        tr.onPointerEvent(one(MotionEvent.ACTION_DOWN, 0, 408f, 298f, 220));
        tr.onPointerEvent(one(MotionEvent.ACTION_MOVE, 0, 418f, 302f, 250));
        tr.onPointerEvent(one(MotionEvent.ACTION_UP, 0, 418f, 302f, 280));
        assertEquals(0, cap.relativeMoves.size());
        // Click 1 down (1), then DRAG_HELD release + click 2 down/up (3) = 4 button events.
        assertEquals(4, cap.leftButtonEvents);
    }

    @Test
    public void tabletDoubleTapSnapsSecondTapToFirstTapPosition() {
        var cap = new Cap();
        var tr = makeTranslator(cap, 3f, true);
        // Tap 1 at (350, 250) -> guest (250, 200).
        tr.onPointerEvent(one(MotionEvent.ACTION_DOWN, 0, 350f, 250f, 100));
        tr.onPointerEvent(one(MotionEvent.ACTION_UP, 0, 355f, 254f, 150));
        // Tap 2 lands 22px away 160ms later -> snaps to exact same guest position (250, 200).
        tr.onPointerEvent(one(MotionEvent.ACTION_DOWN, 0, 370f, 260f, 310));
        tr.onPointerEvent(one(MotionEvent.ACTION_UP, 0, 370f, 260f, 360));
        assertEquals(2, cap.leftTaps.size());
        assertEquals(cap.leftTaps.get(0)[0], cap.leftTaps.get(1)[0], EPS);
        assertEquals(cap.leftTaps.get(0)[1], cap.leftTaps.get(1)[1], EPS);

        // A tap far away (120px) does NOT snap.
        tr.onPointerEvent(one(MotionEvent.ACTION_DOWN, 0, 470f, 250f, 450));
        tr.onPointerEvent(one(MotionEvent.ACTION_UP, 0, 470f, 250f, 500));
        assertEquals(3, cap.leftTaps.size());
        assertEquals(370f, cap.leftTaps.get(2)[0], EPS);
    }
}
