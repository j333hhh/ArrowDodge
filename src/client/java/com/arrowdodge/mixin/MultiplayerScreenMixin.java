package com.arrowdodge.mixin;

import com.arrowdodge.ml.MlTrainingScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 在游戏主菜单的多人游戏界面右侧添加「模型训练」按钮，
 * 点击进入 {@link MlTrainingScreen}（训练 / 模型选择 / 合并）。
 */
@Mixin(JoinMultiplayerScreen.class)
public abstract class MultiplayerScreenMixin extends Screen {
    protected MultiplayerScreenMixin(Component title) {
        super(title);
    }

    @Inject(method = "init", at = @At("TAIL"))
    private void arrowDodge$addTrainButton(CallbackInfo ci) {
        // 右侧靠上位置放置，避开服务器列表与加入/刷新按钮
        int x = this.width - 118;
        int y = 24;
        this.addRenderableWidget(Button.builder(Component.literal("模型训练"),
                        b -> Minecraft.getInstance().setScreen(new MlTrainingScreen(this)))
                .pos(x, y).size(110, 20).build());
    }
}
