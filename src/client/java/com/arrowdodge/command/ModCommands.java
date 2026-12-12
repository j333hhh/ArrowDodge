package com.arrowdodge.command;

import com.arrowdodge.config.ConfigGui;
import com.arrowdodge.config.ModConfig;
import com.arrowdodge.ml.MlTrainingScreen;
import net.minecraft.client.Minecraft;
import com.mojang.brigadier.CommandDispatcher;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.network.chat.Component;

/** 注册 /arrowdodge 客户端命令 */
public final class ModCommands {
    private ModCommands() {}

    public static void register() {
        ClientCommandRegistrationCallback.EVENT.register(ModCommands::build);
    }

    private static void build(CommandDispatcher<FabricClientCommandSource> dispatcher,
                              net.minecraft.commands.CommandBuildContext registryAccess) {
        dispatcher.register(ClientCommandManager.literal("arrowdodge")
                // /arrowdodge config —— 打开配置界面
                .then(ClientCommandManager.literal("config").executes(ctx -> {
                    ConfigGui.open();
                    ctx.getSource().sendFeedback(Component.literal("§a[ArrowDodge] 已打开配置界面"));
                    return 1;
                }))
                // /arrowdodge train —— 打开模型训练界面
                .then(ClientCommandManager.literal("train").executes(ctx -> {
                    Minecraft.getInstance().setScreen(new MlTrainingScreen(Minecraft.getInstance().screen));
                    ctx.getSource().sendFeedback(Component.literal("§a[ArrowDodge] 已打开模型训练界面"));
                    return 1;
                }))
                // /arrowdodge dodge <on|off>
                .then(ClientCommandManager.literal("dodge")
                        .then(ClientCommandManager.literal("on").executes(ctx -> {
                            ModConfig.AutoDodge.AUTO_DODGE.setBooleanValue(true);
                            ctx.getSource().sendFeedback(Component.literal("§a[ArrowDodge] 自动躲避已开启"));
                            ModConfig.INSTANCE.save();
                            return 1;
                        }))
                        .then(ClientCommandManager.literal("off").executes(ctx -> {
                            ModConfig.AutoDodge.AUTO_DODGE.setBooleanValue(false);
                            ctx.getSource().sendFeedback(Component.literal("§c[ArrowDodge] 自动躲避已关闭"));
                            ModConfig.INSTANCE.save();
                            return 1;
                        })))
                // /arrowdodge —— 默认显示状态
                .executes(ctx -> {
                    ctx.getSource().sendFeedback(Component.literal(
                            "§6[ArrowDodge] 自动躲避: " + onOff(ModConfig.AutoDodge.AUTO_DODGE.getBooleanValue())
                                    + " §6| 烟花: " + onOff(ModConfig.Rocket.AUTO_ROCKET.getBooleanValue())
                                    + "\n§7输入 /arrowdodge config 打开配置"));
                    return 1;
                }));
    }

    private static String onOff(boolean v) {
        return v ? "§a开" : "§c关";
    }
}
