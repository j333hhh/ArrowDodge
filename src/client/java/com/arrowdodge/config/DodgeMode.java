package com.arrowdodge.config;

import fi.dy.masa.malilib.config.IConfigOptionListEntry;
import fi.dy.masa.malilib.util.StringUtils;

/** 多项躲避动作同时就绪时的仲裁方式 */
public enum DodgeMode implements IConfigOptionListEntry {
    PRIORITY("priority"),        // 按优先级互斥：只触发优先级最高的那个
    SIMULTANEOUS("simultaneous"); // 同时触发：所有就绪的动作一起执行

    private final String id;

    DodgeMode(String id) { this.id = id; }

    @Override public String getStringValue() { return id; }
    @Override public String getDisplayName() {
        return StringUtils.translate("arrow-dodge.value.dodgemode." + id);
    }

    @Override public IConfigOptionListEntry cycle(boolean forward) {
        DodgeMode[] values = values();
        int i = ordinal() + (forward ? 1 : -1);
        if (i < 0) i = values.length - 1;
        if (i >= values.length) i = 0;
        return values[i];
    }

    @Override public DodgeMode fromString(String value) {
        for (DodgeMode m : values()) {
            if (m.id.equalsIgnoreCase(value)) return m;
        }
        return PRIORITY;
    }
}
