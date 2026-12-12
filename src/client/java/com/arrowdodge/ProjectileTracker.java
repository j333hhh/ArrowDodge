package com.arrowdodge;

import com.arrowdodge.config.ModConfig;
import com.arrowdodge.ml.MlRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.ShulkerBullet;
import net.minecraft.world.entity.projectile.LlamaSpit;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.entity.projectile.arrow.Arrow;
import net.minecraft.world.entity.projectile.arrow.SpectralArrow;
import net.minecraft.world.entity.projectile.arrow.ThrownTrident;
import net.minecraft.world.entity.projectile.hurtingprojectile.AbstractHurtingProjectile;
import net.minecraft.world.entity.projectile.hurtingprojectile.Fireball;
import net.minecraft.world.entity.projectile.hurtingprojectile.LargeFireball;
import net.minecraft.world.entity.projectile.hurtingprojectile.SmallFireball;
import net.minecraft.world.entity.projectile.hurtingprojectile.WitherSkull;
import net.minecraft.world.entity.projectile.hurtingprojectile.windcharge.WindCharge;
import net.minecraft.world.entity.projectile.throwableitemprojectile.Snowball;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEgg;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownExperienceBottle;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownLingeringPotion;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownSplashPotion;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * 扫描世界中的投掷物，模拟其弹道并判断是否会命中本地玩家。
 * 默认仅箭类；开启 allProjectiles 后覆盖火球/珍珠/药水/潜影弹等全部投掷物。
 * 结果被 HUD、辅助瞄准、烟花、自动躲避、飞行日志共用。
 */
public final class ProjectileTracker {

    private ProjectileTracker() {}

    /**
     * 扫描并分析当前所有会命中玩家的投掷物（按预计命中时间排序）。
     */
    public static List<ProjectileAnalysis> scan() {
        List<ProjectileAnalysis> result = new ArrayList<>();
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        Level level = mc.level;
        if (player == null || level == null) return result;

        if (!ModConfig.Detection.ENABLED.getBooleanValue()) return result;

        // 命中判定盒：distance-check 作为膨胀量
        double pad = 0.15 + ModConfig.Detection.DISTANCE_CHECK.getDoubleValue();
        AABB playerBox = player.getBoundingBox().inflate(pad);

        // 高速威胁专用判定（新功能）
        boolean highSpeedEnabled = ModConfig.Detection.HIGH_SPEED_THREAT.getBooleanValue();
        double hsSafeRange = ModConfig.Detection.HIGH_SPEED_SAFE_RANGE.getDoubleValue();
        double hsCheckDistance = ModConfig.Detection.HIGH_SPEED_CHECK_DISTANCE.getDoubleValue();
        double hsNearMiss = ModConfig.Detection.HIGH_SPEED_NEAR_MISS.getDoubleValue();

        double radius = ModConfig.Detection.SCAN_RADIUS.getIntegerValue();
        AABB scanBox = playerBox.inflate(radius);
        boolean allProjectiles = ModConfig.Detection.ALL_PROJECTILES.getBooleanValue();

        // 扫描全部投射物（箭类是其子类），再用类别过滤器收敛
        List<Projectile> projectiles = level.getEntitiesOfClass(Projectile.class, scanBox);

        int maxProjectiles = ModConfig.Detection.MAX_PROJECTILES.getIntegerValue();
        int steps = ModConfig.Detection.SIMULATION_STEPS.getIntegerValue();
        boolean ignoreOwn = ModConfig.Detection.IGNORE_OWN.getBooleanValue();
        boolean showSelf = ModConfig.Hud.SHOW_SELF.getBooleanValue();
        boolean logTrajectory = ModConfig.Logging.RECORD_FLIGHTS.getBooleanValue()
                && ModConfig.Logging.LOG_TRAJECTORY.getBooleanValue();
        // 性能：只有真正录制详细轨迹时才采样完整路径。
        // 擦身检测改为轻量解析判断（见 maybeRecordNearMiss），不再为此每 tick 模拟 500 步路径。
        boolean needPath = logTrajectory;
        boolean alertEnabled = ModConfig.Alert.ENABLED.getBooleanValue();
        int processed = 0;

        for (Projectile projectile : projectiles) {
            if (processed >= maxProjectiles) break;

            ProjectileKind kind = classify(projectile);
            if (kind == null) continue;              // 不检测的类别
            if (!allProjectiles && !kind.isArrow()) continue; // 仅箭模式

            Vec3 vel = projectile.getDeltaMovement();
            if (vel.lengthSqr() < 1e-6 || projectile.isRemoved()) continue;

            Entity owner = projectile.getOwner();
            boolean fromSelf = owner == player;
            if (ignoreOwn && fromSelf && !showSelf) continue;

            processed++;

            Vec3 pos = projectile.position();
            double gravity = kind.hasGravity() ? Ballistics.GRAVITY : 0.0;
            double drag = kind.drag();

            // 高速威胁判定：快速投掷物在判定距离内时，扩大命中盒（安全范围）以提前预警，
            // 并采用专用的擦身距离。低速投掷物沿用原判定。
            double distToPlayer = pos.distanceTo(player.position());
            double speed = vel.length();
            boolean highSpeed = highSpeedEnabled && speed > 1.6 && distToPlayer <= hsCheckDistance;
            double effectivePad = pad + (highSpeed ? hsSafeRange : 0.0);
            double effectiveNearMiss = highSpeed
                    ? Math.max(hsNearMiss, ModConfig.Alert.NEAR_MISS_DISTANCE.getDoubleValue())
                    : ModConfig.Alert.NEAR_MISS_DISTANCE.getDoubleValue();
            AABB effectiveBox = highSpeed ? player.getBoundingBox().inflate(effectivePad) : playerBox;

            // 性能：先用粗筛判断是否可能接近玩家，不可能的投掷物跳过昂贵的逐 tick 模拟。
            if (!Ballistics.couldThreaten(pos, vel, player.position(), gravity, drag, steps,
                    effectiveNearMiss + effectivePad)) {
                continue;
            }
            Ballistics.HitResult sim = needPath
                    ? Ballistics.simulateWithPath(pos, vel, effectiveBox, gravity, drag, steps)
                    : Ballistics.simulate(pos, vel, effectiveBox, gravity, drag, steps);
            if (!sim.hit) {
                // 擦身而过：用解析法估算轨迹与玩家的最近距离，避免为统计事件而采样整条路径
                if (alertEnabled && !fromSelf) {
                    double minDist = approximateClosestApproach(pos, vel, player.position(), gravity, drag, steps);
                    if (minDist <= effectiveNearMiss) {
                        ThreatEventTracker.recordNearMiss(projectile.getId(),
                                sourceName(owner, pos, 0.0, level, radius), kind, sim.ticks);
                    }
                }
                // 未命中也记录日志（飞行轨迹 + 未命中），供迭代分析
                FlightLogger.recordMiss(projectile, kind, pos, vel, owner, sim.path);
                continue;
            }

            // 来向：命中点 -> 投掷物当前位置（水平）
            Vec3 rawToSource = pos.subtract(sim.point);
            Vec3 toSource = new Vec3(rawToSource.x, 0, rawToSource.z);
            double incomingYaw = toSource.lengthSqr() > 1e-8
                    ? Math.atan2(toSource.z, toSource.x)
                    : Math.atan2(-vel.z, -vel.x);

            // 建议躲避方向：垂直于飞行水平方向（左侧法线），后续由 DodgePlanner 综合修正。
            // 日志迭代（v1.5.3）：贴脸/垂直下落的投掷物水平速度趋零，法线不可靠；
            // 旧代码退化为 incomingYaw（迎着来向躲），失败样本中 dodgeYaw==incomingYaw 即此因。
            // 改为取来向的侧方（+90°），确保任何姿态下都有横向净空。
            Vec3 flight = new Vec3(vel.x, 0, vel.z);
            double dodgeYaw;
            if (flight.lengthSqr() > 1e-6) {
                flight = flight.normalize();
                Vec3 left = new Vec3(-flight.z, 0, flight.x);
                dodgeYaw = Math.atan2(left.z, left.x);
            } else {
                dodgeYaw = incomingYaw + Math.PI / 2.0;
            }

            float impactSpeed = (float) sim.lastVelocity.length();
            boolean reflectable = kind.isRedirectable()
                    && projectile.getType().is(EntityTypeTags.REDIRECTABLE_PROJECTILE);

            float estimated;
            String label;
            String srcName = sourceName(owner, pos, incomingYaw, level, radius);
            if (kind.isArrow()) {
                // 箭类：读取发射者手持弓/弩推断附魔（1.21.11 不再同步发射武器）
                WeaponInference.WeaponInfo weaponInfo = ModConfig.Detection.INFER_ENCHANTMENTS.getBooleanValue()
                        ? inferWeapon(owner, pos, incomingYaw, level, radius)
                        : WeaponInference.EMPTY;
                ItemStack weapon = weaponInfo.weapon;
                estimated = fromSelf ? 0.0f : DamageEstimator.estimateArrowDamage(
                        DamageEstimator.DEFAULT_ARROW_BASE_DAMAGE, weapon, impactSpeed,
                        ((AbstractArrow) projectile).isCritArrow(), player, level);
                label = describeSource((AbstractArrow) projectile, fromSelf, level, weaponInfo);
            } else {
                // 非箭类：使用配置化的固定伤害估算
                estimated = fromSelf ? 0.0f : DamageEstimator.estimateGenericDamage(
                        kind, impactSpeed, player, level);
                label = srcName + "·" + kind.display();
            }

            double distance = pos.distanceTo(player.position());
            ProjectileAnalysis analysis = new ProjectileAnalysis(
                    projectile.getId(), kind, pos, vel, sim.point, sim.ticks, estimated, impactSpeed,
                    incomingYaw, fromSelf, label, srcName, distance,
                    dodgeYaw, true, reflectable, sim.path);

            result.add(analysis);

            // 深度学习采样：记录发射方式与高速威胁特征
            MlRegistry.sample(analysis, player, 0L);

            // 命中日志：记录预测命中与建议躲避方向
            FlightLogger.recordHit(projectile, analysis, owner);
        }

        result.sort((a, b) -> Integer.compare(a.ticksToHit, b.ticksToHit));
        return result;
    }

    /** 按实体类别分类；返回 null 表示不纳入检测 */
    private static ProjectileKind classify(Projectile p) {
        if (p instanceof ThrownTrident) return ProjectileKind.TRIDENT;
        if (p instanceof SpectralArrow) return ProjectileKind.SPECTRAL_ARROW;
        if (p instanceof Arrow) return ProjectileKind.ARROW;
        if (p instanceof AbstractArrow) return ProjectileKind.ARROW;

        if (p instanceof LargeFireball) return ProjectileKind.FIREBALL;
        if (p instanceof SmallFireball) return ProjectileKind.SMALL_FIREBALL;
        if (p instanceof Fireball) return ProjectileKind.FIREBALL;
        if (p instanceof WitherSkull) return ProjectileKind.WITHER_SKULL;
        if (p instanceof WindCharge) return ProjectileKind.WIND_CHARGE;

        if (p instanceof ThrownEnderpearl) return ProjectileKind.ENDER_PEARL;
        if (p instanceof ThrownExperienceBottle) return ProjectileKind.XP_BOTTLE;
        if (p instanceof ThrownLingeringPotion) return ProjectileKind.POTION;
        if (p instanceof ThrownSplashPotion) return ProjectileKind.POTION;
        if (p instanceof Snowball) return ProjectileKind.SNOWBALL;
        if (p instanceof ThrownEgg) return ProjectileKind.EGG;
        if (p instanceof LlamaSpit) return ProjectileKind.LLAMA_SPIT;
        if (p instanceof ShulkerBullet) return ProjectileKind.SHULKER_BULLET;

        return ModConfig.Detection.ALL_PROJECTILES.getBooleanValue()
                ? ProjectileKind.OTHER : null;
    }

    /**
     * 推断发射武器：优先读取发射者手持弓/弩；若 owner 未同步到客户端，
     * 则兜底扫描箭来向方向上附近持弓/弩的玩家。
     */
    private static WeaponInference.WeaponInfo inferWeapon(Entity owner, Vec3 pos,
                                                          double incomingYaw, Level level, double radius) {
        if (owner != null) {
            WeaponInference.WeaponInfo info = WeaponInference.infer(owner, level);
            if (info.hasWeapon()) return info;
        }
        return WeaponInference.inferNearby(level, pos, incomingYaw, radius);
    }

    private static String describeSource(AbstractArrow arrow, boolean fromSelf, Level level,
                                         WeaponInference.WeaponInfo weaponInfo) {
        if (fromSelf) return "自己";
        String who = weaponInfo.ownerName;
        if ("未知".equals(who)) {
            Entity owner = arrow.getOwner();
            who = owner instanceof Player p ? p.getName().getString() : "未知";
        }
        if (!weaponInfo.hasWeapon()) return who + "·投射物";

        StringBuilder sb = new StringBuilder(who)
                .append("·").append(weaponInfo.crossbow ? "弩" : "弓");
        if (weaponInfo.power > 0) sb.append(" 力量").append(toRoman(weaponInfo.power));
        if (weaponInfo.piercing > 0) sb.append(" 穿透").append(toRoman(weaponInfo.piercing));
        if (weaponInfo.multishot > 0) sb.append(" 多重");
        sb.append('?');
        return sb.toString();
    }

    private static String toRoman(int n) {
        return switch (n) {
            case 1 -> "I"; case 2 -> "II"; case 3 -> "III"; case 4 -> "IV"; case 5 -> "V";
            default -> String.valueOf(n);
        };
    }

    /**
     * 解析法估算抛物线轨迹与玩家的最近距离（水平面 + 高度采样）。
     * 相比逐 tick 采样整条路径，这里只做算术迭代、不分配 Vec3 对象，开销极低。
     */
    private static double approximateClosestApproach(Vec3 pos, Vec3 vel, Vec3 playerPos,
                                                      double gravity, double drag, int steps) {
        double px = pos.x, py = pos.y, pz = pos.z;
        double vx = vel.x, vy = vel.y, vz = vel.z;
        double targetX = playerPos.x, targetY = playerPos.y, targetZ = playerPos.z;
        double minSq = Double.MAX_VALUE;
        int limit = Math.min(steps <= 0 ? 100 : steps, 200);
        for (int tick = 0; tick <= limit; tick++) {
            double dx = px - targetX, dy = py - targetY, dz = pz - targetZ;
            double d2 = dx * dx + dy * dy + dz * dz;
            if (d2 < minSq) minSq = d2;
            // 早停：已远离目标且在下落
            if (tick > 4 && py < targetY - 6.0) break;
            px += vx; py += vy; pz += vz;
            vx *= drag; vy *= drag; vz *= drag;
            vy -= gravity;
        }
        return Math.sqrt(minSq);
    }

    /** 来源名称：玩家名 / 生物名，缺失时回退到附近持弓玩家推断 */
    private static String sourceName(Entity owner, Vec3 pos, double incomingYaw, Level level, double radius) {
        if (owner instanceof Player p) return p.getName().getString();
        if (owner != null) return owner.getType().getDescription().getString();
        if (ModConfig.Detection.INFER_ENCHANTMENTS.getBooleanValue()) {
            WeaponInference.WeaponInfo info = WeaponInference.inferNearby(level, pos, incomingYaw, radius);
            if (info.hasWeapon() && !"未知".equals(info.ownerName)) return info.ownerName;
        }
        return "未知";
    }
}
