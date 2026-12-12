package com.arrowdodge;

import net.minecraft.world.phys.Vec3;

import java.util.List;

/** 单个来袭投掷物的分析结果。 */
public final class ProjectileAnalysis {
    public final int entityId;
    public final ProjectileKind kind;
    public final Vec3 position;
    public final Vec3 velocity;
    public final Vec3 hitPoint;
    /** 预计命中剩余 tick 数 */
    public final int ticksToHit;
    /** 预计扣血（半心单位，1 = 半颗心） */
    public final float estimatedDamage;
    public final float impactSpeed;
    /** 世界水平来向角（弧度，0=+X） */
    public final double incomingYaw;
    public final boolean fromSelf;
    /** 完整来源标签（含武器与附魔推断） */
    public final String sourceLabel;
    /** 纯来源名称（玩家名 / 生物名），用于敌方信息展示 */
    public final String sourceName;
    /** 投掷物当前与玩家的距离（格） */
    public final double distance;
    public final double dodgeYaw;
    public final boolean willHit;
    public final boolean reflectable;
    public final List<Vec3> trajectory;

    public ProjectileAnalysis(int entityId, ProjectileKind kind, Vec3 position, Vec3 velocity,
                              Vec3 hitPoint, int ticksToHit, float estimatedDamage, float impactSpeed,
                              double incomingYaw, boolean fromSelf, String sourceLabel,
                              String sourceName, double distance, double dodgeYaw,
                              boolean willHit, boolean reflectable, List<Vec3> trajectory) {
        this.entityId = entityId;
        this.kind = kind;
        this.position = position;
        this.velocity = velocity;
        this.hitPoint = hitPoint;
        this.ticksToHit = ticksToHit;
        this.estimatedDamage = estimatedDamage;
        this.impactSpeed = impactSpeed;
        this.incomingYaw = incomingYaw;
        this.fromSelf = fromSelf;
        this.sourceLabel = sourceLabel;
        this.sourceName = sourceName;
        this.distance = distance;
        this.dodgeYaw = dodgeYaw;
        this.willHit = willHit;
        this.reflectable = reflectable;
        this.trajectory = trajectory;
    }

    /** 预计扣血换算成心（1 心 = 2 半心） */
    public float estimatedHearts() { return estimatedDamage / 2.0f; }

    public double incomingYawDeg() { return Math.toDegrees(incomingYaw); }

    /** 预计命中时间（秒） */
    public float secondsToHit() { return Math.max(0.0f, ticksToHit / 20.0f); }

    /** 来向相对玩家视角的方位描述 */
    public String relativeDirection(double viewYaw) {
        double d = ViewHelper.normalizeAngle(incomingYaw - viewYaw);
        double deg = Math.abs(Math.toDegrees(d));
        if (deg < 30) return "正前方";
        if (deg > 150) return "正后方";
        if (d > 0) return deg < 120 ? "右侧" : "右后方";
        return deg < 120 ? "左侧" : "左后方";
    }
}
