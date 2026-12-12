package com.arrowdodge.config;

import fi.dy.masa.malilib.config.IConfigOptionListEntry;
import fi.dy.masa.malilib.util.StringUtils;

/** 屏幕内建议方向圆点的形状 */
public enum DotShape implements IConfigOptionListEntry {
    CIRCLE("circle"),
    SQUARE("square"),
    DIAMOND("diamond"),
    CROSS("cross");

    private final String id;

    DotShape(String id) {
        this.id = id;
    }

    @Override public String getStringValue() { return id; }
    @Override public String getDisplayName() {
        return StringUtils.translate("arrow-dodge.value.dot." + id);
    }

    @Override
    public IConfigOptionListEntry cycle(boolean forward) {
        DotShape[] values = values();
        int i = ordinal() + (forward ? 1 : -1);
        if (i < 0) i = values.length - 1;
        if (i >= values.length) i = 0;
        return values[i];
    }

    @Override
    public DotShape fromString(String value) {
        for (DotShape t : values()) {
            if (t.id.equalsIgnoreCase(value)) return t;
        }
        return CIRCLE;
    }
}
