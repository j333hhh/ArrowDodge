package com.arrowdodge.config;

import fi.dy.masa.malilib.gui.GuiBase;

/** 打开本模组配置界面的统一入口（兼容旧调用） */
public final class ConfigGui {
    private ConfigGui() {}

    public static void open() {
        GuiBase.openGui(new ConfigUi());
    }
}
