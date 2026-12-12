package com.arrowdodge;

/**
 * 投掷物类别。用于全投掷物检测、日志分类与反弹决策。
 */
public enum ProjectileKind {
    ARROW("箭"),
    SPECTRAL_ARROW("光箭"),
    TRIDENT("三叉戟"),
    FIREBALL("大火球"),
    SMALL_FIREBALL("小火球"),
    WITHER_SKULL("凋灵之首"),
    WIND_CHARGE("风弹"),
    ENDER_PEARL("末影珍珠"),
    SNOWBALL("雪球"),
    EGG("鸡蛋"),
    POTION("药水"),
    XP_BOTTLE("经验瓶"),
    LLAMA_SPIT("羊驼唾沫"),
    SHULKER_BULLET("潜影弹"),
    OTHER("投射物");

    private final String display;

    ProjectileKind(String display) {
        this.display = display;
    }

    public String display() {
        return display;
    }

    /** 是否属于箭类（弓/弩/三叉戟/光箭） */
    public boolean isArrow() {
        return switch (this) {
            case ARROW, SPECTRAL_ARROW, TRIDENT -> true;
            default -> false;
        };
    }

    /** 原版可用近战攻击反弹（AIM_DEFLECT）的类别 */
    public boolean isRedirectable() {
        return switch (this) {
            case FIREBALL, SMALL_FIREBALL, WITHER_SKULL, WIND_CHARGE,
                 SNOWBALL, EGG, POTION, XP_BOTTLE, LLAMA_SPIT, SHULKER_BULLET -> true;
            default -> false;
        };
    }

    /** 是否受重力影响（火球/风弹/潜影弹近似直线） */
    public boolean hasGravity() {
        return switch (this) {
            case FIREBALL, SMALL_FIREBALL, WITHER_SKULL, WIND_CHARGE, SHULKER_BULLET -> false;
            default -> true;
        };
    }

    /** 空气阻力系数（火球几乎无水平阻力） */
    public double drag() {
        return switch (this) {
            case FIREBALL, SMALL_FIREBALL, WITHER_SKULL, WIND_CHARGE -> 0.999;
            case SHULKER_BULLET -> 1.0;
            default -> 0.99;
        };
    }
}
