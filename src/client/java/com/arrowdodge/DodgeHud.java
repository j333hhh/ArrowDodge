package com.arrowdodge;

import com.arrowdodge.config.HudAlign;
import com.arrowdodge.config.HudMode;
import com.arrowdodge.config.ModConfig;
import com.arrowdodge.config.DotShape;
import fi.dy.masa.malilib.util.data.Color4f;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import org.joml.Matrix3x2fStack;

import java.util.ArrayList;
import java.util.List;

/**
 * HUD 渲染：可自定义信息面板 / 动作栏、视野内圆点、屏幕边缘躲避箭头、
 * 被瞄准时准星变色、连续威胁事件持续提示。
 */
public final class DodgeHud {
    private DodgeHud() {}

    private record Line(String text, int color) {}

    /** 由 mixin 每帧调用 */
    public static void onRender(GuiGraphics graphics, Minecraft mc) {
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return;

        List<ProjectileAnalysis> list = ThreatState.get();
        ProjectileAnalysis urgent = ThreatState.displayThreat();
        boolean current = ThreatState.mostUrgentThreat() != null;
        boolean eventActive = ThreatEventTracker.active();

        boolean hudOn = ModConfig.Hud.HUD_ENABLED.getBooleanValue();
        boolean suggestionOn = ModConfig.Hud.SUGGESTION_ENABLED.getBooleanValue();
        if (!hudOn && !suggestionOn) return;

        int w = mc.getWindow().getGuiScaledWidth();
        int h = mc.getWindow().getGuiScaledHeight();
        int cx = w / 2, cy = h / 2;

        // ---- 方向指示（圆点 / 边缘箭头） ----
        if (suggestionOn && !list.isEmpty()) {
            double baseYaw = ViewHelper.baseYaw(player);
            double fovRad = Math.toRadians(mc.options.fov().get());
            int maxIndicators = ModConfig.Hud.MAX_INDICATORS.getIntegerValue();
            int shown = 0;

            DodgePlanner.Plan plan = ThreatState.getPlan();
            if (plan != null && plan.combined) {
                double delta = ViewHelper.normalizeAngle(plan.dodgeYaw - baseYaw);
                drawIndicator(graphics, w, h, cx, cy, delta, fovRad);
            } else {
                for (ProjectileAnalysis a : list) {
                    if (shown >= maxIndicators) break;
                    if (a.fromSelf && !ModConfig.Hud.SHOW_SELF.getBooleanValue()) continue;
                    double delta = ViewHelper.normalizeAngle(a.dodgeYaw - baseYaw);
                    drawIndicator(graphics, w, h, cx, cy, delta, fovRad);
                    shown++;
                }
            }
        }

        // ---- 信息面板 / 动作栏 ----
        boolean hasContent = hudOn && (urgent != null || eventActive);
        if (hasContent) {
            List<Line> lines = buildLines(mc, player, urgent, current, eventActive);
            HudMode mode = (HudMode) ModConfig.Hud.HUD_MODE.getOptionListValue();
            if (mode.showActionbar()) drawActionbar(graphics, mc, lines, w, h, current);
            if (mode.showOverlay()) drawOverlay(graphics, mc, lines);
        }

        // 准星变色由 GuiMixin 直接拦截原版准星渲染实现（此处不再额外绘制方块）
    }

    /** 供 GuiMixin 查询：当前是否处于"被瞄准"状态（准星应变色） */
    public static boolean shouldTintCrosshair(Minecraft mc) {
        if (!ModConfig.Hud.CROSSHAIR_COLOR.getBooleanValue()) return false;
        if (mc.player == null || mc.level == null) return false;
        ProjectileAnalysis urgent = ThreatState.mostUrgentThreat();
        return urgent != null && !urgent.fromSelf && urgent.willHit;
    }

    private static void drawIndicator(GuiGraphics g, int w, int h, int cx, int cy,
                                      double delta, double fovRad) {
        double absDelta = Math.abs(delta);
        if (absDelta <= fovRad * 0.5 && ModConfig.Hud.SHOW_DOT.getBooleanValue()) {
            double ratio = delta / Math.max(1e-6, fovRad * 0.5);
            int dotX = cx + (int) (ratio * (w * 0.5));
            drawDot(g, dotX, cy);
        } else if (ModConfig.Hud.SHOW_EDGE_ARROW.getBooleanValue()) {
            drawArrow(g, cx, cy, delta);
        }
    }

    // ============ 信息行构建 ============
    private static List<Line> buildLines(Minecraft mc, LocalPlayer player,
                                         ProjectileAnalysis urgent, boolean current,
                                         boolean eventActive) {
        List<Line> lines = new ArrayList<>();
        int text = toArgb(ModConfig.Hud.HUD_TEXT_COLOR.getColor());
        int accent = toArgb(ModConfig.Hud.HUD_ACCENT_COLOR.getColor());

        if (urgent != null) {
            if (ModConfig.Hud.HUD_SHOW_TITLE.getBooleanValue()) {
                lines.add(new Line(current ? "⚠ 来袭威胁" : "✓ 威胁已解除",
                        current ? accent : 0xFF55FF88));
            }
            if (ModConfig.Hud.HUD_SHOW_ENEMY.getBooleanValue()) {
                lines.add(new Line("敌人: " + (urgent.sourceName == null || urgent.sourceName.isEmpty()
                        ? urgent.sourceLabel : urgent.sourceName), accent));
            }
            if (ModConfig.Hud.HUD_SHOW_KIND.getBooleanValue()) {
                lines.add(new Line("弹体: " + urgent.kind.display() + "  " + urgent.sourceLabel, text));
            }
            if (ModConfig.Hud.HUD_SHOW_DAMAGE.getBooleanValue()) {
                lines.add(new Line(String.format("预计扣血: %.1f ❤ (%.1f 半心)",
                        urgent.estimatedHearts(), urgent.estimatedDamage), accent));
            }
            if (ModConfig.Hud.HUD_SHOW_TIME.getBooleanValue()) {
                lines.add(new Line(String.format("预计命中: %.1f 秒 (%d tick)",
                        urgent.secondsToHit(), urgent.ticksToHit), text));
            }
            if (ModConfig.Hud.HUD_SHOW_DISTANCE.getBooleanValue()) {
                lines.add(new Line(String.format("距离: %.1f 格", urgent.distance), text));
            }
            if (ModConfig.Hud.HUD_SHOW_DIRECTION.getBooleanValue()) {
                double viewYaw = ViewHelper.toWorldYaw(player.getYRot());
                String dodge = sideOf(ViewHelper.normalizeAngle(urgent.dodgeYaw - viewYaw));
                lines.add(new Line("来向: " + urgent.relativeDirection(viewYaw) + "  建议躲避: " + dodge, text));
            }
            if (ModConfig.Hud.HUD_SHOW_COUNT.getBooleanValue()) {
                lines.add(new Line("当前威胁: " + ThreatState.get().size(), text));
            }
        }

        if (eventActive) {
            ThreatEventTracker.Event last = ThreatEventTracker.last();
            if (ModConfig.Hud.HUD_SHOW_TITLE.getBooleanValue()) {
                lines.add(new Line("⚠ 连续威胁 (" + ThreatEventTracker.count() + ")", accent));
            }
            if (ModConfig.Hud.HUD_SHOW_EVENTS.getBooleanValue()) {
                lines.add(new Line("统计: " + ThreatEventTracker.summary(), text));
            }
            if (last != null) {
                if (ModConfig.Hud.HUD_SHOW_ENEMY.getBooleanValue()) {
                    lines.add(new Line("最近: " + last.typeLabel() + " · " + last.source()
                            + " · " + last.kind().display(), accent));
                }
                if (ModConfig.Hud.HUD_SHOW_TIME.getBooleanValue()) {
                    lines.add(new Line(String.format("预计命中: %.1f 秒 (%d tick)",
                            last.ticksToHit() / 20.0f, last.ticksToHit()), text));
                }
            }
        }
        return lines;
    }

    private static String sideOf(double deltaRad) {
        double deg = Math.toDegrees(deltaRad);
        if (deg > -45 && deg <= 45) return "正前方";
        if (deg > 45 && deg <= 135) return "右侧";
        if (deg < -45 && deg >= -135) return "左侧";
        return "正后方";
    }

    // ============ 渲染：动作栏 ============
    private static void drawActionbar(GuiGraphics g, Minecraft mc, List<Line> lines,
                                      int w, int h, boolean current) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) sb.append("  ");
            sb.append(lines.get(i).text());
        }
        String text = sb.toString();
        int tw = mc.font.width(text);
        int y = h - 42;
        int color = current ? 0xFFFF4444 : 0xFF55FF88;
        g.fill(w / 2 - tw / 2 - 5, y - 3, w / 2 + tw / 2 + 5, y + 13, 0x88000000);
        g.drawCenteredString(mc.font, text, w / 2, y, color);
    }

    // ============ 渲染：自由 HUD 面板 ============
    private static void drawOverlay(GuiGraphics g, Minecraft mc, List<Line> lines) {
        int scaleX = ModConfig.Hud.HUD_X.getIntegerValue();
        int scaleY = ModConfig.Hud.HUD_Y.getIntegerValue();
        float scale = (float) ModConfig.Hud.HUD_SCALE.getDoubleValue();
        int gap = ModConfig.Hud.HUD_LINE_GAP.getIntegerValue();
        HudAlign align = (HudAlign) ModConfig.Hud.HUD_ALIGN.getOptionListValue();
        int lineH = mc.font.lineHeight + gap;

        int maxW = 0;
        for (Line l : lines) maxW = Math.max(maxW, mc.font.width(l.text()));
        int panelW = maxW + 8;
        int panelH = lines.size() * lineH + 4;

        Matrix3x2fStack pose = g.pose();
        pose.pushMatrix();
        pose.translate(scaleX, scaleY);
        pose.scale(scale, scale);

        if (ModConfig.Hud.HUD_BACKGROUND.getBooleanValue()) {
            g.fill(-4, -4, panelW, panelH, toArgb(ModConfig.Hud.HUD_BG_COLOR.getColor()));
        }
        for (int i = 0; i < lines.size(); i++) {
            Line l = lines.get(i);
            int lw = mc.font.width(l.text());
            int lx = switch (align) {
                case CENTER -> (panelW - lw) / 2;
                case RIGHT -> panelW - lw - 2;
                default -> 0;
            };
            g.drawString(mc.font, l.text(), lx, i * lineH, l.color());
        }
        pose.popMatrix();
    }

    // ============ 圆点 ============
    private static void drawDot(GuiGraphics g, int x, int y) {
        int radius = ModConfig.Hud.DOT_SIZE.getIntegerValue();
        int border = ModConfig.Hud.DOT_BORDER_WIDTH.getIntegerValue();
        DotShape shape = (DotShape) ModConfig.Hud.DOT_SHAPE.getOptionListValue();
        int fillColor = toArgb(ModConfig.Hud.DOT_FILL_COLOR.getColor());
        int borderColor = toArgb(ModConfig.Hud.DOT_BORDER_COLOR.getColor());

        if (border > 0) drawShape(g, x, y, radius + border, borderColor, shape);
        if (ModConfig.Hud.DOT_FILL_ENABLED.getBooleanValue()) drawShape(g, x, y, radius, fillColor, shape);
    }

    private static void drawShape(GuiGraphics g, int x, int y, int r, int color, DotShape shape) {
        if ((color & 0xFF000000) == 0) return;
        switch (shape) {
            case SQUARE -> g.fill(x - r, y - r, x + r, y + r, color);
            case DIAMOND -> {
                for (int i = 0; i <= r; i++) {
                    int half = r - i;
                    g.fill(x - half, y - i, x + half, y - i + 1, color);
                    g.fill(x - half, y + i, x + half, y + i + 1, color);
                }
            }
            case CROSS -> {
                int t = Math.max(1, r / 4);
                g.fill(x - t, y - r, x + t, y + r, color);
                g.fill(x - r, y - t, x + r, y + t, color);
            }
            case CIRCLE -> {
                int r2 = r * r;
                for (int dy = -r; dy <= r; dy++) {
                    int span = (int) Math.sqrt(Math.max(0, r2 - dy * dy));
                    g.fill(x - span, y + dy, x + span + 1, y + dy + 1, color);
                }
            }
        }
    }

    // ============ 边缘箭头（大小与离准星距离可配置） ============
    private static void drawArrow(GuiGraphics g, int cx, int cy, double screenAngle) {
        int radius = ModConfig.Hud.ARROW_DISTANCE.getIntegerValue();
        int size = ModConfig.Hud.ARROW_SIZE.getIntegerValue();
        int color = toArgb(ModConfig.Hud.ARROW_COLOR.getColor());
        float px = (float) (cx + Math.sin(screenAngle) * radius);
        float py = (float) (cy - Math.cos(screenAngle) * radius);
        int half = Math.max(2, size / 2);
        int thick = Math.max(2, size / 3);

        Matrix3x2fStack pose = g.pose();
        pose.pushMatrix();
        pose.translate(px, py);
        pose.rotate((float) screenAngle);
        g.fill(0, -size, -half, thick, color);
        g.fill(0, -size, half, thick, color);
        g.fill(-half, thick, half, thick + thick / 2, color);
        pose.popMatrix();
    }

    private static int toArgb(Color4f c) {
        int a = Math.round(c.a * 255.0f);
        int r = Math.round(c.r * 255.0f);
        int gg = Math.round(c.g * 255.0f);
        int b = Math.round(c.b * 255.0f);
        return (a << 24) | (r << 16) | (gg << 8) | b;
    }
}
