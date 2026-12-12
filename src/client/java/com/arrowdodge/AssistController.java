package com.arrowdodge;

import com.arrowdodge.config.DodgeMode;
import com.arrowdodge.config.ModConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * 烟花自动加速。
 *
 * <p>辅助瞄准（鞘翅视角吸附）已按需求删除：飞行转向由
 * {@link ViewPacketController} 通过发包控制完成，客户端相机朝向不再被扭转；
 * 地面接触时不做任何视角吸附或扭转。
 * 烟花的「对准」判定改为基于当前有效飞行朝向（飞行转向时为发包目标方向，
 * 否则为玩家真实朝向），与建议躲避方向比较。由 Tick 事件驱动。
 */
public final class AssistController {
    private static int rocketCooldown = 0;

    private AssistController() {}

    /** 优先级为 0 表示按菜单顺序，否则用配置值 */
    private static int effectivePriority(int configured, int menuOrder) {
        return configured == 0 ? menuOrder : configured;
    }

    public static void onTick(Minecraft mc) {
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return;

        if (rocketCooldown > 0) rocketCooldown--;

        DodgeMode mode = (DodgeMode) ModConfig.Arbitration.MODE.getOptionListValue();
        boolean priorityMode = mode == DodgeMode.PRIORITY;
        int activePrio = AutoDodgeController.isActionActive()
                ? AutoDodgeController.activePriority() : Integer.MAX_VALUE;
        int rocketPrio = effectivePriority(ModConfig.Arbitration.PRIORITY_ROCKET.getIntegerValue(), 3);
        boolean allowRocket = !AutoDodgeController.isActionActive()
                || (!priorityMode && rocketPrio < activePrio);

        ProjectileAnalysis threat = ThreatState.mostUrgentThreat();
        boolean flying = player.isFallFlying();

        // ---- 烟花自动加速（仅鞘翅飞行时） ----
        if (flying && ModConfig.Rocket.AUTO_ROCKET.getBooleanValue() && allowRocket) {
            tryUseRocket(mc, player, threat);
        }
    }

    /** 视角（有效飞行朝向）对准建议方向且有威胁时，使用烟花火箭 */
    private static void tryUseRocket(Minecraft mc, LocalPlayer player, ProjectileAnalysis threat) {
        if (rocketCooldown > 0) return;
        if (ModConfig.Rocket.REQUIRE_THREAT.getBooleanValue() && threat == null) return;
        if (threat != null && threat.ticksToHit < ModConfig.Rocket.MIN_TICKS_TO_IMPACT.getIntegerValue()) return;

        double targetYaw = threat != null
                ? ThreatState.combinedDodgeYaw(threat.dodgeYaw) : effectiveFlightYaw(player);
        // 飞行转向激活时用发包目标朝向，否则用玩家真实朝向
        double currentYaw = effectiveFlightYaw(player);
        double delta = Math.abs(ViewHelper.normalizeAngle(targetYaw - currentYaw));
        if (Math.toDegrees(delta) > ModConfig.Rocket.ROCKET_ANGLE.getDoubleValue()) return;

        InteractionHand hand = findRocketHand(player);
        if (hand == null) return;

        mc.gameMode.useItem(player, hand);
        rocketCooldown = ModConfig.Rocket.ROCKET_COOLDOWN.getIntegerValue();
    }

    private static double effectiveFlightYaw(LocalPlayer player) {
        return ViewPacketController.isFlightOverride()
                ? ViewPacketController.getFlightWorldYaw()
                : ViewHelper.toWorldYaw(player.getYRot());
    }

    private static InteractionHand findRocketHand(LocalPlayer player) {
        boolean offhandFirst = ModConfig.Rocket.USE_OFFHAND.getBooleanValue();
        ItemStack off = player.getItemInHand(InteractionHand.OFF_HAND);
        ItemStack main = player.getItemInHand(InteractionHand.MAIN_HAND);
        boolean offRocket = off.is(Items.FIREWORK_ROCKET);
        boolean mainRocket = main.is(Items.FIREWORK_ROCKET);
        if (offhandFirst && offRocket) return InteractionHand.OFF_HAND;
        if (mainRocket) return InteractionHand.MAIN_HAND;
        if (offRocket) return InteractionHand.OFF_HAND;
        return null;
    }
}
