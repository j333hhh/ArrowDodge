package com.arrowdodge.mixin;

import com.arrowdodge.DodgeHud;
import com.arrowdodge.config.ModConfig;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 注入 HUD 渲染：① 末尾绘制投掷物预警；② 拦截原版准星 sprite，
 * 在"被瞄准"时把准星本身换成彩色十字（而非额外叠加红方块）。
 */
@Mixin(Gui.class)
public class GuiMixin {

    @Inject(method = "render(Lnet/minecraft/client/gui/GuiGraphics;Lnet/minecraft/client/DeltaTracker;)V",
            at = @At("TAIL"))
    private void onRender(GuiGraphics guiGraphics, DeltaTracker deltaTracker, CallbackInfo ci) {
        DodgeHud.onRender(guiGraphics, Minecraft.getInstance());
    }

    /**
     * 拦截 renderCrosshair 内的 blitSprite(RenderPipeline, Identifier, x, y, w, h)。
     * 只在 CROSSHAIR sprite 且处于被瞄准状态时替换为彩色十字；其余情况原样绘制。
     * 判据：宽高均为 15（原版准星尺寸）且被引号包含 crosshair 的路径。
     */
    @Redirect(method = "renderCrosshair",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/GuiGraphics;blitSprite(Lcom/mojang/blaze3d/pipeline/RenderPipeline;Lnet/minecraft/resources/Identifier;IIII)V"))
    private void redirectCrosshairSprite(GuiGraphics graphics, RenderPipeline pipeline,
                                         Identifier sprite, int x, int y, int width, int height) {
        Minecraft mc = Minecraft.getInstance();
        if (width == 15 && height == 15 && sprite != null
                && sprite.getPath().contains("crosshair")
                && DodgeHud.shouldTintCrosshair(mc)) {
            int color = toArgb(ModConfig.Hud.CROSSHAIR_THREAT_COLOR.getColor());
            drawTintedCrosshair(graphics, x, y, width, color);
            return;
        }
        graphics.blitSprite(pipeline, sprite, x, y, width, height);
    }

    /** 用与配置颜色一致的实心十字替换原版准星（4 臂 + 中心，细线） */
    private static void drawTintedCrosshair(GuiGraphics g, int x, int y, int size, int color) {
        int cx = x + size / 2;
        int cy = y + size / 2;
        int arm = 5;   // 每臂长度
        int thick = 1; // 线宽（像素）
        // 上 / 下 / 左 / 右
        g.fill(cx, cy - arm - thick, cx + thick, cy - 2, color);
        g.fill(cx, cy + 3, cx + thick, cy + arm + thick, color);
        g.fill(cx - arm - thick, cy, cx - 2, cy + thick, color);
        g.fill(cx + 3, cy, cx + arm + thick, cy + thick, color);
        // 中心点
        g.fill(cx, cy, cx + thick, cy + thick, color);
    }

    private static int toArgb(fi.dy.masa.malilib.util.data.Color4f c) {
        int a = Math.round(c.a * 255.0f);
        int r = Math.round(c.r * 255.0f);
        int gg = Math.round(c.g * 255.0f);
        int b = Math.round(c.b * 255.0f);
        return (a << 24) | (r << 16) | (gg << 8) | b;
    }
}
