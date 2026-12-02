package com.simple.torchlight;

import android.Manifest;
import android.annotation.TargetApi;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * 手电筒控制层（进程内单例）。
 *
 * 职责：
 * 1. 控制闪光灯开关，并在设备支持时设置亮度；
 * 2. 用 CameraManager.TorchCallback 监听系统真实状态（含外部应用、温度保护）；
 * 3. 把状态变化通知给 UI 层（主界面 + 桌面小组件）；
 * 4. 用 SharedPreferences 保存上次真实状态，供进程被回收后恢复显示。
 *
 * 说明：这里只有一个进程内线程池和一个进程内回调，不是后台常驻 Service，
 *      进程被系统回收后回调自动失效，符合「无常驻服务」的要求。
 */
public final class TorchController {

    private static final String PREF_NAME = "torch_state";
    private static final String KEY_VALID = "state_valid";
    private static final String KEY_ON = "torch_on";

    /** 两次切换的最小间隔，防止快速连续点击造成状态错乱 */
    private static final long MIN_TOGGLE_INTERVAL_MS = 300L;
    /** 等待 TorchCallback 回报真实状态的最长时间 */
    private static final long STATE_WAIT_MS = 250L;

    public interface StateListener {
        void onStateChanged(Status status);
    }

    private static TorchController sInstance;

    private final Context app;
    private final CameraManager cameraManager;
    private final SharedPreferences prefs;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Object stateLock = new Object();
    private final CopyOnWriteArrayList<StateListener> listeners = new CopyOnWriteArrayList<>();

    /** UI 层读取的当前状态 */
    private volatile Status status;
    /** TorchCallback 报告的真实状态；null 表示尚未知悉 */
    private volatile Boolean realTorchOn;
    private volatile long lastToggleTime = -MIN_TOGGLE_INTERVAL_MS;
    private volatile boolean callbackRegistered;
    private volatile String activeCameraId;
    private volatile List<String> cameraCandidates = new ArrayList<>();
    private volatile Map<String, StrengthRange> strengthRanges = new HashMap<>();
    private volatile int liveStrength;

    private static final class StrengthRange {
        final int max;
        final int defaultLevel;

        StrengthRange(int max, int defaultLevel) {
            this.max = max;
            this.defaultLevel = defaultLevel;
        }
    }

    private final CameraManager.TorchCallback torchCallback = new CameraManager.TorchCallback() {
        @Override
        public void onTorchModeChanged(String cameraId, boolean enabled) {
            // 本应用、其他应用、系统温度保护导致的开关变化都会回调到这里
            if (cameraId == null || !cameraCandidates.contains(cameraId)) {
                return;
            }
            if (!cameraId.equals(selectedCameraId())) {
                if (!enabled || Boolean.TRUE.equals(realTorchOn)) {
                    return;
                }
                activeCameraId = cameraId;
                liveStrength = 0;
            }
            if (!enabled) {
                liveStrength = 0;
            }
            applyRealState(enabled, null);
            if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                refreshLiveStrength(cameraId);
            }
        }

        @Override
        public void onTorchStrengthLevelChanged(String cameraId, int newStrengthLevel) {
            if (cameraId.equals(selectedCameraId()) && newStrengthLevel > 0) {
                liveStrength = newStrengthLevel;
                if (status.isOn()) {
                    notifyListeners();
                }
            }
        }

        @Override
        public void onTorchModeUnavailable(String cameraId) {
            // 注册回调时系统也会对「无闪光灯的摄像头」上报 unavailable，
            // 这种情况必须忽略，否则会误显示「暂不可用」。
            // 只有我们正在使用的那颗摄像头变得不可用（温度过高 / 硬件保护 / 相机被回收）才处理。
            if (activeCameraId != null && activeCameraId.equals(cameraId)) {
                liveStrength = 0;
                realTorchOn = Boolean.FALSE;
                publish(new Status(Status.NA, str(R.string.msg_torch_unavailable)));
            }
        }
    };

    private TorchController(Context context) {
        app = context.getApplicationContext();
        cameraManager = (CameraManager) app.getSystemService(Context.CAMERA_SERVICE);
        prefs = app.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        status = readCachedStatus();
        rescanCameras();
    }

    public static synchronized TorchController get(Context context) {
        if (sInstance == null) {
            sInstance = new TorchController(context);
        }
        return sInstance;
    }

    // ---------------------------------------------------------------------
    // 状态监听
    // ---------------------------------------------------------------------

    public void addListener(StateListener listener) {
        if (listener != null && !listeners.contains(listener)) {
            listeners.add(listener);
        }
    }

    public void removeListener(StateListener listener) {
        listeners.remove(listener);
    }

    public Status getStatus() {
        return status;
    }

    /** 注册一次系统回调（若已注册则忽略）。应用启动时调用。 */
    public void refresh() {
        mainHandler.post(this::registerCallbackInternal);
    }

    /** 强制重新向系统查询一次真实状态：桌面重建小组件、授权完成后调用。 */
    public void forceRefresh() {
        mainHandler.post(() -> {
            if (callbackRegistered) {
                try {
                    cameraManager.unregisterTorchCallback(torchCallback);
                } catch (RuntimeException ignored) {
                    // 少数 ROM 在注销时抛异常，忽略即可
                }
                callbackRegistered = false;
            }
            synchronized (stateLock) {
                realTorchOn = null;
                stateLock.notifyAll();
            }
            registerCallbackInternal();
        });
    }

    /** 授权状态变化后重新枚举摄像头（部分 ROM 未授权时枚举结果不完整）。 */
    public void rescanCameras() {
        List<String> withFlash = new ArrayList<>();
        List<String> withoutFlash = new ArrayList<>();
        Map<String, StrengthRange> ranges = new HashMap<>();
        try {
            String[] ids = cameraManager.getCameraIdList();
            for (String id : ids) {
                boolean hasFlash = false;
                try {
                    CameraCharacteristics c = cameraManager.getCameraCharacteristics(id);
                    hasFlash = Boolean.TRUE.equals(c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE));
                    if (hasFlash && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        StrengthRange range = readStrengthRange(c);
                        if (range != null) {
                            ranges.put(id, range);
                        }
                    }
                } catch (CameraAccessException | IllegalArgumentException | IllegalStateException ignored) {
                    // 单颗摄像头信息读取失败，仍把它作为兜底候选
                }
                if (hasFlash) {
                    withFlash.add(id);
                } else {
                    withoutFlash.add(id);
                }
            }
        } catch (CameraAccessException | SecurityException | IllegalStateException ignored) {
            // 枚举失败时走兜底 id
        }
        withFlash.addAll(withoutFlash);
        if (withFlash.isEmpty()) {
            // 部分国产 ROM 在无权限或相机服务异常时返回空列表，用最常见的 id "0" 兜底
            withFlash.add("0");
        }
        strengthRanges = ranges;
        cameraCandidates = withFlash;
    }

    @TargetApi(Build.VERSION_CODES.TIRAMISU)
    private static StrengthRange readStrengthRange(CameraCharacteristics c) {
        Integer max = c.get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL);
        if (max == null || max <= 1) {
            return null;
        }
        Integer defaultLevel = c.get(CameraCharacteristics.FLASH_INFO_STRENGTH_DEFAULT_LEVEL);
        return new StrengthRange(max, defaultLevel == null ? 1 : clamp(defaultLevel, max));
    }

    private String selectedCameraId() {
        String active = activeCameraId;
        List<String> candidates = cameraCandidates;
        return active != null ? active : candidates.isEmpty() ? null : candidates.get(0);
    }

    private static int clamp(int level, int max) {
        return Math.max(1, Math.min(level, max));
    }

    public int getMaximumStrength() {
        StrengthRange range = strengthRanges.get(selectedCameraId());
        return range == null ? 1 : range.max;
    }

    public int getDisplayStrength() {
        StrengthRange range = strengthRanges.get(selectedCameraId());
        if (range == null) {
            return 1;
        }
        int level = liveStrength;
        return status.isOn() ? clamp(level > 0 ? level : range.defaultLevel, range.max)
                : 0;
    }

    enum BrightnessResult { FAILED, UPDATED, SWITCHED }

    /** A level of zero is off. Positive levels turn on the light at that hardware level. */
    void setBrightness(int requested, Consumer<BrightnessResult> completed) {
        worker.execute(() -> {
            BrightnessResult result = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                    && hasCameraPermission() ? setBrightnessInternal(requested) : BrightnessResult.FAILED;
            mainHandler.post(() -> completed.accept(result));
        });
    }

    @TargetApi(Build.VERSION_CODES.TIRAMISU)
    private BrightnessResult setBrightnessInternal(int requested) {
        boolean wasOn = resolveCurrentState();
        String id = selectedCameraId();
        StrengthRange range = strengthRanges.get(id);
        if (range == null) {
            return BrightnessResult.FAILED;
        }
        boolean turnOn = requested > 0;
        int level = turnOn ? clamp(requested, range.max) : 0;
        try {
            if (turnOn) {
                if (!wasOn || liveStrength != level) {
                    cameraManager.turnOnTorchWithStrengthLevel(id, level);
                }
            } else if (wasOn) {
                cameraManager.setTorchMode(id, false);
            }
        } catch (CameraAccessException | RuntimeException ignored) {
            return BrightnessResult.FAILED;
        }
        activeCameraId = id;
        liveStrength = level;
        if (wasOn != turnOn || status.isOn() != turnOn) {
            applyRealState(turnOn, null);
        } else {
            mainHandler.post(this::notifyListeners);
        }
        return wasOn != turnOn ? BrightnessResult.SWITCHED : BrightnessResult.UPDATED;
    }

    @TargetApi(Build.VERSION_CODES.TIRAMISU)
    private void refreshLiveStrength(String id) {
        if (!strengthRanges.containsKey(id)) {
            return;
        }
        worker.execute(() -> {
            if (!id.equals(selectedCameraId()) || !Boolean.TRUE.equals(realTorchOn)) {
                return;
            }
            try {
                int level = cameraManager.getTorchStrengthLevel(id);
                if (level > 0 && Boolean.TRUE.equals(realTorchOn) && id.equals(selectedCameraId())) {
                    liveStrength = level;
                    mainHandler.post(this::notifyListeners);
                }
            } catch (CameraAccessException | RuntimeException ignored) {
                // Keep the current level or the default if the device cannot report it.
            }
        });
    }

    public boolean hasCameraPermission() {
        return app.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    // ---------------------------------------------------------------------
    // 切换开关
    // ---------------------------------------------------------------------

    /**
     * 切换闪光灯。防抖 + 异步执行，完成后一定在主线程回调 onFinished（可为 null）。
     */
    public void toggle(Runnable onFinished) {
        toggle(true, onFinished);
    }

    /** All switches open at maximum strength; the main screen supplies its own click feedback. */
    void toggle(boolean feedbackOnSuccess, Runnable onFinished) {
        long now = SystemClock.elapsedRealtime();
        if (now - lastToggleTime < MIN_TOGGLE_INTERVAL_MS) {
            // 快速连点：直接忽略本次，但仍回调，保证调用方能收尾（如 goAsync().finish()）
            if (onFinished != null) {
                onFinished.run();
            }
            return;
        }
        lastToggleTime = now;

        if (!hasCameraPermission()) {
            publish(new Status(Status.NA, str(R.string.msg_need_permission)));
            if (onFinished != null) {
                onFinished.run();
            }
            return;
        }

        worker.execute(() -> {
            Status result = doToggle(feedbackOnSuccess);
            mainHandler.post(() -> {
                publish(result);
                if (onFinished != null) {
                    onFinished.run();
                }
            });
        });
    }

    /** 在 worker 线程执行，不阻塞主线程。 */
    private Status doToggle(boolean feedbackOnSuccess) {
        boolean current = resolveCurrentState();
        boolean target = !current;

        Boolean known = realTorchOn;
        if (known != null && known == target) {
            // 已经是目标状态：避免重复调用 setTorchMode 造成异常，仅刷新显示
            return new Status(target ? Status.ON : Status.OFF, "");
        }

        // 优先使用上次成功的摄像头 id，其余候选按顺序兜底，
        // 兼容多摄机型把闪光灯挂在不同 camera id 上的情况。
        List<String> ids = new ArrayList<>();
        if (activeCameraId != null) {
            ids.add(activeCameraId);
        }
        for (String id : cameraCandidates) {
            if (!ids.contains(id)) {
                ids.add(id);
            }
        }

        CameraAccessException lastCameraError = null;
        boolean sawInvalidCamera = false;

        for (String id : ids) {
            try {
                StrengthRange range = strengthRanges.get(id);
                int level = 0;
                if (target && range != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    try {
                        level = range.max;
                        cameraManager.turnOnTorchWithStrengthLevel(id, level);
                    } catch (IllegalArgumentException | UnsupportedOperationException ignored) {
                        // Some devices advertise levels but reject the API. Keep plain on/off usable.
                        level = range.defaultLevel;
                        cameraManager.setTorchMode(id, true);
                    }
                } else {
                    cameraManager.setTorchMode(id, target);
                }
                activeCameraId = id;
                liveStrength = level;
                synchronized (stateLock) {
                    realTorchOn = target;
                    stateLock.notifyAll();
                }
                writeCachedStatus(target);
                if (feedbackOnSuccess) TorchHaptics.switchFeedback(app);
                return new Status(target ? Status.ON : Status.OFF, "");
            } catch (CameraAccessException e) {
                // 摄像头被占用 / 被禁用 / 断开等，换 id 通常也无效，直接结束
                lastCameraError = e;
                break;
            } catch (IllegalArgumentException e) {
                // 该 id 不存在或没有闪光灯，尝试下一个候选
                sawInvalidCamera = true;
            } catch (SecurityException e) {
                return new Status(Status.NA, str(R.string.msg_need_permission));
            } catch (RuntimeException e) {
                return new Status(Status.NA, str(R.string.msg_camera_error));
            }
        }

        if (lastCameraError != null) {
            return new Status(Status.NA, describe(lastCameraError));
        }
        if (sawInvalidCamera) {
            return new Status(Status.NA, str(R.string.msg_no_flash));
        }
        return new Status(Status.NA, str(R.string.msg_camera_error));
    }

    /** 拿到真实状态：优先等 TorchCallback，超时后回落到持久化缓存。 */
    private boolean resolveCurrentState() {
        synchronized (stateLock) {
            if (realTorchOn == null) {
                try {
                    stateLock.wait(STATE_WAIT_MS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (realTorchOn != null) {
                return realTorchOn;
            }
        }
        return readCachedStatus().isOn();
    }

    private String describe(CameraAccessException e) {
        switch (e.getReason()) {
            case CameraAccessException.CAMERA_IN_USE:
                return str(R.string.msg_camera_in_use);
            case CameraAccessException.MAX_CAMERAS_IN_USE:
                return str(R.string.msg_camera_busy);
            case CameraAccessException.CAMERA_DISABLED:
                return str(R.string.msg_camera_disabled);
            case CameraAccessException.CAMERA_DISCONNECTED:
                return str(R.string.msg_camera_disconnected);
            case CameraAccessException.CAMERA_ERROR:
            default:
                return str(R.string.msg_camera_error);
        }
    }

    // ---------------------------------------------------------------------
    // 内部：注册回调、状态发布、持久化
    // ---------------------------------------------------------------------

    private void registerCallbackInternal() {
        if (callbackRegistered) {
            return;
        }
        try {
            cameraManager.registerTorchCallback(torchCallback, mainHandler);
            callbackRegistered = true;
            // AOSP 在注册时会立即回调一次当前状态；少数厂商 ROM 不回调，
            // 超时后回落到缓存，保证小组件不会一直空白。
            mainHandler.postDelayed(() -> {
                boolean unknown;
                synchronized (stateLock) {
                    unknown = (realTorchOn == null);
                }
                if (unknown) {
                    status = readCachedStatus();
                    notifyListeners();
                }
            }, STATE_WAIT_MS + 150L);
        } catch (IllegalArgumentException | SecurityException | IllegalStateException ignored) {
            // 极少数 ROM 注册失败：仍然可以用缓存状态 + setTorchMode 正常工作
            status = readCachedStatus();
            notifyListeners();
        }
    }

    private void applyRealState(boolean enabled, String detail) {
        synchronized (stateLock) {
            realTorchOn = enabled;
            stateLock.notifyAll();
        }
        writeCachedStatus(enabled);
        publish(new Status(enabled ? Status.ON : Status.OFF, detail));
    }

    private void publish(Status s) {
        status = s;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            notifyListeners();
        } else {
            mainHandler.post(this::notifyListeners);
        }
    }

    private void notifyListeners() {
        for (StateListener listener : listeners) {
            try {
                listener.onStateChanged(status);
            } catch (RuntimeException ignored) {
                // 单个 UI 监听者异常不影响其他监听者
            }
        }
    }

    private synchronized void writeCachedStatus(boolean on) {
        if (prefs.getBoolean(KEY_VALID, false) && prefs.getBoolean(KEY_ON, false) == on) {
            return;
        }
        prefs.edit()
                .putBoolean(KEY_VALID, true)
                .putBoolean(KEY_ON, on)
                .apply();
    }

    private Status readCachedStatus() {
        if (!prefs.getBoolean(KEY_VALID, false)) {
            return new Status(Status.OFF, "");
        }
        return new Status(prefs.getBoolean(KEY_ON, false) ? Status.ON : Status.OFF, "");
    }

    private String str(int resId) {
        return app.getString(resId);
    }
}
