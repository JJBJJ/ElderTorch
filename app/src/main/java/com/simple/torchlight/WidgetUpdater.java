package com.simple.torchlight;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

/**
 * 桌面小组件刷新器。
 *
 * 关键点：用 updateAppWidget(ComponentName, RemoteViews) 一次性更新某个 provider
 * 下的所有实例，因此任意尺寸的小组件都会显示同一份真实状态。
 */
public final class WidgetUpdater {

    // Only record successful submissions. Lifecycle events always call updateAll directly.
    private static Integer lastUpdatedCode;

    private WidgetUpdater() {
    }

    /** Brightness-only callbacks do not change any widget content. */
    public static synchronized void updateIfChanged(Context context, Status status) {
        int code = status == null ? Status.OFF : status.code;
        if (lastUpdatedCode == null || lastUpdatedCode != code) {
            updateAll(context, status);
        }
    }

    public static synchronized void updateAll(Context context, Status status) {
        final Context ctx = context.getApplicationContext();
        final Status s = status == null ? new Status(Status.OFF, "") : status;
        try {
            AppWidgetManager manager = AppWidgetManager.getInstance(ctx);
            if (manager == null) {
                lastUpdatedCode = null;
                return;
            }
            manager.updateAppWidget(
                    new ComponentName(ctx, WidgetProvider2x2.class),
                    build(ctx, s, R.layout.widget_2x2));
            manager.updateAppWidget(
                    new ComponentName(ctx, WidgetProvider4x2.class),
                    build(ctx, s, R.layout.widget_4x2));
            manager.updateAppWidget(
                    new ComponentName(ctx, WidgetProvider4x4.class),
                    build(ctx, s, R.layout.widget_4x4));
            manager.updateAppWidget(
                    new ComponentName(ctx, WidgetProvider4x6.class),
                    build(ctx, s, R.layout.widget_4x6));
            lastUpdatedCode = s.code;
        } catch (RuntimeException ignored) {
            lastUpdatedCode = null;
            // 桌面进程尚未就绪 / 小组件从未添加时可能抛异常，忽略不影响主流程
        }
    }

    private static RemoteViews build(Context ctx, Status s, int layoutId) {
        RemoteViews rv = new RemoteViews(ctx.getPackageName(), layoutId);

        int background;
        int icon;
        int stateColor;
        int hintColor;
        int stateRes;
        int hintRes;

        switch (s.code) {
            case Status.ON:
                background = R.drawable.bg_widget_on;
                icon = R.drawable.ic_torch_on;
                stateColor = ctx.getColor(R.color.on_text);
                hintColor = ctx.getColor(R.color.on_hint);
                stateRes = R.string.widget_state_on;
                hintRes = R.string.widget_hint_on;
                break;
            case Status.NA:
                background = R.drawable.bg_widget_na;
                icon = R.drawable.ic_torch_off;
                stateColor = ctx.getColor(R.color.na_text);
                hintColor = ctx.getColor(R.color.na_hint);
                stateRes = R.string.widget_state_na;
                hintRes = R.string.widget_hint_na;
                break;
            case Status.OFF:
            default:
                background = R.drawable.bg_widget_off;
                icon = R.drawable.ic_torch_off;
                stateColor = ctx.getColor(R.color.off_text);
                hintColor = ctx.getColor(R.color.off_hint);
                stateRes = R.string.widget_state_off;
                hintRes = R.string.widget_hint_off;
                break;
        }

        // 状态差异同时体现在：背景色 + 图标 + 状态文字 + 动作文字，不只依赖颜色
        rv.setInt(R.id.widget_root, "setBackgroundResource", background);
        rv.setImageViewResource(R.id.widget_icon, icon);
        rv.setTextViewText(R.id.widget_state, ctx.getString(stateRes));
        rv.setTextViewText(R.id.widget_hint, ctx.getString(hintRes));
        rv.setTextColor(R.id.widget_state, stateColor);
        rv.setTextColor(R.id.widget_hint, hintColor);

        // 整块根布局都是点击热区，点击后立即切换并刷新
        rv.setOnClickPendingIntent(R.id.widget_root, clickPendingIntent(ctx));
        return rv;
    }

    /**
     * 所有小组件实例共用一个显式广播 PendingIntent：切换是全局动作，不区分实例。
     * Android 12 (API 31) 起必须显式声明可变性，FLAG_IMMUTABLE 自 API 23 起可用。
     */
    public static PendingIntent clickPendingIntent(Context ctx) {
        Intent intent = new Intent(ctx, WidgetClickReceiver.class);
        intent.setAction(WidgetClickReceiver.ACTION_TOGGLE);
        // FLAG_IMMUTABLE 自 API 23 起就存在；
        // Android 12 (API 31) 起系统强制要求 PendingIntent 显式声明可变性，直接带上即可。
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getBroadcast(ctx, 0, intent, flags);
    }
}
