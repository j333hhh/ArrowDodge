package com.arrowdodge.config;

import fi.dy.masa.malilib.config.IConfigOptionListEntry;
import fi.dy.masa.malilib.util.StringUtils;

/** 自由 HUD 文本对齐方式 */
public enum HudAlign implements IConfigOptionListEntry {
    LEFT("left", "arrow-dodge.value.align.left"),
    CENTER("center", "arrow-dodge.value.align.center"),
    RIGHT("right", "arrow-dodge.value.align.right");

    private final String name;
    private final String key;

    HudAlign(String name, String key) {
        this.name = name;
        this.key = key;
    }

    @Override public String getStringValue() { return name; }
    @Override public String getDisplayName() { return StringUtils.translate(key); }

    @Override
    public IConfigOptionListEntry cycle(boolean forward) {
        HudAlign[] v = values();
        int i = ordinal() + (forward ? 1 : -1);
        if (i < 0) i = v.length - 1;
        if (i >= v.length) i = 0;
        return v[i];
    }

    @Override
    public HudAlign fromString(String value) {
        for (HudAlign a : values()) if (a.name.equalsIgnoreCase(value)) return a;
        return LEFT;
    }
}
