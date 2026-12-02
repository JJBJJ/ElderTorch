package com.simple.torchlight;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.os.Bundle;

/**
 * 各尺寸的小组件共用同一套生命周期逻辑：
 * 系统重建小组件、桌面重启、添加首个实例、尺寸变化时，都重新拉取真实状态并刷新全部实例。
 *
 * updatePeriodMillis 设为 0（不做定时轮询），刷新完全由状态回调和点击事件驱动，
 * 既省电，也符合「不常驻后台」的要求。
 */
public abstract class BaseWidgetProvider extends AppWidgetProvider {

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] appWidgetIds) {
        TorchController controller = TorchController.get(context);
        controller.forceRefresh();
        WidgetUpdater.updateAll(context, controller.getStatus());
    }

    @Override
    public void onEnabled(Context context) {
        WidgetUpdater.updateAll(context, TorchController.get(context).getStatus());
    }

    @Override
    public void onRestored(Context context, int[] oldWidgetIds, int[] newWidgetIds) {
        WidgetUpdater.updateAll(context, TorchController.get(context).getStatus());
    }

    @Override
    public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager,
                                          int appWidgetId, Bundle newOptions) {
        WidgetUpdater.updateAll(context, TorchController.get(context).getStatus());
    }
}
