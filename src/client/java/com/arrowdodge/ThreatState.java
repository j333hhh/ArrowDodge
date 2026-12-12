package com.arrowdodge;

import net.minecraft.client.Minecraft;

import java.util.List;

/**
 * 每 tick 统一扫描一次投掷物并计算综合躲避方案，
 * 供 HUD、瞄准、烟花、自动躲避、反射、日志共用，避免多处重复模拟。
 */
public final class ThreatState {
    private static List<ProjectileAnalysis> threats = List.of();
    private static DodgePlanner.Plan plan = null;
    private static long lastGameTime = -1;
    private static int lastDimensionHash = 0;

    /** 动作栏提示的延续时间：最近一次出现紧急威胁的游戏 tick */
    private static long lastThreatTick = -1;
    /** 缓存的最近一条紧急威胁，用于威胁消失后继续显示 */
    private static ProjectileAnalysis lastUrgent = null;

    private ThreatState() {}

    /** 在游戏 tick 中调用一次以刷新威胁列表 */
    public static void refreshIfNeeded() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            threats = List.of();
            plan = null;
            return;
        }
        long t = mc.level.getGameTime();
        int dimHash = mc.level.dimension().identifier().hashCode();
        if (t != lastGameTime || dimHash != lastDimensionHash) {
            lastGameTime = t;
            lastDimensionHash = dimHash;
            threats = ProjectileTracker.scan();
            plan = DodgePlanner.plan(threats);

            ProjectileAnalysis urgent = mostUrgentThreat();
            if (urgent != null) {
                lastUrgent = urgent;
                lastThreatTick = t;
            }
        }
    }

    public static List<ProjectileAnalysis> get() {
        return threats;
    }

    /** 当前综合躲避方案（可能为空） */
    public static DodgePlanner.Plan getPlan() {
        return plan;
    }

    /**
     * 综合后的建议躲避方向（世界 yaw，弧度）。
     * 无威胁时回退到最近威胁的法线方向。
     */
    public static double combinedDodgeYaw(double fallback) {
        return plan != null ? plan.dodgeYaw : fallback;
    }

    /** 取最紧急的、会命中自己的威胁（忽略自身投掷物） */
    public static ProjectileAnalysis mostUrgentThreat() {
        for (ProjectileAnalysis a : threats) {
            if (!a.fromSelf && a.willHit) return a;
        }
        return null;
    }

    /** 按实体 id 查找当前威胁（躲避成功后判断是否消失用） */
    public static ProjectileAnalysis findById(int entityId) {
        for (ProjectileAnalysis a : threats) {
            if (a.entityId == entityId) return a;
        }
        return null;
    }

    /** 取最紧急的可反弹威胁 */
    public static ProjectileAnalysis mostUrgentReflectable() {
        for (ProjectileAnalysis a : threats) {
            if (!a.fromSelf && a.willHit && a.reflectable) return a;
        }
        return null;
    }

    /**
     * 获取“应显示”的紧急威胁：当前有威胁则返回当前，
     * 否则在配置的延续时间内返回缓存的上一条（动作栏淡出用）。
     */
    public static ProjectileAnalysis displayThreat() {
        ProjectileAnalysis urgent = mostUrgentThreat();
        if (urgent != null) return urgent;
        Minecraft mc = Minecraft.getInstance();
        if (lastUrgent == null || mc.level == null || lastThreatTick < 0) return null;
        long lingerTicks = com.arrowdodge.config.ModConfig.Hud.ACTIONBAR_LINGER.getIntegerValue();
        if (mc.level.getGameTime() - lastThreatTick <= lingerTicks) return lastUrgent;
        return null;
    }

    /** 强制清空（切换世界/重进游戏时） */
    public static void clear() {
        threats = List.of();
        plan = null;
        lastGameTime = -1;
        lastUrgent = null;
        lastThreatTick = -1;
    }
}
