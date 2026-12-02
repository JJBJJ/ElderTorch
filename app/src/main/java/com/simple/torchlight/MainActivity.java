package com.simple.torchlight;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.Toast;

/**
 * 使用 framework 原生 Activity，不依赖 AndroidX / AppCompat。
 */
public final class MainActivity extends Activity implements TorchController.StateListener {

    private static final int REQ_CAMERA = 1001;

    private ImageButton button;
    private View brightnessRail;
    private View glowOn;
    private View glowTop;
    private boolean lastSupportsBrightness = true;
    private TorchController controller;
    private VerticalBrightnessView brightnessSlider;
    private boolean started;
    private boolean buttonPending;
    private boolean buttonSubmitted;
    private int requestedLevel;
    private BrightnessGesture gesture;
    private BrightnessRequest queued;
    private BrightnessRequest inFlight;

    private static final class BrightnessRequest {
        final int level;
        final BrightnessGesture gesture;

        final boolean endpoint;
        final int endpointSequence;

        BrightnessRequest(int level, BrightnessGesture gesture, boolean endpoint) {
            this.level = level;
            this.gesture = gesture;
            this.endpoint = endpoint;
            this.endpointSequence = gesture.endpointSequence();
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        button = findViewById(R.id.main_button);
        brightnessRail = findViewById(R.id.brightness_rail);
        glowOn = findViewById(R.id.torch_glow_on);
        glowTop = findViewById(R.id.torch_glow_top);
        FrameLayout.LayoutParams glowParams = (FrameLayout.LayoutParams) glowTop.getLayoutParams();
        glowParams.height = getResources().getDisplayMetrics().heightPixels / 2;
        glowTop.setLayoutParams(glowParams);

        brightnessSlider = findViewById(R.id.brightness_slider);
        brightnessSlider.setRail(brightnessRail, findViewById(R.id.brightness_fill).getBackground());
        controller = TorchController.get(this);
        brightnessSlider.setListener(new VerticalBrightnessView.Listener() {
            @Override
            public void onStart() {
                gesture = new BrightnessGesture(brightnessSlider.getFraction());
                requestedLevel = queued != null ? queued.level
                        : inFlight != null ? inFlight.level : actualLevel(controller.getStatus());
            }

            @Override
            public void onProgress(float fraction) {
                if (gesture == null) return;
                if (gesture.onProgress(fraction)) playSliderFeedback();
                int level = VerticalBrightnessView.levelFor(fraction, controller.getMaximumStrength());
                if (level != requestedLevel) {
                    requestedLevel = level;
                    queued = new BrightnessRequest(level, gesture, fraction == 0f || fraction == 1f);
                    submitNext();
                }
            }

            @Override
            public void onEnd() {
                gesture = null;
                render(controller.getStatus());
            }

            @Override
            public void onCancel() {
                cancelGesture();
                render(controller.getStatus());
            }
        });
        button.setOnClickListener(v -> {
            if (buttonPending) return;
            if (!controller.hasCameraPermission()) {
                requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
                return;
            }
            if (!v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)) {
                TorchHaptics.switchFeedback(getApplicationContext());
            }
            buttonPending = true;
            brightnessSlider.resetTouch();
            brightnessSlider.stopAnimation();
            cancelGesture();
            render(controller.getStatus());
            submitNext();
        });
        controller.forceRefresh();
        render(controller.getStatus());
        if (savedInstanceState == null && !controller.hasCameraPermission()) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        started = true;
        controller.addListener(this);
        render(controller.getStatus());
    }

    @Override
    protected void onStop() {
        started = false;
        controller.removeListener(this);
        cancelGesture();
        brightnessSlider.resetTouch();
        brightnessSlider.stopAnimation();
        super.onStop();
    }

    @Override
    public void onStateChanged(Status status) {
        render(status);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_CAMERA) {
            return;
        }
        boolean granted = grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        Toast.makeText(this,
                granted ? R.string.msg_permission_granted : R.string.msg_need_permission,
                Toast.LENGTH_LONG).show();
        controller.rescanCameras();
        controller.forceRefresh();
        render(controller.getStatus());
    }

    private void playSliderFeedback() {
        if (started) TorchHaptics.switchFeedback(getApplicationContext());
    }

    private void cancelGesture() {
        if (gesture != null) gesture.cancel();
        gesture = null;
    }

    /** Keep at most one Camera2 request in flight and retain the latest drag target. */
    private void submitNext() {
        if (isDestroyed() || inFlight != null) return;
        if (queued != null) {
            BrightnessRequest request = queued;
            queued = null;
            inFlight = request;
            controller.setBrightness(request.level, result -> {
                inFlight = null;
                if (isDestroyed()) return;
                if (result == TorchController.BrightnessResult.SWITCHED) {
                    if (request.gesture.onSwitched(request.endpoint, request.endpointSequence)) {
                        playSliderFeedback();
                    }
                } else if (result == TorchController.BrightnessResult.FAILED && queued == null) {
                    if (gesture == request.gesture) requestedLevel = -1;
                    if (started && gesture == null && !buttonPending) {
                        Toast.makeText(this, R.string.msg_brightness_failed, Toast.LENGTH_SHORT).show();
                    }
                }
                submitNext();
                if (started) render(controller.getStatus());
            });
        } else if (buttonPending && !buttonSubmitted) {
            buttonSubmitted = true;
            boolean wasOn = controller.getStatus().isOn();
            controller.toggle(false, () -> {
                buttonPending = false;
                buttonSubmitted = false;
                if (isDestroyed() || !started) return;
                Status current = controller.getStatus();
                if (current.code != Status.NA && current.isOn() != wasOn
                        && controller.getMaximumStrength() > 1) {
                    // The camera request has completed. Only the displayed level animates.
                    if (current.isOn()) brightnessSlider.syncLevel(0);
                    brightnessSlider.animateToLevel(actualLevel(current));
                }
                render(current);
            });
        }
    }

    private int actualLevel(Status status) {
        return status.isOn() ? controller.getDisplayStrength() : 0;
    }

    private void render(Status s) {
        if (s == null) {
            s = new Status(Status.OFF, "");
        }

        final boolean on = s.isOn();
        int stateRes = on ? R.string.main_state_on : s.code == Status.NA
                ? R.string.main_state_na : R.string.main_state_off;
        int hintRes = on ? R.string.main_hint_on : s.code == Status.NA
                ? R.string.main_hint_na : R.string.main_hint_off;
        button.setActivated(on);
        boolean hasPermission = controller.hasCameraPermission();
        button.setImageAlpha(s.code == Status.NA && hasPermission ? 128 : 255);
        int maximum = controller.getMaximumStrength();
        int level = actualLevel(s);
        float glow = TorchGlow.opacity(level, maximum);
        int glowVisibility = glow > 0f ? View.VISIBLE : View.INVISIBLE;
        glowOn.setAlpha(glow);
        glowTop.setAlpha(glow);
        glowOn.setVisibility(glowVisibility);
        glowTop.setVisibility(glowVisibility);
        boolean supportsBrightness = maximum > 1 && hasPermission;
        int visibility = supportsBrightness ? View.VISIBLE : View.GONE;
        if (brightnessRail.getVisibility() != visibility) brightnessRail.setVisibility(visibility);
        if (brightnessSlider.getVisibility() != visibility) brightnessSlider.setVisibility(visibility);
        if (lastSupportsBrightness != supportsBrightness) {
            lastSupportsBrightness = supportsBrightness;
            FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) button.getLayoutParams();
            params.width = params.height = getResources().getDimensionPixelSize(supportsBrightness
                    ? R.dimen.mi_switch_btn_size : R.dimen.mi_no_seekbar_switch_btn_size);
            params.bottomMargin = getResources().getDimensionPixelSize(supportsBrightness
                    ? R.dimen.mi_switch_btn_margin_bottom_1 : R.dimen.mi_switch_btn_margin_bottom_2);
            button.setLayoutParams(params);
        }
        brightnessSlider.setEnabled(supportsBrightness && s.code != Status.NA && !buttonPending);
        if (supportsBrightness) {
            brightnessSlider.setMaximum(maximum);
            if (gesture == null && queued == null && inFlight == null && !buttonPending) {
                brightnessSlider.syncLevel(level);
            }
        }
        String detail = hasPermission ? s.detail : getString(R.string.msg_need_permission);
        button.setContentDescription(getString(stateRes) + "，" + getString(hintRes)
                + (detail.isEmpty() ? "" : "，" + detail));
    }
}
