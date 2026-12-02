package com.simple.torchlight;

import android.annotation.TargetApi;
import android.app.Activity;
import android.app.AlertDialog;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Toast;

/** Handles desktop shortcuts in a translucent task separate from the torch screen. */
public final class WidgetShortcutActivity extends Activity {
    private static final String ADD_4X4 = "com.simple.torchlight.action.ADD_WIDGET_4X4";
    private static final String ADD_4X6 = "com.simple.torchlight.action.ADD_WIDGET_4X6";
    private static final String ADD_MANUAL = "com.simple.torchlight.action.ADD_WIDGET_MANUAL";

    private boolean handled;

    @Override
    protected void onPostResume() {
        super.onPostResume();
        if (handled) {
            return;
        }
        handled = true;
        String action = getIntent().getAction();
        if (ADD_MANUAL.equals(action)) {
            showManualInstructions();
        } else if (ADD_4X4.equals(action)) {
            requestWidget(WidgetProvider4x4.class);
        } else if (ADD_4X6.equals(action)) {
            requestWidget(WidgetProvider4x6.class);
        } else {
            finish();
        }
    }

    private void requestWidget(Class<?> provider) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !requestPin(provider)) {
            showManualInstructions();
            return;
        }
        Toast.makeText(this, R.string.widget_request_sent, Toast.LENGTH_LONG).show();
        finish();
    }

    @TargetApi(Build.VERSION_CODES.O)
    private boolean requestPin(Class<?> provider) {
        AppWidgetManager manager = getSystemService(AppWidgetManager.class);
        try {
            return manager != null && manager.isRequestPinAppWidgetSupported()
                    && manager.requestPinAppWidget(new ComponentName(this, provider), null, null);
        } catch (IllegalStateException | IllegalArgumentException | SecurityException ignored) {
            // Fall back to manual instructions if the launcher rejects the request.
            return false;
        }
    }

    private void showManualInstructions() {
        View content = getLayoutInflater().inflate(R.layout.dialog_widget_manual, null);
        AlertDialog dialog = new AlertDialog.Builder(this, R.style.WidgetDialogTheme)
                .setView(content)
                .create();
        content.findViewById(R.id.widget_manual_done).setOnClickListener(view -> dialog.dismiss());
        dialog.setOnDismissListener(ignored -> finish());
        dialog.show();

        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0.48f);
            int screenWidthDp = getResources().getConfiguration().screenWidthDp;
            int widthDp = Math.min(420, screenWidthDp - 32);
            int widthPx = Math.round(widthDp * getResources().getDisplayMetrics().density);
            window.setLayout(widthPx, WindowManager.LayoutParams.WRAP_CONTENT);
        }
    }
}
