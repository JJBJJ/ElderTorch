package com.simple.torchlight;

import android.app.Application;

/**
 * 应用入口。只做两件事：注册全局状态监听、向系统查询一次真实闪光灯状态。
 * 不使用任何后台常驻 Service。
 */
public final class TorchApp extends Application {

    @Override
    public void onCreate() {
        super.onCreate();

        TorchController controller = TorchController.get(this);

        // 全局监听：只在小组件显示状态变化时刷新，跳过纯亮度变化。
        // 这样外部应用 / 系统改变闪光灯时也能同步显示。
        controller.addListener(status -> WidgetUpdater.updateIfChanged(this, status));

        // 注册 TorchCallback，拿一次系统真实状态
        controller.refresh();

        // 首帧先用持久化状态刷新，避免刚开机时小组件空白
        WidgetUpdater.updateAll(this, controller.getStatus());
    }
}
