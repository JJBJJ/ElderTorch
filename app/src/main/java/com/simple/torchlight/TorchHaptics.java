package com.simple.torchlight;

import android.content.Context;
import android.media.AudioAttributes;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;

/** Short, best-effort touch feedback, subject to the system haptics setting. */
final class TorchHaptics {
    private static final long DURATION_MS = 24L;
    private static final AudioAttributes TOUCH = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build();

    private TorchHaptics() {}

    @SuppressWarnings("deprecation") // Retain the API 25 fallback and classify as touch feedback.
    static void switchFeedback(Context context) {
        try {
            if (Settings.System.getInt(context.getContentResolver(),
                    Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) == 0) {
                return;
            }
            Vibrator vibrator = context.getSystemService(Vibrator.class);
            if (vibrator == null || !vibrator.hasVibrator()) {
                return;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createOneShot(DURATION_MS,
                        VibrationEffect.DEFAULT_AMPLITUDE), TOUCH);
            } else {
                vibrator.vibrate(DURATION_MS, TOUCH);
            }
        } catch (RuntimeException ignored) {
            // Vibration restrictions must not affect the torch or widget update.
        }
    }
}
