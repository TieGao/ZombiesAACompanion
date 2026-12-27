package io.github.zombiesaa.companion.container;

import org.bukkit.Location;
import org.bukkit.entity.Player;

/**
 * Pluggable fake-player container. Implementations own only spawn/remove and
 * player lookup; all AI decisions stay in this plugin.
 */
public interface CompanionContainer {
    String id();

    boolean isAvailable();

    /**
     * Spawns a server player and returns an opaque handle owned by the
     * container. Returns null when the container cannot spawn.
     */
    Object spawn(final String name, final Location location);

    /** Removes one opaque handle. Safe to call twice. */
    void remove(final Object handle);

    /** Resolves the Bukkit player after spawning (may be null briefly). */
    Player player(final String name);
}
