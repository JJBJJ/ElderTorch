package com.simple.torchlight;

/** Endpoint feedback is independent of switch feedback and is rearmed away from the edge. */
final class BrightnessGesture {
    private static final float REARM_DISTANCE = 0.035f;
    private boolean atBottom;
    private boolean atTop;
    private boolean cancelled;
    private int endpointSequence;

    BrightnessGesture(float initialFraction) {
        atBottom = initialFraction == 0f;
        atTop = initialFraction == 1f;
    }

    static float fractionAt(float y, float railTop, float railBottom) {
        if (y <= railTop) return 1f;
        if (y >= railBottom) return 0f;
        return (railBottom - y) / (railBottom - railTop);
    }

    boolean onProgress(float fraction) {
        if (cancelled) return false;
        if (fraction >= REARM_DISTANCE) atBottom = false;
        if (fraction <= 1f - REARM_DISTANCE) atTop = false;
        if (fraction == 0f && !atBottom) {
            atBottom = true;
        } else if (fraction == 1f && !atTop) {
            atTop = true;
        } else {
            return false;
        }
        endpointSequence++;
        return true;
    }

    int endpointSequence() {
        return endpointSequence;
    }

    boolean onSwitched(boolean endpoint, int sequenceAtRequest) {
        // A switch caused at an endpoint shares its pulse. Skip delayed switch feedback
        // if an endpoint has already signalled since that request was queued.
        return !cancelled && !endpoint && endpointSequence == sequenceAtRequest;
    }

    void cancel() {
        cancelled = true;
    }
}
