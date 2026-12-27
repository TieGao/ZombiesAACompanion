package io.github.zombiesaa.companion.container;

import org.bukkit.Location;
import org.bukkit.entity.Player;

/** Explicit {@code container: none} mode used for read-only menu/setup testing. */
public final class NoopContainer implements CompanionContainer {
    @Override
    public String id() {
        return "none";
    }

    @Override
    public boolean isAvailable() {
        return false;
    }

    @Override
    public Object spawn(final String name, final Location location) {
        return null;
    }

    @Override
    public void remove(final Object handle) {
    }

    @Override
    public Player player(final String name) {
        return null;
    }
}
