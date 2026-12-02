package com.simple.torchlight;

/** Runs on the JDK without Android, hardware or third-party test libraries. */
public final class BrightnessGestureTest {
    private static int checks;

    public static void main(String[] args) {
        BrightnessGesture held = new BrightnessGesture(0f);
        check(!held.onProgress(0f), "holding the starting endpoint stays quiet");
        check(!held.onProgress(.5f), "intermediate progress is not an endpoint");
        check(held.onSwitched(false, held.endpointSequence()), "switch on while finger is held");
        check(held.onProgress(1f), "then reach 100 without lifting");
        check(!held.onProgress(1f), "stay at 100 without repeating");
        check(!held.onProgress(.99f) && !held.onProgress(1f), "top-edge jitter is ignored");
        check(held.onProgress(0f), "reverse to 0 without lifting");
        check(!held.onSwitched(true, held.endpointSequence()), "bottom/turn-off emits one pulse");
        check(!held.onProgress(.01f) && !held.onProgress(0f), "bottom-edge jitter is ignored");
        check(!held.onProgress(.5f) && held.onProgress(0f), "rearm bottom after leaving it");
        check(!held.onProgress(.5f) && held.onProgress(1f), "rearm top after leaving it");

        BrightnessGesture quick = new BrightnessGesture(0f);
        quick.onProgress(.5f);
        int beforeEndpoint = quick.endpointSequence();
        check(quick.onProgress(1f), "fast drag gives immediate endpoint feedback");
        check(!quick.onSwitched(false, beforeEndpoint), "late switch must not duplicate it");
        check(!quick.onSwitched(true, quick.endpointSequence()), "tap top to switch only pulses once");

        BrightnessGesture tap = new BrightnessGesture(0f);
        tap.onProgress(.5f);
        check(tap.onSwitched(false, tap.endpointSequence()), "tap that switches on still pulses");
        BrightnessGesture second = new BrightnessGesture(.5f);
        check(second.onProgress(1f), "second gesture from 50 to 100 still pulses");
        second.cancel();
        check(!second.onProgress(0f) && !second.onSwitched(false, second.endpointSequence()),
                "cancelled gesture stays quiet");
        // In a 310dp touch region the 139dp rail starts at y=95, ends at y=234.
        check(BrightnessGesture.fractionAt(95, 95, 234) == 1f, "visible top is 100");
        check(BrightnessGesture.fractionAt(164.5f, 95, 234) == .5f, "visible center is 50");
        check(BrightnessGesture.fractionAt(234, 95, 234) == 0f, "visible bottom is 0");
        check(BrightnessGesture.fractionAt(20, 95, 234) == 1f, "above the rail stays at 100");
        check(BrightnessGesture.fractionAt(300, 95, 234) == 0f, "below the rail stays at 0");
        System.out.println("BrightnessGesture: " + checks + " checks passed");
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
        checks++;
    }
}
