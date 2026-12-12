package com.arrowdodge.config;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
import net.minecraft.client.gui.screens.Screen;

/**
 * ModMenu 集成：在模组列表的「Arrow Dodge Assistant」条目上提供「配置」按钮，
 * 点击后打开本模组的 MaLiLib 配置界面。
 *
 * <p>通过 fabric.mod.json 的 {@code modmenu} 入口点加载；当 ModMenu 未安装时不会加载此类，
 * 因此 ModMenu 为可选依赖。</p>
 */
public class ModMenuIntegration implements ModMenuApi {
    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        return (Screen parent) -> new ConfigUi(parent);
    }
}
