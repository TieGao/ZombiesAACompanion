package io.github.zombiesaa.companion.container;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Reflection adapter for Better StressBots 2.0.2's public
 * {@code FakePlayerFactory.create(String, Location, Logger)} API.
 *
 * <p>No compile-time dependency: the server may run without the container, and
 * the companion plugin must still enable normally. All findings are from the
 * 26.4 build; a failed reflective call leaves the plugin in "container
 * unavailable" state and does not affect normal ZombiesAA games.</p>
 */
public final class BetterStressBotsContainer implements CompanionContainer {
    private static final String PLUGIN_NAME = "BetterStresstestbots";
    private static final String FACTORY_CLASS =
            "me.micahcode.betterStresstestbots.nms.FakePlayerFactory";

    private final Plugin owner;
    private final Logger logger;

    public BetterStressBotsContainer(final Plugin owner) {
        this.owner = owner;
        this.logger = owner.getLogger();
    }

    private Plugin containerPlugin() {
        return Bukkit.getPluginManager().getPlugin(PLUGIN_NAME);
    }

    @Override
    public String id() {
        return "better-stressbots";
    }

    @Override
    public boolean isAvailable() {
        final Plugin plugin = containerPlugin();
        if (plugin == null || !plugin.isEnabled()) {
            return false;
        }
        try {
            Class.forName(FACTORY_CLASS, false, plugin.getClass().getClassLoader());
            return true;
        } catch (final Throwable error) {
            logger.log(Level.WARNING,
                    "Better StressBots is installed but FakePlayerFactory is unavailable", error);
            return false;
        }
    }

    @Override
    public Object spawn(final String name, final Location location) {
        final Plugin plugin = containerPlugin();
        if (plugin == null || name == null || location == null || location.getWorld() == null) {
            return null;
        }
        try {
            final ClassLoader loader = plugin.getClass().getClassLoader();
            final Class<?> factory = Class.forName(FACTORY_CLASS, true, loader);
            final Method create = factory.getMethod("create", String.class, Location.class, Logger.class);
            final Object fake = create.invoke(null, name, location.clone(), logger);
            if (fake == null) {
                logger.warning("Better StressBots returned null for companion " + name);
            }
            return fake;
        } catch (final Throwable error) {
            logger.log(Level.SEVERE, "Failed to spawn companion through Better StressBots: " + name, error);
            return null;
        }
    }

    @Override
    public void remove(final Object handle) {
        if (handle == null) {
            return;
        }
        try {
            final Method remove = handle.getClass().getMethod("remove");
            remove.invoke(handle);
        } catch (final Throwable error) {
            logger.log(Level.WARNING, "Failed to remove a Better StressBots companion", error);
        }
    }

    @Override
    public Player player(final String name) {
        return name == null ? null : Bukkit.getPlayerExact(name);
    }
}
