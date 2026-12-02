package com.simple.torchlight;

/** Relative intensity for the static beam and lamp-head overlays. */
final class TorchGlow {
    private TorchGlow() {}

    static float opacity(int strength, int maximum) {
        if (strength <= 0) return 0f;
        int max = Math.max(1, maximum);
        return (float) Math.min(strength, max) / max;
    }
}
