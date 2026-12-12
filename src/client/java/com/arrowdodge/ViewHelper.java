package com.arrowdodge;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

/** 视角/方向角度工具 */
public final class ViewHelper {
    private ViewHelper() {}

    /**
     * 基准朝向（世界 yaw，弧度，0=+X，逆时针）：
     * 鞘翅飞行时用速度矢量方向，否则用视角方向。
     */
    public static double baseYaw(LocalPlayer player) {
        if (player.isFallFlying()) {
            Vec3 raw = player.getDeltaMovement();
            Vec3 vel = new Vec3(raw.x, 0, raw.z);
            if (vel.lengthSqr() > 1e-6) {
                return Math.atan2(vel.z, vel.x);
            }
        }
        return toWorldYaw(player.getYRot());
    }

    /** MC 视角 yaw（度，0=+Z，顺时针）转世界 yaw（弧度，0=+X，逆时针） */
    public static double toWorldYaw(float mcYawDeg) {
        double rad = Math.toRadians(mcYawDeg);
        double dirX = -Math.sin(rad);
        double dirZ = Math.cos(rad);
        return Math.atan2(dirZ, dirX);
    }

    /** 世界 yaw（弧度）转 MC 视角 yaw（度） */
    public static float toMcYaw(double worldYaw) {
        // worldYaw: atan2(z,x).  MC: dirX=-sin(yaw), dirZ=cos(yaw)
        // => yaw = atan2(-dirX, dirZ) = atan2(-cos(worldYaw), sin(worldYaw))
        double deg = Math.toDegrees(Math.atan2(-Math.cos(worldYaw), Math.sin(worldYaw)));
        return (float) deg;
    }

    /** 角度差规范化到 [-PI, PI] */
    public static double normalizeAngle(double a) {
        while (a > Math.PI) a -= 2 * Math.PI;
        while (a < -Math.PI) a += 2 * Math.PI;
        return a;
    }

    /** 角度差（度）规范化到 [-180, 180]，供前后左右输入向量旋转使用 */
    public static double normalizeAngleDeg(double a) {
        while (a > 180.0) a -= 360.0;
        while (a < -180.0) a += 360.0;
        return a;
    }

    /** 角度插值（考虑环绕），t=0..1 */
    public static double lerpAngle(double from, double to, double t) {
        double delta = normalizeAngle(to - from);
        return from + delta * t;
    }
}
