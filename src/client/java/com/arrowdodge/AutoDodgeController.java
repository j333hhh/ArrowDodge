package com.arrowdodge;

import com.arrowdodge.config.DodgeMode;
import com.arrowdodge.config.ModConfig;
import com.arrowdodge.config.ReflectMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.EnumSet;
import java.util.List;

/**
 * 自动躲避总控。
 *
 * <p>各项躲避均保留独立开关，且通过 {@link DodgeMode} 决定多项同时就绪时的仲裁方式：
 * <ul>
 *   <li>PRIORITY（按优先级互斥）：只启动优先级最高的一项（数字越小越优先）；</li>
 *   <li>SIMULTANEOUS（同时触发）：所有就绪且各自开关开启的动作一起启动。</li>
 * </ul>
 * 躲避动作包括：末影珍珠瞬移、反弹、地面鞘翅起飞、鞘翅飞行转向、地面 WASD 移动。
 * 辅助瞄准 / 烟花由 {@link AssistController} 处理，通过 {@link #activePriority()} 参与让位判定。
 *
 * <p>地面移动：只注入客户端 WASD（前进）+ 视角平滑纠正，产生服务端认可的合法移动包，
 * 不使用 setDeltaMovement，也不发送任何自定义位置包。
 * 地面鞘翅起飞：注入跳跃 + 发送原版 START_FALL_FLYING 包展开玩家已装备的鞘翅，不自动装备。
 */
public final class AutoDodgeController {

    private enum Action { GROUND_MOVE, ELYTRA_STEER, ELYTRA_LAUNCH, PEARL_TELEPORT, REFLECT }

    private static final Deque<int[]> damageEvents = new ArrayDeque<>();
    private static int lastHealth = -1;
    private static int tickCounter = 0;

    private static int dodgeCooldown = 0;
    private static int reflectCooldown = 0;
    private static int pearlCooldown = 0;
    private static int launchCooldown = 0;
    /** 瞬时动作（珍珠/反弹）后的短暂锁，防止每 tick 重复触发 */
    private static int instantLock = 0;
    private static int instantPriority = Integer.MAX_VALUE;

    /** 当前正在持续的躲避动作（地面/转向/起飞），可能同时多项 */
    private static final EnumSet<Action> activeActions = EnumSet.noneOf(Action.class);
    private static int actionTicksLeft = 0;
    /** 起飞阶段是否已使用烟花推进（一次起飞仅用一次） */
    private static boolean launchRocketFired = false;
    private static int launchRocketCooldown = 0;
    private static int actionTargetEntityId = -1;
    private static String actionSource = "未知";
    private static ProjectileKind actionKind = ProjectileKind.ARROW;
    private static int actionThreatTicks = 0;

    /** 本 tick 是否请求跳跃注入（由 performActiveAction 设置，供输入 mixin 拉取） */
    private static volatile boolean jumpRequested = false;
    private static double dodgeTargetYaw = 0.0;

    @FunctionalInterface
    private interface Starter { boolean start(); }

    private record Candidate(Action action, int priority, Starter starter) {}

    private AutoDodgeController() {}

    /**
     * 输入接管状态供 mixin 按 tick 拉取（而非一次性消费）。
     *
     * <p>旧实现用「消费即清空」的单个 override，且由 END_CLIENT_TICK 末尾写入、下一 tick 的
     * KeyboardInput.tick() 读取。当躲避因冷却结束或开关关闭而未在该 tick 写入时，残留的
     * override 会在下一 tick 被读走一次后清空——表现为「按住 W 只被强制动一下就停」。
     * 现在改为持续状态：只要还有活跃躲避动作就持续注入，动作结束立即停，不会遗留半次注入。
     */
    public static boolean isInputOverrideActive() {
        return !activeActions.isEmpty() && actionTicksLeft > 0;
    }

    /** 本 tick 是否需要注入跳跃（起飞阶段） */
    public static boolean isJumpRequested() {
        return jumpRequested;
    }

    /** 是否有躲避动作正在执行（外部查询用） */
    public static boolean isActionActive() {
        return !activeActions.isEmpty() || actionTicksLeft > 0 || instantLock > 0;
    }

    /** 当前活跃动作的最高优先级，供辅助瞄准/烟花做让位判定（数字越小越优先） */
    public static int activePriority() {
        int p = instantPriority;
        for (Action a : activeActions) p = Math.min(p, priorityOf(a));
        return p;
    }

    /** 菜单自然顺序优先级（当配置值为 0 时按此顺序 + 触发条件决策） */
    private static int menuOrderPriority(Action a) {
        return switch (a) {
            case GROUND_MOVE -> 4;      // 地面躲避
            case ELYTRA_STEER -> 5;     // 鞘翅转向
            case PEARL_TELEPORT -> 6;   // 珍珠躲避
            case REFLECT -> 7;          // 反弹
            case ELYTRA_LAUNCH -> 8;    // 地面起飞
        };
    }

    /** 优先级为 0 表示按菜单顺序，否则用配置值 */
    private static int resolvePriority(int configured, Action a) {
        return configured == 0 ? menuOrderPriority(a) : configured;
    }

    private static int priorityOf(Action a) {
        return switch (a) {
            case PEARL_TELEPORT -> resolvePriority(ModConfig.Arbitration.PRIORITY_PEARL.getIntegerValue(), a);
            case REFLECT -> resolvePriority(ModConfig.Arbitration.PRIORITY_REFLECT.getIntegerValue(), a);
            case ELYTRA_LAUNCH -> resolvePriority(ModConfig.Arbitration.PRIORITY_LAUNCH.getIntegerValue(), a);
            case ELYTRA_STEER -> resolvePriority(ModConfig.Arbitration.PRIORITY_STEER.getIntegerValue(), a);
            case GROUND_MOVE -> resolvePriority(ModConfig.Arbitration.PRIORITY_GROUND.getIntegerValue(), a);
        };
    }

    public static void onTick(Minecraft mc) {
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return;

        // ---- 总开关：关闭检测或关闭自动躲避时，立即清除所有进行中的动作与输入接管 ----
        // 这样关闭开关后绝不会「残留躲避」：既不再启动新动作，也中止正在执行的动作。
        boolean detectionOn = ModConfig.Detection.ENABLED.getBooleanValue();
        boolean autoDodgeOn = ModConfig.AutoDodge.AUTO_DODGE.getBooleanValue();
        if (!detectionOn || !autoDodgeOn) {
            if (!activeActions.isEmpty() || actionTicksLeft > 0 || jumpRequested) {
                activeActions.clear();
                actionTicksLeft = 0;
                jumpRequested = false;
                instantLock = 0;
                instantPriority = Integer.MAX_VALUE;
                ViewPacketController.disarmFlight();
            }
            tickCounter++;
            updateHealthTracking(player);
            return;
        }

        tickCounter++;

        if (dodgeCooldown > 0) dodgeCooldown--;
        if (reflectCooldown > 0) reflectCooldown--;
        if (pearlCooldown > 0) pearlCooldown--;
        if (launchCooldown > 0) launchCooldown--;
        if (instantLock > 0 && --instantLock == 0) instantPriority = Integer.MAX_VALUE;

        updateHealthTracking(player);

        DodgeMode mode = (DodgeMode) ModConfig.Arbitration.MODE.getOptionListValue();
        boolean priorityMode = mode == DodgeMode.PRIORITY;

        ProjectileAnalysis threat = ThreatState.mostUrgentThreat();
        DodgePlanner.Plan plan = ThreatState.getPlan();
        double targetYaw = plan != null ? plan.dodgeYaw
                : (threat != null ? threat.dodgeYaw : ViewHelper.toWorldYaw(player.getYRot()));
        if (threat != null) dodgeTargetYaw = targetYaw;

        boolean predictedThreat = threat != null
                && threat.ticksToHit <= ModConfig.AutoDodge.DETECTION_WINDOW.getIntegerValue();
        boolean tookDamage = windowDamageHearts() >= ModConfig.AutoDodge.DAMAGE_THRESHOLD.getDoubleValue();
        // 注意：走到这里两个总开关都是开启的（见方法开头）。掉血触发仍要求当前存在威胁，
        // 避免玩家被环境/其他来源掉血时无威胁也乱躲。
        boolean wantDodge = (predictedThreat || (tookDamage && threat != null));

        // ---- 仲裁：收集候选并决定启动哪些 ----
        // 互斥模式下已有动作在执行时不启动新动作；同时模式下各动作并行启动。
        boolean blocked = priorityMode && (instantLock > 0 || !activeActions.isEmpty());
        if (!blocked) {
            List<Candidate> candidates = collectCandidates(mc, player, threat, targetYaw, wantDodge, tookDamage);
            if (priorityMode) {
                candidates.sort(Comparator.comparingInt(Candidate::priority));
                for (Candidate c : candidates) {
                    if (c.starter().start()) break; // 只启动优先级最高的一个成功项
                }
            } else {
                for (Candidate c : candidates) c.starter().start(); // 全部一起触发
            }
        }

        // ---- 持续执行当前动作 ----
        if (actionTicksLeft > 0) {
            performActiveAction(mc, player);
            actionTicksLeft--;
            if (actionTicksLeft == 0) {
                if (actionTargetEntityId >= 0 && ThreatState.findById(actionTargetEntityId) == null) {
                    ThreatEventTracker.recordDodgeSuccess(actionSource, actionKind, actionThreatTicks);
                }
                actionTargetEntityId = -1;
                activeActions.clear();
                jumpRequested = false;
                ViewPacketController.disarmFlight();
            }
        }
    }

    /** 收集本 tick 所有"开关开启且条件满足"的躲避动作候选 */
    private static List<Candidate> collectCandidates(Minecraft mc, LocalPlayer player,
                                                     ProjectileAnalysis threat, double targetYaw,
                                                     boolean wantDodge, boolean tookDamage) {
        List<Candidate> list = new ArrayList<>();

        // 1) 末影珍珠
        if (wantDodge && threat != null && ModConfig.Pearl.ENABLED.getBooleanValue()
                && pearlCooldown == 0 && instantLock == 0) {
            double yaw = targetYaw;
            ProjectileAnalysis t = threat;
            list.add(new Candidate(Action.PEARL_TELEPORT, priorityOf(Action.PEARL_TELEPORT),
                    () -> doPearl(mc, player, t, yaw)));
        }

        // 2) 反弹（同样受 wantDodge 总控；仅靠 MODE 开关不足以在关闭检测后停止）
        if (wantDodge && reflectCooldown == 0 && instantLock == 0) {
            list.add(new Candidate(Action.REFLECT, priorityOf(Action.REFLECT),
                    () -> doReflect(mc, player)));
        }

        // 3) 地面鞘翅起飞（地面 + 已装备鞘翅，不自动装备）
        if (wantDodge && threat != null && !player.isFallFlying()
                && ModConfig.Elytra.LAUNCH.getBooleanValue()
                && launchCooldown == 0 && !activeActions.contains(Action.ELYTRA_LAUNCH)
                && threat.ticksToHit >= ModConfig.Elytra.LAUNCH_MIN_TICKS.getIntegerValue()
                && hasElytraEquipped(player)) {
            double yaw = targetYaw;
            ProjectileAnalysis t = threat;
            list.add(new Candidate(Action.ELYTRA_LAUNCH, priorityOf(Action.ELYTRA_LAUNCH),
                    () -> doLaunch(player, t, yaw)));
            // 起飞触发时关联威胁
            associateThreat(threat);
        }

        // 4) 鞘翅飞行转向
        if (wantDodge && player.isFallFlying() && dodgeCooldown == 0
                && ModConfig.AutoDodge.ELYTRA_STEER.getBooleanValue()
                && !activeActions.contains(Action.ELYTRA_STEER)) {
            list.add(new Candidate(Action.ELYTRA_STEER, priorityOf(Action.ELYTRA_STEER),
                    () -> doMove(Action.ELYTRA_STEER, threat, targetYaw, tookDamage)));
        }

        // 5) 地面移动
        if (wantDodge && !player.isFallFlying() && dodgeCooldown == 0
                && ModConfig.AutoDodge.GROUND_MOVE.getBooleanValue()
                && !activeActions.contains(Action.GROUND_MOVE)) {
            list.add(new Candidate(Action.GROUND_MOVE, priorityOf(Action.GROUND_MOVE),
                    () -> doMove(Action.GROUND_MOVE, threat, targetYaw, tookDamage)));
        }

        return list;
    }

    private static void associateThreat(ProjectileAnalysis threat) {
        if (threat != null && actionTargetEntityId < 0) {
            actionTargetEntityId = threat.entityId;
            actionSource = threat.sourceName;
            actionKind = threat.kind;
            actionThreatTicks = threat.ticksToHit;
        }
    }

    private static boolean doMove(Action action, ProjectileAnalysis threat,
                                  double targetYaw, boolean tookDamage) {
        activeActions.add(action);
        actionTicksLeft = Math.max(actionTicksLeft,
                ModConfig.AutoDodge.DODGE_DURATION.getIntegerValue());
        dodgeCooldown = ModConfig.AutoDodge.DODGE_COOLDOWN.getIntegerValue();
        dodgeTargetYaw = targetYaw;
        associateThreat(threat);
        if (tookDamage) damageEvents.clear();
        return true;
    }

    /**
     * 地面鞘翅起飞启动：注入跳跃让玩家起跳。真正的鞘翅展开发生在玩家离地后
     * （performActiveAction 中发送原版 START_FALL_FLYING 包，与 tweakeroo 的自动展开机制一致），
     * 并在空中用烟花火箭推进。全程不自动装备鞘翅，只使用玩家已装备的鞘翅。
     */
    private static boolean doLaunch(LocalPlayer player, ProjectileAnalysis threat, double safeYaw) {
        if (!hasElytraEquipped(player)) return false;
        FlightLogger.markDodgeAction("elytra_launch", threat != null ? threat.entityId : -1);
        launchCooldown = ModConfig.Elytra.LAUNCH_COOLDOWN.getIntegerValue();
        activeActions.add(Action.ELYTRA_LAUNCH);
        actionTicksLeft = Math.max(actionTicksLeft,
                ModConfig.Elytra.LAUNCH_DURATION.getIntegerValue());
        dodgeTargetYaw = safeYaw;
        launchRocketFired = false;
        associateThreat(threat);
        return true;
    }

    /** 玩家胸甲槽是否已装备可滑翔的鞘翅（不修改装备） */
    private static boolean hasElytraEquipped(LocalPlayer player) {
        ItemStack chest = player.getItemBySlot(EquipmentSlot.CHEST);
        return !chest.isEmpty()
                && (chest.is(Items.ELYTRA) || LivingEntity.canGlideUsing(chest, EquipmentSlot.CHEST));
    }

    private static boolean doPearl(Minecraft mc, LocalPlayer player,
                                   ProjectileAnalysis threat, double safeYaw) {
        if (!handlePearl(mc, player, threat, safeYaw)) return false;
        instantLock = 10;
        instantPriority = priorityOf(Action.PEARL_TELEPORT);
        return true;
    }

    private static boolean doReflect(Minecraft mc, LocalPlayer player) {
        if (!handleReflection(mc, player)) return false;
        instantLock = 10;
        instantPriority = priorityOf(Action.REFLECT);
        return true;
    }

    private static void updateHealthTracking(LocalPlayer player) {
        int hp = Math.round(player.getHealth() * 2.0f);
        if (lastHealth < 0) {
            lastHealth = hp;
            return;
        }
        if (hp < lastHealth) {
            int lost = lastHealth - hp;
            damageEvents.add(new int[]{tickCounter, lost});
            ProjectileAnalysis a = ThreatState.displayThreat();
            if (a != null) {
                ThreatEventTracker.recordHit(a.sourceName, a.kind, a.ticksToHit);
            }
        }
        lastHealth = hp;
        int window = ModConfig.AutoDodge.DETECTION_WINDOW.getIntegerValue();
        while (!damageEvents.isEmpty() && tickCounter - damageEvents.peek()[0] > window) {
            damageEvents.pop();
        }
    }

    private static float windowDamageHearts() {
        int sum = 0;
        for (int[] e : damageEvents) sum += e[1];
        return sum / 2.0f;
    }

    /**
     * 执行一 tick 活跃动作：
     * <ul>
     *   <li>飞行转向 / 飞行阶段起飞：通过 {@link ViewPacketController} 装填发包朝向，
     *       发包层把移动包 yaw 重定向为安全方向、本地输入按角度差旋转，客户端相机朝向不变（tweakeroo 风格）；</li>
     *   <li>地面移动：仅注入 WASD 前进，不扭转视角（地面转向已删除）；</li>
     *   <li>起飞阶段：注入跳跃 + 一次性烟花推进。</li>
     * </ul>
     */
    private static void performActiveAction(Minecraft mc, LocalPlayer player) {
        boolean jump = false;
        boolean ground = activeActions.contains(Action.GROUND_MOVE);
        boolean steer = activeActions.contains(Action.ELYTRA_STEER);
        boolean launch = activeActions.contains(Action.ELYTRA_LAUNCH);

        if (ground) FlightLogger.markDodgeAction("ground_move", actionTargetEntityId);
        if (steer) FlightLogger.markDodgeAction("elytra_steer", actionTargetEntityId);
        if (launch) {
            FlightLogger.markDodgeAction("elytra_launch", actionTargetEntityId);
            jump = handleLaunchPhase(mc, player);
        }

        // 飞行阶段（鞘翅转向，或已展开的起飞）：发包视角控制，不改客户端相机
        if (steer || (launch && player.isFallFlying())) {
            double strength = Math.max(0.05, ModConfig.AutoDodge.VIEW_CORRECT.getDoubleValue());
            ViewPacketController.armFlight(dodgeTargetYaw, strength);
        } else {
            ViewPacketController.disarmFlight();
        }

        // 记录本 tick 的注入状态，供 KeyboardInput.tick() 按 tick 拉取（持续而非一次性）。
        // 地面动作只前进、不转视角；飞行动作的移动方向由上面的发包覆写决定。
        jumpRequested = jump;
    }

    /**
     * 起飞阶段机：
     *  - 仍在地面：注入跳跃起跳；
     *  - 已离地但未展开：发送原版 START_FALL_FLYING 包展开鞘翅（与 tweakeroo 自动切鞘翅一致），
     *    同时保持跳跃输入；
     *  - 已展开滑翔：使用一次烟花火箭推进，之后靠滑翔 + 转向。
     * @return 是否需要继续注入跳跃
     */
    private static boolean handleLaunchPhase(Minecraft mc, LocalPlayer player) {
        if (launchRocketCooldown > 0) launchRocketCooldown--;
        if (!player.isFallFlying()) {
            if (!player.onGround()) {
                // 已离地：展开鞘翅（合法原版包，不自动装备）
                if (hasElytraEquipped(player) && player.tryToStartFallFlying()) {
                    player.connection.send(new ServerboundPlayerCommandPacket(
                            player, net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket.Action.START_FALL_FLYING));
                }
            }
            return true; // 地面/刚离地时持续注入跳跃
        }
        // 已展开：用一次烟花火箭推进（与 tweakeroo/手动起飞的操作一致）
        if (!launchRocketFired && launchRocketCooldown == 0) {
            InteractionHand hand = findRocketHand(player);
            if (hand != null) {
                mc.gameMode.useItem(player, hand);
                launchRocketFired = true;
                launchRocketCooldown = 10;
            }
        }
        return false;
    }

    private static InteractionHand findRocketHand(LocalPlayer player) {
        InteractionHand off = InteractionHand.OFF_HAND, main = InteractionHand.MAIN_HAND;
        ItemStack offStack = player.getItemInHand(off);
        ItemStack mainStack = player.getItemInHand(main);
        boolean offRocket = offStack.is(Items.FIREWORK_ROCKET);
        boolean mainRocket = mainStack.is(Items.FIREWORK_ROCKET);
        if (ModConfig.Rocket.USE_OFFHAND.getBooleanValue() && offRocket) return off;
        if (mainRocket) return main;
        return offRocket ? off : null;
    }

    /** 模拟近战攻击可反弹投掷物（原版 AIM_DEFLECT）。返回是否真的执行了动作 */
    private static boolean handleReflection(Minecraft mc, LocalPlayer player) {
        ReflectMode mode = (ReflectMode) ModConfig.Reflect.MODE.getOptionListValue();
        if (!mode.allowReflect() || reflectCooldown > 0) return false;

        ProjectileAnalysis target = ThreatState.mostUrgentReflectable();
        if (target == null) return false;
        if (target.ticksToHit < ModConfig.Reflect.MIN_TICKS_TO_IMPACT.getIntegerValue()) return false;

        double currentYaw = ViewHelper.toWorldYaw(player.getYRot());
        double delta = Math.abs(ViewHelper.normalizeAngle(target.incomingYaw - currentYaw));
        double facingShot = Math.abs(ViewHelper.normalizeAngle(
                ViewHelper.normalizeAngle(target.incomingYaw + Math.PI) - currentYaw));
        double minDelta = Math.min(delta, facingShot);
        if (Math.toDegrees(minDelta) > ModConfig.Reflect.MAX_ANGLE.getDoubleValue()) return false;

        Entity entity = mc.level.getEntity(target.entityId);
        if (entity == null || !entity.isAlive()) return false;

        lookAt(player, entity.position());
        mc.gameMode.attack(player, entity);
        FlightLogger.markDodgeAction("reflect", target.entityId);
        reflectCooldown = ModConfig.Reflect.REFLECT_COOLDOWN.getIntegerValue();
        return true;
    }

    /** 末影珍珠瞬移躲避。返回是否真的投出了珍珠 */
    private static boolean handlePearl(Minecraft mc, LocalPlayer player,
                                       ProjectileAnalysis threat, double safeYaw) {
        if (pearlCooldown > 0) return false;
        if (threat.ticksToHit < ModConfig.Pearl.MIN_TICKS_TO_IMPACT.getIntegerValue()) return false;

        InteractionHand hand = findPearlHand(player);
        if (hand == null) return false;

        float pitch = 0.0f;
        Vec3 landing;
        if (ModConfig.Pearl.PITCH_AIM.getBooleanValue()) {
            PearlAim aim = computePearlAim(player, safeYaw);
            if (aim == null) return false;
            pitch = aim.pitch;
            landing = aim.landing;
        } else {
            landing = predictPearlLanding(player, safeYaw);
        }
        if (ModConfig.Pearl.AVOID_WALL_LANDING.getBooleanValue() && !isSafeLanding(player, landing)) {
            return false;
        }

        lookAtYawPitch(player, safeYaw, pitch);
        mc.gameMode.useItem(player, hand);
        FlightLogger.markDodgeAction("pearl_teleport", threat.entityId);
        pearlCooldown = ModConfig.Pearl.COOLDOWN.getIntegerValue();
        return true;
    }

    private static InteractionHand findPearlHand(LocalPlayer player) {
        boolean offFirst = ModConfig.Pearl.USE_OFFHAND.getBooleanValue();
        ItemStack off = player.getItemInHand(InteractionHand.OFF_HAND);
        ItemStack main = player.getItemInHand(InteractionHand.MAIN_HAND);
        boolean offPearl = off.is(Items.ENDER_PEARL);
        boolean mainPearl = main.is(Items.ENDER_PEARL);
        if (offFirst && offPearl) return InteractionHand.OFF_HAND;
        if (mainPearl) return InteractionHand.MAIN_HAND;
        if (offPearl) return InteractionHand.OFF_HAND;
        return null;
    }

    private static Vec3 predictPearlLanding(LocalPlayer player, double safeYaw) {
        int ticks = 22;
        double speed = 0.6;
        return new Vec3(
                player.getX() + Math.cos(safeYaw) * speed * ticks,
                player.getY(),
                player.getZ() + Math.sin(safeYaw) * speed * ticks);
    }

    private record PearlAim(float pitch, Vec3 landing, int ticks) {}

    /**
     * 仰角搜索：按原版投掷物理（初速 1.5、重力 0.05、阻力 0.99）模拟不同俯角，
     * 选择最快命中安全地形的一组角度，确保珍珠尽快落地完成传送。
     */
    private static PearlAim computePearlAim(LocalPlayer player, double safeYaw) {
        var level = player.level();
        int step = ModConfig.Pearl.PITCH_SEARCH_STEP.getIntegerValue();
        PearlAim best = null;
        int bestScore = Integer.MAX_VALUE;

        for (int pitchDeg = 0; pitchDeg <= 80; pitchDeg += step) {
            double p = Math.toRadians(pitchDeg);
            double yawRad = safeYaw;
            double cosP = Math.cos(p);
            Vec3 vel = new Vec3(-Math.sin(yawRad) * cosP * 1.5,
                    -Math.sin(p) * 1.5,
                    Math.cos(yawRad) * cosP * 1.5);
            Vec3 pos = player.getEyePosition();

            for (int t = 1; t <= 40; t++) {
                pos = pos.add(vel);
                vel = vel.scale(0.99);
                vel = vel.add(0.0, -0.05, 0.0);

                BlockPos bp = BlockPos.containing(pos);
                if (bp.equals(BlockPos.containing(player.position()))) continue;
                BlockState state = level.getBlockState(bp);
                if (state.getCollisionShape(level, bp).isEmpty()) continue;

                double flat = Math.hypot(pos.x - player.getX(), pos.z - player.getZ());
                if (flat < 1.5) break; // 太近，落点就在脚下
                boolean safe = isSafeTerrainLanding(player, pos);
                int score = t + (safe ? 0 : 100) + pitchDeg; // 更快、更安全的角度优先
                if (score < bestScore) {
                    bestScore = score;
                    best = new PearlAim((float) pitchDeg, pos, t);
                }
                break;
            }
        }
        return best;
    }

    private static boolean isSafeTerrainLanding(LocalPlayer player, Vec3 pos) {
        var level = player.level();
        BlockPos bp = BlockPos.containing(pos);
        return !level.getBlockState(bp).getCollisionShape(level, bp).isEmpty()
                && level.getBlockState(bp.above()).getCollisionShape(level, bp.above()).isEmpty()
                && level.getBlockState(bp.above(2)).getCollisionShape(level, bp.above(2)).isEmpty();
    }

    /** 落点安全性：地面实心、身体两格可通行 */
    private static boolean isSafeLanding(LocalPlayer player, Vec3 landing) {
        var level = player.level();
        BlockPos bp = BlockPos.containing(landing);
        BlockState below = level.getBlockState(bp.below());
        BlockState at = level.getBlockState(bp);
        BlockState above = level.getBlockState(bp.above());
        return !below.getCollisionShape(level, bp.below()).isEmpty()
                && at.getCollisionShape(level, bp).isEmpty()
                && above.getCollisionShape(level, bp.above()).isEmpty();
    }

    private static void lookAt(LocalPlayer player, Vec3 target) {
        Vec3 diff = target.subtract(player.getEyePosition());
        double yaw = Math.atan2(-diff.x, diff.z);
        double pitch = Math.toDegrees(Math.atan2(diff.y,
                Math.sqrt(diff.x * diff.x + diff.z * diff.z)));
        lookAtYawPitch(player, yaw, (float) pitch);
    }

    /** 直接设置世界 yaw 与 MC 俯仰角（正=向下） */
    private static void lookAtYawPitch(LocalPlayer player, double worldYaw, float mcPitchDeg) {
        player.setYRot(ViewHelper.toMcYaw(worldYaw));
        player.setXRot(mcPitchDeg);
    }

    public static void reset() {
        damageEvents.clear();
        lastHealth = -1;
        tickCounter = 0;
        dodgeCooldown = 0;
        reflectCooldown = 0;
        pearlCooldown = 0;
        launchCooldown = 0;
        instantLock = 0;
        instantPriority = Integer.MAX_VALUE;
        activeActions.clear();
        actionTicksLeft = 0;
        actionTargetEntityId = -1;
        launchRocketFired = false;
        launchRocketCooldown = 0;
        jumpRequested = false;
        ViewPacketController.reset();
    }
}
