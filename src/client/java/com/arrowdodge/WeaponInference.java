package com.arrowdodge;

import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * 发射武器附魔推断。
 *
 * <p>1.21.11 起箭矢不再把发射武器（含附魔）同步到客户端，{@code getWeaponItem()} 恒为空。
 * 但玩家之间的装备（主手/副手物品）是通过同步包下发的，客户端可读。
 * 因此这里改为：从箭的发射者当前手持的弓/弩推断附魔，用于动作栏标签与伤害估算。</p>
 *
 * <p>注意这是“推断”而非读取真实发射瞬间数据：若对方射出后切换了武器，
 * 结果可能不准。此局限已在 README 说明。</p>
 */
public final class WeaponInference {

    private WeaponInference() {}

    // 性能：附近持弓玩家列表每 tick 只扫描一次，供同一 tick 内多支箭复用
    private static long cachedTick = -1;
    private static java.util.List<Player> cachedPlayers = java.util.List.of();

    /** 清除缓存（切换世界时调用） */
    public static void clearCache() {
        cachedTick = -1;
        cachedPlayers = java.util.List.of();
    }

    /** 一次推断的结果 */
    public static final class WeaponInfo {
        /** 推断出的弓/弩物品栈（可能为空栈） */
        public final ItemStack weapon;
        public final boolean crossbow;
        public final int power;
        public final int piercing;
        public final int multishot;
        /** 发射者名字（未知则为“未知”） */
        public final String ownerName;

        public WeaponInfo(ItemStack weapon, boolean crossbow, int power,
                          int piercing, int multishot, String ownerName) {
            this.weapon = weapon;
            this.crossbow = crossbow;
            this.power = power;
            this.piercing = piercing;
            this.multishot = multishot;
            this.ownerName = ownerName;
        }

        public boolean hasWeapon() {
            return weapon != null && !weapon.isEmpty();
        }
    }

    /** 空结果（推断关闭或无可用信息时返回） */
    public static final WeaponInfo EMPTY = new WeaponInfo(ItemStack.EMPTY, false, 0, 0, 0, "未知");

    /**
     * 从发射者推断。发射者实体在客户端可用（箭的 owner 通过 EntityReference 同步），
     * 读取其主手/副手中的弓或弩。
     */
    public static WeaponInfo infer(Entity owner, Level level) {
        if (!(owner instanceof LivingEntity living)) return EMPTY;
        return read(living, level);
    }

    /**
     * 兜底：owner 在客户端为 null 时，扫描附近玩家，
     * 选取位于箭来向方向、且手持弓/弩的最近玩家。
     *
     * @param arrowPos    箭当前位置
     * @param incomingYaw 指向来源的水平角（弧度，atan2(z, x)）
     * @param radius      搜索半径
     */
    public static WeaponInfo inferNearby(Level level, Vec3 arrowPos, double incomingYaw, double radius) {
        if (level == null) return EMPTY;
        // 性能：玩家扫描按游戏 tick 缓存，避免每支箭都做一次大范围实体查询
        long tick = level.getGameTime();
        if (tick != cachedTick) {
            AABB box = new AABB(arrowPos, arrowPos).inflate(radius);
            cachedPlayers = level.getEntitiesOfClass(Player.class, box);
            cachedTick = tick;
        }
        List<Player> players = cachedPlayers;

        double srcX = Math.cos(incomingYaw);
        double srcZ = Math.sin(incomingYaw);
        Player best = null;
        double bestDistSq = Double.MAX_VALUE;

        for (Player p : players) {
            if (!holdsBowOrCrossbow(p)) continue;
            double dx = p.getX() - arrowPos.x;
            double dz = p.getZ() - arrowPos.z;
            double distSq = dx * dx + dz * dz;
            if (distSq < 1e-4) continue;
            double dist = Math.sqrt(distSq);
            // 玩家须大致位于箭的来向方向上（点积 > 0.2）
            if ((dx * srcX + dz * srcZ) / dist < 0.2) continue;
            if (distSq < bestDistSq) {
                bestDistSq = distSq;
                best = p;
            }
        }

        return best == null ? EMPTY : read(best, level);
    }

    /** 从生物的主手/副手解析弓/弩及其附魔 */
    private static WeaponInfo read(LivingEntity living, Level level) {
        ItemStack weapon = pickWeapon(living.getMainHandItem(), living.getOffhandItem());
        String name = living instanceof Player p ? p.getName().getString() : "未知";
        if (weapon == null || level == null) {
            return new WeaponInfo(ItemStack.EMPTY, false, 0, 0, 0, name);
        }

        boolean crossbow = weapon.is(Items.CROSSBOW);
        int power = 0, piercing = 0, multishot = 0;
        Registry<Enchantment> registry = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        Holder<Enchantment> powerH = registry.get(Enchantments.POWER).orElse(null);
        Holder<Enchantment> pierceH = registry.get(Enchantments.PIERCING).orElse(null);
        Holder<Enchantment> multiH = registry.get(Enchantments.MULTISHOT).orElse(null);

        ItemEnchantments enchants = weapon.get(DataComponents.ENCHANTMENTS);
        if (enchants != null) {
            if (powerH != null) power = enchants.getLevel(powerH);
            if (pierceH != null) piercing = enchants.getLevel(pierceH);
            if (multiH != null) multishot = enchants.getLevel(multiH);
        }

        return new WeaponInfo(weapon, crossbow, power, piercing, multishot, name);
    }

    private static boolean holdsBowOrCrossbow(LivingEntity living) {
        return pickWeapon(living.getMainHandItem(), living.getOffhandItem()) != null;
    }

    private static ItemStack pickWeapon(ItemStack main, ItemStack off) {
        if (isBowOrCrossbow(main)) return main;
        if (isBowOrCrossbow(off)) return off;
        return null;
    }

    private static boolean isBowOrCrossbow(ItemStack stack) {
        return stack != null && !stack.isEmpty()
                && (stack.is(Items.BOW) || stack.is(Items.CROSSBOW));
    }
}
