package com.arrowdodge;

/**
 * 飞行转向的发包视角控制（参考 tweakeroo 鞘翅飞行视角）。
 *
 * <p>核心：飞行躲避时玩家真实 {@code yRot} 全程不变（相机、准星、攻击/交互方向都不受影响），
 * 只设置一个「发包朝向覆写」：{@link com.arrowdodge.mixin.LocalPlayerViewMixin} 在构造移动包
 * 时把 yaw 重定向为安全方向，{@link com.arrowdodge.mixin.KeyboardInputMixin} 同时把本地输入
 * 向量按 (安全朝向 - 真实朝向) 的角度差旋转。于是服务端用「yaw=安全方向 + 纯前进输入」、
 * 客户端用「真实 yRot + 旋转输入」算出同一个世界移动方向——移动包对服务端合法，而
 * 玩家看到的相机朝向纹丝不动（tweakeroo 式视角解耦）。
 *
 * <p>地面移动躲避不参与本机制——接触地面时不做任何视角吸附或扭转。
 */
public final class ViewPacketController {
    private static boolean flightOverride = false;
    private static double currentWorldYaw = Double.NaN; // 弧度，0=+X，逆时针
    private static float overrideYawMc = 0.0F;          // MC yaw（度）

    private ViewPacketController() {}

    /**
     * 装填飞行转向目标（世界 yaw，弧度）。strength 为每 tick 向目标靠拢的比例，
     * 复用自动躲避的「视角纠正」系数。
     */
    public static void armFlight(double worldYaw, double strength) {
        if (Double.isNaN(currentWorldYaw)) {
            currentWorldYaw = worldYaw;
        } else {
            double k = Math.max(0.05, Math.min(1.0, strength));
            currentWorldYaw = ViewHelper.lerpAngle(currentWorldYaw, worldYaw, k);
        }
        overrideYawMc = ViewHelper.toMcYaw(currentWorldYaw);
        flightOverride = true;
    }

    /** 解除飞行转向覆写；下一次装填会从目标朝向重新开始 */
    public static void disarmFlight() {
        flightOverride = false;
        currentWorldYaw = Double.NaN;
    }

    public static boolean isFlightOverride() {
        return flightOverride;
    }

    /** 供 mixin 在 tick 内读取的 MC yaw（度） */
    public static float getOverrideYawMc() {
        return overrideYawMc;
    }

    /** 供烟花对准检测使用的当前有效飞行朝向（世界 yaw，弧度） */
    public static double getFlightWorldYaw() {
        return currentWorldYaw;
    }

    public static void reset() {
        disarmFlight();
    }
}
