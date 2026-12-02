package com.simple.torchlight;

/** Pure JDK regression for the lamp-head intensity mapping. */
public final class TorchGlowTest {
    private static int checks;

    public static void main(String[] args) {
        check(0, 4, 0f);
        check(1, 4, .25f);
        check(2, 4, .5f);
        check(3, 4, .75f);
        check(4, 4, 1f);
        check(8, 4, 1f);
        check(-1, 4, 0f);
        check(0, 1, 0f);
        check(1, 1, 1f);
        check(1, 0, 1f);
        System.out.println("TorchGlow: " + checks + " checks passed");
    }

    private static void check(int level, int maximum, float expected) {
        float actual = TorchGlow.opacity(level, maximum);
        if (actual != expected) {
            throw new AssertionError(level + "/" + maximum + ": " + actual + " != " + expected);
        }
        checks++;
    }
}
