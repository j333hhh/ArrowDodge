package com.arrowdodge;

import com.arrowdodge.command.ModCommands;
import com.arrowdodge.config.ConfigGui;
import com.arrowdodge.config.ConfigI18n;
import com.arrowdodge.config.ConfigUi;
import com.arrowdodge.config.ModConfig;
import com.arrowdodge.ml.MlRegistry;
import fi.dy.masa.malilib.config.ConfigManager;
import fi.dy.masa.malilib.registry.Registry;
import fi.dy.masa.malilib.util.data.ModInfo;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;

/** 纯客户端模组入口 */
public class ArrowDodgeClient implements ClientModInitializer {
    public static final String MOD_ID = "arrow-dodge";

    @Override
    public void onInitializeClient() {
        // 1) 注册 MaLiLib 配置处理器并加载配置
        ConfigManager.getInstance().registerConfigHandler(MOD_ID, ModConfig.INSTANCE);
        ModConfig.INSTANCE.load();
        ConfigI18n.apply();
        MlRegistry.reload(); // 加载当前选中的 AI 模型（用于额外判定）

        // 1b) 显式注册到 MaLiLib 的 CONFIG_SCREEN 注册表，
        //     使其出现在 MaLiLib / MASA 系列的配置切换下拉菜单中
        Registry.CONFIG_SCREEN.registerConfigScreenFactory(
                new ModInfo(MOD_ID, "Arrow Dodge Assistant", ConfigUi::new));

        // 2) 注册命令
        ModCommands.register();

        // 3) 每客户端 tick：刷新威胁 + 辅助瞄准/烟花 + 自动躲避 + 热键
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            // 离开世界时收尾日志与躲避状态
            if (mc.level == null || mc.player == null) {
                FlightLogger.reset();
                AutoDodgeController.reset();
                ThreatEventTracker.reset();
                ThreatState.clear();
                return;
            }

            // 热键
            if (ModConfig.Hotkeys.OPEN_GUI.getKeybind().isPressed()) {
                ConfigGui.open();
            }
            if (ModConfig.Hotkeys.TOGGLE_AUTO_DODGE.getKeybind().isPressed()) {
                boolean v = !ModConfig.AutoDodge.AUTO_DODGE.getBooleanValue();
                ModConfig.AutoDodge.AUTO_DODGE.setBooleanValue(v);
                ModConfig.INSTANCE.save();
            }

            // 统一刷新一次威胁列表（HUD/瞄准/躲避共用）
            ThreatState.refreshIfNeeded();

            // 自动躲避 / 反弹 / 珍珠（优先，辅助瞄准会在其执行时让位）
            AutoDodgeController.onTick(mc);

            // 辅助瞄准与烟花
            AssistController.onTick(mc);

            // 飞行日志录制（配置开关控制开始/结束）
            FlightLogger.onTick(mc);
        });

        System.out.println("[ArrowDodge] 已加载（MaLiLib 配置 + 弹道预测 + 辅助瞄准 + 烟花 + 自动躲避）");
    }
}
