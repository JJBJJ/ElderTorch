package com.simple.torchlight;

/**
 * 对外暴露的手电筒状态。UI 层只读这个对象，不直接接触 CameraManager。
 */
public final class Status {

    /** 闪光灯关闭 */
    public static final int OFF = 0;
    /** 闪光灯开启 */
    public static final int ON = 1;
    /** 暂不可用：不支持闪光灯 / 摄像头被占用 / 缺权限 / 硬件保护 */
    public static final int NA = 2;

    public final int code;
    /** 面向用户的中文原因说明；正常状态时为空串 */
    public final String detail;

    public Status(int code, String detail) {
        this.code = code;
        this.detail = detail == null ? "" : detail;
    }

    public boolean isOn() {
        return code == ON;
    }
}
