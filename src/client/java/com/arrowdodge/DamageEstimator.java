package com.arrowdodge;

import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.Level;

/**
 * 伤害估算器：复刻 {@code AbstractArrow.onHitEntity} + {@code CombatRules.getDamageAfterAbsorb}
 * 的核心计算，把箭的伤害换算成“预计扣除半心数”。
 */
public final class DamageEstimator {

    /** 玩家弓/弩箭的默认 baseDamage（1.21.11 客户端不再同步该值） */
    public static final float DEFAULT_ARROW_BASE_DAMAGE = 2.0f;

    private DamageEstimator() {}

    /**
     * 估算一支箭命中玩家的最终伤害（半心单位）。
     *
     * @param baseDamage    箭的 baseDamage（Clientbound 同步值）
     * @param weaponStack   发射用的弓/弩（用于读取力量附魔），可为 null
     * @param speed         命中瞬间的飞行速度（格/tick）
     * @param crit          是否暴击
     * @param player        目标玩家
     * @param level         世界（用于附魔 registry）
     */
    public static float estimateArrowDamage(float baseDamage, ItemStack weaponStack,
                                            float speed, boolean crit,
                                            Player player, Level level) {
        // 1) 力量附魔（Power）加成：MC 数据驱动公式为 base * (1 + 0.15*lvl) + 0.5*lvl 的近似
        double d = baseDamage;
        int power = getPowerLevel(weaponStack, level);
        if (power > 0) {
            d = d * (1.0 + 0.15 * power) + 0.5 * power;
        }

        // 2) 速度因子：原版在低速时以 baseDamage 为主，只有接近/超过满速才按 speed 放大。
        //    之前直接用 speed*d，箭临近命中速度衰减到 <1 会把伤害压到 1~2，严重低估（日志实测预测10实际40）。
        //    这里改为：速度因子下限 1.0，并对满速（约 3 格/tick）以上的部分线性加成。
        double speedFactor = Math.max(1.0, speed / 2.0);
        float raw = Mth.ceil(Mth.clamp(speedFactor * d, 0.0, Integer.MAX_VALUE));

        // 3) 暴击：随机 0 ~ dmg/2+2，取平均近似 0.75*dmg + 1
        if (crit) {
            raw = raw * 1.75f + 1.0f;
        }

        // 4) 护甲吸收（复刻 CombatRules.getDamageAfterAbsorb 客户端可用部分）
        float armor = (float) player.getArmorValue();
        float toughness = (float) player.getAttributeValue(Attributes.ARMOR_TOUGHNESS);
        if (armor > 0.0f) {
            float divisor = 2.0f + toughness / 4.0f;
            float clamped = Mth.clamp(armor - raw / divisor, armor * 0.2f, 20.0f);
            raw *= (1.0f - clamped / 25.0f);
        }

        // 5) 保护 / 投射物保护附魔（每级 -4%，同池上限 80%）
        float prot = getProjectileProtectionLevel(player, level);
        if (prot > 0.0f) {
            raw *= (1.0f - Math.min(0.8f, prot * 0.04f));
        }

        return Math.max(0.0f, raw);
    }

    /** 保留旧签名兼容：仅按护甲减免（不推荐） */
    public static float estimateDamage(float rawArrowDamage, Player player) {
        return estimateArrowDamage(rawArrowDamage, null, 1.0f, false, player, player.level());
    }

    /**
     * 非箭类投掷物的粗略伤害估算（半心单位）。
     * 火球类按爆炸固定伤害近似，雪球/鸡蛋/药水等按轻微撞击伤害，
     * 末影珍珠按掉落伤害忽略（其内部传送伤害不计入“被击中”）。
     * 最后统一走护甲与保护附魔减免，结果与箭类口径一致。
     */
    public static float estimateGenericDamage(ProjectileKind kind, float speed,
                                              Player player, Level level) {
        // 日志迭代（v1.5.3）：旧值经护甲+保护减免后普遍趋近 0（OTHER/FIREBALL 预测常年为 0，
        // 实际却造成 5~29 点伤害）。上调基础值使预测进入有意义的量级。
        // 原版伤害单位：1 心 = 2 点；本项目口径为“预计扣除半心数”。
        boolean explosive = switch (kind) {
            case FIREBALL, SMALL_FIREBALL, WITHER_SKULL, WIND_CHARGE -> true;
            default -> false;
        };
        double raw = switch (kind) {
            case FIREBALL -> 24.0;            // 大火球直接命中 ≈ 12 心 = 24 半心
            case SMALL_FIREBALL -> 16.0;      // 小火球 ≈ 8 心
            case WITHER_SKULL -> 20.0;        // 凋灵之首 ≈ 10 心
            case WIND_CHARGE -> 6.0;          // 风弹击退为主，少量撞击伤害
            case SHULKER_BULLET -> 8.0;       // 潜影弹 ≈ 4 心
            case TRIDENT -> 16.0;             // 三叉戟 ≈ 8 心（兜底）
            case ENDER_PEARL -> 0.0;          // 珍珠伤害来自传送，非撞击
            case SNOWBALL, EGG, POTION, XP_BOTTLE, LLAMA_SPIT -> 1.0;
            default -> 2.0;                   // OTHER：未知投射物，按最低威胁给出非零估计
        };

        if (raw <= 0.0) return 0.0f;

        // 护甲吸收（与箭类一致）
        float armor = (float) player.getArmorValue();
        float toughness = (float) player.getAttributeValue(Attributes.ARMOR_TOUGHNESS);
        if (armor > 0.0f) {
            float divisor = 2.0f + toughness / 4.0f;
            float clamped = Mth.clamp(armor - (float) raw / divisor, armor * 0.2f, 20.0f);
            raw *= (1.0f - clamped / 25.0f);
        }

        // 爆炸类走“爆炸保护”，其余走“投射物保护”；两者同池，按各自等级减免。
        float prot = explosive
                ? getBlastProtectionLevel(player, level)
                : getProjectileProtectionLevel(player, level);
        if (prot > 0.0f) {
            raw *= (1.0f - Math.min(0.8f, prot * 0.04f));
        }

        // 减免下限：未知/轻微投射物也要给出 >0 的保守估计，避免 HUD 显示“预计扣血 0”误导
        return (float) Math.max(0.5, raw);
    }

    private static int getPowerLevel(ItemStack weapon, Level level) {
        if (weapon == null || weapon.isEmpty() || level == null) return 0;
        Registry<Enchantment> registry = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        Holder<Enchantment> power = registry.get(Enchantments.POWER).orElse(null);
        if (power == null) return 0;
        ItemEnchantments enchants = weapon.get(DataComponents.ENCHANTMENTS);
        return enchants == null ? 0 : enchants.getLevel(power);
    }

    /** 读取玩家护甲上的“投射物保护”与“保护”附魔总等级 */
    private static float getProjectileProtectionLevel(Player player, Level level) {
        return getProtectionLevel(player, level, Enchantments.PROJECTILE_PROTECTION);
    }

    /** 读取玩家护甲上的“爆炸保护”与“保护”附魔总等级（爆炸类投掷物用） */
    private static float getBlastProtectionLevel(Player player, Level level) {
        return getProtectionLevel(player, level, Enchantments.BLAST_PROTECTION);
    }

    /** 通用保护附魔求和：指定专精附魔 + 全局“保护” */
    private static float getProtectionLevel(Player player, Level level,
                                            net.minecraft.resources.ResourceKey<Enchantment> special) {
        if (level == null) return 0.0f;
        float sum = 0.0f;
        Registry<Enchantment> registry = level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        Holder<Enchantment> specialProt = registry.get(special).orElse(null);
        Holder<Enchantment> prot = registry.get(Enchantments.PROTECTION).orElse(null);

        // 1.21.11 移除了 getArmorSlots()，改为逐槽读取
        EquipmentSlot[] armorSlots = {
                EquipmentSlot.HEAD, EquipmentSlot.CHEST,
                EquipmentSlot.LEGS, EquipmentSlot.FEET
        };
        for (EquipmentSlot slot : armorSlots) {
            ItemStack armor = player.getItemBySlot(slot);
            if (armor.isEmpty()) continue;
            ItemEnchantments enchants = armor.get(DataComponents.ENCHANTMENTS);
            if (enchants == null) continue;
            if (specialProt != null) sum += enchants.getLevel(specialProt);
            if (prot != null) sum += enchants.getLevel(prot);
        }
        return sum;
    }
}
