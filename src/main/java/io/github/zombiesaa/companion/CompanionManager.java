package io.github.zombiesaa.companion;

import io.github.zombiesaa.api.CompanionActions;
import io.github.zombiesaa.api.CompanionCommandHandler;
import io.github.zombiesaa.api.CompanionMenuProvider;
import io.github.zombiesaa.api.CompanionProvider;
import io.github.zombiesaa.api.CompanionStartRequest;
import io.github.zombiesaa.api.GameView;
import io.github.zombiesaa.api.ZombiesAAApi;
import io.github.zombiesaa.companion.brain.CompanionBrain;
import io.github.zombiesaa.companion.brain.CompanionNavigator;
import io.github.zombiesaa.companion.container.CompanionContainer;
import io.github.zombiesaa.companion.menu.CompanionMenu;
import io.github.zombiesaa.companion.model.AbilityOverride;
import io.github.zombiesaa.companion.model.CompanionAbility;
import io.github.zombiesaa.companion.model.CompanionSettings;
import io.github.zombiesaa.companion.model.CompanionSlotSettings;
import io.github.zombiesaa.companion.model.CompanionTier;
import io.github.zombiesaa.companion.session.CompanionHandle;
import io.github.zombiesaa.core.session.GamePhase;
import io.github.zombiesaa.core.session.GamePlayer;
import io.github.zombiesaa.core.session.GameSession;
import io.github.zombiesaa.i18n.LocalizedText;
import io.github.zombiesaa.i18n.TextLang;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Lifecycle, command and provider implementation for companions. */
public final class CompanionManager implements CompanionProvider, CompanionMenuProvider,
        CompanionCommandHandler {
    private final ZombiesAACompanionPlugin plugin;
    private final ZombiesAAApi api;
    private final CompanionContainer container;
    private final CompanionNavigator navigator = new CompanionNavigator();
    private final CompanionBrain brain;
    private final Map<Integer, CompanionHandle> active = new LinkedHashMap<>();
    private CompanionSettings settings;
    private CompanionMenu menu;
    private UUID currentSessionId;
    private UUID currentOwnerId;

    public CompanionManager(final ZombiesAACompanionPlugin plugin, final ZombiesAAApi api,
                            final CompanionContainer container, final CompanionSettings settings) {
        this.plugin = plugin;
        this.api = api;
        this.container = container;
        this.settings = settings;
        this.brain = new CompanionBrain(api.actions(), navigator);
    }

    public void setMenu(final CompanionMenu menu) {
        this.menu = menu;
    }

    public CompanionSettings settings() {
        return settings;
    }

    public CompanionContainer container() {
        return container;
    }

    public List<CompanionHandle> activeHandles() {
        return List.copyOf(active.values());
    }

    public CompanionHandle active(final int slot) {
        return active.get(slot);
    }

    public void reloadSettings() {
        plugin.reloadConfig();
        settings = CompanionSettings.fromConfig(plugin.getConfig());
        for (final CompanionHandle handle : active.values()) {
            final CompanionSlotSettings slot = settings.slot(handle.slot());
            if (slot != null) {
                handle.setTier(slot.tier());
                handle.setAbilities(slot.effectiveAbilities());
            }
        }
    }

    // ------------------------------------------------------------ provider

    @Override
    public List<Player> provideCompanions(final CompanionStartRequest request) {
        if (request == null || !settings.enabled() || !settings.autoJoin()
                || !settings.isMapAllowed(request.mapId())) {
            return List.of();
        }
        if (!container.isAvailable()) {
            plugin.getLogger().warning("Companion provider requested but container '"
                    + container.id() + "' is unavailable; continuing without companions");
            return List.of();
        }
        despawnAll("pre-start reset");
        currentOwnerId = request.ownerId();
        final int capacity = Math.max(0, request.maxPlayers() - request.humanPlayers().size());
        final int desired = Math.min(Math.min(settings.maxCompanions(), settings.enabledCount()), capacity);
        final List<Player> spawned = new ArrayList<>();
        int spawnedCount = 0;
        for (final CompanionSlotSettings slot : settings.slots()) {
            if (!slot.enabled() || spawnedCount >= desired) {
                continue;
            }
            final Player player = spawnSlot(slot, request.spawn(), request.ownerId());
            if (player != null) {
                spawned.add(player);
                spawnedCount++;
            }
        }
        plugin.getLogger().info("[companion] pre-start spawn: humans=" + request.humanPlayers().size()
                + " capacity=" + capacity + " desired=" + desired + " spawned=" + spawned.size());
        return List.copyOf(spawned);
    }

    private Player spawnSlot(final CompanionSlotSettings slot, final Location spawn,
                             final UUID ownerId) {
        if (slot == null || spawn == null || spawn.getWorld() == null) {
            return null;
        }
        if (active.containsKey(slot.slot())) {
            final CompanionHandle existing = active.get(slot.slot());
            final Player online = Bukkit.getPlayer(existing.uuid());
            if (online != null && online.isOnline()) {
                return online;
            }
            active.remove(slot.slot());
            container.remove(existing.containerHandle());
        }
        String name = slot.name();
        if (Bukkit.getPlayerExact(name) != null) {
            final String fallback = name + slot.slot();
            if (Bukkit.getPlayerExact(fallback) != null) {
                plugin.getLogger().warning("Companion name already online: " + name);
                return null;
            }
            name = fallback;
        }
        final Location at = spawn.clone().add((slot.slot() - 2) * 1.4, 0.0, 1.0 + slot.slot() * 0.6);
        final Object handle = container.spawn(name, at);
        if (handle == null) {
            return null;
        }
        final Player player = container.player(name);
        if (player == null || !player.isOnline()) {
            plugin.getLogger().warning("Container spawned " + name + " but Bukkit player lookup failed");
            container.remove(handle);
            return null;
        }
        player.setGravity(true);
        player.setAllowFlight(false);
        player.setFlying(false);
        player.setInvulnerable(false);
        player.setCollidable(true);
        player.setSneaking(false);
        navigator.prepare(player);
        final CompanionHandle runtime = new CompanionHandle(slot.slot(), name, player, handle,
                ownerId, slot.tier(), slot.effectiveAbilities());
        runtime.setNextDecisionAtMillis(System.currentTimeMillis() + slot.tier().reactionDelayMillis());
        active.put(slot.slot(), runtime);
        plugin.getLogger().info("[companion] spawned slot " + slot.slot() + " " + name
                + " uuid=" + player.getUniqueId() + " tier=" + slot.tier().id());
        return player;
    }

    @Override
    public void onSessionStarted(final GameView view) {
        currentSessionId = view == null ? null : view.sessionId();
        if (currentOwnerId == null && view != null) {
            for (final GamePlayer player : view.players()) {
                if (active.values().stream().noneMatch(handle -> handle.uuid().equals(player.getUuid()))) {
                    currentOwnerId = player.getUuid();
                    break;
                }
            }
        }
        for (final CompanionHandle handle : active.values()) {
            handle.setNextDecisionAtMillis(System.currentTimeMillis() + handle.tier().reactionDelayMillis());
            final Player player = Bukkit.getPlayer(handle.uuid());
            if (player != null && player.isOnline() && view != null && view.spawn() != null) {
                player.teleport(view.spawn().clone().add(
                        (handle.slot() - 2) * 1.4, 0.0, 1.0 + handle.slot() * 0.6));
            }
        }
        plugin.getLogger().info("[companion] session started " + currentSessionId
                + " with " + active.size() + " companion(s)");
    }

    @Override
    public void onSessionEnded(final UUID sessionId) {
        if (sessionId == null || currentSessionId == null || sessionId.equals(currentSessionId)) {
            despawnAll("session ended");
            // Per-session menu overrides must not leak into the next game.
            reloadSettings();
        }
    }

    // ------------------------------------------------------------ runtime

    public void tick() {
        final GameView view = api.game();
        if (!view.active()) {
            if (!active.isEmpty()) {
                despawnAll("no session");
            }
            currentSessionId = null;
            return;
        }
        if (currentSessionId == null) {
            currentSessionId = view.sessionId();
        }
        if (view.phase() != GamePhase.RUNNING) {
            for (final CompanionHandle handle : active.values()) {
            final Player player = Bukkit.getPlayer(handle.uuid());
            if (player != null) {
                if (!player.hasGravity()) {
                    player.setGravity(true);
                }
                if (player.isFlying()) {
                    player.setFlying(false);
                }
                api.actions().setSneaking(player, false);
                navigator.brake(player);
            }
            }
            return;
        }
        final long now = System.currentTimeMillis();
        final List<Integer> dead = new ArrayList<>();
        for (final CompanionHandle handle : active.values()) {
            final Player player = Bukkit.getPlayer(handle.uuid());
            if (player == null || !player.isOnline()) {
                dead.add(handle.slot());
                continue;
            }
            if (!player.hasGravity()) {
                player.setGravity(true);
            }
            if (player.isFlying()) {
                player.setFlying(false);
            }
            if (player.getNoDamageTicks() > 0) {
                // Let vanilla knockback move the fake player; do not overwrite
                // its position while the damage cooldown is active.
                navigator.pause(player);
            } else {
                navigator.tick(player);
            }
            final GamePlayer gp = view.player(handle.uuid());
            if (gp == null) {
                continue;
            }
            if (gp.isDowned() && !gp.isDead()) {
                if (handle.downedSinceMillis() == 0L) {
                    handle.setDownedSinceMillis(now);
                }
            } else {
                handle.setDownedSinceMillis(0L);
            }
            if (now < handle.nextDecisionAtMillis()) {
                continue;
            }
            handle.setNextDecisionAtMillis(now + Math.max(50L, handle.tier().decisionIntervalTicks() * 50L));
            try {
                brain.tick(handle, player, gp, view, now);
            } catch (final RuntimeException error) {
                plugin.getLogger().warning("[companion] brain error for " + handle.name()
                        + ": " + error.getMessage());
            }
        }
        for (final Integer slot : dead) {
            final CompanionHandle handle = active.remove(slot);
            if (handle != null) {
                plugin.getLogger().warning("[companion] " + handle.name() + " went offline; removed");
                navigator.forget(handle.uuid());
            }
        }
        autoReviveAllDownState(now, view);
    }

    /**
     * If every companion is down, a human-only team can never recover because
     * the companion plugin has no living sneak-reviver. The whole downed
     * companion group is recovered after an 8s grace window; this is an
     * explicit server-side convenience, not a combat stat change.
     */
    private void autoReviveAllDownState(final long now, final GameView view) {
        if (active.isEmpty()) {
            return;
        }
        boolean allDown = true;
        final List<CompanionHandle> candidates = new ArrayList<>();
        long oldestDownedAt = Long.MAX_VALUE;
        for (final CompanionHandle handle : active.values()) {
            final GamePlayer gp = view.player(handle.uuid());
            if (gp == null || (!gp.isDowned() && !gp.isDead())) {
                allDown = false;
                break;
            }
            if (gp.isDowned()) {
                candidates.add(handle);
                if (handle.downedSinceMillis() > 0L) {
                    oldestDownedAt = Math.min(oldestDownedAt, handle.downedSinceMillis());
                }
            }
        }
        if (!allDown || candidates.isEmpty() || oldestDownedAt == Long.MAX_VALUE
                || now - oldestDownedAt < 8_000L) {
            return;
        }
        for (final CompanionHandle candidate : candidates) {
            final Player player = Bukkit.getPlayer(candidate.uuid());
            if (player != null && api.actions().reviveCompanion(player)) {
                candidate.setDownedSinceMillis(0L);
                plugin.getLogger().info("[companion] safety revive: " + candidate.name());
            }
        }
    }

    public void despawnAll(final String reason) {
        for (final CompanionHandle handle : active.values()) {
            container.remove(handle.containerHandle());
            navigator.forget(handle.uuid());
        }
        if (!active.isEmpty()) {
            plugin.getLogger().info("[companion] despawned " + active.size() + " companion(s): " + reason);
        }
        active.clear();
        currentSessionId = null;
        currentOwnerId = null;
    }

    // ------------------------------------------------------------ menu

    @Override
    public boolean isAvailable() {
        return settings.enabled() && container.isAvailable();
    }

    @Override
    public void open(final Player viewer, final GameView view) {
        if (menu != null) {
            menu.open(viewer, view);
        }
    }

    /**
     * Menu callback: enable/disable one slot. During COUNTDOWN this also
     * spawns/adds or removes the live companion; RUNNING only allows viewing.
     */
    public boolean setSlotEnabled(final int slotNumber, final boolean enabled, final Player viewer) {
        final CompanionSlotSettings slot = settings.slot(slotNumber);
        final GameView view = api.game();
        if (slot == null) {
            return false;
        }
        if (!enabled && active.containsKey(slotNumber) && view.active()
                && view.phase() == GamePhase.RUNNING) {
            reply(viewer, "Companions can only be dismissed during preparation.",
                    "只能在准备阶段移除陪玩。");
            return false;
        }
        slot.setEnabled(enabled);
        if (enabled) {
            if (view.active() && view.phase() == GamePhase.COUNTDOWN
                    && !active.containsKey(slotNumber)) {
                if (active.size() >= settings.maxCompanions()) {
                    reply(viewer, "All companion slots are already in use.",
                            "陪玩槽位已满。");
                    return false;
                }
                final Player spawned = spawnSlot(slot, view.spawn(), currentOwnerId);
                if (spawned == null) {
                    slot.setEnabled(false);
                    reply(viewer, "Could not spawn a companion (container unavailable).",
                            "无法生成陪玩（容器不可用）。");
                    return false;
                }
                api.actions().joinCurrentSession(spawned);
            }
        } else {
            final CompanionHandle handle = active.remove(slotNumber);
            if (handle != null) {
                final Player player = Bukkit.getPlayer(handle.uuid());
                if (player != null) {
                    api.actions().removeFromCurrentSession(player);
                }
                container.remove(handle.containerHandle());
                navigator.forget(handle.uuid());
            }
        }
        syncSlot(slotNumber);
        return true;
    }

    public void syncSlot(final int slotNumber) {
        final CompanionSlotSettings slot = settings.slot(slotNumber);
        final CompanionHandle handle = active.get(slotNumber);
        if (slot != null && handle != null) {
            handle.setTier(slot.tier());
            handle.setAbilities(slot.effectiveAbilities());
        }
    }

    // ------------------------------------------------------------ commands

    @Override
    public boolean handle(final CommandSender sender, final String[] args) {
        final int offset = args.length > 0 && args[0].equalsIgnoreCase("companion") ? 1 : 0;
        final String sub = args.length > offset ? args[offset].toLowerCase(Locale.ROOT) : "status";
        final GamePhase phase = api.game().phase();
        if (phase == GamePhase.RUNNING && !sub.equals("status") && !sub.equals("reload")) {
            reply(sender, "Companion settings are locked while the game is running.",
                    "对局进行中，陪玩设置已锁定。");
            return true;
        }
        switch (sub) {
            case "status" -> status(sender);
            case "enable", "disable" -> {
                if (args.length <= offset + 1) {
                    usage(sender, sub);
                    return true;
                }
                final int slot = parseSlot(args[offset + 1]);
                if (slot < 0) {
                    reply(sender, "Slot must be 1..3.", "槽位必须是 1..3。");
                    return true;
                }
                setSlotEnabled(slot, sub.equals("enable"), sender instanceof Player player ? player : null);
                replyf(sender, "Companion slot {0} is now {1}.", "陪玩 {0} 号已{1}。",
                        slot, sub.equals("enable") ? "enabled/启用" : "disabled/关闭");
            }
            case "tier" -> {
                if (args.length <= offset + 2) {
                    usage(sender, sub);
                    return true;
                }
                final int slot = parseSlot(args[offset + 1]);
                final CompanionTier tier = CompanionTier.byId(args[offset + 2]);
                if (slot < 0 || tier == null) {
                    reply(sender, "Usage: tier <1-3> <low|mid|high|extreme>",
                            "用法：tier <1-3> <low|mid|high|extreme>");
                    return true;
                }
                settings.slot(slot).setTier(tier);
                syncSlot(slot);
                replyf(sender, "Companion {0} tier -> {1}.", "陪玩 {0} 号档位 -> {1}。",
                        slot, tier.displayName(TextLang.isChinese(LocalizedText.lang(sender))));
            }
            case "ability" -> {
                if (args.length <= offset + 3) {
                    usage(sender, sub);
                    return true;
                }
                final int slot = parseSlot(args[offset + 1]);
                final CompanionAbility ability = CompanionAbility.byId(args[offset + 2]);
                final AbilityOverride override = AbilityOverride.byId(args[offset + 3]);
                if (slot < 0 || ability == null || override == null) {
                    reply(sender, "Usage: ability <1-3> <abilityId> <auto|on|off>",
                            "用法：ability <1-3> <能力id> <auto|on|off>");
                    return true;
                }
                settings.slot(slot).setOverride(ability, override);
                syncSlot(slot);
                replyf(sender, "Companion {0} ability {1} -> {2}.",
                        "陪玩 {0} 号能力 {1} -> {2}。",
                        slot, ability.id(), override.id());
            }
            case "reset" -> {
                final int slot = args.length > offset + 1 ? parseSlot(args[offset + 1]) : -1;
                if (slot < 0) {
                    reply(sender, "Usage: reset <1-3>", "用法：reset <1-3>");
                    return true;
                }
                settings.resetSlot(slot);
                syncSlot(slot);
                replyf(sender, "Companion {0} abilities reset to tier defaults.",
                        "陪玩 {0} 号能力已恢复档位默认。", slot);
            }
            case "summon", "dismiss" -> {
                if (!sender.hasPermission("zombies.companion.admin")) {
                    reply(sender, "You do not have permission.", "你没有权限。");
                    return true;
                }
                final int slot = args.length > offset + 1 ? parseSlot(args[offset + 1]) : -1;
                if (slot < 0) {
                    reply(sender, "Usage: summon|dismiss <1-3>", "用法：summon|dismiss <1-3>");
                    return true;
                }
                setSlotEnabled(slot, sub.equals("summon"), sender instanceof Player player ? player : null);
                replyf(sender, "Companion {0} {1}.", "陪玩 {0} 号已{1}。", slot, sub);
            }
            case "reload" -> {
                if (!sender.hasPermission("zombies.companion.admin")) {
                    reply(sender, "You do not have permission.", "你没有权限。");
                    return true;
                }
                reloadSettings();
                reply(sender, "Companion configuration reloaded.", "陪玩配置已重载。");
            }
            case "shop" -> {
                final int slot = args.length > offset + 1 ? parseSlot(args[offset + 1]) : -1;
                final String what = args.length > offset + 2
                        ? args[offset + 2].toLowerCase(Locale.ROOT) : "";
                final CompanionHandle handle = slot < 0 ? null : active.get(slot);
                final Player player = handle == null ? null : Bukkit.getPlayer(handle.uuid());
                if (player == null) {
                    reply(sender, "That companion is not spawned.", "该陪玩尚未生成。");
                    return true;
                }
                final boolean done = switch (what) {
                    case "armor" -> api.actions().buyArmor(player);
                    case "rifle" -> api.actions().buyWeapon(player, "rifle");
                    case "shotgun" -> api.actions().buyWeapon(player, "shotgun");
                    case "refill" -> api.actions().refillAmmo(player);
                    default -> false;
                };
                reply(sender, done ? "Shop action sent." : "Shop action failed.",
                        done ? "已发送商店动作。" : "商店动作失败。");
            }
            default -> status(sender);
        }
        return true;
    }

    /** Alias used by the plugin command wiring / tests. */
    public boolean handleCommand(final CommandSender sender, final String[] args) {
        return handle(sender, args);
    }

    private void status(final CommandSender sender) {
        final boolean zh = TextLang.isChinese(LocalizedText.lang(sender));
        replyf(sender, "AI companions (extension={0}, slots {1}/3, container={2} available={3})",
                "AI 陪玩（扩展={0}，已启用 {1}/3 槽，容器={2} 可用={3}）",
                settings.enabled() ? "on/开" : "off/关",
                settings.enabledCount(), container.id(), container.isAvailable());
        for (final CompanionSlotSettings slot : settings.slots()) {
            final CompanionHandle handle = active.get(slot.slot());
            replyf(sender, " #{0} {1} tier={2} abilities={3}/{4} live={5}",
                    " #{0} {1} 档位={2} 能力={3}/{4} 场上={5}",
                    slot.slot(), slot.name(), slot.tier().id(),
                    slot.effectiveAbilities().size(), CompanionAbility.values().length,
                    handle == null ? "no/否" : handle.lastAction());
        }
    }

    private void usage(final CommandSender sender, final String sub) {
        reply(sender, "Usage: /zcompanion " + sub + " ...", "用法：/zcompanion " + sub + " ...");
    }

    private static int parseSlot(final String raw) {
        try {
            final int value = Integer.parseInt(raw);
            return value >= 1 && value <= 3 ? value : -1;
        } catch (final NumberFormatException error) {
            return -1;
        }
    }

    private void reply(final CommandSender sender, final String en, final String zh) {
        sender.sendMessage(Component.text(TextLang.pick(LocalizedText.lang(sender), en, zh),
                NamedTextColor.GRAY));
    }

    private void replyf(final CommandSender sender, final String en, final String zh,
                        final Object... args) {
        sender.sendMessage(Component.text(TextLang.fmt(LocalizedText.lang(sender), en, zh, args),
                NamedTextColor.GRAY));
    }

    @Override
    public List<String> tabComplete(final CommandSender sender, final String[] args) {
        final int offset = args.length > 0 && args[0].equalsIgnoreCase("companion") ? 1 : 0;
        if (args.length == offset + 1) {
            return filter(List.of("status", "enable", "disable", "tier", "ability", "reset",
                    "summon", "dismiss", "reload"), args[offset]);
        }
        if (args.length == offset + 2 && List.of("enable", "disable", "tier", "ability", "reset",
                "summon", "dismiss").contains(args[offset].toLowerCase(Locale.ROOT))) {
            return filter(List.of("1", "2", "3"), args[offset + 1]);
        }
        if (args.length == offset + 3 && args[offset].equalsIgnoreCase("tier")) {
            return filter(List.of("low", "mid", "high", "extreme"), args[offset + 2]);
        }
        if (args.length == offset + 3 && args[offset].equalsIgnoreCase("ability")) {
            return filter(java.util.Arrays.stream(CompanionAbility.values())
                    .map(CompanionAbility::id).toList(), args[offset + 2]);
        }
        if (args.length == offset + 4 && args[offset].equalsIgnoreCase("ability")) {
            return filter(List.of("auto", "on", "off"), args[offset + 3]);
        }
        return List.of();
    }

    private static List<String> filter(final List<String> values, final String prefix) {
        return values.stream().filter(value -> value.toLowerCase(Locale.ROOT)
                .startsWith(prefix.toLowerCase(Locale.ROOT))).toList();
    }
}
