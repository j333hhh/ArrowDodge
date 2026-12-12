package com.arrowdodge.config;

import fi.dy.masa.malilib.config.IConfigOptionListEntry;
import fi.dy.masa.malilib.util.StringUtils;

/** 可反弹投掷物的应对方式 */
public enum ReflectMode implements IConfigOptionListEntry {
    DODGE("dodge", "arrow-dodge.value.reflect.dodge"),
    REFLECT("reflect", "arrow-dodge.value.reflect.reflect"),
    BOTH("both", "arrow-dodge.value.reflect.both"),
    OFF("off", "arrow-dodge.value.reflect.off");

    private final String name;
    private final String translationKey;

    ReflectMode(String name, String translationKey) {
        this.name = name;
        this.translationKey = translationKey;
    }

    public boolean allowDodge() {
        return this == DODGE || this == BOTH;
    }

    public boolean allowReflect() {
        return this == REFLECT || this == BOTH;
    }

    @Override
    public String getStringValue() {
        return name;
    }

    @Override
    public String getDisplayName() {
        return StringUtils.translate(translationKey);
    }

    @Override
    public IConfigOptionListEntry cycle(boolean forward) {
        ReflectMode[] values = values();
        int i = ordinal() + (forward ? 1 : -1);
        if (i < 0) i = values.length - 1;
        if (i >= values.length) i = 0;
        return values[i];
    }

    @Override
    public IConfigOptionListEntry fromString(String value) {
        for (ReflectMode m : values()) {
            if (m.name.equalsIgnoreCase(value)) return m;
        }
        return DODGE;
    }
}
