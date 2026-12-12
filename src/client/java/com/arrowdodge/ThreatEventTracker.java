package com.arrowdodge;

import com.arrowdodge.config.ModConfig;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Set;

/**
 * 连续威胁事件统计：记录擦身而过 / 命中自身 / 闪避成功，
 * 达到配置阈值后在 HUD / 动作栏持续显示敌方信息与预计命中时间。
 */
public final class ThreatEventTracker {
    public enum Type { NEAR_MISS, HIT, DODGE_SUCCESS }

    public record Event(long tick, Type type, String source, ProjectileKind kind, int ticksToHit) {
        public String typeLabel() {
            return switch (type) {
                case NEAR_MISS -> "擦身";
                case HIT -> "命中";
                case DODGE_SUCCESS -> "闪避成功";
            };
        }
    }

    private static final Deque<Event> EVENTS = new ArrayDeque<>();
    /** 同一投掷物只记一次擦身，避免逐 tick 重复计数 */
    private static final Set<Integer> COUNTED_NEAR_MISS = new HashSet<>();

    private ThreatEventTracker() {}

    public static void recordNearMiss(int entityId, String source, ProjectileKind kind, int ticksToHit) {
        if (!ModConfig.Alert.ENABLED.getBooleanValue()) return;
        if (!COUNTED_NEAR_MISS.add(entityId)) return;
        add(new Event(gameTime(), Type.NEAR_MISS, source, kind, ticksToHit));
        if (COUNTED_NEAR_MISS.size() > 512) COUNTED_NEAR_MISS.clear();
    }

    public static void recordHit(String source, ProjectileKind kind, int ticksToHit) {
        if (!ModConfig.Alert.ENABLED.getBooleanValue()) return;
        add(new Event(gameTime(), Type.HIT, source, kind, ticksToHit));
    }

    public static void recordDodgeSuccess(String source, ProjectileKind kind, int ticksToHit) {
        if (!ModConfig.Alert.ENABLED.getBooleanValue()) return;
        add(new Event(gameTime(), Type.DODGE_SUCCESS, source, kind, ticksToHit));
    }

    private static void add(Event e) {
        EVENTS.addLast(e);
        prune();
    }

    private static long gameTime() {
        var level = net.minecraft.client.Minecraft.getInstance().level;
        return level != null ? level.getGameTime() : 0L;
    }

    private static void prune() {
        long window = ModConfig.Alert.WINDOW.getIntegerValue();
        long now = gameTime();
        while (!EVENTS.isEmpty() && now - EVENTS.peekFirst().tick() > window) {
            EVENTS.removeFirst();
        }
    }

    /** 当前窗口内的事件数 */
    public static int count() {
        prune();
        return EVENTS.size();
    }

    /** 是否已达到持续提示阈值 */
    public static boolean active() {
        return ModConfig.Alert.ENABLED.getBooleanValue()
                && count() >= ModConfig.Alert.THRESHOLD.getIntegerValue();
    }

    /** 最近一次事件（用于展示敌方信息与命中时间） */
    public static Event last() {
        prune();
        return EVENTS.peekLast();
    }

    /** 按类型汇总，如 “擦身×2 闪避成功×1” */
    public static String summary() {
        prune();
        int near = 0, hit = 0, dodge = 0;
        for (Event e : EVENTS) {
            switch (e.type()) {
                case NEAR_MISS -> near++;
                case HIT -> hit++;
                case DODGE_SUCCESS -> dodge++;
            }
        }
        StringBuilder sb = new StringBuilder();
        if (near > 0) sb.append("擦身×").append(near).append(' ');
        if (hit > 0) sb.append("命中×").append(hit).append(' ');
        if (dodge > 0) sb.append("闪避×").append(dodge);
        return sb.toString().trim();
    }

    public static void reset() {
        EVENTS.clear();
        COUNTED_NEAR_MISS.clear();
    }
}
