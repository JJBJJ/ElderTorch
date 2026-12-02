package com.simple.torchlight;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

/**
 * 小组件点击统一入口。
 *
 * 使用显式广播（setClass 指定本类，exported=false），不受 Android 8.0 起
 * 隐式广播限制影响；点击后即使应用进程原本已被回收，也会先创建 Application
 * 再走到这里，从而重新唤醒控制逻辑。
 */
public final class WidgetClickReceiver extends BroadcastReceiver {

    public static final String ACTION_TOGGLE = "com.simple.torchlight.action.TOGGLE";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION_TOGGLE.equals(intent.getAction())) {
            return;
        }

        final Context ctx = context.getApplicationContext();
        final TorchController controller = TorchController.get(ctx);
        // 切换在 worker 线程执行，用 goAsync 保证广播进程在刷新完成前不被回收
        final PendingResult pending = goAsync();

        if (!controller.hasCameraPermission()) {
            // Android 运行时权限必须有一次界面交互才能授予：引导用户打开一次主界面
            Toast.makeText(ctx, R.string.msg_need_permission, Toast.LENGTH_LONG).show();
            Intent launch = new Intent(ctx, MainActivity.class);
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            try {
                ctx.startActivity(launch);
            } catch (RuntimeException ignored) {
                // 部分 ROM 在后台限制启动 Activity，此时提示已给出，用户手动打开即可
            }
            WidgetUpdater.updateAll(ctx, controller.getStatus());
            pending.finish();
            return;
        }

        controller.toggle(() -> {
            Status s = controller.getStatus();
            // State publication updates widgets through TorchApp before this callback.
            if (s.code == Status.NA && !s.detail.isEmpty()) {
                Toast.makeText(ctx, s.detail, Toast.LENGTH_LONG).show();
            }
            pending.finish();
        });
    }
}
