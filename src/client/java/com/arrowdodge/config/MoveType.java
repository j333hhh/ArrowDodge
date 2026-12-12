package com.arrowdodge.config;

import fi.dy.masa.malilib.config.IConfigOptionListEntry;

/** 躲避移动方式（对齐 Meteor 的 move-type） */
public enum MoveType implements IConfigOptionListEntry {
    VELOCITY("velocity", "Velocity"),
    PACKET("packet", "Packet");

    private final String id;
    private final String display;

    MoveType(String id, String display) {
        this.id = id;
        this.display = display;
    }

    @Override public String getStringValue() { return id; }
    @Override public String getDisplayName() { return display; }

    @Override
    public IConfigOptionListEntry cycle(boolean forward) {
        MoveType[] values = values();
        int i = ordinal() + (forward ? 1 : -1);
        if (i < 0) i = values.length - 1;
        if (i >= values.length) i = 0;
        return values[i];
    }

    @Override
    public MoveType fromString(String value) {
        return fromStringStatic(value);
    }

    public static MoveType fromStringStatic(String value) {
        for (MoveType t : values()) {
            if (t.id.equalsIgnoreCase(value)) return t;
        }
        return VELOCITY;
    }
}
