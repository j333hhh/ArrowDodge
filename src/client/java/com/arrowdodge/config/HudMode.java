package com.arrowdodge.config;

import fi.dy.masa.malilib.config.IConfigOptionListEntry;
import fi.dy.masa.malilib.util.StringUtils;

/** 信息显示方式 */
public enum HudMode implements IConfigOptionListEntry {
    ACTIONBAR("actionbar", "arrow-dodge.value.hud.actionbar"),
    OVERLAY("overlay", "arrow-dodge.value.hud.overlay"),
    BOTH("both", "arrow-dodge.value.hud.both");

    private final String name;
    private final String key;

    HudMode(String name, String key) {
        this.name = name;
        this.key = key;
    }

    public boolean showActionbar() { return this == ACTIONBAR || this == BOTH; }
    public boolean showOverlay() { return this == OVERLAY || this == BOTH; }

    @Override public String getStringValue() { return name; }
    @Override public String getDisplayName() { return StringUtils.translate(key); }

    @Override
    public IConfigOptionListEntry cycle(boolean forward) {
        HudMode[] v = values();
        int i = ordinal() + (forward ? 1 : -1);
        if (i < 0) i = v.length - 1;
        if (i >= v.length) i = 0;
        return v[i];
    }

    @Override
    public HudMode fromString(String value) {
        for (HudMode m : values()) if (m.name.equalsIgnoreCase(value)) return m;
        return ACTIONBAR;
    }
}
