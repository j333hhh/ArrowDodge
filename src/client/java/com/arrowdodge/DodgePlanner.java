package com.arrowdodge;

import com.arrowdodge.config.ModConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * 双向/多方向交叉投掷物的综合躲避决策。
 *
 * <p>旧逻辑对每支弹道只取“垂直左侧法线”，当两支箭从相反方向同时袭来时，
 * 躲开一支必然撞上另一支。本类把玩家未来若干 tick 的位置沿候选方向推进，
 * 与所有来袭弹道逐一比较间距，选出能同时避开所有弹道的方向。</p>
 */
public final class DodgePlanner {

    /** 综合决策结果 */
    public static final class Plan {
        /** 综合后的建议躲避方向（世界 yaw，弧度） */
        public final double dodgeYaw;
        /** 该方向的最小净空（越大越安全） */
        public final double clearance;
        /** 参与决策的威胁数 */
        public final int threatCount;
        /** 是否使用了综合决策（false=退化为单威胁法线） */
        public final boolean combined;

        Plan(double dodgeYaw, double clearance, int threatCount, boolean combined) {
            this.dodgeYaw = dodgeYaw;
            this.clearance = clearance;
            this.threatCount = threatCount;
            this.combined = combined;
        }
    }

    private DodgePlanner() {}

    /**
     * 根据当前威胁列表计算综合躲避方向。
     *
     * @param threats 会命中玩家的投掷物（来自 ThreatState）
     * @return 综合方案；无威胁时返回 null
     */
    public static Plan plan(List<ProjectileAnalysis> threats) {
        if (threats == null || threats.isEmpty()) return null;

        // 收集非自身的有效威胁
        List<ProjectileAnalysis> valid = threats.stream()
                .filter(a -> !a.fromSelf && a.willHit)
                .toList();
        if (valid.isEmpty()) return null;

        // 日志迭代结论：失败样本多为"低速/贴脸"投掷物。这类威胁留给玩家的反应时间短，
        // 应优先规避命中倒计时最小的那一支（紧迫度加权），而不是平均对待所有威胁。
        ProjectileAnalysis urgent = valid.get(0);
        for (ProjectileAnalysis a : valid) {
            if (a.ticksToHit < urgent.ticksToHit) urgent = a;
        }

        // 单威胁或关闭综合决策：退化为最紧急威胁的法线方向（用 urgent 而非 valid.get(0)，
        // 因为 valid 未按 ticksToHit 排序，多威胁且关闭综合时第一个未必最快命中）
        if (!ModConfig.CrossDodge.ENABLED.getBooleanValue() || valid.size() == 1) {
            double yaw = urgent.dodgeYaw;
            if (ModConfig.Detection.EXTRA_MODEL_DETECT.getBooleanValue()) {
                Minecraft m = Minecraft.getInstance();
                if (m.player != null) {
                    float[] pred = com.arrowdodge.ml.MlRegistry.infer(urgent, m.player);
                    if (pred != null && Float.isFinite(pred[1])) yaw += pred[1] * Math.PI / 4.0;
                }
            }
            return new Plan(yaw, 0.0, valid.size(), false);
        }

        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null) return null;

        int candidates = ModConfig.CrossDodge.CANDIDATES.getIntegerValue();
        int lookahead = ModConfig.CrossDodge.LOOKAHEAD_TICKS.getIntegerValue();
        double margin = ModConfig.CrossDodge.SAFE_MARGIN.getDoubleValue();
        // 路径威胁判定用的全部在飞投掷物（含未预测命中者）
        List<ProjectileAnalysis> allThreats = ThreatState.get();

        Vec3 origin = player.position();
        double playerSpeed = Math.max(0.15, ModConfig.AutoDodge.MOVE_SPEED.getDoubleValue());

        double bestYaw = urgent.dodgeYaw;
        double bestClearance = -Double.MAX_VALUE;

        for (int c = 0; c < candidates; c++) {
            double yaw = c * (2.0 * Math.PI / candidates);
            double dirX = Math.cos(yaw);
            double dirZ = Math.sin(yaw);

            double minClearance = Double.MAX_VALUE;

            // 采样未来若干 tick：玩家沿候选方向推进，与每条弹道逐点比较
            for (int t = 1; t <= lookahead; t += 2) {
                double px = origin.x + dirX * playerSpeed * t;
                double pz = origin.z + dirZ * playerSpeed * t;

                for (ProjectileAnalysis a : valid) {
                    Vec3 threatPos = positionAt(a, t);
                    if (threatPos == null) continue;
                    double dx = px - threatPos.x;
                    double dz = pz - threatPos.z;
                    double dist = Math.sqrt(dx * dx + dz * dz);
                    if (dist < minClearance) minClearance = dist;
                }

                // 新功能：路径威胁判定——躲避方向上若有其它在飞投掷物（即使未预测命中），
                // 也算作路径上的威胁，进一步压低该方向净空，避免"躲开一支撞上另一支"。
                if (ModConfig.Detection.PATH_THREAT_CHECK.getBooleanValue()) {
                    for (ProjectileAnalysis a : allThreats) {
                        if (valid.contains(a)) continue;
                        Vec3 threatPos = positionAt(a, t);
                        if (threatPos == null) continue;
                        double dx = px - threatPos.x;
                        double dz = pz - threatPos.z;
                        double dist = Math.sqrt(dx * dx + dz * dz);
                        if (dist < minClearance) minClearance = dist;
                    }
                }
            }

            if (minClearance == Double.MAX_VALUE) minClearance = lookahead;

            // 低于安全间距的方向直接淘汰（仍参与打分，但会扣分）
            double score = minClearance;
            if (minClearance < margin) score -= 100.0;

            // 鞘翅防撞墙：模拟前方路径，撞墙则大幅扣分
            if (player.isFallFlying() && ModConfig.Elytra.AVOID_WALLS.getBooleanValue()) {
                if (pathHitsWall(origin, dirX, dirZ, playerSpeed,
                        ModConfig.Elytra.SCAN_TICKS.getIntegerValue())) {
                    score -= 50.0;
                }
            }

            // 平局时偏好接近"最紧急威胁"法线的方向（日志迭代：优先规避最快命中的箭）
            double tie = -Math.abs(ViewHelper.normalizeAngle(yaw - urgent.dodgeYaw)) * 0.001;
            score += tie;

            if (score > bestClearance) {
                bestClearance = score;
                bestYaw = yaw;
            }
        }

        // 额外判定：用已训练模型对最紧急威胁做推理，微调躲避方向
        if (ModConfig.Detection.EXTRA_MODEL_DETECT.getBooleanValue()) {
            float[] pred = com.arrowdodge.ml.MlRegistry.infer(urgent, player);
            if (pred != null && Float.isFinite(pred[1])) {
                // 模型输出的方向偏移(-1..1)换算成最多 45° 的修正
                bestYaw += pred[1] * Math.PI / 4.0;
            }
        }

        return new Plan(bestYaw, bestClearance, valid.size(), true);
    }

    /**
     * 取投掷物在第 t tick 的预测位置；超出轨迹则按末速度线性外推。
     */
    private static Vec3 positionAt(ProjectileAnalysis a, int t) {
        List<Vec3> path = a.trajectory;
        if (path != null && !path.isEmpty()) {
            if (t < path.size()) return path.get(t);
            Vec3 last = path.get(path.size() - 1);
            Vec3 v = a.velocity;
            int extra = t - (path.size() - 1);
            return new Vec3(last.x + v.x * extra, last.y + v.y * extra, last.z + v.z * extra);
        }
        // 无轨迹时按当前速度 + 重力外推（水平面躲避主要看 x/z，重力只影响 y，此处保留完整近似）
        double tt = Math.min(t, a.ticksToHit == Integer.MAX_VALUE ? t : a.ticksToHit);
        double drag = a.kind.drag();
        // 水平位移按阻力几何级数求和，低速箭更准确
        double sx = a.velocity.x * (1.0 - Math.pow(drag, tt)) / Math.max(1e-6, 1.0 - drag);
        double sz = a.velocity.z * (1.0 - Math.pow(drag, tt)) / Math.max(1e-6, 1.0 - drag);
        double sy = a.velocity.y * tt - 0.5 * Ballistics.GRAVITY * tt * tt;
        return new Vec3(a.position.x + sx, a.position.y + sy, a.position.z + sz);
    }

    /** 鞘翅防撞墙：用弹道工具检查前方路径是否撞方块 */
    private static boolean pathHitsWall(Vec3 origin, double dirX, double dirZ, double speed, int ticks) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null) return false;
        java.util.List<Vec3> path = new java.util.ArrayList<>();
        for (int t = 0; t <= ticks; t++) {
            path.add(origin.add(dirX * speed * t, 0, dirZ * speed * t));
        }
        return Ballistics.pathHitsWall(player.level(), path, player.getBoundingBox(), 1, ticks);
    }
}
