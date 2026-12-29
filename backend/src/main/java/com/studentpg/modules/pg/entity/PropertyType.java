package com.studentpg.modules.pg.entity;

import com.fasterxml.jackson.annotation.JsonCreator;

import java.util.Locale;

public enum PropertyType {
    PG,
    ROOM,
    FLAT;

    @JsonCreator
    public static PropertyType parse(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        for (PropertyType type : values()) {
            if (type.name().equals(normalized)) {
                return type;
            }
        }
        return null;
    }
}
