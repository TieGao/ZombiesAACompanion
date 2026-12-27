package io.github.zombiesaa.companion;

import io.github.zombiesaa.api.ZombiesAAApi;
import io.github.zombiesaa.bootstrap.ZombiesAAPlugin;
import io.github.zombiesaa.companion.container.BetterStressBotsContainer;
import io.github.zombiesaa.companion.container.CompanionContainer;
import io.github.zombiesaa.companion.container.NoopContainer;
import io.github.zombiesaa.companion.menu.CompanionDebugGui;
import io.github.zombiesaa.companion.menu.CompanionMenu;
import io.github.zombiesaa.companion.model.CompanionSettings;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Optional companion extension. The main ZombiesAA plugin contains no AI; this
 * plugin owns model, menu, commands, container adapter and the per-tick brain.
 */
public final class ZombiesAACompanionPlugin extends JavaPlugin {
    private CompanionSettings settings;
    private CompanionManager manager;
    private CompanionMenu menu;
    private CompanionDebugGui debugGui;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        final Plugin main = getServer().getPluginManager().getPlugin("ZombiesAA");
        if (!(main instanceof ZombiesAAPlugin zombiesAA)) {
            getLogger().severe("ZombiesAA is missing; disabling companion extension");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        final ZombiesAAApi api = zombiesAA.getApi();
        if (api == null) {
            getLogger().severe("ZombiesAA API is unavailable; disabling companion extension");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        settings = CompanionSettings.fromConfig(getConfig());
        final CompanionContainer container = "none".equalsIgnoreCase(settings.container())
                ? new NoopContainer() : new BetterStressBotsContainer(this);
        if (!settings.enabled()) {
            getLogger().info("Companion extension is disabled in config.yml");
        } else if (!container.isAvailable()) {
            getLogger().warning("Companion extension enabled but Better StressBots is not available; "
                    + "menus stay read-only and no companions will spawn.");
        }
        manager = new CompanionManager(this, api, container, settings);
        menu = new CompanionMenu(manager);
        debugGui = new CompanionDebugGui(manager, zombiesAA);
        manager.setMenu(menu);
        manager.setDebugGui(debugGui);
        api.registerCompanionProvider(manager);
        api.registerCompanionMenu(menu);
        api.registerCompanionCommand(manager);
        getServer().getPluginManager().registerEvents(menu, this);
        getServer().getPluginManager().registerEvents(debugGui, this);
        getServer().getPluginManager().registerEvents(manager, this);
        getServer().getScheduler().runTaskTimer(this, manager::tick, 1L, 1L);

        final PluginCommand command = getCommand("zcompanion");
        if (command != null) {
            command.setExecutor((sender, cmd, label, args) -> manager.handleCommand(sender, args));
            command.setTabCompleter((sender, cmd, alias, args) -> manager.tabComplete(sender, args));
        }
        final PluginCommand zcgui = getCommand("zcgui");
        if (zcgui != null) {
            zcgui.setExecutor((sender, cmd, label, args) -> debugGui.open(sender, args.length > 0 ? args[0] : null));
            zcgui.setTabCompleter((sender, cmd, alias, args) -> args.length == 1
                    ? debugGui.tabCompleteTargets(args[0]) : java.util.List.of());
        }
        getLogger().info("ZombiesAACompanion enabled; container=" + container.id()
                + " available=" + container.isAvailable());
    }

    @Override
    public void onDisable() {
        if (manager != null) {
            manager.despawnAll("plugin disable");
        }
        getLogger().info("ZombiesAACompanion disabled");
    }

    public CompanionManager manager() {
        return manager;
    }
}
