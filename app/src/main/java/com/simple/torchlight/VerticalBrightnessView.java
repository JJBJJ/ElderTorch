package com.simple.torchlight;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.util.AttributeSet;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.DecelerateInterpolator;
import android.widget.SeekBar;

/** Transparent input area; the actual rail is displayed by separate views. */
public final class VerticalBrightnessView extends View {
    interface Listener {
        void onStart();
        void onProgress(float fraction);
        void onEnd();
        void onCancel();
    }

    private Drawable fill;
    private View rail;
    private float progress;
    private float animationTarget;
    private int maximum = 1;
    private int pointer = MotionEvent.INVALID_POINTER_ID;
    private ValueAnimator animator;
    private Listener listener;

    public VerticalBrightnessView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    void setRail(View rail, Drawable fill) {
        this.rail = rail;
        this.fill = fill;
        drawProgress(progress);
    }

    void setListener(Listener listener) {
        this.listener = listener;
    }

    float getFraction() {
        return progress;
    }

    void setMaximum(int maximum) {
        this.maximum = maximum;
    }

    static int levelFor(float fraction, int maximum) {
        return fraction <= 0f ? 0 : Math.min(maximum, Math.max(1, Math.round(fraction * maximum)));
    }

    void syncLevel(int level) {
        if (animator != null && levelFor(animationTarget, maximum) == level) {
            return;
        }
        stopAnimation();
        if (levelFor(progress, maximum) != level) {
            drawProgress((float) level / maximum);
        }
    }

    void animateToLevel(int level) {
        stopAnimation();
        animationTarget = (float) level / maximum;
        if (progress == animationTarget) {
            return;
        }
        animator = ValueAnimator.ofFloat(progress, animationTarget);
        animator.setDuration(250L);
        animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(a -> {
            drawProgress((float) a.getAnimatedValue());
            if (progress == animationTarget) {
                animator = null;
            }
        });
        animator.start();
    }

    void stopAnimation() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
    }

    private void drawProgress(float fraction) {
        progress = fraction;
        if (fill != null) fill.setLevel(Math.round(progress * 10000));
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (listener == null || !isEnabled()) {
            resetTouch();
            return false;
        }
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                pointer = event.getPointerId(0);
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                stopAnimation();
                listener.onStart();
                updateFromY(event.getY());
                return true;
            case MotionEvent.ACTION_MOVE:
                int index = event.findPointerIndex(pointer);
                if (index >= 0) updateFromY(event.getY(index));
                return true;
            case MotionEvent.ACTION_POINTER_UP:
                int lifted = event.getActionIndex();
                if (event.getPointerId(lifted) == pointer) {
                    updateFromY(event.getY(lifted));
                    endTouch();
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (pointer != MotionEvent.INVALID_POINTER_ID) {
                    updateFromY(event.getY());
                    endTouch();
                    performClick();
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (pointer != MotionEvent.INVALID_POINTER_ID) {
                    resetTouch();
                    listener.onCancel();
                }
                return true;
            default:
                return true;
        }
    }

    private void updateFromY(float y) {
        if (rail == null || rail.getHeight() <= 0) return;
        // The rail and the larger transparent touch area share the same parent.
        float fraction = BrightnessGesture.fractionAt(y + getTop(), rail.getTop(), rail.getBottom());
        if (fraction != progress) drawProgress(fraction);
        listener.onProgress(fraction);
    }

    private void endTouch() {
        resetTouch();
        listener.onEnd();
    }

    void resetTouch() {
        if (pointer == MotionEvent.INVALID_POINTER_ID) return;
        pointer = MotionEvent.INVALID_POINTER_ID;
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    @Override
    public CharSequence getAccessibilityClassName() {
        return SeekBar.class.getName();
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        int level = levelFor(progress, maximum);
        info.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(
                AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT, 0, maximum, level));
        if (isEnabled()) {
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS);
            if (level < maximum) info.addAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
            if (level > 0) info.addAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
        }
    }

    @Override
    public boolean performAccessibilityAction(int action, Bundle arguments) {
        int level = levelFor(progress, maximum);
        if (action == AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId()
                && arguments != null && arguments.containsKey(
                        AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE)) {
            return adjustTo(Math.round(arguments.getFloat(
                    AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE)));
        }
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) return adjustTo(level + 1);
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) return adjustTo(level - 1);
        return super.performAccessibilityAction(action, arguments);
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        int level = levelFor(progress, maximum);
        if ((keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)
                && adjustTo(level + 1)) return true;
        if ((keyCode == KeyEvent.KEYCODE_DPAD_DOWN || keyCode == KeyEvent.KEYCODE_DPAD_LEFT)
                && adjustTo(level - 1)) return true;
        return super.onKeyDown(keyCode, event);
    }

    private boolean adjustTo(int level) {
        if (!isEnabled() || listener == null || pointer != MotionEvent.INVALID_POINTER_ID
                || level < 0 || level > maximum || level == levelFor(progress, maximum)) {
            return false;
        }
        stopAnimation();
        listener.onStart();
        float fraction = (float) level / maximum;
        drawProgress(fraction);
        listener.onProgress(fraction);
        listener.onEnd();
        sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_SELECTED);
        return true;
    }

    @Override
    protected void onDetachedFromWindow() {
        resetTouch();
        stopAnimation();
        super.onDetachedFromWindow();
    }
}
