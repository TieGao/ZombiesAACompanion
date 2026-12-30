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
import io.github.zombiesaa.companion.menu.CompanionDebugGui;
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
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Lifecycle, command and provider implementation for companions. */
public final class CompanionManager implements CompanionProvider, CompanionMenuProvider,
        CompanionCommandHandler, Listener {
    private final ZombiesAACompanionPlugin plugin;
    private final ZombiesAAApi api;
    private final CompanionContainer container;
    private final CompanionNavigator navigator = new CompanionNavigator();
    private final CompanionBrain brain;
    private final Map<Integer, CompanionHandle> active = new LinkedHashMap<>();
    private CompanionSettings settings;
    private CompanionMenu menu;
    private CompanionDebugGui debugGui;
    private boolean closedMenusForRunning = false;
    private UUID currentSessionId;
    private UUID currentOwnerId;
    private final List<Integer> sessionSkinOrder = new ArrayList<>();
    private final Map<CompanionTier, List<String>> sessionTierNameOrders =
            new java.util.EnumMap<>(CompanionTier.class);
    private long lastPrefixSyncAtMillis;

    public CompanionManager(final ZombiesAACompanionPlugin plugin, final ZombiesAAApi api,
                            final CompanionContainer container, final CompanionSettings settings) {
        this.plugin = plugin;
        this.api = api;
        this.container = container;
        this.settings = settings;
        this.brain = new CompanionBrain(api.actions(), navigator);
        this.brain.setSpeedrunMode(settings.speedrunMode());
    }

    public void syncSpeedrunMode() {
        brain.setSpeedrunMode(settings.speedrunMode());
    }

    public void setMenu(final CompanionMenu menu) {
        this.menu = menu;
    }

    public void setDebugGui(final CompanionDebugGui debugGui) {
        this.debugGui = debugGui;
    }

    public ZombiesAACompanionPlugin plugin() {
        return plugin;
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
        brain.setSpeedrunMode(settings.speedrunMode());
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
        final List<Player> spawned = new ArrayList<>();
        final List<String> requestedNames = request.requestedCompanionNames();
        if (request.explicitCompanionRestore()) {
            // /zb continue explicit restore: spawn ONLY the exact saved companions (if 0 saved, return empty!)
            if (requestedNames == null || requestedNames.isEmpty()) {
                plugin.getLogger().info("[companion] continue restore: 0 saved companions -> skipping spawn");
                return List.of();
            }
            final int desired = Math.min(Math.min(settings.maxCompanions(), requestedNames.size()), capacity);
            final java.util.Set<Integer> usedSlots = new java.util.HashSet<>();
            int spawnedCount = 0;
            for (final String reqName : requestedNames) {
                if (spawnedCount >= desired) {
                    break;
                }
                final CompanionTier recognizedTier = CompanionTier.tierForKnownName(reqName);
                CompanionSlotSettings matchedSlot = null;
                for (final CompanionSlotSettings slot : settings.slots()) {
                    if (!usedSlots.contains(slot.slot()) && slot.name().equalsIgnoreCase(reqName)) {
                        matchedSlot = slot;
                        break;
                    }
                }
                if (matchedSlot == null && recognizedTier != null) {
                    // Match an unused slot with the same tier first, otherwise reuse any unused slot and restore its tier
                    for (final CompanionSlotSettings slot : settings.slots()) {
                        if (!usedSlots.contains(slot.slot()) && slot.tier() == recognizedTier) {
                            matchedSlot = slot;
                            break;
                        }
                    }
                    if (matchedSlot == null) {
                        for (final CompanionSlotSettings slot : settings.slots()) {
                            if (!usedSlots.contains(slot.slot())) {
                                matchedSlot = slot;
                                break;
                            }
                        }
                    }
                }
                if (matchedSlot == null && reqName != null
                        && (reqName.equalsIgnoreCase("AICompanion")
                        || reqName.equalsIgnoreCase("AICompanion2")
                        || reqName.equalsIgnoreCase("AICompanion3"))) {
                    final int legacySlotNum = reqName.endsWith("3") ? 3 : (reqName.endsWith("2") ? 2 : 1);
                    final CompanionSlotSettings candidate = settings.slot(legacySlotNum);
                    if (candidate != null && !usedSlots.contains(candidate.slot())) {
                        matchedSlot = candidate;
                    }
                }
                if (matchedSlot == null) {
                    continue; // Never invent extra companions for unrecognized names (e.g. offline humans)
                }
                usedSlots.add(matchedSlot.slot());
                matchedSlot.setEnabled(true);
                if (recognizedTier != null) {
                    matchedSlot.setTier(recognizedTier);
                }
                final Player player = spawnSlot(matchedSlot, request.spawn(), request.ownerId(), reqName);
                if (player != null) {
                    spawned.add(player);
                    spawnedCount++;
                }
            }
            plugin.getLogger().info("[companion] continue restore spawn: humans=" + request.humanPlayers().size()
                    + " requested=" + requestedNames.size() + " spawned=" + spawned.size());
            return List.copyOf(spawned);
        }
        final int desired = Math.min(Math.min(settings.maxCompanions(), settings.enabledCount()), capacity);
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
        return spawnSlot(slot, spawn, ownerId, null);
    }

    private Player spawnSlot(final CompanionSlotSettings slot, final Location spawn,
                             final UUID ownerId, final String explicitName) {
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
        String name = (explicitName != null && !explicitName.isBlank())
                ? explicitName.trim()
                : resolveTierName(slot.slot(), slot.tier());
        slot.setName(name);
        if (Bukkit.getPlayerExact(name) != null) {
            final String fallback = name + slot.slot();
            if (Bukkit.getPlayerExact(fallback) != null) {
                plugin.getLogger().warning("Companion name already online: " + name);
                return null;
            }
            name = fallback;
            slot.setName(name);
        }
        final Location at = spawn.clone().add((slot.slot() - 2) * 2.2, 0.0, 1.2 + (slot.slot() % 2) * 1.2);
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
        applyTierSkin(player, slot.slot(), slot.tier());
        final Player refOwner = ownerId != null ? Bukkit.getPlayer(ownerId) : null;
        navigator.syncLocale(player, refOwner);
        final CompanionHandle runtime = new CompanionHandle(slot.slot(), name, player, handle,
                ownerId, slot.tier(), slot.effectiveAbilities());
        runtime.setNextDecisionAtMillis(System.currentTimeMillis() + slot.tier().reactionDelayMillis());
        active.put(slot.slot(), runtime);
        applyCompanionPrefix(player, slot.tier());
        plugin.getLogger().info("[companion] spawned slot " + slot.slot() + " " + name
                + " uuid=" + player.getUniqueId() + " tier=" + slot.tier().id());
        return player;
    }

    private String resolveTierName(final int slot, final CompanionTier tier) {
        final CompanionTier effectiveTier = tier == null ? CompanionTier.EXTREME : tier;
        final List<String> pool = effectiveTier.namePool();
        if (!effectiveTier.shuffleNames()) {
            // EXTREME (Alpha/Beta/Gamma) & HIGH (Veteran/Vanguard/Striker) strictly follow slot #1..#3
            return pool.get(Math.floorMod(slot - 1, pool.size()));
        }
        // MID (Challenger/Contender/Hunter) & LOW (Rookie/Beginner/Newbie) use a shuffled non-repeating order
        if (active.isEmpty()) {
            sessionTierNameOrders.clear();
        }
        final List<String> order = sessionTierNameOrders.computeIfAbsent(effectiveTier, t -> {
            final List<String> copy = new ArrayList<>(t.namePool());
            java.util.Collections.shuffle(copy, java.util.concurrent.ThreadLocalRandom.current());
            return copy;
        });
        final int startIdx = Math.floorMod(slot - 1, order.size());
        for (int offset = 0; offset < order.size(); offset++) {
            final String candidate = order.get((startIdx + offset) % order.size());
            if (Bukkit.getPlayerExact(candidate) == null) {
                return candidate;
            }
        }
        return order.get(startIdx);
    }

    private void applyTierSkin(final Player player, final int slot, final CompanionTier tier) {
        if (player == null || !player.isOnline()) {
            return;
        }
        if (tier == CompanionTier.EXTREME) {
            navigator.applyCompanionSkin(player, pickNonRepeatingSkinIndex(slot));
        } else {
            navigator.applyClassicSteveSkin(player);
        }
    }

    private int pickNonRepeatingSkinIndex(final int slot) {
        final int count = Math.max(1, navigator.companionSkinCount());
        if (active.isEmpty() || sessionSkinOrder.size() != count) {
            sessionSkinOrder.clear();
            for (int i = 0; i < count; i++) {
                sessionSkinOrder.add(i);
            }
            java.util.Collections.shuffle(sessionSkinOrder, java.util.concurrent.ThreadLocalRandom.current());
        }
        return sessionSkinOrder.get(Math.floorMod(slot - 1, sessionSkinOrder.size()));
    }

    @Override
    public void onSessionStarted(final GameView view) {
        brain.resetSessionState();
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
                        (handle.slot() - 2) * 2.2, 0.0, 1.2 + (handle.slot() % 2) * 1.2));
                player.setAllowFlight(false);
                player.setFlying(false);
                player.setGravity(true);
                player.setInvulnerable(false);
                navigator.prepare(player);
                applyCompanionPrefix(player, handle.tier());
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

    @Override
    public boolean isCompanion(final UUID uuid) {
        if (uuid == null) {
            return false;
        }
        for (final CompanionHandle handle : active.values()) {
            if (uuid.equals(handle.uuid())) {
                return true;
            }
        }
        return false;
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
            closedMenusForRunning = false;
            final long prepNow = System.currentTimeMillis();
            syncCompanionTabNames(view);
            if (prepNow - lastPrefixSyncAtMillis >= 1_000L) {
                lastPrefixSyncAtMillis = prepNow;
                syncAllCompanionPrefixes();
            }
            for (final CompanionHandle handle : active.values()) {
                final Player player = Bukkit.getPlayer(handle.uuid());
                if (player != null) {
                    if (!player.hasGravity()) {
                        player.setGravity(true);
                    }
                    if (player.getAllowFlight()) {
                        player.setAllowFlight(false);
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
        if (!closedMenusForRunning) {
            closedMenusForRunning = true;
            if (menu != null) {
                menu.closeAllMenus();
            }
        }
        final long now = System.currentTimeMillis();
        syncCompanionTabNames(view);
        if (now - lastPrefixSyncAtMillis >= 1_000L) {
            lastPrefixSyncAtMillis = now;
            syncAllCompanionPrefixes();
        }
        final List<Player> onlineCompanions = new ArrayList<>(active.size());
        final java.util.Set<UUID> traineeIds = new java.util.HashSet<>();
        for (final CompanionHandle handle : active.values()) {
            final Player p = Bukkit.getPlayer(handle.uuid());
            if (p != null && p.isOnline()) {
                onlineCompanions.add(p);
                if (handle.tier() == CompanionTier.LOW || handle.tier() == CompanionTier.MID) {
                    traineeIds.add(p.getUniqueId());
                }
            }
        }
        navigator.updateFrameContext(collectClosedDoorBlocks(view), onlineCompanions,
                brain.collectBlobDangerZones(view, now), traineeIds);
        brain.updateSquadContext(view, active.values(), now);

        final List<Integer> dead = new ArrayList<>();
        final Player refOwner = currentOwnerId != null ? Bukkit.getPlayer(currentOwnerId) : null;
        for (final CompanionHandle handle : active.values()) {
            final Player player = Bukkit.getPlayer(handle.uuid());
            if (player == null || !player.isOnline()) {
                dead.add(handle.slot());
                continue;
            }
            if (refOwner != null && refOwner.isOnline()) {
                navigator.syncLocale(player, refOwner);
            }
            if (!player.hasGravity()) {
                player.setGravity(true);
            }
            if (player.getAllowFlight()) {
                player.setAllowFlight(false);
            }
            if (player.isFlying()) {
                player.setFlying(false);
            }
            navigator.tick(player);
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
    }

    private java.util.Set<Long> collectClosedDoorBlocks(final GameView view) {
        if (view == null || view.map() == null || view.session() == null) {
            return java.util.Set.of();
        }
        final java.util.Set<Long> blocked = new java.util.HashSet<>();
        for (final io.github.zombiesaa.map.DoorDefinition door : view.map().doors()) {
            if (view.session().isDoorOpen(door.id())) {
                continue;
            }
            if (door.blocks() != null) {
                for (final io.github.zombiesaa.map.BlockPos pos : door.blocks()) {
                    blocked.add(io.github.zombiesaa.companion.brain.CompanionPathfinder.packKey(
                            pos.x(), pos.y(), pos.z()));
                }
            }
        }
        return blocked;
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
        brain.resetSessionState();
        currentSessionId = null;
        currentOwnerId = null;
    }

    // ------------------------------------------------------------ chat orders

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChat(final AsyncChatEvent event) {
        if (!settings.chatCommands() || active.isEmpty()) {
            return;
        }
        final String raw = PlainTextComponentSerializer.plainText().serialize(event.message());
        if (raw == null) {
            return;
        }
        final String lower = raw.trim().toLowerCase(Locale.ROOT);
        if (!lower.contains("@here") && !lower.contains("@camp")
                && !lower.contains("@s1") && !lower.contains("@follow")
                && !lower.contains("@stop") && !lower.contains("@free")) {
            return;
        }
        final Player sender = event.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> handleChatOrder(sender, lower));
    }

    private void handleChatOrder(final Player sender, final String lower) {
        final GameView view = api.game();
        if (!view.active() || view.phase() != GamePhase.RUNNING
                || !view.isParticipant(sender.getUniqueId())) {
            return;
        }
        final long now = System.currentTimeMillis();
        final Location target = sender.getLocation().clone();
        final int round = view.round();
        int affected = 0;

        if (lower.contains("@stop") || lower.contains("@free")) {
            for (final CompanionHandle handle : active.values()) {
                if (!handle.has(CompanionAbility.FOLLOW_ORDERS)) {
                    continue;
                }
                handle.clearOrder();
                handle.setFollowToggle(false);
                handle.setSaveOneRound(-1);
                affected++;
            }
            if (affected > 0) {
                reply(sender, "Companions resumed autonomous AiPlan.",
                        "陪玩已解除指令，恢复自主行动。");
            }
            return;
        }

        if (lower.contains("@here")) {
            for (final CompanionHandle handle : active.values()) {
                if (!handle.has(CompanionAbility.FOLLOW_ORDERS)) {
                    continue;
                }
                handle.setOrder("here", target, now + 15_000L, round);
                affected++;
            }
            if (affected > 0) {
                reply(sender, "Companions moving to your position (@here).",
                        "陪玩正在向你的位置集结（@here）。");
            }
        } else if (lower.contains("@camp")) {
            for (final CompanionHandle handle : active.values()) {
                if (!handle.has(CompanionAbility.FOLLOW_ORDERS)) {
                    continue;
                }
                handle.setOrder("camp", target, now + 300_000L, round);
                affected++;
            }
            if (affected > 0) {
                reply(sender, "Companions holding your area for this round (@camp).",
                        "陪玩本回合将在你的位置附近驻守（@camp）。");
            }
        } else if (lower.contains("@follow")) {
            boolean nextState = false;
            for (final CompanionHandle handle : active.values()) {
                if (!handle.has(CompanionAbility.FOLLOW_ORDERS)) {
                    continue;
                }
                nextState = !handle.followToggle();
                handle.setFollowToggle(nextState);
                handle.clearOrder();
                affected++;
            }
            if (affected > 0) {
                reply(sender, nextState ? "Companions following you." : "Companions stopped following.",
                        nextState ? "陪玩已开启跟随队长。" : "陪玩已关闭跟随，改为自主行动。");
            }
        }

        if (lower.contains("@s1")) {
            for (final CompanionHandle handle : active.values()) {
                if (!handle.has(CompanionAbility.FOLLOW_ORDERS)) {
                    continue;
                }
                handle.setSaveOneRound(round);
                affected++;
            }
            if (affected > 0) {
                reply(sender, "Companions will save the last zombie this round (@s1).",
                        "陪玩本回合将保留最后 1 只僵尸（@s1）。");
            }
        }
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
                    clearCompanionPrefix(player.getName());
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
        if (slot == null) {
            return;
        }
        final CompanionHandle handle = active.get(slotNumber);
        if (handle == null) {
            slot.setName(resolveTierName(slotNumber, slot.tier()));
            return;
        }
        final CompanionTier previousTier = handle.tier();
        handle.setTier(slot.tier());
        handle.setAbilities(slot.effectiveAbilities());
        final Player bot = Bukkit.getPlayer(handle.uuid());
        final GameView view = api.game();
        if (previousTier != slot.tier() && view != null && view.active()
                && view.phase() == GamePhase.COUNTDOWN) {
            // Respawn in place during countdown so the bot's username, prefix, and skin all match the new tier
            final Location respawnAt = (bot != null && bot.isOnline()) ? bot.getLocation().clone() : view.spawn();
            active.remove(slotNumber);
            if (bot != null) {
                clearCompanionPrefix(bot.getName());
                api.actions().removeFromCurrentSession(bot);
            }
            container.remove(handle.containerHandle());
            navigator.forget(handle.uuid());
            final Player respawned = spawnSlot(slot, respawnAt != null ? respawnAt : view.spawn(), currentOwnerId);
            if (respawned != null) {
                api.actions().joinCurrentSession(respawned);
            }
            return;
        }
        if (bot != null && bot.isOnline()) {
            applyCompanionPrefix(bot, slot.tier());
            if ((previousTier == CompanionTier.EXTREME) != (slot.tier() == CompanionTier.EXTREME)) {
                applyTierSkin(bot, slotNumber, slot.tier());
            }
        }
    }

    public void syncAllCompanionPrefixes() {
        for (final CompanionHandle handle : active.values()) {
            final Player bot = Bukkit.getPlayer(handle.uuid());
            if (bot != null && bot.isOnline()) {
                applyCompanionPrefix(bot, handle.tier());
            }
        }
    }

    /**
     * Per-tick lightweight guard: if ZombiesAA's TabNameService rewrites the bot's
     * playerListName without its tier prefix, immediately restore {@code [Tier] Name <kills>}
     * (only sends a packet when the component actually differs).
     */
    private void syncCompanionTabNames(final GameView view) {
        if (active.isEmpty()) {
            return;
        }
        final Player refOwner = currentOwnerId != null ? Bukkit.getPlayer(currentOwnerId) : null;
        final boolean zh = refOwner == null || TextLang.isChinese(LocalizedText.lang(refOwner));
        final boolean showKills = view != null && view.active() && view.phase() != GamePhase.GAME_OVER;
        for (final CompanionHandle handle : active.values()) {
            final Player bot = Bukkit.getPlayer(handle.uuid());
            if (bot == null || !bot.isOnline()) {
                continue;
            }
            final Component prefix = settings.showTierPrefix()
                    ? handle.tier().prefixComponent(zh) : Component.empty();
            final GamePlayer gp = view != null ? view.player(handle.uuid()) : null;
            Component desired = Component.empty()
                    .append(prefix)
                    .append(Component.text(bot.getName(), NamedTextColor.WHITE)
                            .decoration(net.kyori.adventure.text.format.TextDecoration.BOLD, false));
            if (showKills && gp != null) {
                desired = desired.append(Component.text(" " + gp.getKills(), NamedTextColor.GRAY)
                        .decoration(net.kyori.adventure.text.format.TextDecoration.BOLD, false));
            }
            if (!desired.equals(bot.playerListName())) {
                bot.playerListName(desired);
            }
        }
    }

    private void applyCompanionPrefix(final Player bot, final CompanionTier tier) {
        if (bot == null || tier == null) {
            return;
        }
        final Player refOwner = currentOwnerId != null ? Bukkit.getPlayer(currentOwnerId) : null;
        final boolean zh = refOwner == null || TextLang.isChinese(LocalizedText.lang(refOwner));
        final Component prefix = settings.showTierPrefix()
                ? tier.prefixComponent(zh) : Component.empty();
        final String name = bot.getName();
        // 1. Tab list display name (preserving live kill count if in an active session)
        final GameView view = api.game();
        final GamePlayer gp = view != null && view.active() ? view.player(bot.getUniqueId()) : null;
        Component tabName = Component.empty()
                .append(prefix)
                .append(Component.text(name, NamedTextColor.WHITE)
                        .decoration(net.kyori.adventure.text.format.TextDecoration.BOLD, false));
        if (gp != null && view.phase() != GamePhase.GAME_OVER) {
            tabName = tabName.append(Component.text(" " + gp.getKills(), NamedTextColor.GRAY)
                    .decoration(net.kyori.adventure.text.format.TextDecoration.BOLD, false));
        }
        if (!tabName.equals(bot.playerListName())) {
            bot.playerListName(tabName);
        }
        // 2. Overhead NameTag + Scoreboard team prefix across main scoreboard AND every player's sidebar scoreboard
        final String teamName = "zc_tier_" + tier.id();
        final java.util.Set<org.bukkit.scoreboard.Scoreboard> boards = new java.util.HashSet<>();
        if (Bukkit.getScoreboardManager() != null) {
            boards.add(Bukkit.getScoreboardManager().getMainScoreboard());
        }
        for (final Player viewer : Bukkit.getOnlinePlayers()) {
            if (viewer != null && viewer.getScoreboard() != null) {
                boards.add(viewer.getScoreboard());
            }
        }
        for (final org.bukkit.scoreboard.Scoreboard board : boards) {
            for (final CompanionTier t : CompanionTier.values()) {
                if (t == tier) {
                    continue;
                }
                final org.bukkit.scoreboard.Team other = board.getTeam("zc_tier_" + t.id());
                if (other != null && other.hasEntry(name)) {
                    other.removeEntry(name);
                }
            }
            org.bukkit.scoreboard.Team team = board.getTeam(teamName);
            if (team == null) {
                team = board.registerNewTeam(teamName);
            }
            team.prefix(prefix);
            team.color(NamedTextColor.WHITE);
            if (!team.hasEntry(name)) {
                team.addEntry(name);
            }
        }
    }

    private void clearCompanionPrefix(final String name) {
        if (name == null || name.isBlank()) {
            return;
        }
        final java.util.Set<org.bukkit.scoreboard.Scoreboard> boards = new java.util.HashSet<>();
        if (Bukkit.getScoreboardManager() != null) {
            boards.add(Bukkit.getScoreboardManager().getMainScoreboard());
        }
        for (final Player viewer : Bukkit.getOnlinePlayers()) {
            if (viewer != null && viewer.getScoreboard() != null) {
                boards.add(viewer.getScoreboard());
            }
        }
        for (final org.bukkit.scoreboard.Scoreboard board : boards) {
            for (final CompanionTier t : CompanionTier.values()) {
                final org.bukkit.scoreboard.Team team = board.getTeam("zc_tier_" + t.id());
                if (team != null && team.hasEntry(name)) {
                    team.removeEntry(name);
                }
            }
        }
    }

    // ------------------------------------------------------------ commands

    @Override
    public boolean handle(final CommandSender sender, final String[] args) {
        final int offset = args.length > 0 && args[0].equalsIgnoreCase("companion") ? 1 : 0;
        final String sub = args.length > offset ? args[offset].toLowerCase(Locale.ROOT) : "status";
        final GamePhase phase = api.game().phase();
        final boolean allowedWhileRunning = sub.equals("status")
                || sub.equals("debug")
                || sub.equals("toggle")
                || sub.equals("reload")
                || sub.equals("shop");
        if (phase == GamePhase.RUNNING && !allowedWhileRunning) {
            reply(sender, "Companion settings are locked while the game is running.",
                    "对局进行中，陪玩设置已锁定。");
            return true;
        }
        switch (sub) {
            case "status" -> status(sender);
            case "debug" -> debug(sender, args.length > offset + 1 ? parseSlot(args[offset + 1]) : -1);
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
            case "toggle" -> {
                final boolean enabled = brain.toggleStageAnnounce();
                reply(sender,
                        enabled ? "AI stage progress announcements: ON." : "AI stage progress announcements: OFF.",
                        enabled ? "AI 阶段进度播报：已开启。" : "AI 阶段进度播报：已关闭。");
            }
            case "speedrun" -> {
                settings.setSpeedrunMode(!settings.speedrunMode());
                syncSpeedrunMode();
                final boolean sr = settings.speedrunMode();
                reply(sender,
                        sr ? "AI Speedrun mode: ON (no yielding/healer, 5s last-wave full-map vision)."
                                : "AI Speedrun mode: OFF.",
                        sr ? "AI 速通模式：已开启（不让利/不推选奶妈/开局不放水/最后一波5s全图视野）。"
                                : "AI 速通模式：已关闭。");
            }
            case "gui" -> {
                if (debugGui == null) {
                    reply(sender, "Companion Debug GUI is not ready.", "陪玩调试面板尚未就绪。");
                    return true;
                }
                debugGui.open(sender, args.length > offset + 1 ? args[offset + 1] : null);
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

    private void debug(final CommandSender sender, final int filterSlot) {
        final GameView view = api.game();
        if (active.isEmpty()) {
            reply(sender, "No active companions spawned.", "当前没有已生成的 AI 陪玩。");
            return;
        }
        for (final CompanionHandle handle : active.values()) {
            if (filterSlot > 0 && handle.slot() != filterSlot) {
                continue;
            }
            final Player bot = Bukkit.getPlayer(handle.uuid());
            final GamePlayer gp = view.player(handle.uuid());
            final String pos = bot == null ? "offline"
                    : String.format(Locale.ROOT, "(%.1f, %.1f, %.1f)",
                    bot.getLocation().getX(), bot.getLocation().getY(), bot.getLocation().getZ());
            final String hp = bot == null ? "-"
                    : String.format(Locale.ROOT, "%.1f/%.1f", bot.getHealth(), bot.getMaxHealth());
            final String armor = gp == null || gp.getArmorTier() == null ? "None" : gp.getArmorTier().getDisplayName();
            final long gold = gp == null ? 0L : gp.getGold();
            final String skill;
            if (gp == null || gp.getSkill() == null) {
                skill = "无";
            } else {
                final long cdMs = gp.getSkillCooldownRemainingMillis(System.currentTimeMillis());
                final String skillName = io.github.zombiesaa.core.session.TextNames.skill(gp.getSkill(), TextLang.ZH);
                skill = cdMs > 0L
                        ? String.format(Locale.ROOT, "%s (CD %.1fs)", skillName, cdMs / 1000.0)
                        : skillName;
            }
            final String order = handle.orderType() != null ? "@" + handle.orderType()
                    : (handle.followToggle() ? "@follow" : "none");
            final StringBuilder guns = new StringBuilder();
            if (bot != null && gp != null) {
                for (int s = 0; s < 9; s++) {
                    final io.github.zombiesaa.core.content.WeaponType w =
                            api.actions().weaponOf(bot.getInventory().getItem(s));
                    if (w != null && w.isFirearm()) {
                        final io.github.zombiesaa.core.session.WeaponState st = gp.getWeapon(w);
                        if (guns.length() > 0) {
                            guns.append(", ");
                        }
                        guns.append(w.getId());
                        if (st != null) {
                            guns.append("(").append(st.getAmmoInMagazine())
                                    .append("/").append(st.getReserveAmmo()).append(")");
                        }
                    }
                }
            }
            final StringBuilder perks = new StringBuilder();
            if (gp != null) {
                for (final io.github.zombiesaa.core.content.PerkType p : gp.getPerks()) {
                    if (perks.length() > 0) {
                        perks.append(", ");
                    }
                    perks.append(io.github.zombiesaa.core.session.TextNames.perk(p, TextLang.ZH));
                    if (p.isTiered()) {
                        perks.append(" ").append(gp.getPerkTier(p)).append("/").append(p.maxTier());
                    }
                }
            }
            final String roleTag = handle.isSupportHealer() ? " [奶妈位]"
                    : (handle.isEconomyYielding() ? " [让利中]" : " [输出位]");
            sender.sendMessage(Component.text("=== Companion #" + handle.slot() + " " + handle.name()
                    + " [" + handle.tier().id() + "]" + roleTag + " ===", NamedTextColor.GOLD));
            sender.sendMessage(Component.text(" 阶段: " + handle.stage()
                    + " | 动作: " + handle.lastAction()
                    + " | 指令: " + order, NamedTextColor.YELLOW));
            sender.sendMessage(Component.text(" 坐标: " + pos + " | HP: " + hp
                    + " | 金币: " + gold + " | 护甲: " + armor, NamedTextColor.GRAY));
            sender.sendMessage(Component.text(" 武器: " + (guns.length() == 0 ? "none" : guns)
                    + " | 技能: " + skill, NamedTextColor.GRAY));
            sender.sendMessage(Component.text(" 增益(Perks): " + (perks.length() == 0 ? "无" : perks)
                    + " | 开箱意愿: " + handle.chestDesire() + "/100"
                    + " | 记忆道具: " + handle.rememberedPowerUps().size()
                    + " | 见过狂潮: " + handle.sawShoppingSpree(), NamedTextColor.GRAY));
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
            return filter(List.of("status", "debug", "gui", "toggle", "enable", "disable", "tier", "ability", "reset",
                    "summon", "dismiss", "reload"), args[offset]);
        }
        if (args.length == offset + 2 && args[offset].equalsIgnoreCase("gui") && debugGui != null) {
            return debugGui.tabCompleteTargets(args[offset + 1]);
        }
        if (args.length == offset + 2 && List.of("debug", "enable", "disable", "tier", "ability", "reset",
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
