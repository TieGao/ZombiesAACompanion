package io.github.zombiesaa.companion.model;

import java.util.Locale;

/** Per-slot three-state override of a tier default. */
public enum AbilityOverride {
    AUTO("auto", "跟随档位", "Tier default"),
    ON("on", "强制开", "Forced on"),
    OFF("off", "强制关", "Forced off");

    private final String id;
    private final String chinese;
    private final String english;

    AbilityOverride(final String id, final String chinese, final String english) {
        this.id = id;
        this.chinese = chinese;
        this.english = english;
    }

    public String id() {
        return id;
    }

    public String displayName(final boolean chinese) {
        return chinese ? this.chinese : english;
    }

    public static AbilityOverride byId(final String raw) {
        if (raw == null) {
            return null;
        }
        final String normalized = raw.trim().toLowerCase(Locale.ROOT);
        for (final AbilityOverride value : values()) {
            if (value.id.equals(normalized)) {
                return value;
            }
        }
        return null;
    }
}
