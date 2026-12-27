package io.github.zombiesaa.companion.brain;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import io.github.zombiesaa.api.CompanionActions;
import io.github.zombiesaa.api.GameView;
import io.github.zombiesaa.companion.model.CompanionAbility;
import io.github.zombiesaa.companion.model.CompanionTier;
import io.github.zombiesaa.companion.session.CompanionHandle;
import io.github.zombiesaa.core.content.ArmorTier;
import io.github.zombiesaa.core.content.ComponentType;
import io.github.zombiesaa.core.content.PerkType;
import io.github.zombiesaa.core.content.PowerUpType;
import io.github.zombiesaa.core.content.SkillType;
import io.github.zombiesaa.core.content.WeaponFamily;
import io.github.zombiesaa.core.content.WeaponType;
import io.github.zombiesaa.core.content.ZombieKind;
import io.github.zombiesaa.core.session.GamePlayer;
import io.github.zombiesaa.core.session.WeaponState;
import io.github.zombiesaa.map.ComponentDefinition;
import io.github.zombiesaa.map.DoorDefinition;
import io.github.zombiesaa.map.RoundDefinition;
import io.github.zombiesaa.map.WaveDefinition;
import io.github.zombiesaa.map.WindowDefinition;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Fireball;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.MagmaCube;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.ShulkerBullet;
import org.bukkit.entity.Slime;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Zombie;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * One-tick decision layer for a companion. Consumes only {@link GameView} and
 * {@link CompanionActions}.
 *
 * <p>Features humanized FOV + hearing perception (no 360-degree instant snap
 * or full-map wallhack), explicit chat orders ({@code @here}, {@code @camp},
 * {@code @s1}, {@code @follow}, {@code @stop}), and an AiPlan-parity economy
 * progression (early Shotgun -> save 1500G for Roller Coaster door & Shopping
 * Spree Lucky Chest -> Iron Set -> Graduation weapons -> Ferris/Ultimate ->
 * Bumper Cars -> Diamond progression).</p>
 */
public final class CompanionBrain {
    private static final double SHOP_INTERACT_RANGE = 4.2;
    private static final double HEARING_RADIUS = 5.5;
    private static final long DOOR_ROLLER_COASTER_COST = 1_500L;
    private static final long CHEST_APPROACH_LEASE_MILLIS = 1_200L;
    private static final long POWERUP_CLAIM_LEASE_MILLIS = 1_200L;
    private static final String DOOR_ROLLER_COASTER = "door_roller_coaster";
    private static final String DOOR_FERRIS_WHEEL = "door_ferris_wheel";
    private static final String DOOR_BUMPER_CARS = "door_bumper_cars";
    private static final String DEFAULT_LUCKY_CHEST_ID = "real_lucky_chest_coaster";

    // Park Entrance late-game booth tactics (ported from client AiPlan Normal R105 clear!)
    private static final int BOOTH_START_ROUND = 40;
    private static final double BOOTH_APPROACH_X = 13.2;
    private static final double BOOTH_APPROACH_Y = 71.0;
    private static final double BOOTH_APPROACH_Z = 14.5;
    private static final double BOOTH_TRAPDOOR_X = 14.50;
    private static final double BOOTH_TRAPDOOR_Y = 72.19;
    private static final double BOOTH_TRAPDOOR_Z = 14.50;
    private static final double BOOTH_WALL_X = 15.16;
    private static final double BOOTH_LEDGE_Y = 73.00;
    private static final double BOOTH_SAFE_CORNER_Z = 15.65;
    private static final double BOOTH_GIANT_DPS_Z = 13.35;
    private static final double BOOTH_BOMB_CENTER_Z = 14.50;
    private static final double GIANT_TRAPPED_X = 16.78;
    private static final double GIANT_TRAPPED_Z = 19.09;
    private static final float BOOTH_YAW = 92.0f;
    private static final float BOOTH_PITCH = 22.0f;
    private static final float BOMB_TRAPDOOR_YAW = 90.15f;
    private static final float BOMB_TRAPDOOR_PITCH = 2.10f;
    private static final float GIANT_DPS_YAW = 359.85f;
    private static final float GIANT_DPS_PITCH = -15.75f;
    private static final double PASSIVE_REVIVE_RADIUS = 2.9;

    // Parity constants from ThreatUtils / SmartHandler / GiantWarningSequence
    private static final long GIANT_WARNING_LEAD_MILLIS = 9_000L;
    private static final long GIANT_WARNING_GRACE_MILLIS = 2_000L;
    private static final long HUNT_COMMIT_MILLIS = 5_000L;
    private static final double LIGHTNING_RANGE = 28.0;
    private static final double LIGHTNING_CHAIN_RADIUS = 10.0;
    private static final int LIGHTNING_MAX_TARGETS = 50;
    private static final double LIGHTNING_MIN_SCORE = 100.0;
    private static final UUID COFFEE_TNT_PROFILE_ID = UUID.fromString("58325366-6cb6-410c-b8cc-3a09e0e267dc");
    private static final String COFFEE_TNT_TEXTURE =
            "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvZDUzYzFlODdlNTM3ZjFhYjI3NzRkZGFmYjgzNDM5YjMzNmY0YTc3N2I0N2FkODJiY2IzMGQ1ZmNiZGY5YmMifX19";
    private static final String PLANKTON_HELMET_TEXTURE =
            "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvODgzMTYyZWQxNTI2YjJmNjIzNDdlZmI0Mzc0OGRkNGQ4NmRlYzhiYWE2ZWZhOTg2ODc4ZTg3ZDJlMmM2In19fQ==";
    private static final String BOB_OMB_TEXTURE =
            "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvZjU3Y2JmYTg2NTVhYzlhYzBlNzM4NDliYjk3ZDhhZWMwZWYzM2M0ZGRkNDMyOWMwNTg3Mzg1ZTRiNGJhMTBmOCJ9fX0=";
    private static final NamespacedKey CLOWN_BALL_PDC_KEY = new NamespacedKey("zombiesaa", "aa_clown_ball");

    /** Exact rounds that spawn Giants in Alien Arcadium (synced from AiPlan / aa.yml). */
    private static final Set<Integer> GIANT_ROUNDS = Set.of(
            15, 20, 22, 24, 30,
            36, 37, 38, 39, 40, 41, 42, 43, 44, 45, 47,
            50, 51, 52, 53, 54, 55, 58,
            65, 70, 75, 80, 85, 90, 95, 100
    );
    private static final double[][] DEFAULT_AA_GIANT_SPAWNS = {
            {0.5, 71.0, -9.5},
            {8.5, 72.0, 12.5},
            {0.5, 72.0, 12.5}
    };
    private static final double GIANT_SAFE_ANCHOR_X = -4.5;
    private static final double GIANT_SAFE_ANCHOR_Y = 71.0;
    private static final double GIANT_SAFE_ANCHOR_Z = 24.5;

    private static final class LuckyChestLock {
        private UUID ownerUuid;
        private String ownerName;
        private final long openedAtMillis;
        private long expiresAtMillis;
        private boolean revealed;

        private LuckyChestLock(final UUID ownerUuid, final String ownerName,
                               final long openedAtMillis, final long expiresAtMillis) {
            this.ownerUuid = ownerUuid;
            this.ownerName = ownerName;
            this.openedAtMillis = openedAtMillis;
            this.expiresAtMillis = expiresAtMillis;
        }
    }

    private static final class BotReservation {
        private UUID botId;
        private double distanceSq;
        private long untilMillis;

        private BotReservation(final UUID botId, final double distanceSq, final long untilMillis) {
            this.botId = botId;
            this.distanceSq = distanceSq;
            this.untilMillis = untilMillis;
        }
    }

    private final CompanionActions actions;
    private final CompanionNavigator navigator;
    private final Map<String, LuckyChestLock> luckyChestLocks = new HashMap<>();
    private final Map<String, BotReservation> chestApproachReservations = new HashMap<>();
    private final Map<UUID, BotReservation> powerUpReservations = new HashMap<>();
    private final Map<UUID, UUID> activeReviversByTarget = new HashMap<>();
    private UUID trackedSessionId;
    private UUID doorFundCarrierUuid;
    private String doorFundCarrierName;
    private int trackedWaveRound = -1;
    private long roundStartedAtMillis;
    private long allRemainingSpawnedSinceMillis;
    private boolean stageAnnounceEnabled = false;

    public CompanionBrain(final CompanionActions actions, final CompanionNavigator navigator) {
        this.actions = actions;
        this.navigator = navigator;
    }

    public boolean isStageAnnounceEnabled() {
        return stageAnnounceEnabled;
    }

    public boolean toggleStageAnnounce() {
        stageAnnounceEnabled = !stageAnnounceEnabled;
        return stageAnnounceEnabled;
    }

    /**
     * Builds dynamic pathfinding avoidance zones around:
     * <ol>
     *   <li>Protected Blobs (growing Slime/Magma Blobs, plus full economy Blobs during Insta-Kill)</li>
     *   <li>Alien Arcadium Giant spawn points on Giant-spawning non-booth rounds (synced from AiPlan!)</li>
     *   <li>Live Giants on non-booth rounds so A* routes &amp; kiting keep wide standoff clearance</li>
     * </ol>
     */
    public List<CompanionPathfinder.DangerZone> collectBlobDangerZones(final GameView view, final long now) {
        if (view == null || !view.active()) {
            return List.of();
        }
        final int round = view.round();
        final boolean instaKill = view.session() != null
                && view.session().isPowerUpActive(PowerUpType.INSTA_KILL, now);
        final boolean avoidGiantSpawns = shouldAvoidGiantSpawns(view, round);
        final boolean giantWarningActive = avoidGiantSpawns && isGiantWarningActive(view, round, now);
        final List<CompanionPathfinder.DangerZone> zones = new java.util.ArrayList<>();

        if (avoidGiantSpawns) {
            final double avoidRadius = giantWarningActive ? 12.5 : 11.5;
            final double penalty = giantWarningActive ? 180.0 : 120.0;
            final List<io.github.zombiesaa.map.SpawnPos> configured = view.map() != null
                    ? view.map().giantSpawnPoints() : List.of();
            if (!configured.isEmpty()) {
                for (final io.github.zombiesaa.map.SpawnPos sp : configured) {
                    zones.add(new CompanionPathfinder.DangerZone(
                            sp.x(), sp.y(), sp.z(), avoidRadius, penalty));
                }
            } else if (view.mapId() == null || "aa".equalsIgnoreCase(view.mapId())) {
                for (final double[] sp : DEFAULT_AA_GIANT_SPAWNS) {
                    zones.add(new CompanionPathfinder.DangerZone(
                            sp[0], sp[1], sp[2], avoidRadius, penalty));
                }
            }
        }

        // Feed thrown Coffee TNT bombs into DangerZones (radius 5.0m, high penalty).
        if (view.world() != null) {
            for (final Item item : view.world().getEntitiesByClass(Item.class)) {
                if (item != null && item.isValid() && !item.isDead() && isCoffeeTntBomb(item)) {
                    final Location loc = item.getLocation();
                    zones.add(new CompanionPathfinder.DangerZone(
                            loc.getX(), loc.getY(), loc.getZ(), 5.0, 120.0));
                }
            }
        }

        for (final LivingEntity mob : view.liveZombies()) {
            if (mob == null || !mob.isValid() || mob.isDead()) {
                continue;
            }
            if (isProtectedBlob(mob, view, instaKill)) {
                final Location loc = mob.getLocation();
                final double avoidRadius = Math.max(4.8, mob.getWidth() * 0.5 + 4.2);
                zones.add(new CompanionPathfinder.DangerZone(
                        loc.getX(), loc.getY(), loc.getZ(), avoidRadius, 90.0));
            } else if (!isBoothDefenseRound(round) && isHighThreatRetreatMob(mob)) {
                final Location loc = mob.getLocation();
                final double radius = isGiant(mob) ? 10.5
                        : (isIgnitedChargedCreeper(mob) ? 6.5 : 8.0);
                final double penalty = isGiant(mob) ? 140.0
                        : (isWorldEnder(mob) || isIgnitedChargedCreeper(mob) ? 130.0 : 115.0);
                zones.add(new CompanionPathfinder.DangerZone(
                        loc.getX(), loc.getY(), loc.getZ(), radius, penalty));
            }
        }
        return zones;
    }

    private boolean isGiantWarningActive(final GameView view, final int round, final long now) {
        if (view == null || isBoothDefenseRound(round) || roundStartedAtMillis <= 0L) {
            return false;
        }
        if (view.map() == null || view.session() == null) {
            return false;
        }
        final RoundDefinition roundDef = view.map().round(round, view.session().getDifficulty()).orElse(null);
        if (roundDef == null) {
            return false;
        }
        final long elapsed = now - roundStartedAtMillis;
        for (final WaveDefinition wave : roundDef.waves()) {
            boolean hasGiant = false;
            for (final ZombieKind kind : wave.zombies().keySet()) {
                if (isGiantKind(kind)) {
                    hasGiant = true;
                    break;
                }
            }
            if (!hasGiant) {
                continue;
            }
            final long waveAtMillis = wave.atSeconds() * 1_000L;
            if (elapsed >= waveAtMillis - GIANT_WARNING_LEAD_MILLIS
                    && elapsed <= waveAtMillis + GIANT_WARNING_GRACE_MILLIS) {
                return true;
            }
        }
        return false;
    }

    private static boolean isGiantKind(final ZombieKind kind) {
        return kind == ZombieKind.GIANT
                || kind == ZombieKind.GIANT_IRON
                || kind == ZombieKind.GIANT_DIAMOND
                || kind == ZombieKind.RAINBOW_GIANT;
    }

    private boolean shouldAvoidGiantSpawns(final GameView view, final int round) {
        if (view == null || isBoothDefenseRound(round)) {
            return false;
        }
        return GIANT_ROUNDS.contains(round);
    }

    private boolean isNearAnyGiantSpawn(final Location loc, final GameView view, final double radius) {
        if (loc == null || view == null) {
            return false;
        }
        final double rSq = radius * radius;
        final List<io.github.zombiesaa.map.SpawnPos> configured = view.map() != null
                ? view.map().giantSpawnPoints() : List.of();
        if (!configured.isEmpty()) {
            for (final io.github.zombiesaa.map.SpawnPos sp : configured) {
                final double dx = sp.x() - loc.getX();
                final double dz = sp.z() - loc.getZ();
                if (dx * dx + dz * dz <= rSq) {
                    return true;
                }
            }
            return false;
        }
        if (view.mapId() == null || "aa".equalsIgnoreCase(view.mapId())) {
            for (final double[] sp : DEFAULT_AA_GIANT_SPAWNS) {
                final double dx = sp[0] - loc.getX();
                final double dz = sp[2] - loc.getZ();
                if (dx * dx + dz * dz <= rSq) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Clears all per-session multi-AI coordination state (chest locks, reservations, funneling). */
    public void resetSessionState() {
        luckyChestLocks.clear();
        chestApproachReservations.clear();
        powerUpReservations.clear();
        activeReviversByTarget.clear();
        trackedSessionId = null;
        doorFundCarrierUuid = null;
        doorFundCarrierName = null;
        trackedWaveRound = -1;
        roundStartedAtMillis = 0L;
        allRemainingSpawnedSinceMillis = 0L;
    }

    /**
     * Refreshes squad-wide coordination state once per server tick before individual
     * companions think:
     * <ul>
     *   <li>Tracks the exact Lucky Chest opener across the whole map so non-owners never
     *       mistake another player's reward for their own or pile onto a busy chest.</li>
     *   <li>Elects the wealthiest live companion as the R4+ door-fund carrier whenever
     *       Roller Coaster is still closed and no companion has reached 1,500G yet.</li>
     *   <li>Tracks which downed teammate already has an adjacent reviver.</li>
     * </ul>
     */
    public void updateSquadContext(final GameView view, final Collection<CompanionHandle> handles,
                                   final long now) {
        if (view == null || !view.active()
                || view.phase() != io.github.zombiesaa.core.session.GamePhase.RUNNING) {
            resetSessionState();
            return;
        }
        if (view.sessionId() != null && !view.sessionId().equals(trackedSessionId)) {
            resetSessionState();
            trackedSessionId = view.sessionId();
        }
        chestApproachReservations.entrySet().removeIf(e -> now > e.getValue().untilMillis);
        powerUpReservations.entrySet().removeIf(e -> now > e.getValue().untilMillis);
        activeReviversByTarget.clear();

        // Track when all remaining zombies of the current round have spawned (server-side exact last wave!)
        final int curRound = view.round();
        if (curRound != trackedWaveRound) {
            trackedWaveRound = curRound;
            roundStartedAtMillis = now;
            allRemainingSpawnedSinceMillis = 0L;
        }
        final int remaining = view.remainingZombies();
        final int liveCount = view.liveZombies().size();
        if (remaining > 0 && liveCount >= remaining) {
            if (allRemainingSpawnedSinceMillis == 0L) {
                allRemainingSpawnedSinceMillis = now;
            }
        } else {
            allRemainingSpawnedSinceMillis = 0L;
        }

        // Keep Lucky Chest ownership lock synced from world holograms even if no bot is near it
        final ComponentDefinition coasterChest = findComponent(view, ComponentType.LUCKY_CHEST,
                DEFAULT_LUCKY_CHEST_ID);
        if (coasterChest != null && view.world() != null) {
            inspectLuckyChest(view.world(), view, coasterChest, now);
        }

        if (handles == null || handles.isEmpty()) {
            doorFundCarrierUuid = null;
            doorFundCarrierName = null;
            return;
        }

        // Record which downed players already have a companion actively sneaking right beside them
        for (final CompanionHandle handle : handles) {
            final Player bot = Bukkit.getPlayer(handle.uuid());
            final GamePlayer gp = view.player(handle.uuid());
            if (bot == null || !bot.isOnline() || gp == null || gp.isDowned() || gp.isDead()) {
                continue;
            }
            if (!bot.isSneaking()) {
                continue;
            }
            for (final GamePlayer member : view.players()) {
                if (!member.isDowned() || member.isDead() || member.getUuid().equals(bot.getUniqueId())) {
                    continue;
                }
                final Player downed = Bukkit.getPlayer(member.getUuid());
                if (downed != null && downed.isOnline() && downed.getWorld().equals(bot.getWorld())
                        && bot.getLocation().distanceSquared(downed.getLocation()) <= 3.0 * 3.0) {
                    activeReviversByTarget.putIfAbsent(member.getUuid(), bot.getUniqueId());
                }
            }
        }

        // Round >= 4 Door-Fund Yielding:
        // If Roller Coaster is still closed and NO live companion has reached 1,500G yet,
        // funnel zombie kills/hits to the richest live companion so we never miss R5-R7 Spree!
        if (view.round() < 4 || isDoorOpen(view, DOOR_ROLLER_COASTER)) {
            doorFundCarrierUuid = null;
            doorFundCarrierName = null;
            return;
        }

        int liveCompanionCount = 0;
        long maxAiGold = -1L;
        CompanionHandle bestCandidate = null;
        CompanionHandle currentCarrier = null;
        long currentCarrierGold = -1L;

        for (final CompanionHandle handle : handles) {
            final Player bot = Bukkit.getPlayer(handle.uuid());
            final GamePlayer gp = view.player(handle.uuid());
            if (bot == null || !bot.isOnline() || gp == null || gp.isDowned() || gp.isDead()) {
                continue;
            }
            liveCompanionCount++;
            final long gold = gp.getGold();
            if (gold >= DOOR_ROLLER_COASTER_COST) {
                // At least one live AI already has 1,500G to open Roller Coaster -> no yielding needed!
                doorFundCarrierUuid = null;
                doorFundCarrierName = null;
                return;
            }
            if (handle.uuid().equals(doorFundCarrierUuid)) {
                currentCarrier = handle;
                currentCarrierGold = gold;
            }
            if (gold > maxAiGold || (gold == maxAiGold && bestCandidate != null
                    && handle.slot() < bestCandidate.slot())) {
                maxAiGold = gold;
                bestCandidate = handle;
            }
        }

        if (liveCompanionCount < 2 || bestCandidate == null) {
            doorFundCarrierUuid = null;
            doorFundCarrierName = null;
            return;
        }

        // Hysteresis: keep the existing live carrier unless someone else leads by >= 100G
        if (currentCarrier != null && maxAiGold < currentCarrierGold + 100L) {
            doorFundCarrierUuid = currentCarrier.uuid();
            doorFundCarrierName = currentCarrier.name();
        } else {
            doorFundCarrierUuid = bestCandidate.uuid();
            doorFundCarrierName = bestCandidate.name();
        }
    }

    public void tick(final CompanionHandle handle, final Player bot, final GamePlayer gp,
                     final GameView view, final long now) {
        if (bot == null || !bot.isOnline() || gp == null || gp.isDowned() || gp.isDead()) {
            if (bot != null) {
                actions.setSneaking(bot, false);
                navigator.brake(bot);
            }
            if (gp != null && gp.isDowned()) {
                handle.setLastAction("downed");
            }
            return;
        }
        if (view.phase() != io.github.zombiesaa.core.session.GamePhase.RUNNING) {
            actions.setSneaking(bot, false);
            navigator.brake(bot);
            return;
        }

        handle.setLastAction("idle");
        handle.observeKills(gp.getKills(), now);
        final int round = view == null ? 0 : view.round();
        final Player squadOwner = owner(bot, view, handle.ownerId());
        final boolean shoppingSpree = view.session() != null
                && view.session().isPowerUpActive(PowerUpType.SHOPPING_SPREE, now);
        if (shoppingSpree) {
            handle.markSawShoppingSpree();
        }
        final boolean instaKill = view.session() != null
                && view.session().isPowerUpActive(PowerUpType.INSTA_KILL, now);
        final boolean coasterOpenNow = isDoorOpen(view, DOOR_ROLLER_COASTER);
        final boolean boothRound = handle.tier() == CompanionTier.EXTREME
                && isBoothDefenseRound(round)
                && (view.mapId() == null || "aa".equalsIgnoreCase(view.mapId()));
        final boolean isDoorFundCarrier = doorFundCarrierUuid != null
                && doorFundCarrierUuid.equals(bot.getUniqueId());
        final boolean yieldingForDoorFund = doorFundCarrierUuid != null && !isDoorFundCarrier;
        final boolean saveOneActive = (handle.saveOneRound() == round)
                || (shoppingSpree && !hasGraduatedLoadout(bot, gp)
                && (coasterOpenNow || gp.getGold() >= DOOR_ROLLER_COASTER_COST));
        final boolean holdFireForSaveOne = saveOneActive && view.remainingZombies() <= 1;
        final double selfHealthRatio = bot.getHealth() / Math.max(1.0, bot.getMaxHealth());

        // Passive close-range crouch revive (<= 2.9m, ReviveService radius is 3.0m):
        // Works simultaneously with booth hold, knife blocking, and shooting so EVERYONE
        // inside the late-game booth revives downed teammates instantly without leaving cover!
        final Player adjacentDowned = handle.has(CompanionAbility.REVIVE)
                ? nearestDownedWithin(bot, view, PASSIVE_REVIVE_RADIUS) : null;
        final boolean passiveReviving = adjacentDowned != null;
        if (passiveReviving) {
            actions.setSneaking(bot, true);
        }

        // Pre-check close threats (including growing Blobs!) so survival ALWAYS takes priority
        // over economy goals and R4+ door-fund yielding.
        final List<LivingEntity> immediateThreats = nearbyThreatsByEdge(bot, view, 3.6);
        final boolean corneredNow = !immediateThreats.isEmpty() && navigator.isCornered(bot);
        final boolean survivalThreatened = selfHealthRatio <= 0.60
                || immediateThreats.size() >= 2
                || (corneredNow && !immediateThreats.isEmpty())
                || hasAnyThreatWithinEdge(bot, view, 2.2);
        // Yielding AI ONLY holds fire while its own survival is NOT threatened;
        // if cornered / surrounded / hurt, break out aggressively and shoot!
        final boolean effectiveYieldHold = yieldingForDoorFund && !survivalThreatened;
        final boolean holdFire = holdFireForSaveOne || effectiveYieldHold;

        // Expire stale @here / @camp orders
        if (handle.orderType() != null) {
            if (now > handle.orderUntilMillis()
                    || ("camp".equals(handle.orderType()) && handle.orderRound() != round)) {
                handle.clearOrder();
            }
        }

        // Combat skills (Heal / Smart 10m Lightning Rod — works both open and in y=73 booth!)
        if (handle.has(CompanionAbility.COMBAT_SKILLS)) {
            tryCombatSkills(bot, gp, view, now, instaKill, boothRound, holdFireForSaveOne);
        }

        // Pre-booth-round urgent refill (e.g. R39->R40, R58->R59) during pre-round rest:
        if (handle.tier() == CompanionTier.EXTREME
                && (view.mapId() == null || "aa".equalsIgnoreCase(view.mapId()))
                && isPreRoundRest(view)
                && !boothRound
                && isBoothDefenseRound(round + 1)
                && tryUrgentRefillAtParkEntrance(handle, bot, gp, view, now, round,
                "后期休整：补充弹药", "pre-booth rest refill", "pre-booth refilled -> booth")) {
            return;
        }

        // Check if this bot is actively approaching a downed teammate (distance > PASSIVE_REVIVE_RADIUS)
        // so projectile defense does NOT freeze/slow it with Knife-Block during the approach!
        final Player reviveCandidate = handle.has(CompanionAbility.REVIVE) ? nearestDowned(bot, view) : null;
        final boolean approachingRevive = isActivelyApproachingRevive(
                handle, bot, view, reviveCandidate, now, boothRound, selfHealthRatio);
        if (approachingRevive && now < handle.blockUntilMillis()) {
            handle.setBlockUntilMillis(0L);
            actions.clearActiveItem(bot);
        }

        // ABSOLUTE HIGHEST PRIORITY on R40-R100 Booth Defense Rounds:
        // If Wave 1+ is active and the bot is NOT perched on the y=73 booth ledge yet
        // (or y=72.19 trapdoor during Da Bomb Wave 1), drop any Knife-Block and sprint-jump in!
        final double minBoothY = (isDaBombRound(round) && isDaBombWave1Phase(view, bot, round, now))
                ? 72.00 : 72.75;
        final boolean rushingIntoBooth = boothRound
                && bot.getLocation().getY() < minBoothY
                && !isPreRoundRest(view)
                && !isLastWaveSafeCleanup(view, now);
        if (rushingIntoBooth) {
            if (now < handle.blockUntilMillis()) {
                handle.setBlockUntilMillis(0L);
                actions.clearActiveItem(bot);
            }
            final LivingEntity rushTarget = selectPerceivedTarget(handle, bot, view, instaKill);
            if (rushTarget != null) {
                handle.setLastSawTargetAtMillis(now);
            }
            tickGrandmasterBoothDefense(handle, bot, gp, view, now, round,
                    rushTarget, holdFire, instaKill, selfHealthRatio, passiveReviving);
            return;
        }

        // 0. Incoming projectile defense (dodge arrows/fireballs + reflex directional Knife-Block)
        //    Never knife-block on R101 World Ender or while actively sprinting toward a downed teammate!
        final Projectile incomingProj = (round != 101 && (handle.has(CompanionAbility.DODGE)
                || handle.has(CompanionAbility.KNIFE_BLOCK)))
                ? findIncomingProjectile(bot) : null;
        if (incomingProj != null) {
            // Never dodge off the y=73 booth ledge; raise directional Knife-Block instead!
            final boolean sidestepped = !boothRound && !approachingRevive && handle.has(CompanionAbility.DODGE)
                    && navigator.dodgeProjectile(bot, incomingProj.getVelocity(), movementSpeed(handle.tier()));
            final double projDistSq = incomingProj.getLocation().distanceSquared(bot.getLocation());
            if (!approachingRevive && handle.has(CompanionAbility.KNIFE_BLOCK)
                    && ((boothRound && bot.getLocation().getY() >= 72.00)
                    || (!boothRound && (!sidestepped || projDistSq <= 8.5 * 8.5)))) {
                if (startDirectionalKnifeBlock(handle, bot, incomingProj.getLocation(), now, 380L)) {
                    if (boothRound && bot.getLocation().getY() >= 72.00) {
                        holdBoothPosition(handle, bot, view, round, false, now);
                    }
                    handle.setLastAction("block projectile");
                    return;
                }
            }
            if (sidestepped) {
                handle.setLastAction("dodge projectile");
            }
        }

        // 0b. Sustain an active directional Knife-Block window before counter-firing
        if (round != 101 && !approachingRevive && handle.has(CompanionAbility.KNIFE_BLOCK)
                && now < handle.blockUntilMillis()) {
            final LivingEntity closestMob = nearestThreatAny(bot, view, boothRound ? 12.0 : 6.5);
            if (closestMob != null) {
                if (startDirectionalKnifeBlock(handle, bot, closestMob.getEyeLocation(),
                        now, handle.blockUntilMillis() - now)) {
                    if (boothRound && bot.getLocation().getY() >= 72.00) {
                        holdBoothPosition(handle, bot, view, round, false, now);
                    } else if (!boothRound && handle.has(CompanionAbility.DODGE) && !passiveReviving) {
                        navigator.dodge(bot, nearbyThreats(bot, view, 12.0), 7.5,
                                movementSpeed(handle.tier()) * 0.78, 200L,
                                threatClassifier(view, instaKill));
                    }
                    handle.setLastAction(passiveReviving
                            ? "block & revive " + adjacentDowned.getName()
                            : "knife block " + targetName(closestMob));
                    return;
                }
            } else {
                handle.setBlockUntilMillis(0L);
                actions.clearActiveItem(bot);
            }
        }

        // 0c. Protected-Blob close-range self-preservation (only when NOT holding the elevated booth):
        // If a protected Blob closes in (e.g. blocking a shop or corridor), IMMEDIATELY
        // abandon the current non-survival goal, raise directional Knife-Block when about
        // to be hit, and retreat cleanly away from the Blob instead of walking into it or killing it!
        final LivingEntity closeFarmedBlob = (!boothRound || bot.getLocation().getY() < minBoothY)
                ? nearestProtectedBlobByEdge(bot, view, instaKill, 3.4) : null;
        if (closeFarmedBlob != null) {
            final double blobEdgeDist = edgeDistance(bot, closeFarmedBlob);
            final boolean mustRetreatFromBlob = blobEdgeDist <= 2.6
                    || (blobEdgeDist <= 3.4 && (selfHealthRatio <= 0.75 || immediateThreats.size() >= 2));
            if (mustRetreatFromBlob) {
                releaseChestApproachReservation(DEFAULT_LUCKY_CHEST_ID, bot.getUniqueId());
                if (handle.powerUpTargetId() != null) {
                    releasePowerUpReservation(handle.powerUpTargetId(), bot.getUniqueId());
                    handle.clearPowerUpChase();
                }
                final boolean shouldBlockBlob = handle.has(CompanionAbility.KNIFE_BLOCK)
                        && now >= handle.blockCooldownUntilMillis()
                        && (blobEdgeDist <= 1.9 || selfHealthRatio <= 0.72);
                if (shouldBlockBlob && startDirectionalKnifeBlock(handle, bot,
                        closeFarmedBlob.getEyeLocation(), now, 400L)) {
                    handle.setBlockCooldownUntilMillis(now + 800L);
                    if (handle.has(CompanionAbility.DODGE)) {
                        navigator.dodge(bot, nearbyThreats(bot, view, 13.0), 8.5,
                                movementSpeed(handle.tier()) * 0.90, 180L,
                                threatClassifier(view, instaKill));
                    }
                    handle.setLastAction("block & retreat blob");
                    return;
                }
                if (handle.has(CompanionAbility.DODGE)
                        && navigator.dodge(bot, nearbyThreats(bot, view, 13.0), 8.5,
                        movementSpeed(handle.tier()) * 1.05, 180L,
                        threatClassifier(view, instaKill))) {
                    // If a non-blob zombie is ALSO pressuring us while retreating, fire back cleanly!
                    final LivingEntity retreatShootTarget = selectPerceivedTarget(handle, bot, view, instaKill);
                    if (retreatShootTarget != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                        aimAndShoot(handle, bot, gp, view, retreatShootTarget, now);
                    } else if (selfHealthRatio <= 0.35 && blobEdgeDist <= 2.2 && handle.has(CompanionAbility.SHOOT)) {
                        // True near-death last resort only
                        aimAndShoot(handle, bot, gp, view, closeFarmedBlob, now);
                    }
                    handle.setLastAction("retreat from blob");
                    return;
                }
                // Nowhere to retreat (cornered by Blob): block first, shoot only if near death
                if (handle.has(CompanionAbility.SHOOT) && selfHealthRatio <= 0.35 && blobEdgeDist <= 2.2) {
                    aimAndShoot(handle, bot, gp, view, closeFarmedBlob, now);
                    handle.setLastAction("breakout blob");
                    return;
                }
            }
        }

        // 1. Revive downed teammates safely:
        //    - If ALREADY within 2.9m, passiveReviving above keeps Shift held while we guard/shoot/hold booth!
        //    - Only back off from LETHAL threats (Giant / O1 / Mini Space Blaster / Da Bomb / World Ender),
        //      NOT from a single ordinary zombie within 5.5m!
        //    - While crouching on a corpse in non-booth combat, actively block or shoot close mobs!
        final LivingEntity visibleTarget = selectPerceivedTarget(handle, bot, view, instaKill);
        if (visibleTarget != null) {
            handle.setLastSawTargetAtMillis(now);
        }

        final Player downed = reviveCandidate;
        if (downed != null && now >= handle.reviveBackoffUntilMillis()) {
            final Location corpseLoc = downedLocation(bot, downed);
            final double distance = bot.getLocation().distance(corpseLoc);
            if (distance <= PASSIVE_REVIVE_RADIUS) {
                actions.setSneaking(bot, true);
                activeReviversByTarget.put(downed.getUniqueId(), bot.getUniqueId());
                if (!boothRound) {
                    navigator.brake(bot);
                    final LivingEntity closeMob = nearestThreatAny(bot, view, 5.5);
                    if (closeMob != null && handle.has(CompanionAbility.KNIFE_BLOCK)
                            && now >= handle.blockCooldownUntilMillis()
                            && (selfHealthRatio <= 0.75 || edgeDistance(bot, closeMob) <= 2.8)) {
                        if (startDirectionalKnifeBlock(handle, bot, closeMob.getEyeLocation(), now, 420L)) {
                            handle.setBlockCooldownUntilMillis(now + 750L);
                        }
                    } else if (visibleTarget != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                        aimAndShoot(handle, bot, gp, view, visibleTarget, now);
                    }
                    handle.setLastAction("revive " + downed.getName());
                    return;
                }
                // In boothRound: fall through to booth defense so we keep wall-brace + guard/shoot while reviving!
            } else {
                final UUID activeReviver = activeReviversByTarget.get(downed.getUniqueId());
                final boolean coveredByAlly = activeReviver != null && !activeReviver.equals(bot.getUniqueId());
                final boolean lethalNearCorpse = hasLethalThreatNear(view, corpseLoc, 5.5);
                final boolean lethalNearMe = hasLethalThreatNear(view, bot.getLocation(), 5.0);
                final boolean lastWaveSafe = isLastWaveSafeCleanup(view, now);
                final boolean allowBoothRescue = !boothRound || lastWaveSafe
                        || (distance <= 6.5 && !hasLethalThreatNear(view, bot.getLocation(), 7.5));
                if (!coveredByAlly && allowBoothRescue) {
                    if (selfHealthRatio <= 0.40 || lethalNearCorpse || lethalNearMe) {
                        handle.setReviveBackoffUntilMillis(now + 3_000L);
                    } else {
                        navigator.moveToward(bot, corpseLoc, 1.8, movementSpeed(handle.tier()), 1);
                        if (!passiveReviving) {
                            actions.setSneaking(bot, false);
                        }
                        if (visibleTarget != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                            aimAndShoot(handle, bot, gp, view, visibleTarget, now);
                        }
                        handle.setLastAction("go revive " + downed.getName());
                        return;
                    }
                }
            }
        }

        // 2. Explicit @here / @camp chat orders
        if (handle.has(CompanionAbility.FOLLOW_ORDERS) && handle.orderLocation() != null
                && bot.getWorld().equals(handle.orderLocation().getWorld())) {
            final Location anchor = formationAnchor(handle.slot(), handle.orderLocation());
            final double dist = bot.getLocation().distance(anchor);
            if ("here".equals(handle.orderType())) {
                if (dist <= 2.5) {
                    handle.clearOrder();
                    navigator.brake(bot);
                } else {
                    navigator.moveToward(bot, anchor, 1.8, movementSpeed(handle.tier()), 2);
                    if (visibleTarget != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                        aimAndShoot(handle, bot, gp, view, visibleTarget, now);
                    }
                    handle.setLastAction("order @here");
                    return;
                }
            } else if ("camp".equals(handle.orderType())) {
                if (dist > 4.5) {
                    navigator.moveToward(bot, anchor, 2.2, movementSpeed(handle.tier()), 2);
                } else {
                    navigator.brake(bot);
                }
                if (visibleTarget != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                    aimAndShoot(handle, bot, gp, view, visibleTarget, now);
                }
                handle.setLastAction("order @camp");
                return;
            }
        }

        // 2a. Grandmaster Late-Game Booth Tactics (R40-R100 high-threat rounds, ported from AiPlan!):
        //     - Pre-round 10s rest (zero live mobs): quick ammo refill at (-6.5, 71, 27.5) once per round,
        //       then sprint straight into the Park Entrance booth (y=73) before Wave 1 spawns!
        //     - Mid-round: NEVER leave the booth for Lucky Chest / shops / mid-round ammo refill!
        //       All companions tuck side-by-side on y=73 (within 0.6m of each other) so everyone
        //       passively Shift-revives any downed teammate while guarding & shooting!
        //     - Last-wave safe cleanup (all remaining mobs spawned >= 6s, ZERO high threats):
        //       opportunistic refill + step out in pure GUNS mode to clear stragglers / sky Ghasts.
        if (boothRound) {
            tickGrandmasterBoothDefense(handle, bot, gp, view, now, round,
                    visibleTarget, holdFire, instaKill, selfHealthRatio, passiveReviving);
            return;
        }
        navigator.clearExactSpot(bot);

        // 2b. Pending Lucky Chest reward claim (ONLY for the exact owner who rolled this chest!
        //     NEVER abandon our own rolled Zapper even if Spree just ended, NEVER run across
        //     the map for someone else's roll, and NEVER claim garbage like Flamethrower / Puncher!)
        if (handle.has(CompanionAbility.LUCKY_CHEST) && coasterOpenNow) {
            if (tryHandlePendingLuckyChest(handle, bot, gp, view, now, visibleTarget, holdFire)) {
                announceStage(handle, bot, gp, view, now, "领取幸运箱奖励");
                return;
            }
        }

        // 3. Shopping Spree high-priority rush (open Roller Coaster door & roll Lucky Chest)
        if (shoppingSpree && handle.has(CompanionAbility.LUCKY_CHEST) && !hasGraduatedLoadout(bot, gp)) {
            if (tryShoppingSpreeRush(handle, bot, gp, view, now, visibleTarget, holdFire)) {
                announceStage(handle, bot, gp, view, now,
                        coasterOpenNow ? "购物狂潮：狂抽幸运箱" : "购物狂潮：开过山车门");
                return;
            }
        }

        // 4. Main-Gun Ammo Refill (strictly prioritized ABOVE normal shopping/doors, matching AiPlan)
        if (trySmartAutoRefill(handle, bot, gp, view, now, visibleTarget)) {
            announceStage(handle, bot, gp, view, now, "补充主力枪弹药");
            return;
        }

        // 5. Safe Power-Up observation & memory-backed pickup (blocked during 9s Giant spawn warning!)
        final boolean giantWarningNow = isGiantWarningActive(view, round, now);
        if (handle.has(CompanionAbility.PICKUP_POWERUPS) && round < 35) {
            observeVisiblePowerUps(handle, bot, now);
        }
        final Item powerUp = handle.has(CompanionAbility.PICKUP_POWERUPS) && round < 35 && !giantWarningNow
                ? selectRememberedPowerUp(handle, bot, view, now) : null;
        if (powerUp != null
                && now >= handle.nextPowerUpAtMillis()
                && !isPowerUpBlocked(bot, powerUp.getLocation(), view)
                && tryReservePowerUp(powerUp.getUniqueId(), bot,
                bot.getLocation().distanceSquared(powerUp.getLocation()), now)) {
            handle.beginPowerUpChase(powerUp.getUniqueId(), now);
            if (now - handle.powerUpChaseSinceMillis() > 6_000L) {
                handle.clearPowerUpChase();
                releasePowerUpReservation(powerUp.getUniqueId(), bot.getUniqueId());
                handle.setNextPowerUpAtMillis(now + 8_000L);
            } else {
                navigator.moveToward(bot, powerUp.getLocation(), 0.25, movementSpeed(handle.tier()), 0);
                if (visibleTarget != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                    aimAndShoot(handle, bot, gp, view, visibleTarget, now);
                }
                handle.setLastAction("pickup powerup");
                return;
            }
        } else if (handle.powerUpTargetId() != null) {
            releasePowerUpReservation(handle.powerUpTargetId(), bot.getUniqueId());
            handle.clearPowerUpChase();
        }

        // 5b. Active 9s Giant spawn warning evacuation: sprint clear of Giant spawn points BEFORE economy shopping!
        if (giantWarningNow && shouldAvoidGiantSpawns(view, round)
                && isNearAnyGiantSpawn(bot.getLocation(), view, 12.5)) {
            final Location safeAnchor = new Location(bot.getWorld(),
                    GIANT_SAFE_ANCHOR_X, GIANT_SAFE_ANCHOR_Y, GIANT_SAFE_ANCHOR_Z);
            navigator.moveToward(bot, safeAnchor, 2.5, movementSpeed(handle.tier()), 2);
            if (visibleTarget != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                aimAndShoot(handle, bot, gp, view, visibleTarget, now);
            }
            handle.setLastAction("evacuate giant warning");
            return;
        }

        // 6. Strict sequential AiPlan Economy Progression (hard stage gates prevent stage fighting)
        if (tryAiPlanEconomy(handle, bot, gp, view, now, visibleTarget, shoppingSpree,
                isDoorFundCarrier, yieldingForDoorFund)) {
            return;
        }

        // 6a. Giant-round spawn-point evacuation (synced from AiPlan, escalated during 9s warning lead):
        final double giantEvacRadius = giantWarningNow ? 12.5 : 10.5;
        if (shouldAvoidGiantSpawns(view, round) && isNearAnyGiantSpawn(bot.getLocation(), view, giantEvacRadius)) {
            final Location safeAnchor = new Location(bot.getWorld(),
                    GIANT_SAFE_ANCHOR_X, GIANT_SAFE_ANCHOR_Y, GIANT_SAFE_ANCHOR_Z);
            navigator.moveToward(bot, safeAnchor, 2.5, movementSpeed(handle.tier()), 2);
            if (visibleTarget != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                aimAndShoot(handle, bot, gp, view, visibleTarget, now);
            }
            handle.setLastAction(giantWarningNow ? "evacuate giant warning" : "evacuate giant spawn");
            return;
        }

        // 6b. Active combat when a zombie is perceived in FOV / close hearing range
        if (visibleTarget != null && handle.has(CompanionAbility.SHOOT)) {
            handle.clearHuntCommit();
            final double distance = bot.getLocation().distance(visibleTarget.getLocation());
            final double preferred = 8.0 + (handle.slot() - 2) * 1.2;
            final List<LivingEntity> closeThreats = nearbyThreats(bot, view, 4.2);
            final boolean rangedDanger = isRangedMob(visibleTarget) && distance <= 22.0;

            // Directional Knife-Block when pressured in melee, vs Space Blaster in LOS, or low HP.
            // Never block on R101 World Ender (pure GUNS DPS!); during Insta-Kill, shoot instead of turtling!
            final boolean shouldBlock = round != 101 && handle.has(CompanionAbility.KNIFE_BLOCK)
                    && now >= handle.blockCooldownUntilMillis()
                    && (!instaKill || visibleTarget.getType() == EntityType.GIANT)
                    && ((distance <= 3.5 && (selfHealthRatio <= 0.72 || closeThreats.size() >= 2))
                    || (rangedDanger && selfHealthRatio <= 0.80 && distance <= 20.0)
                    || (visibleTarget.getType() == EntityType.GIANT && distance <= 4.8));
            if (shouldBlock && startDirectionalKnifeBlock(handle, bot, visibleTarget.getEyeLocation(),
                    now, rangedDanger ? 420L : 480L)) {
                handle.setBlockCooldownUntilMillis(now + (rangedDanger ? 850L : 950L));
                if (handle.has(CompanionAbility.DODGE)) {
                    navigator.dodge(bot, nearbyThreats(bot, view, rangedDanger ? 22.0 : 12.0), preferred,
                            movementSpeed(handle.tier()) * 0.78, 220L,
                            threatClassifier(view, instaKill));
                }
                handle.setLastAction("knife block " + targetName(visibleTarget));
                return;
            }

            if (handle.has(CompanionAbility.DODGE) && (distance < 9.0 || rangedDanger || holdFire)
                    && navigator.dodge(bot, nearbyThreats(bot, view, rangedDanger ? 22.0 : 12.0),
                    preferred, movementSpeed(handle.tier()), handle.tier().dodgeReactionMillis(),
                    threatClassifier(view, instaKill))) {
                handle.setLastAction(rangedDanger
                        ? "strafe " + targetName(visibleTarget)
                        : "dodge " + targetName(visibleTarget));
            } else if (distance < 4.5) {
                final Vector away = bot.getLocation().toVector()
                        .subtract(visibleTarget.getLocation().toVector()).setY(0);
                if (away.lengthSquared() > 0.001) {
                    away.normalize().multiply(3.5);
                    navigator.moveToward(bot, bot.getLocation().add(away), 1.0,
                            movementSpeed(handle.tier()) * 0.95, 1);
                }
            } else if (!holdFire && distance > preferred + 2.5) {
                final Location flank = flankPosition(handle.slot(), bot.getLocation(),
                        visibleTarget.getLocation(), preferred);
                navigator.moveToward(bot, flank, 2.2, movementSpeed(handle.tier()), 2);
            } else {
                navigator.brake(bot);
            }
            // Emergency self-defense & surrounded breakout:
            // When yielding for R4+ door fund, NEVER stay passive if surrounded/cornered/hurt!
            final boolean yieldingBreakout = yieldingForDoorFund && survivalThreatened;
            final boolean emergencySelfDefense = selfHealthRatio <= 0.40 || yieldingBreakout;
            if (!holdFire || emergencySelfDefense) {
                aimAndShoot(handle, bot, gp, view, visibleTarget, now);
                if (yieldingBreakout) {
                    handle.setLastAction("yield breakout -> " + targetName(visibleTarget));
                }
            } else if (yieldingForDoorFund) {
                handle.setLastAction("yield gold -> "
                        + (doorFundCarrierName != null ? doorFundCarrierName : "carrier"));
            } else {
                handle.setLastAction("save1 kite");
            }
            return;
        }

        // 6c. No shootable target in FOV, but a protected Blob is still wandering nearby (edge <= 5.5m):
        //     Keep healthy standoff distance instead of standing still until it jumps on us!
        final LivingEntity nearbyFarmedBlob = nearestProtectedBlobByEdge(bot, view, instaKill, 5.5);
        if (nearbyFarmedBlob != null && handle.has(CompanionAbility.DODGE)) {
            if (navigator.dodge(bot, nearbyThreats(bot, view, 13.0), 8.5,
                    movementSpeed(handle.tier()) * 0.92, 220L,
                    threatClassifier(view, instaKill))) {
                handle.setLastAction("keep distance blob");
                return;
            }
        }

        // 7. No target currently in FOV: scan around first; only hunt stragglers after
        //    4s without seeing anything when few zombies remain (no full-map wallhack!).
        //    Uses unlocked window trigger tiles when a straggler is behind a window wall
        //    and commits to the chosen hunt goal for up to 5s to prevent oscillation.
        final long unseenMillis = handle.lastSawTargetAtMillis() == 0L
                ? 0L : (now - handle.lastSawTargetAtMillis());
        if (view.remainingZombies() > 0 && !holdFire) {
            final boolean carrierHunt = isDoorFundCarrier && unseenMillis >= 1_500L;
            if (carrierHunt || (view.remainingZombies() <= 6 && unseenMillis >= 4_000L)) {
                if (followCommittedOrPickHunt(handle, bot, view, now, instaKill, true,
                        movementSpeed(handle.tier()), 3)) {
                    handle.setLastAction(carrierHunt ? "hunt gold for door" : "search straggler");
                    return;
                }
            } else {
                handle.clearHuntCommit();
                // If standing right against a wall / edge with no target, drift toward open arena center
                if (!isSightlineOpen(bot, bot.getLocation().getYaw(), 3.0)) {
                    navigator.moveToward(bot, new Location(bot.getWorld(), 0.5, 71.0, 14.5),
                            3.5, movementSpeed(handle.tier()) * 0.85, 2);
                }
                // Purposeful human look: watch open windows / arena center, never stare at walls
                humanGlanceScan(handle, bot, view, now);
            }
        } else {
            handle.clearHuntCommit();
        }

        // 8. Repair windows between waves / when safe
        final WindowDefinition window = handle.has(CompanionAbility.REPAIR_WINDOWS)
                && view.remainingZombies() <= 5
                ? selectBrokenWindow(handle, bot, view) : null;
        if (window != null) {
            final Location target = blockCenter(bot, window.trigger());
            final double distance = bot.getLocation().distance(target);
            if (distance > 2.2) {
                navigator.moveToward(bot, target, 1.8, movementSpeed(handle.tier()), 2);
                if (!passiveReviving) {
                    actions.setSneaking(bot, false);
                }
            } else {
                navigator.brake(bot);
                actions.setSneaking(bot, true);
            }
            handle.setLastAction("repair " + window.id());
            return;
        }
        if (!passiveReviving) {
            actions.setSneaking(bot, false);
        }

        // 9. Follow owner ONLY if explicitly toggled via @follow (or owner far away > 28 blocks)
        if (handle.has(CompanionAbility.FOLLOW_OWNER) && squadOwner != null) {
            final Location anchor = formationAnchor(handle.slot(), squadOwner.getLocation());
            final double distance = bot.getLocation().distance(anchor);
            if (handle.followToggle() && distance > 3.2) {
                navigator.moveToward(bot, anchor, 2.0, movementSpeed(handle.tier()), 2);
                handle.setLastAction("follow " + squadOwner.getName());
                return;
            } else if (!handle.followToggle() && distance > 28.0) {
                navigator.moveToward(bot, anchor, 8.0, movementSpeed(handle.tier()), 3);
                handle.setLastAction("regroup " + squadOwner.getName());
                return;
            }
        }

        navigator.brake(bot);
        handle.setLastAction("patrol");
    }

    // ------------------------------------------------------------ Grandmaster Late-Game Booth Tactics (R40-R105)

    /**
     * Exact high-threat booth defense rounds (100% parity with AiPlan Normal R105 clear):
     * - R40..R60: all rounds EXCEPT breather rounds R49, R56, R57.
     * - R61..R100: X1, X4, X5, X6, X7, X8, X9, X0 (only X2/X3 are free-kite breather rounds).
     * - R101..R105: World Ender (pure GUNS) & Paper Old One -> no booth camp.
     */
    private boolean isBoothDefenseRound(final int round) {
        if (round < BOOTH_START_ROUND || round > 100) {
            return false;
        }
        if (round <= 60) {
            return round != 49 && round != 56 && round != 57;
        }
        final int mod = round % 10;
        return mod == 0 || mod == 1 || mod >= 4;
    }

    /** X6 (66/76/86/96) & X8 (68/78/88/98) Da Bomb rounds use the center-booth z=14.50 hold. */
    private boolean isDaBombRound(final int round) {
        if (round < 60 || round > 100) {
            return false;
        }
        final int mod = round % 10;
        return mod == 6 || mod == 8;
    }

    private boolean isPreRoundRest(final GameView view) {
        if (view == null || view.session() == null) {
            return false;
        }
        return view.session().isRoundClear() || view.liveZombies().isEmpty();
    }

    private boolean isLastWaveSafeCleanup(final GameView view, final long now) {
        if (view == null || view.remainingZombies() <= 0 || view.liveZombies().isEmpty()) {
            return false;
        }
        if (allRemainingSpawnedSinceMillis == 0L || now - allRemainingSpawnedSinceMillis < 6_000L) {
            return false;
        }
        return !hasAnyLateHighThreatOnMap(view);
    }

    private boolean hasAnyLateHighThreatOnMap(final GameView view) {
        for (final LivingEntity mob : view.liveZombies()) {
            if (mob != null && mob.isValid() && !mob.isDead() && isLateHighThreatMob(mob)) {
                return true;
            }
        }
        return false;
    }

    private boolean hasLethalThreatNear(final GameView view, final Location center, final double radius) {
        if (center == null || center.getWorld() == null) {
            return false;
        }
        for (final LivingEntity mob : view.liveZombies()) {
            if (mob == null || !mob.isValid() || mob.isDead()
                    || !mob.getWorld().equals(center.getWorld())
                    || !isLateHighThreatMob(mob)) {
                continue;
            }
            final double eff = radius + mob.getWidth() * 0.5;
            if (mob.getLocation().distanceSquared(center) <= eff * eff) {
                return true;
            }
        }
        return false;
    }

    private boolean isLateHighThreatMob(final LivingEntity mob) {
        if (mob == null) {
            return false;
        }
        if (isGiant(mob) || isWorldEnder(mob) || isDangerousOldOne(mob)
                || isMiniSpaceBlaster(mob) || isDaBomb(mob) || isFireLord(mob)
                || mob.getType() == EntityType.WITHER || mob.getType() == EntityType.CREEPER) {
            return true;
        }
        final org.bukkit.inventory.EntityEquipment eq = mob.getEquipment();
        if (eq != null) {
            final ItemStack hand = eq.getItemInMainHand();
            if (hand != null) {
                final Material m = hand.getType();
                if (m == Material.IRON_HORSE_ARMOR || m == Material.GOLDEN_HORSE_ARMOR
                        || m == Material.DIAMOND_HORSE_ARMOR || m == Material.LEATHER_HORSE_ARMOR
                        || m == Material.BLAZE_ROD) {
                    return true;
                }
            }
        }
        // Fallback high-HP boss check (exclude Slime/Magma Cube economy blobs)
        if (cubeApiSize(mob) < 0 && mob.getMaxHealth() >= 180.0) {
            return true;
        }
        if (mob.customName() != null) {
            final String name = PlainTextComponentSerializer.plainText().serialize(mob.customName())
                    .toLowerCase(Locale.ROOT);
            if (name.contains("old one") || name.contains("长者")
                    || name.contains("space blaster") || name.contains("太空射手")
                    || name.contains("da bomb") || name.contains("炸弹")
                    || name.contains("world ender") || name.contains("终结者")) {
                return true;
            }
        }
        return false;
    }

    private boolean isActivelyApproachingRevive(final CompanionHandle handle, final Player bot,
                                                final GameView view, final Player downed,
                                                final long now, final boolean boothRound,
                                                final double selfHealthRatio) {
        if (downed == null || now < handle.reviveBackoffUntilMillis()) {
            return false;
        }
        final Location corpseLoc = downedLocation(bot, downed);
        final double distance = bot.getLocation().distance(corpseLoc);
        if (distance <= PASSIVE_REVIVE_RADIUS) {
            return false;
        }
        final UUID activeReviver = activeReviversByTarget.get(downed.getUniqueId());
        final boolean coveredByAlly = activeReviver != null && !activeReviver.equals(bot.getUniqueId());
        final boolean lethalNearCorpse = hasLethalThreatNear(view, corpseLoc, 5.5);
        final boolean lethalNearMe = hasLethalThreatNear(view, bot.getLocation(), 5.0);
        final boolean lastWaveSafe = isLastWaveSafeCleanup(view, now);
        final boolean allowBoothRescue = !boothRound || lastWaveSafe
                || (distance <= 6.5 && !hasLethalThreatNear(view, bot.getLocation(), 7.5));
        return !coveredByAlly && allowBoothRescue && selfHealthRatio > 0.40
                && !lethalNearCorpse && !lethalNearMe;
    }

    private boolean tryUrgentRefillAtParkEntrance(final CompanionHandle handle, final Player bot,
                                                  final GamePlayer gp, final GameView view,
                                                  final long now, final int round,
                                                  final String stageText,
                                                  final String goAction,
                                                  final String doneAction) {
        if (!handle.has(CompanionAbility.AUTO_REFILL)
                || handle.lastLateRefillRound() == round
                || gp.getGold() < ammoRefillCost(round)
                || !needsAnyLateRefill(bot, gp)) {
            return false;
        }
        ComponentDefinition station = findComponent(view, ComponentType.AMMO_REFILL,
                "real_ammo_refill_parkentrance");
        if (station == null) {
            station = nearestComponent(bot, view, ComponentType.AMMO_REFILL, null);
        }
        final Location refillStand = new Location(bot.getWorld(), -6.5, 71.0, 27.5);
        if (station == null || isDestinationBlockedByBlob(refillStand, view)) {
            return false;
        }
        navigator.clearExactSpot(bot);
        announceStage(handle, bot, gp, view, now, stageText);
        if (bot.getLocation().distance(refillStand) > 3.2) {
            navigator.moveTowardUrgent(bot, refillStand, 0.8, movementSpeed(handle.tier()), 0);
            handle.setLastAction(goAction);
            return true;
        }
        refillAllFirearmsAtStation(handle, bot, gp, station, round, now);
        navigator.moveTowardUrgent(bot,
                new Location(bot.getWorld(), BOOTH_APPROACH_X, BOOTH_APPROACH_Y, BOOTH_APPROACH_Z),
                0.9, movementSpeed(handle.tier()), 0);
        handle.setLastAction(doneAction);
        return true;
    }

    /**
     * X6 / X8 Da Bomb Wave 1 check:
     * True while NO Da Bomb is live within 12.0m AND we are still before Wave 2.
     */
    private boolean isDaBombWave1Phase(final GameView view, final Player bot,
                                       final int round, final long now) {
        if (!isDaBombRound(round)) {
            return false;
        }
        if (hasCloseDaBomb(bot, view, 12.0)) {
            return false;
        }
        if (view != null && view.map() != null && view.session() != null && roundStartedAtMillis > 0L) {
            final RoundDefinition roundDef = view.map().round(round, view.session().getDifficulty()).orElse(null);
            if (roundDef != null && roundDef.waves().size() >= 2) {
                final long wave2AtMillis = roundDef.waves().get(1).atSeconds() * 1_000L;
                return (now - roundStartedAtMillis) < wave2AtMillis;
            }
        }
        return false;
    }

    private boolean hasCloseDaBomb(final Player bot, final GameView view, final double radius) {
        if (bot == null || view == null || bot.getWorld() == null) {
            return false;
        }
        final double px = bot.getLocation().getX();
        final double pz = bot.getLocation().getZ();
        final double rSq = radius * radius;
        for (final LivingEntity mob : view.liveZombies()) {
            if (mob == null || !mob.isValid() || mob.isDead()
                    || !mob.getWorld().equals(bot.getWorld())
                    || !isDaBomb(mob)) {
                continue;
            }
            final double dx = mob.getLocation().getX() - px;
            final double dz = mob.getLocation().getZ() - pz;
            if (dx * dx + dz * dz <= rSq) {
                return true;
            }
        }
        return false;
    }

    private boolean shouldUseGiantDpsSpot(final GameView view, final Location boothRef) {
        boolean trappedGiantReady = false;
        for (final LivingEntity mob : view.liveZombies()) {
            if (mob == null || !mob.isValid() || mob.isDead()
                    || !mob.getWorld().equals(boothRef.getWorld())) {
                continue;
            }
            if (mob.getType() == EntityType.GIANT) {
                final double distToTrapped = Math.hypot(
                        mob.getLocation().getX() - GIANT_TRAPPED_X,
                        mob.getLocation().getZ() - GIANT_TRAPPED_Z);
                if (distToTrapped <= 3.0) {
                    trappedGiantReady = true;
                } else {
                    return false; // Wait in safe corner until all Giants settle
                }
                continue;
            }
            if (isLateHighThreatMob(mob)) {
                return false;
            }
            if (mob.getType() != EntityType.GHAST
                    && mob.getLocation().distanceSquared(boothRef) <= 6.0 * 6.0) {
                return false;
            }
        }
        return trappedGiantReady;
    }

    private boolean hasOnlySkyGhastsRemaining(final GameView view) {
        boolean sawGhast = false;
        for (final LivingEntity mob : view.liveZombies()) {
            if (mob == null || !mob.isValid() || mob.isDead()) {
                continue;
            }
            if (mob.getType() == EntityType.GHAST) {
                sawGhast = true;
            } else {
                return false;
            }
        }
        return sawGhast;
    }

    /**
     * AiPlan-parity refill eligibility:
     * Only Zapper (any tier) and UPGRADED Rainbow Rifle / Gold Digger are worthy of
     * spending gold on ammo refills. Never waste gold refilling un-upgraded base
     * Rainbow Rifle / Gold Digger, Shotguns, Pistol, or Rifle!
     */
    private boolean isRefillWorthyWeapon(final WeaponType weapon) {
        if (weapon == null || !weapon.isFirearm()) {
            return false;
        }
        return switch (weapon.getFamily()) {
            case ZAPPER -> true;
            case RAINBOW_RIFLE, GOLD_DIGGER -> weapon.getUpgradeLevel() > 0;
            default -> false;
        };
    }

    private double totalAmmoRatio(final WeaponType weapon, final WeaponState state) {
        final int maxTotal = Math.max(1, weapon.getMagazineSize() + weapon.getReserveAmmo());
        final int curTotal = Math.max(0, state.getAmmoInMagazine() + state.getReserveAmmo());
        return Math.min(1.0, (double) curTotal / maxTotal);
    }

    private boolean needsAnyLateRefill(final Player bot, final GamePlayer gp) {
        for (int slot = 0; slot < 9; slot++) {
            final WeaponType weapon = actions.weaponOf(bot.getInventory().getItem(slot));
            if (!isRefillWorthyWeapon(weapon)) {
                continue;
            }
            final WeaponState state = gp.getWeapon(weapon);
            if (state != null && state.getReserveAmmo() < weapon.getReserveAmmo() * 0.85) {
                return true;
            }
        }
        return false;
    }

    private long ammoRefillCost(final int round) {
        if (round <= 20) {
            return 400L;
        }
        if (round <= 40) {
            return 500L;
        }
        return 600L;
    }

    private void refillAllFirearmsAtStation(final CompanionHandle handle, final Player bot,
                                            final GamePlayer gp, final ComponentDefinition station,
                                            final int round, final long now) {
        final long cost = ammoRefillCost(round);
        // Priority order matching AiPlan: Zapper first, then upgraded Rainbow Rifle, then upgraded Gold Digger
        final WeaponFamily[] priorityOrder = {
                WeaponFamily.ZAPPER, WeaponFamily.RAINBOW_RIFLE, WeaponFamily.GOLD_DIGGER
        };
        for (final WeaponFamily fam : priorityOrder) {
            for (int slot = 0; slot < 9; slot++) {
                final WeaponType weapon = actions.weaponOf(bot.getInventory().getItem(slot));
                if (weapon == null || weapon.getFamily() != fam || !isRefillWorthyWeapon(weapon)) {
                    continue;
                }
                final WeaponState state = gp.getWeapon(weapon);
                if (state != null && state.getReserveAmmo() < weapon.getReserveAmmo()) {
                    if (gp.getGold() < cost) {
                        break;
                    }
                    selectHotbarSync(bot, slot);
                    faceTarget(bot, blockCenter(bot, station.trigger()));
                    actions.useComponent(bot, station.id());
                }
            }
        }
        ServerPlayerInput.syncEquipment(bot);
        handle.setLastLateRefillRound(round);
        handle.setNextRefillAtMillis(now + 1_500L);
    }

    private Location boothSlotTarget(final org.bukkit.World world, final int slot,
                                     final int round, final boolean giantDps) {
        final double slotOffset = Math.max(0, Math.min(2, slot - 1)) * 0.30;
        final double z;
        if (isDaBombRound(round)) {
            z = BOOTH_BOMB_CENTER_Z + (slot - 2) * 0.18;
        } else if (giantDps) {
            z = BOOTH_GIANT_DPS_Z + slotOffset;
        } else {
            z = BOOTH_SAFE_CORNER_Z - slotOffset;
        }
        return new Location(world, BOOTH_WALL_X, BOOTH_LEDGE_Y, z);
    }

    private void holdBoothPosition(final CompanionHandle handle, final Player bot,
                                   final GameView view, final int round, final boolean giantDps,
                                   final long now) {
        final boolean bombWave1 = isDaBombRound(round) && isDaBombWave1Phase(view, bot, round, now);
        final Location target;
        final boolean braceWallX;
        final boolean jumpIfLow;
        final float yaw;
        final float pitch;
        if (bombWave1) {
            target = new Location(bot.getWorld(), BOOTH_TRAPDOOR_X, BOOTH_TRAPDOOR_Y, BOOTH_TRAPDOOR_Z);
            braceWallX = false;
            jumpIfLow = bot.getLocation().getY() < 72.05;
            yaw = BOMB_TRAPDOOR_YAW;
            pitch = BOMB_TRAPDOOR_PITCH;
        } else if (isDaBombRound(round)) {
            target = boothSlotTarget(bot.getWorld(), handle.slot(), round, false);
            braceWallX = true;
            jumpIfLow = bot.getLocation().getY() < 72.75;
            yaw = BOMB_TRAPDOOR_YAW;
            pitch = BOMB_TRAPDOOR_PITCH;
        } else {
            target = boothSlotTarget(bot.getWorld(), handle.slot(), round, giantDps);
            braceWallX = true;
            jumpIfLow = false;
            yaw = giantDps ? GIANT_DPS_YAW : BOOTH_YAW;
            pitch = giantDps ? GIANT_DPS_PITCH : BOOTH_PITCH;
        }
        navigator.holdExactSpot(bot, target, movementSpeed(handle.tier()) * 0.85,
                jumpIfLow, braceWallX, yaw, pitch, 350L);
    }

    private void tickGrandmasterBoothDefense(final CompanionHandle handle, final Player bot,
                                             final GamePlayer gp, final GameView view,
                                             final long now, final int round,
                                             final LivingEntity visibleTarget, final boolean holdFire,
                                             final boolean instaKill, final double selfHealthRatio,
                                             final boolean passiveReviving) {
        final boolean preRest = isPreRoundRest(view);
        final boolean safeCleanup = !preRest && isLastWaveSafeCleanup(view, now) && !holdFire;

        // 1. Pre-round 10s rest OR last-wave zero-high-threat refill (once per round, NEVER mid-round!)
        if ((preRest || safeCleanup)
                && tryUrgentRefillAtParkEntrance(handle, bot, gp, view, now, round,
                "后期休整：补充弹药", "late rest refill", "late refilled -> booth")) {
            return;
        }

        // 2. Last-wave safe cleanup (zero Giants / O1 / Mini Space Blaster / World Ender):
        //    Step out of the booth in pure GUNS mode to finish stragglers / sky Ghasts!
        if (safeCleanup) {
            navigator.clearExactSpot(bot);
            announceStage(handle, bot, gp, view, now, "后期安全清残怪");
            if (hasOnlySkyGhastsRemaining(view)) {
                handle.clearHuntCommit();
                final Location skyPos = new Location(bot.getWorld(), 6.5, 71.0, 14.5);
                if (bot.getLocation().distance(skyPos) > 3.5) {
                    navigator.moveToward(bot, skyPos, 2.5, movementSpeed(handle.tier()), 2);
                } else {
                    navigator.brake(bot);
                }
                if (visibleTarget != null && handle.has(CompanionAbility.SHOOT)) {
                    aimAndShoot(handle, bot, gp, view, visibleTarget, now);
                }
                handle.setLastAction("late clear ghasts");
                return;
            }
            if (visibleTarget != null && handle.has(CompanionAbility.SHOOT)) {
                handle.clearHuntCommit();
                final double dist = bot.getLocation().distance(visibleTarget.getLocation());
                if (handle.has(CompanionAbility.DODGE) && dist < 8.0) {
                    navigator.dodge(bot, nearbyThreats(bot, view, 12.0), 8.5,
                            movementSpeed(handle.tier()), handle.tier().dodgeReactionMillis(),
                            threatClassifier(view, instaKill));
                } else if (dist > 14.0) {
                    navigator.moveToward(bot, visibleTarget.getLocation(), 8.0, movementSpeed(handle.tier()), 3);
                } else {
                    navigator.brake(bot);
                }
                aimAndShoot(handle, bot, gp, view, visibleTarget, now);
                handle.setLastAction("late cleanup shoot");
                return;
            }
            if (followCommittedOrPickHunt(handle, bot, view, now, instaKill, false,
                    movementSpeed(handle.tier()), 3)) {
                handle.setLastAction("late cleanup hunt");
            }
            return;
        }

        // 3. Core Park Entrance Booth Defense (X6/X8 Da Bomb two-phase OR climb onto y=73 & hold together!)
        final Location pos = bot.getLocation();
        final Location boothCenterRef = new Location(bot.getWorld(), BOOTH_WALL_X, BOOTH_LEDGE_Y, BOOTH_SAFE_CORNER_Z);
        final boolean daBombRound = isDaBombRound(round);
        final boolean bombWave1 = daBombRound && isDaBombWave1Phase(view, bot, round, now);
        final boolean giantDps = !daBombRound && shouldUseGiantDpsSpot(view, boothCenterRef);
        final Location targetSpot = boothSlotTarget(bot.getWorld(), handle.slot(), round, giantDps);

        final double requiredY = bombWave1 ? 72.05 : 72.75;
        if (pos.getY() < requiredY) {
            announceStage(handle, bot, gp, view, now,
                    bombWave1 ? "后期战术：活板门清第1波" : "后期战术：进亭子防守");
            final double distToBooth = pos.distance(boothCenterRef);
            if (distToBooth > 4.8 && pos.getY() < 72.05) {
                navigator.moveTowardUrgent(bot,
                        new Location(bot.getWorld(), BOOTH_APPROACH_X, BOOTH_APPROACH_Y, BOOTH_APPROACH_Z),
                        0.9, movementSpeed(handle.tier()), 0);
                if (visibleTarget != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                    aimAndShoot(handle, bot, gp, view, visibleTarget, now);
                }
                handle.setLastAction("go booth");
                return;
            }
            // Precision 2-step climb: ground -> iron trapdoor (14.5, 72.19, 14.5) -> y=73 booth ledge!
            final Location climbTarget = (bombWave1 || pos.getY() < 72.05)
                    ? new Location(bot.getWorld(), BOOTH_TRAPDOOR_X, BOOTH_TRAPDOOR_Y, BOOTH_TRAPDOOR_Z)
                    : targetSpot;
            navigator.holdExactSpot(bot, climbTarget, movementSpeed(handle.tier()) * 0.92,
                    true, false,
                    daBombRound ? BOMB_TRAPDOOR_YAW : BOOTH_YAW,
                    daBombRound ? BOMB_TRAPDOOR_PITCH : BOOTH_PITCH,
                    350L);
            if (visibleTarget != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                aimAndShoot(handle, bot, gp, view, visibleTarget, now);
            }
            handle.setLastAction(bombWave1 ? "climb bomb trapdoor" : "climb booth");
            return;
        }

        // Perched cleanly (either y=72.19 trapdoor on Da Bomb Wave 1 or y=73 inside the booth!)
        announceStage(handle, bot, gp, view, now,
                bombWave1 ? "后期战术：活板门清第1波"
                        : (daBombRound ? "后期战术：亭子中心防炸"
                        : (giantDps ? "后期战术：亭子北角打巨人" : "后期战术：亭子安全格挡")));
        holdBoothPosition(handle, bot, view, round, giantDps, now);

        // Combat inside the booth:
        // - Passive Shift-revive runs simultaneously if any teammate is downed inside the booth!
        // - In safe-corner guard mode, raise directional Knife-Block whenever high threats / close mobs
        //   pressure the booth or HP drops, and fire bursts in the gaps between blocks!
        // - In Giant DPS mode, fire continuously (only block if HP <= 45%).
        final LivingEntity dangerMob = nearestThreatAny(bot, view, 14.0);
        final boolean heavyPressure = dangerMob != null
                && (isLateHighThreatMob(dangerMob) || edgeDistance(bot, dangerMob) <= 5.5);
        final boolean wantBlock = handle.has(CompanionAbility.KNIFE_BLOCK)
                && now >= handle.blockCooldownUntilMillis()
                && (!instaKill || (dangerMob != null && dangerMob.getType() == EntityType.GIANT))
                && (giantDps
                ? (selfHealthRatio <= 0.45 && dangerMob != null)
                : (dangerMob != null && (selfHealthRatio <= 0.85 || heavyPressure || passiveReviving)));

        if (wantBlock && startDirectionalKnifeBlock(handle, bot, dangerMob.getEyeLocation(),
                now, passiveReviving ? 500L : 420L)) {
            handle.setBlockCooldownUntilMillis(now + (selfHealthRatio <= 0.65 ? 580L : 950L));
            handle.setLastAction(passiveReviving ? "booth block & revive" : "booth guard");
            return;
        }

        if (visibleTarget != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
            aimAndShoot(handle, bot, gp, view, visibleTarget, now);
            handle.setLastAction(passiveReviving ? "booth shoot & revive"
                    : (giantDps ? "booth giant dps" : "booth counterfire"));
            return;
        }

        // If no mob in FOV while perched in the booth, scan any nearby target visible over the counter
        final LivingEntity boothMob = selectBoothTarget(bot, view, instaKill);
        if (boothMob != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
            aimAndShoot(handle, bot, gp, view, boothMob, now);
            handle.setLastAction(passiveReviving ? "booth shoot & revive" : "booth defend");
            return;
        }
        handle.setLastAction(passiveReviving ? "booth revive" : "booth hold");
    }

    /** Picks the highest-priority visible hostile from the booth (360° scan over the counter). */
    private LivingEntity selectBoothTarget(final Player bot, final GameView view, final boolean instaKill) {
        LivingEntity best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (final LivingEntity mob : view.liveZombies()) {
            if (mob == null || !mob.isValid() || mob.isDead()
                    || !mob.getWorld().equals(bot.getWorld())
                    || mob.getLocation().distanceSquared(bot.getLocation()) > 38.0 * 38.0
                    || !bot.hasLineOfSight(mob)
                    || shouldHoldFireForBlob(mob, bot, view, instaKill)) {
                continue;
            }
            if (isShotBlockedByProtectedBlob(bot,
                    mob.getLocation().add(0.0, mob.getHeight() * 0.55, 0.0), mob, view, instaKill, 1.2)) {
                continue;
            }
            final double dist = bot.getLocation().distance(mob.getLocation());
            double score = 35.0 - dist;
            if (mob.getType() == EntityType.GIANT) {
                score += 24.0;
            } else if (isLateHighThreatMob(mob)) {
                score += 18.0;
            }
            if (score > bestScore) {
                bestScore = score;
                best = mob;
            }
        }
        return best;
    }

    // ------------------------------------------------------------ AiPlan Economy

    private boolean tryShoppingSpreeRush(final CompanionHandle handle, final Player bot,
                                         final GamePlayer gp, final GameView view, final long now,
                                         final LivingEntity threat, final boolean holdFire) {
        final boolean coasterOpen = isDoorOpen(view, DOOR_ROLLER_COASTER);
        if (!coasterOpen) {
            if (gp.getGold() >= 1_500L && handle.has(CompanionAbility.OPEN_DOORS)) {
                if (threat != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                    aimAndShoot(handle, bot, gp, view, threat, now);
                }
                return approachAndOpenDoor(handle, bot, view, DOOR_ROLLER_COASTER);
            }
            return false;
        }
        final long chestCost = view.session() == null
                ? 100L : view.session().getLuckyChestCost(1_000L, now);
        if (gp.getGold() < chestCost || now < handle.nextShopAtMillis()) {
            return false;
        }
        final ComponentDefinition chest = findComponent(view, ComponentType.LUCKY_CHEST,
                DEFAULT_LUCKY_CHEST_ID);
        if (chest == null) {
            return false;
        }
        final Location stand = luckyChestStandLocation(bot.getWorld(), chest);
        if (isDestinationBlockedByBlob(stand, view)) {
            releaseChestApproachReservation(chest.id(), bot.getUniqueId());
            return false;
        }
        // Check true world state across the entire map: never pile onto a busy chest!
        final ChestState chestState = inspectLuckyChest(bot.getWorld(), view, chest, now);
        if (chestState.state() != ChestVisualState.IDLE) {
            releaseChestApproachReservation(chest.id(), bot.getUniqueId());
            return false;
        }
        // Only one companion should walk up to roll an idle chest at a time
        if (!tryReserveChestApproach(chest.id(), bot, bot.getLocation().distanceSquared(stand), now)) {
            return false;
        }
        if (bot.getLocation().distance(stand) > 2.8) {
            navigator.moveToward(bot, stand, 0.8, movementSpeed(handle.tier()), 0);
            if (threat != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                aimAndShoot(handle, bot, gp, view, threat, now);
            }
            handle.setLastAction("spree -> chest");
            return true;
        }
        tryOpenLuckyChest(handle, bot, gp, chest, now, true, "spree roll chest");
        return true;
    }

    /**
     * AiPlan-parity progression:
     * 1. R1-R3: Buy Shotgun (500G) once if gold in [500, 1149] and Roller Coaster closed.
     *    NEVER buy Rifle, NEVER buy Leather Armor before R8/chest weapon, and NEVER waste
     *    gold on Shotgun at R4+ while funneling 1,500G for Roller Coaster!
     * 2. Save 1500G -> Open Roller Coaster door immediately once affordable.
     * 3. After Roller Coaster opens & post-Spree (R8+ or chest weapon) -> Upgrade Armor to Iron Set.
     * 4. After Iron Set -> Roll Lucky Chest (1000G) until holding Zapper / Graduation weapons.
     * 5. Once holding Zapper -> Open Ferris Wheel (1500G) -> Upgrade Zapper at Ultimate Machine ->
     *    Open Bumper Cars (1500G) -> Diamond Armor progression.
     */
    private boolean tryAiPlanEconomy(final CompanionHandle handle, final Player bot,
                                     final GamePlayer gp, final GameView view, final long now,
                                     final LivingEntity threat, final boolean shoppingSpree,
                                     final boolean isDoorFundCarrier,
                                     final boolean yieldingForDoorFund) {
        if (!handle.has(CompanionAbility.ECONOMY) || now < handle.nextShopAtMillis()
                || shoppingSpree) {
            return false;
        }
        final boolean veryCloseThreat = hasAnyThreatWithinEdge(bot, view, 3.0)
                || (threat != null && threat.getLocation().distanceSquared(bot.getLocation()) < 10.24);
        final long gold = gp.getGold();
        final int round = view == null ? 0 : view.round();
        final boolean coasterOpen = isDoorOpen(view, DOOR_ROLLER_COASTER);
        final boolean ferrisOpen = isDoorOpen(view, DOOR_FERRIS_WHEEL);
        final boolean bumperOpen = isDoorOpen(view, DOOR_BUMPER_CARS);

        // Early Shotgun purchase (500G, matching AiPlan):
        // Buy immediately whenever affordable without jeopardizing the 1,500G Roller Coaster door fund:
        // - R1-R2: any gold >= 500G (including double-gold spikes or admin-given gold!)
        // - R3: gold in [500, 1149] or >= 2000G (never drop below 1500G right before R4/R5)
        // - R4+ / door already open: any gold >= 2000G (or >= 500G once Roller Coaster is open)
        final boolean needEarlyShotgun = !ownsFamily(bot, WeaponFamily.SHOTGUN)
                && !ownsAnyChestWeapon(bot);
        final boolean safeToBuyShotgun = gold >= 500L && (
                coasterOpen
                || gold >= DOOR_ROLLER_COASTER_COST + 500L
                || round <= 2
                || (round == 3 && gold < 1_150L)
        );
        if (needEarlyShotgun && safeToBuyShotgun && !veryCloseThreat
                && !isDoorFundCarrier && !yieldingForDoorFund) {
            ComponentDefinition shotgun = findComponent(view, ComponentType.WEAPON_SHOP,
                    "real_shotgun_shop_parkentrance");
            if (shotgun == null) {
                shotgun = nearestComponent(bot, view, ComponentType.WEAPON_SHOP, "shotgun");
            }
            if (shotgun != null) {
                if (threat != null && handle.has(CompanionAbility.SHOOT)) {
                    aimAndShoot(handle, bot, gp, view, threat, now);
                }
                announceStage(handle, bot, gp, view, now, "购买前期霰弹枪");
                return approachStandAndUse(handle, bot, view,
                        new Location(bot.getWorld(), 4.5, 71.0, -3.5),
                        shotgun, "buy shotgun", now);
            }
        }

        // Stage 1: Before Roller Coaster is open, save gold for Shopping Spree (R5/R6/R7)!
        // Do NOT open Roller Coaster prematurely in R1-R7 outside Shopping Spree.
        if (!coasterOpen) {
            if ((handle.sawShoppingSpree() || round >= 8)
                    && gold >= DOOR_ROLLER_COASTER_COST
                    && handle.has(CompanionAbility.OPEN_DOORS) && !veryCloseThreat) {
                if (threat != null && !yieldingForDoorFund && handle.has(CompanionAbility.SHOOT)) {
                    aimAndShoot(handle, bot, gp, view, threat, now);
                }
                announceStage(handle, bot, gp, view, now, "开启过山车门");
                return approachAndOpenDoor(handle, bot, view, DOOR_ROLLER_COASTER);
            }
            if (isDoorFundCarrier) {
                announceStage(handle, bot, gp, view, now, "优先打怪凑1500开门");
                return false;
            }
            if (yieldingForDoorFund) {
                announceStage(handle, bot, gp, view, now,
                        "让经济给 " + (doorFundCarrierName != null ? doorFundCarrierName : "队友") + " 凑1500开门");
                return false;
            }
            announceStage(handle, bot, gp, view, now, "攒钱等购物狂潮");
            return false;
        }
        if (veryCloseThreat) {
            return false;
        }

        // Stage 2: Hold gold for Shopping Spree (R5/R6/R7) until Spree actually occurred or R8+!
        if (!handle.sawShoppingSpree() && round < 8 && !ownsAnyChestWeapon(bot)) {
            announceStage(handle, bot, gp, view, now, "攒钱等购物狂潮");
            return false;
        }

        // Stage 2b: Roller Coaster is open & post-Spree -> upgrade Armor step-by-step up to Iron Set
        final ArmorTier currentArmor = gp.getArmorTier();
        final ArmorTier nextArmor = ArmorTier.next(currentArmor);
        if (nextArmor != null && nextArmor.getOrder() <= ArmorTier.IRON_SET.getOrder()
                && gold >= nextArmor.getCost()) {
            final ComponentDefinition armorShop = findComponent(view, ComponentType.ARMOR_SHOP,
                    "real_armor_shop_parkentrance");
            if (armorShop != null) {
                if (threat != null && handle.has(CompanionAbility.SHOOT)) {
                    aimAndShoot(handle, bot, gp, view, threat, now);
                }
                announceStage(handle, bot, gp, view, now, "升级铁套 (" + nextArmor.getDisplayName() + ")");
                return approachStandAndUse(handle, bot, view, new Location(bot.getWorld(), 5.5, 71.0, 26.5),
                        armorShop, "buy " + nextArmor.getId(), now);
            }
        }

        // Wait for Iron Set before spending on normal-price Lucky Chest
        if (currentArmor == null || currentArmor.getOrder() < ArmorTier.IRON_SET.getOrder()) {
            announceStage(handle, bot, gp, view, now, "攒钱升铁套");
            return false;
        }

        // Stage 3: Farm Lucky Chest until holding graduation 4-piece (Zapper + Rainbow Rifle + Gold Digger + Lightning Rod)
        if (handle.has(CompanionAbility.LUCKY_CHEST) && !hasGraduatedLoadout(bot, gp)) {
            // Do not fight with urgent main-gun ammo refill! Finish refilling before rolling again.
            if (handle.has(CompanionAbility.AUTO_REFILL)
                    && gp.getGold() >= ammoRefillCost(round)
                    && findUrgentRefillSlot(bot, gp, round) >= 0) {
                return false;
            }
            final ComponentDefinition chest = findComponent(view, ComponentType.LUCKY_CHEST,
                    DEFAULT_LUCKY_CHEST_ID);
            if (gold >= 1_000L && chest != null) {
                final ChestState chestState = inspectLuckyChest(bot.getWorld(), view, chest, now);
                final Location stand = luckyChestStandLocation(bot.getWorld(), chest);
                if (chestState.state() == ChestVisualState.IDLE
                        && !isDestinationBlockedByBlob(stand, view)
                        && tryReserveChestApproach(chest.id(), bot,
                        bot.getLocation().distanceSquared(stand), now)) {
                    if (threat != null && handle.has(CompanionAbility.SHOOT)) {
                        aimAndShoot(handle, bot, gp, view, threat, now);
                    }
                    announceStage(handle, bot, gp, view, now, "刷幸运箱冲毕业枪");
                    if (bot.getLocation().distance(stand) > 2.8) {
                        navigator.moveToward(bot, stand, 0.8, movementSpeed(handle.tier()), 0);
                        handle.setLastAction("go farm lucky chest");
                        return true;
                    }
                    tryOpenLuckyChest(handle, bot, gp, chest, now, false, "farm lucky chest");
                    return true;
                }
            }
            // Strict stage gate: never jump ahead to Ferris Wheel while still farming 4-piece graduation!
            return false;
        }

        // Stage 4: Open Ferris Wheel (1500G) — hard gate until open
        if (!ferrisOpen) {
            if (gold >= 1_500L && handle.has(CompanionAbility.OPEN_DOORS)) {
                if (threat != null && handle.has(CompanionAbility.SHOOT)) {
                    aimAndShoot(handle, bot, gp, view, threat, now);
                }
                announceStage(handle, bot, gp, view, now, "开启摩天轮门");
                return approachDoorStand(handle, bot, view, DOOR_FERRIS_WHEEL,
                        new Location(bot.getWorld(), 10.5, 71.0, 21.5));
            }
            return false;
        }

        // Stage 5: Upgrade ONLY Zapper -> Ultimate Zapper first (1500G) — hard gate!
        final int unupgradedZapperSlot = findUnmaxedFamilySlot(bot, WeaponFamily.ZAPPER);
        if (unupgradedZapperSlot >= 0) {
            if (gold >= 1_500L) {
                final ComponentDefinition ult = findComponent(view,
                        ComponentType.ULTIMATE_MACHINE, "real_ultimate_ferris");
                if (ult != null) {
                    if (threat != null && handle.has(CompanionAbility.SHOOT)) {
                        aimAndShoot(handle, bot, gp, view, threat, now);
                    }
                    announceStage(handle, bot, gp, view, now, "强化终极电击枪");
                    // Pass unupgradedZapperSlot so hotbar switches right before clicking Ultimate Machine
                    // (never clobbered by aimAndShoot's GunSwap!).
                    return approachStandAndUse(handle, bot, view,
                            new Location(bot.getWorld(), 21.5, 71.0, 30.5),
                            ult, "ultimate zapper", now, unupgradedZapperSlot);
                }
            }
            return false;
        }

        // Stage 6: Open Bumper Cars (1500G) — hard gate until open
        if (!bumperOpen) {
            if (gold >= 1_500L && handle.has(CompanionAbility.OPEN_DOORS)) {
                if (threat != null && handle.has(CompanionAbility.SHOOT)) {
                    aimAndShoot(handle, bot, gp, view, threat, now);
                }
                announceStage(handle, bot, gp, view, now, "开启碰碰车门");
                return approachDoorStand(handle, bot, view, DOOR_BUMPER_CARS,
                        new Location(bot.getWorld(), 10.5, 71.0, 4.5));
            }
            return false;
        }

        // Stage 7: Buy Quick Fire (快速射击) + Extra Health Tier 1..4 at Bumper Cars Perk Vending!
        final boolean hasQuickFire = gp.hasPerk(PerkType.QUICK_FIRE);
        final int extraHealthTier = gp.getPerkTier(PerkType.EXTRA_HEALTH);
        if (!hasQuickFire || extraHealthTier < 4) {
            final PerkType wantedPerk = !hasQuickFire ? PerkType.QUICK_FIRE : PerkType.EXTRA_HEALTH;
            final long perkCost = !hasQuickFire ? PerkType.QUICK_FIRE.getBaseCost()
                    : extraHealthNextCost(extraHealthTier);
            if (gold >= perkCost) {
                final ComponentDefinition vending = findComponent(view,
                        ComponentType.PERK_VENDING, "real_perk_vending_bumper");
                if (vending != null) {
                    if (threat != null && handle.has(CompanionAbility.SHOOT)) {
                        aimAndShoot(handle, bot, gp, view, threat, now);
                    }
                    announceStage(handle, bot, gp, view, now,
                            !hasQuickFire ? "碰碰车：购买快速射击" : "碰碰车：升级额外生命 (" + (extraHealthTier + 1) + "/4)");
                    return approachAndBuyPerk(handle, bot, view, vending, wantedPerk, now);
                }
            }
            return false;
        }

        // Stage 8: Upgrade Rainbow Rifle -> III, then Gold Digger -> V at Ferris Ultimate Machine
        final int secondaryUltSlot = findNextSecondaryUltimateSlot(bot);
        if (secondaryUltSlot >= 0) {
            if (gold >= 1_500L) {
                final ComponentDefinition ult = findComponent(view,
                        ComponentType.ULTIMATE_MACHINE, "real_ultimate_ferris");
                if (ult != null) {
                    if (threat != null && handle.has(CompanionAbility.SHOOT)) {
                        aimAndShoot(handle, bot, gp, view, threat, now);
                    }
                    announceStage(handle, bot, gp, view, now, "强化彩虹步枪/黄金矿枪");
                    return approachStandAndUse(handle, bot, view,
                            new Location(bot.getWorld(), 21.5, 71.0, 30.5),
                            ult, "ultimate secondary", now, secondaryUltSlot);
                }
            }
            return false;
        }

        // Stage 9: Diamond Boots -> Helmet -> Leggings -> Extra Health 5 -> Diamond Chestplate
        if (nextArmor != null && nextArmor.getOrder() > ArmorTier.IRON_SET.getOrder()
                && nextArmor != ArmorTier.DIAMOND_CHESTPLATE) {
            if (gold >= nextArmor.getCost()) {
                final ComponentDefinition armorShop = findComponent(view, ComponentType.ARMOR_SHOP,
                        "real_armor_shop_parkentrance");
                if (armorShop != null) {
                    if (threat != null && handle.has(CompanionAbility.SHOOT)) {
                        aimAndShoot(handle, bot, gp, view, threat, now);
                    }
                    announceStage(handle, bot, gp, view, now, "升级钻石套 (" + nextArmor.getDisplayName() + ")");
                    return approachStandAndUse(handle, bot, view, new Location(bot.getWorld(), 5.5, 71.0, 26.5),
                            armorShop, "buy " + nextArmor.getId(), now);
                }
            }
            return false;
        }
        if (extraHealthTier < 5) {
            if (gold >= extraHealthNextCost(extraHealthTier)) {
                final ComponentDefinition vending = findComponent(view,
                        ComponentType.PERK_VENDING, "real_perk_vending_bumper");
                if (vending != null) {
                    if (threat != null && handle.has(CompanionAbility.SHOOT)) {
                        aimAndShoot(handle, bot, gp, view, threat, now);
                    }
                    announceStage(handle, bot, gp, view, now, "碰碰车：升级额外生命 5 阶");
                    return approachAndBuyPerk(handle, bot, view, vending, PerkType.EXTRA_HEALTH, now);
                }
            }
            return false;
        }
        if (nextArmor == ArmorTier.DIAMOND_CHESTPLATE && gold >= nextArmor.getCost()) {
            final ComponentDefinition armorShop = findComponent(view, ComponentType.ARMOR_SHOP,
                    "real_armor_shop_parkentrance");
            if (armorShop != null) {
                if (threat != null && handle.has(CompanionAbility.SHOOT)) {
                    aimAndShoot(handle, bot, gp, view, threat, now);
                }
                announceStage(handle, bot, gp, view, now, "升级钻石胸甲");
                return approachStandAndUse(handle, bot, view, new Location(bot.getWorld(), 5.5, 71.0, 26.5),
                        armorShop, "buy diamond_chestplate", now);
            }
        }

        // Stage 10 (Post-Full-Diamond endgame, matching AiPlan):
        // Alternate cheapest between Extra Health (6..10) & ULTIMATE (1..5, if enabled);
        // if ULTIMATE perk is disabled (Official mode), grab Quick Revive (500G) for 0.3s booth revives!
        if (gp.hasFullDiamondArmor() && view.session() != null) {
            final int playerCount = view.session().getEffectivePlayerCount();
            final boolean ultEnabled = view.session().getGameplayOptions().ultimatePerk();
            final ComponentDefinition vending = findComponent(view,
                    ComponentType.PERK_VENDING, "real_perk_vending_bumper");
            if (vending != null) {
                if (!ultEnabled && !gp.hasPerk(PerkType.QUICK_REVIVE) && gp.getPerks().size() < GamePlayer.MAX_PERKS
                        && gold >= PerkType.QUICK_REVIVE.getBaseCost()) {
                    announceStage(handle, bot, gp, view, now, "碰碰车：购买快速复活");
                    return approachAndBuyPerk(handle, bot, view, vending, PerkType.QUICK_REVIVE, now);
                }
                final int ultTier = gp.getPerkTier(PerkType.ULTIMATE);
                final long ehCost = extraHealthTier < PerkType.EXTRA_HEALTH.maxTier()
                        ? PerkType.EXTRA_HEALTH.costForNextTier(extraHealthTier, playerCount) : Long.MAX_VALUE;
                final long ultCost = (ultEnabled && ultTier < PerkType.ULTIMATE.maxTier())
                        ? PerkType.ULTIMATE.costForNextTier(ultTier, playerCount) : Long.MAX_VALUE;
                final PerkType nextEndgamePerk;
                final long nextCost;
                if (ehCost <= ultCost) {
                    nextEndgamePerk = PerkType.EXTRA_HEALTH;
                    nextCost = ehCost;
                } else {
                    nextEndgamePerk = PerkType.ULTIMATE;
                    nextCost = ultCost;
                }
                if (nextCost < Long.MAX_VALUE && gold >= nextCost) {
                    if (threat != null && handle.has(CompanionAbility.SHOOT)) {
                        aimAndShoot(handle, bot, gp, view, threat, now);
                    }
                    announceStage(handle, bot, gp, view, now,
                            nextEndgamePerk == PerkType.ULTIMATE
                                    ? "碰碰车：升级终极增益 (" + (ultTier + 1) + "/5)"
                                    : "碰碰车：升级额外生命 (" + (extraHealthTier + 1) + "/10)");
                    return approachAndBuyPerk(handle, bot, view, vending, nextEndgamePerk, now);
                }
            }
        }
        return false;
    }

    /**
     * Exact AiPlan-parity urgent refill selector:
     * <ol>
     *   <li><b>Zapper</b> (any tier): refill when total ammo &le; 40%.</li>
     *   <li><b>Rainbow Rifle</b>: ONLY after upgraded ({@code upgradeLevel > 0}), refill at &le; 20%.</li>
     *   <li><b>Gold Digger</b>: ONLY after upgraded ({@code upgradeLevel > 0}), refill at &le; 40%.</li>
     * </ol>
     * Un-upgraded base Rainbow Rifle / Gold Digger, Shotguns, Pistol, and Rifle are NEVER actively refilled!
     */
    private int findUrgentRefillSlot(final Player bot, final GamePlayer gp, final int round) {
        final int zapperSlot = findLowAmmoSlotForFamily(bot, gp, WeaponFamily.ZAPPER, false, 0.40);
        if (zapperSlot >= 0) {
            return zapperSlot;
        }
        final int rainbowSlot = findLowAmmoSlotForFamily(bot, gp, WeaponFamily.RAINBOW_RIFLE, true, 0.20);
        if (rainbowSlot >= 0) {
            return rainbowSlot;
        }
        return findLowAmmoSlotForFamily(bot, gp, WeaponFamily.GOLD_DIGGER, true, 0.40);
    }

    private int findLowAmmoSlotForFamily(final Player bot, final GamePlayer gp,
                                         final WeaponFamily family, final boolean requireUpgraded,
                                         final double threshold) {
        for (int slot = 0; slot < 9; slot++) {
            final WeaponType weapon = actions.weaponOf(bot.getInventory().getItem(slot));
            if (weapon == null || !weapon.isFirearm() || weapon.getFamily() != family) {
                continue;
            }
            if (requireUpgraded && weapon.getUpgradeLevel() <= 0) {
                continue;
            }
            final WeaponState state = gp.getWeapon(weapon);
            if (state != null && totalAmmoRatio(weapon, state) <= threshold) {
                return slot;
            }
        }
        return -1;
    }

    private boolean isOwnLuckyChestBusy(final Player bot, final GameView view, final long now) {
        final ComponentDefinition chest = findComponent(view, ComponentType.LUCKY_CHEST,
                DEFAULT_LUCKY_CHEST_ID);
        if (chest == null || bot.getWorld() == null) {
            return false;
        }
        final ChestState state = inspectLuckyChest(bot.getWorld(), view, chest, now);
        return state.state() != ChestVisualState.IDLE && isChestOwnedBy(state, bot);
    }

    /**
     * Smart AiPlan Auto-Refill:
     * - Never wastes gold refilling Pistol or Rifle in early rounds (R1-R7).
     * - Never abandons an active self-owned Lucky Chest roll (prevents refill <-> chest tug-of-war!).
     * - Strictly checks gold >= ammoRefillCost(round) so a broke bot never loops at the station.
     * - Prioritizes Zapper (<=40%), Gold Digger (<=40%), Rainbow Rifle (<=20%).
     */
    private boolean trySmartAutoRefill(final CompanionHandle handle, final Player bot,
                                       final GamePlayer gp, final GameView view, final long now,
                                       final LivingEntity threat) {
        final int round = view == null ? 0 : view.round();
        final long refillCost = ammoRefillCost(round);
        if (!handle.has(CompanionAbility.AUTO_REFILL) || now < handle.nextRefillAtMillis()
                || gp.getGold() < refillCost) {
            return false;
        }
        // Never walk away from our own spinning Lucky Chest mid-roll to refill!
        if (isOwnLuckyChestBusy(bot, view, now)) {
            return false;
        }
        final int refillSlot = findUrgentRefillSlot(bot, gp, round);
        if (refillSlot < 0) {
            return false;
        }
        ComponentDefinition station = findComponent(view, ComponentType.AMMO_REFILL,
                "real_ammo_refill_parkentrance");
        if (station == null) {
            station = nearestComponent(bot, view, ComponentType.AMMO_REFILL, null);
        }
        if (station == null) {
            return false;
        }
        final Location standPos = new Location(bot.getWorld(), -6.5, 71.0, 27.5);
        if (isDestinationBlockedByBlob(standPos, view)) {
            return false;
        }
        final double distToStation = bot.getLocation().distance(standPos);
        // If already right at the station (<= 3.4m), complete the 1-tick refill immediately
        // instead of aborting on a nearby zombie and oscillating back to Lucky Chest!
        if (distToStation > 3.4) {
            if (hasAnyThreatWithinEdge(bot, view, 3.0)
                    || (threat != null && threat.getLocation().distanceSquared(bot.getLocation()) < 10.24)) {
                return false;
            }
            navigator.moveTowardSprintJump(bot, standPos, 0.8, movementSpeed(handle.tier()), 0);
            if (threat != null && handle.has(CompanionAbility.SHOOT)) {
                aimAndShoot(handle, bot, gp, view, threat, now);
            }
            handle.setLastAction("go ammo refill");
            return true;
        }
        // At station: refill every urgent low-ammo main firearm while affordable (no hand swing on floating shop!)
        final Location triggerCenter = blockCenter(bot, station.trigger());
        faceTarget(bot, triggerCenter);
        boolean refilledAny = false;
        for (int tries = 0; tries < 3; tries++) {
            final int slot = findUrgentRefillSlot(bot, gp, round);
            if (slot < 0 || gp.getGold() < refillCost) {
                break;
            }
            final long goldBefore = gp.getGold();
            selectHotbarSync(bot, slot);
            actions.useComponent(bot, station.id());
            if (gp.getGold() < goldBefore) {
                refilledAny = true;
            } else {
                break; // Already full or blocked -> avoid spinning
            }
        }
        ServerPlayerInput.syncEquipment(bot);
        navigator.brake(bot);
        handle.setNextRefillAtMillis(now + (refilledAny ? 2_000L : 800L));
        handle.setLastAction("ammo refill");
        return true;
    }

    /**
     * Smart combat skill evaluation (parity with SmartHandler.findBestLightningPlan):
     * - Heal at HP <= 55%.
     * - Lightning Rod evaluates all live hostiles within 28.0m (10.0m chain radius around primary),
     *   weighting Old One, Giant, World Ender, Mini Space Blaster, Fire Lord, Da Bomb, and clusters,
     *   working both in open combat AND inside the y=73 booth, while strictly protecting Blobs
     *   unless HP <= 35%!
     */
    private void tryCombatSkills(final Player bot, final GamePlayer gp, final GameView view,
                                 final long now, final boolean instaKill, final boolean boothRound,
                                 final boolean holdFireForSaveOne) {
        final double hpRatio = bot.getHealth() / Math.max(1.0, bot.getMaxHealth());
        final SkillType equipped = gp != null ? gp.getSkill() : null;
        final boolean ready = gp != null && gp.getSkillCooldownRemainingMillis(now) <= 0L;
        if (!ready || equipped == null) {
            return;
        }
        if (equipped == SkillType.HEAL) {
            if (hpRatio <= 0.55) {
                actions.useSkill(bot, "heal");
            }
            return;
        }
        if (equipped != SkillType.LIGHTNING_ROD || holdFireForSaveOne) {
            return;
        }

        final List<LivingEntity> live = view.liveZombies();
        if (live.isEmpty()) {
            return;
        }
        final double rangeSq = LIGHTNING_RANGE * LIGHTNING_RANGE;
        final double chainSq = LIGHTNING_CHAIN_RADIUS * LIGHTNING_CHAIN_RADIUS;
        final Location botLoc = bot.getLocation();

        LivingEntity bestPrimary = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        int bestHits = 0;

        for (final LivingEntity primary : live) {
            if (primary == null || !primary.isValid() || primary.isDead()
                    || !primary.getWorld().equals(bot.getWorld())) {
                continue;
            }
            if (primary.getLocation().distanceSquared(botLoc) > rangeSq) {
                continue;
            }
            if (!bot.hasLineOfSight(primary)) {
                continue;
            }
            // Simulate Lightning Rod chain set (primary + nearest <= 10.0m, capped at 50)
            final List<LivingEntity> nearby = new java.util.ArrayList<>();
            final Location pLoc = primary.getLocation();
            for (final LivingEntity other : live) {
                if (other == primary || other == null || !other.isValid() || other.isDead()
                        || !other.getWorld().equals(bot.getWorld())) {
                    continue;
                }
                if (other.getLocation().distanceSquared(pLoc) <= chainSq) {
                    nearby.add(other);
                }
            }
            nearby.sort(Comparator.comparingDouble(e -> e.getLocation().distanceSquared(pLoc)));

            final List<LivingEntity> hitSet = new java.util.ArrayList<>(
                    Math.min(LIGHTNING_MAX_TARGETS, 1 + nearby.size()));
            hitSet.add(primary);
            for (final LivingEntity other : nearby) {
                if (hitSet.size() >= LIGHTNING_MAX_TARGETS) {
                    break;
                }
                hitSet.add(other);
            }

            // Strictly respect protected Blobs in the 10m chain radius unless HP <= 35%
            if (hpRatio > 0.35) {
                boolean hitsProtectedBlob = false;
                for (final LivingEntity hit : hitSet) {
                    if (isProtectedBlob(hit, view, instaKill)) {
                        hitsProtectedBlob = true;
                        break;
                    }
                }
                if (hitsProtectedBlob) {
                    continue;
                }
            }

            double threatScore = 0.0;
            int nonThreatHits = 0;
            for (final LivingEntity hit : hitSet) {
                final double w = lightningThreatWeight(botLoc, hit);
                threatScore += w;
                if (w <= 0.0) {
                    nonThreatHits++;
                }
            }
            double score = threatScore + (threatScore > 0.0
                    ? Math.min(15.0, nonThreatHits * 2.0)
                    : nonThreatHits * 12.0);
            if (isDangerousOldOne(primary)) {
                score += 80.0;
            }
            // In booth defense, slightly prioritize clusters closer to the booth ledge
            if (boothRound && primary.getLocation().distanceSquared(botLoc) <= 10.0 * 10.0) {
                score += 12.0;
            }

            if (score > bestScore + 1.0e-6) {
                bestScore = score;
                bestPrimary = primary;
                bestHits = hitSet.size();
            }
        }

        if (bestPrimary != null && (bestScore >= LIGHTNING_MIN_SCORE || bestHits >= 5)) {
            final Location aimPoint = bestPrimary.getLocation()
                    .add(0.0, bestPrimary.getHeight() * 0.60, 0.0);
            faceTarget(bot, aimPoint);
            actions.useSkill(bot, "lightning_rod");
        }
    }

    /** Matches SmartHandler.mainThreatWeight, extended with World Ender / Fire Lord / Da Bomb. */
    private double lightningThreatWeight(final Location botLoc, final LivingEntity mob) {
        if (mob == null) {
            return 0.0;
        }
        final double dist = mob.getLocation().distance(botLoc);
        if (isWorldEnder(mob)) {
            return 150.0;
        }
        if (isOldOne(mob)) {
            if (isPaperOldOne(mob)) {
                return 0.0;
            }
            return 150.0 + (dist <= 12.0 ? 20.0 : 0.0);
        }
        if (isGiant(mob)) {
            return 115.0 + (dist <= 7.0 ? 20.0 : 0.0);
        }
        if (isMiniSpaceBlaster(mob)) {
            return 55.0 + (dist <= 8.0 ? 45.0 : 0.0);
        }
        if (isFireLord(mob)) {
            return 55.0 + (dist <= 8.0 ? 25.0 : 0.0);
        }
        if (isDaBomb(mob)) {
            return 50.0 + (dist <= 8.0 ? 30.0 : 0.0);
        }
        return 0.0;
    }

    // ------------------------------------------------------------ Server-Side Threat Classification (ThreatUtils / AutoDodge parity)

    private CompanionNavigator.ThreatClassifier threatClassifier(final GameView view, final boolean instaKill) {
        return new CompanionNavigator.ThreatClassifier() {
            @Override
            public double weight(final LivingEntity entity, final double edgeDist) {
                return mobDodgeWeight(entity, view, instaKill);
            }

            @Override
            public boolean isHighThreat(final LivingEntity entity) {
                return isHighThreatRetreatMob(entity);
            }

            @Override
            public boolean isProtectedBlob(final LivingEntity entity) {
                return CompanionBrain.this.isProtectedBlob(entity, view, instaKill);
            }
        };
    }

    private double mobDodgeWeight(final LivingEntity mob, final GameView view, final boolean instaKill) {
        if (mob == null) {
            return 0.0;
        }
        if (isDangerousOldOne(mob)) {
            return 14.0;
        }
        if (isIgnitedChargedCreeper(mob)) {
            return 14.0;
        }
        if (isGiant(mob)) {
            return 16.0;
        }
        if (isWorldEnder(mob)) {
            return 15.0;
        }
        if (isMiniSpaceBlaster(mob) || isFireLord(mob)) {
            return 12.0;
        }
        if (isProtectedBlob(mob, view, instaKill)) {
            return 9.0;
        }
        if (isMoltenZombie(mob)) {
            return 6.0;
        }
        if (mob.getType() == EntityType.IRON_GOLEM) {
            return 1.5;
        }
        return 3.0;
    }

    private static boolean isHighThreatRetreatMob(final Entity e) {
        if (!(e instanceof LivingEntity living)) {
            return false;
        }
        return isGiant(living)
                || isWorldEnder(living)
                || isDangerousOldOne(living)
                || isIgnitedChargedCreeper(living)
                || isMiniSpaceBlaster(living)
                || isFireLord(living);
    }

    private static boolean isCoffeeTntBomb(final Item item) {
        if (item == null) {
            return false;
        }
        if (item.getPersistentDataContainer().has(CLOWN_BALL_PDC_KEY, PersistentDataType.STRING)) {
            return true;
        }
        final ItemStack stack = item.getItemStack();
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        if (stack.getType() == Material.TNT) {
            return true;
        }
        if (stack.getType() != Material.PLAYER_HEAD) {
            return false;
        }
        if (stack.getItemMeta() instanceof SkullMeta skull) {
            if (skull.getPersistentDataContainer().has(CLOWN_BALL_PDC_KEY, PersistentDataType.STRING)) {
                return true;
            }
            final PlayerProfile profile = skull.getPlayerProfile();
            if (profile != null && COFFEE_TNT_PROFILE_ID.equals(profile.getId())) {
                return true;
            }
        }
        return hasHeadTexture(stack, COFFEE_TNT_TEXTURE);
    }

    private static boolean hasHeadTexture(final ItemStack stack, final String textureBase64) {
        if (stack == null || stack.getType() != Material.PLAYER_HEAD || textureBase64 == null) {
            return false;
        }
        if (!(stack.getItemMeta() instanceof SkullMeta skull)) {
            return false;
        }
        final PlayerProfile profile = skull.getPlayerProfile();
        if (profile == null) {
            return false;
        }
        for (final ProfileProperty prop : profile.getProperties()) {
            if ("textures".equals(prop.getName()) && textureBase64.equals(prop.getValue())) {
                return true;
            }
        }
        return false;
    }

    private static boolean isGiant(final Entity e) {
        return e != null && e.getType() == EntityType.GIANT;
    }

    private static boolean isWorldEnder(final Entity e) {
        return e != null && e.getType() == EntityType.WITHER_SKELETON;
    }

    private static boolean isIgnitedChargedCreeper(final Entity e) {
        return e instanceof Creeper creeper && (creeper.isIgnited() || creeper.getFuseTicks() > 0);
    }

    private static boolean isBabyZombie(final LivingEntity mob) {
        return mob instanceof Zombie z && !z.isAdult();
    }

    private static boolean isOldOne(final LivingEntity mob) {
        if (!isBabyZombie(mob)) {
            return false;
        }
        final org.bukkit.inventory.EntityEquipment eq = mob.getEquipment();
        if (eq == null) {
            return false;
        }
        if (hasHeadTexture(eq.getHelmet(), PLANKTON_HELMET_TEXTURE)) {
            return true;
        }
        final ItemStack main = eq.getItemInMainHand();
        return main != null && (main.getType() == Material.DIAMOND_SWORD
                || main.getType() == Material.DIAMOND_AXE);
    }

    private static boolean isDangerousOldOne(final LivingEntity mob) {
        return isOldOne(mob) && !isPaperOldOne(mob);
    }

    private static boolean isPaperOldOne(final LivingEntity mob) {
        if (!isOldOne(mob)) {
            return false;
        }
        final org.bukkit.inventory.EntityEquipment eq = mob.getEquipment();
        final ItemStack main = eq != null ? eq.getItemInMainHand() : null;
        return main != null && main.getType() == Material.PAPER;
    }

    private static boolean isMiniSpaceBlaster(final LivingEntity mob) {
        if (!isBabyZombie(mob) || isOldOne(mob)) {
            return false;
        }
        final org.bukkit.inventory.EntityEquipment eq = mob.getEquipment();
        final ItemStack main = eq != null ? eq.getItemInMainHand() : null;
        return main != null && main.getType() == Material.IRON_HORSE_ARMOR;
    }

    private static boolean isFireLord(final LivingEntity mob) {
        if (mob == null || mob.getType() != EntityType.ZOMBIE) {
            return false;
        }
        final org.bukkit.inventory.EntityEquipment eq = mob.getEquipment();
        final ItemStack main = eq != null ? eq.getItemInMainHand() : null;
        return main != null && main.getType() == Material.BLAZE_ROD;
    }

    private static boolean isMoltenZombie(final LivingEntity mob) {
        if (!(mob instanceof Zombie z) || !z.isAdult()) {
            return false;
        }
        final org.bukkit.inventory.EntityEquipment eq = mob.getEquipment();
        final ItemStack main = eq != null ? eq.getItemInMainHand() : null;
        return main != null && main.getType() == Material.GOLDEN_SWORD;
    }

    private static boolean isDaBomb(final LivingEntity mob) {
        if (!isBabyZombie(mob)) {
            return false;
        }
        final org.bukkit.inventory.EntityEquipment eq = mob.getEquipment();
        return eq != null && hasHeadTexture(eq.getHelmet(), BOB_OMB_TEXTURE);
    }

    // ------------------------------------------------------------ Humanized Perception

    /**
     * Humanized target selection: requires line of sight AND either inside the
     * tier's FOV cone OR within close hearing radius (5.5 blocks). Never targets
     * protected Blobs (growing Blobs, or any economy Blob during Insta-Kill) and
     * skips zombies whose central shot line passes right through a protected Blob!
     */
    private LivingEntity selectPerceivedTarget(final CompanionHandle handle, final Player bot,
                                               final GameView view, final boolean instaKill) {
        final double halfFovCos = Math.cos(Math.toRadians(fovDegrees(handle.tier()) * 0.5));
        final Vector lookDir = bot.getLocation().getDirection().setY(0);
        if (lookDir.lengthSquared() > 0.0001) {
            lookDir.normalize();
        }
        final List<LivingEntity> candidates = view.liveZombies().stream()
                .filter(e -> e != null && e.isValid() && !e.isDead()
                        && e.getWorld().equals(bot.getWorld()))
                .filter(e -> e.getLocation().distanceSquared(bot.getLocation()) <= 40.0 * 40.0)
                .filter(bot::hasLineOfSight)
                .filter(e -> isWithinPerception(bot, lookDir, halfFovCos, e))
                .filter(e -> !shouldHoldFireForBlob(e, bot, view, instaKill))
                .filter(e -> !isShotBlockedByProtectedBlob(bot,
                        e.getLocation().add(0.0, e.getHeight() * 0.55, 0.0), e, view, instaKill, 1.2))
                .toList();
        if (candidates.isEmpty()) {
            return null;
        }
        LivingEntity best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (final LivingEntity mob : candidates) {
            final double dist = bot.getLocation().distance(mob.getLocation());
            double score = 30.0 - dist;
            if (mob.getType() == EntityType.GIANT) {
                score += 22.0;
            } else if (isRangedMob(mob) && dist <= 22.0) {
                score += 12.0; // Prioritize skeletons / blazes / ghasts shooting from afar
            } else if (dist < 5.5) {
                score += 18.0;
            }
            if (dist >= 6.0 && mob.getType() != EntityType.GIANT) {
                final int bucket = Math.floorMod(mob.getUniqueId().hashCode(), 3) + 1;
                if (bucket == handle.slot()) {
                    score += 4.5;
                }
            }
            if (score > bestScore) {
                bestScore = score;
                best = mob;
            }
        }
        return best;
    }

    /**
     * Paper 26.2+ compatible cube size helper: {@link MagmaCube} no longer extends
     * {@link Slime} in Paper 26.2+, so check both interfaces explicitly!
     * Returns raw API size ({@code nbtSize + 1}, minimum 1), or {@code -1} if not a cube.
     */
    private int cubeApiSize(final Entity mob) {
        if (mob instanceof Slime slime) {
            return slime.getSize();
        }
        if (mob instanceof MagmaCube magma) {
            return magma.getSize();
        }
        return -1;
    }

    /**
     * Pure world-state check: whether {@code mob} is an ordinary economy Slime/Magma Blob
     * (excluding Mega Blob / Mega Magma bosses, R25/R35/R56/R57 Mega split-chain rounds,
     * and fixed Size-2/60HP Molten Magma Cubes).
     */
    private boolean isEconomyBlob(final LivingEntity mob, final GameView view) {
        final int apiSize = cubeApiSize(mob);
        if (apiSize < 0) {
            return false;
        }
        final int round = view == null ? 0 : view.round();
        // R25 Mega Blob, R35 Mega Magma, R56/R57 Mega rounds: split children do NOT grow!
        if (round == 25 || round == 35 || round == 56 || round == 57) {
            return false;
        }
        final double maxHp = mob.getMaxHealth();
        if (apiSize >= 12 || maxHp >= 260.0) {
            return false; // Mega Blob / Mega Magma king
        }
        if (mob.getType() == EntityType.MAGMA_CUBE || mob instanceof MagmaCube) {
            // Fixed Magma Cube (Molten Zombie / Fire Lord death summon): NBT Size 2 -> API size 3, 60 HP
            if ((apiSize == 3 || apiSize == 2) && Math.abs(maxHp - 60.0) <= 3.0) {
                return false;
            }
        }
        return true;
    }

    /**
     * Pure world-state check: whether {@code mob} is a still-growing Slime/Magma Blob.
     * In Paper 26.2+, API size = NBT Size + 1:
     * <ul>
     *   <li>Slime Blob caps at NBT Size 8 (API size 9, 150 HP)</li>
     *   <li>Magma Blob caps at NBT Size 9 (API size 10, 250 HP)</li>
     * </ul>
     */
    private boolean isGrowingFarmedBlob(final LivingEntity mob, final GameView view) {
        if (!isEconomyBlob(mob, view)) {
            return false;
        }
        final int apiSize = cubeApiSize(mob);
        if (mob.getType() == EntityType.MAGMA_CUBE || mob instanceof MagmaCube) {
            return apiSize < 10;
        }
        return apiSize < 9;
    }

    /**
     * Whether {@code mob} should be protected from gunfire / AoE:
     * <ul>
     *   <li>Always protect still-growing Slime/Magma Blobs so they reach full hit-gold size.</li>
     *   <li>During Insta-Kill, ALSO protect full-grown economy Blobs (killing a 150-250 HP Blob
     *       for 50G instead of farming 500-1000G+ in hit-gold is a massive economic loss!).</li>
     * </ul>
     */
    private boolean isProtectedBlob(final LivingEntity mob, final GameView view, final boolean instaKill) {
        if (instaKill) {
            return isEconomyBlob(mob, view);
        }
        return isGrowingFarmedBlob(mob, view);
    }

    private boolean shouldHoldFireForBlob(final LivingEntity mob, final Player bot,
                                          final GameView view, final boolean instaKill) {
        if (!isProtectedBlob(mob, view, instaKill)) {
            return false;
        }
        // Only break Blob protection in true near-death emergencies when this exact Blob is on our face
        final double hpRatio = bot.getHealth() / Math.max(1.0, bot.getMaxHealth());
        if (hpRatio <= 0.35 && edgeDistance(bot, mob) <= 2.2) {
            return false;
        }
        return true;
    }

    /**
     * Checks whether firing from {@code bot} toward {@code aimPoint} with weapon spread
     * {@code spreadDeg} would pass through or clip any protected Blob along the line of fire!
     * Prevents Rainbow Rifle / Shotgun / hitscan shots aimed at zombies behind a small Blob
     * from accidentally killing the Blob.
     */
    private boolean isShotBlockedByProtectedBlob(final Player bot, final Location aimPoint,
                                                 final LivingEntity target, final GameView view,
                                                 final boolean instaKill, final double spreadDeg) {
        if (bot == null || aimPoint == null || view == null || bot.getWorld() == null) {
            return false;
        }
        final Location eye = bot.getEyeLocation();
        final Vector ray = aimPoint.toVector().subtract(eye.toVector());
        final double rayLen = ray.length();
        if (rayLen < 0.2) {
            return false;
        }
        final Vector dir = ray.clone().multiply(1.0 / rayLen);
        final double spreadTan = Math.tan(Math.toRadians(Math.max(0.0, spreadDeg)));

        for (final LivingEntity mob : view.liveZombies()) {
            if (mob == null || !mob.isValid() || mob.isDead()
                    || mob.equals(target)
                    || !mob.getWorld().equals(bot.getWorld())
                    || !shouldHoldFireForBlob(mob, bot, view, instaKill)) {
                continue;
            }
            final double hw = mob.getWidth() * 0.5;
            final double hh = mob.getHeight() * 0.5;
            final Vector blobCenter = mob.getLocation().toVector().add(new Vector(0.0, hh, 0.0));
            final Vector toBlob = blobCenter.clone().subtract(eye.toVector());
            final double proj = toBlob.dot(dir);
            // Ignore blobs strictly behind the shooter or far behind the target
            if (proj < -hw || proj > rayLen + hw + 1.5) {
                continue;
            }
            final double clampedT = Math.max(0.0, Math.min(rayLen + hw, proj));
            final Vector closest = eye.toVector().add(dir.clone().multiply(clampedT));
            final double horizDist = Math.hypot(closest.getX() - blobCenter.getX(),
                    closest.getZ() - blobCenter.getZ());
            final double vertDist = Math.abs(closest.getY() - blobCenter.getY());
            final double spreadMargin = spreadTan * Math.max(0.0, clampedT);
            if (horizDist <= hw + 0.55 + spreadMargin && vertDist <= hh + 0.45 + spreadMargin) {
                return true;
            }
        }
        return false;
    }

    private double edgeDistance(final Player bot, final LivingEntity mob) {
        return Math.max(0.0, bot.getLocation().distance(mob.getLocation()) - mob.getWidth() * 0.5);
    }

    private List<LivingEntity> nearbyThreatsByEdge(final Player bot, final GameView view,
                                                   final double maxEdgeDist) {
        final List<LivingEntity> result = new java.util.ArrayList<>();
        for (final LivingEntity mob : view.liveZombies()) {
            if (mob != null && mob.isValid() && !mob.isDead()
                    && mob.getWorld().equals(bot.getWorld())
                    && edgeDistance(bot, mob) <= maxEdgeDist) {
                result.add(mob);
            }
        }
        return result;
    }

    private boolean hasAnyThreatWithinEdge(final Player bot, final GameView view,
                                           final double maxEdgeDist) {
        for (final LivingEntity mob : view.liveZombies()) {
            if (mob != null && mob.isValid() && !mob.isDead()
                    && mob.getWorld().equals(bot.getWorld())
                    && edgeDistance(bot, mob) <= maxEdgeDist) {
                return true;
            }
        }
        return false;
    }

    private LivingEntity nearestProtectedBlobByEdge(final Player bot, final GameView view,
                                                    final boolean instaKill, final double maxEdgeDist) {
        LivingEntity best = null;
        double bestEdge = maxEdgeDist;
        for (final LivingEntity mob : view.liveZombies()) {
            if (mob == null || !mob.isValid() || mob.isDead()
                    || !mob.getWorld().equals(bot.getWorld())
                    || !isProtectedBlob(mob, view, instaKill)) {
                continue;
            }
            final double edge = edgeDistance(bot, mob);
            if (edge <= bestEdge) {
                bestEdge = edge;
                best = mob;
            }
        }
        return best;
    }

    /** Returns true if a growing Blob is physically camping on top of {@code dest} (e.g. blocking a shop). */
    private boolean isDestinationBlockedByBlob(final Location dest, final GameView view) {
        if (dest == null || dest.getWorld() == null || view == null) {
            return false;
        }
        final boolean instaKill = view.session() != null
                && view.session().isPowerUpActive(PowerUpType.INSTA_KILL, System.currentTimeMillis());
        for (final LivingEntity mob : view.liveZombies()) {
            if (mob == null || !mob.isValid() || mob.isDead()
                    || !mob.getWorld().equals(dest.getWorld())
                    || !isProtectedBlob(mob, view, instaKill)) {
                continue;
            }
            final double blockRadius = mob.getWidth() * 0.5 + 2.4;
            if (mob.getLocation().distanceSquared(dest) <= blockRadius * blockRadius) {
                return true;
            }
        }
        return false;
    }

    private boolean isWithinPerception(final Player bot, final Vector lookDir,
                                       final double halfFovCos, final LivingEntity mob) {
        final double distSq = mob.getLocation().distanceSquared(bot.getLocation());
        if (distSq <= HEARING_RADIUS * HEARING_RADIUS) {
            return true; // Close enough to hear/sense behind
        }
        final Vector toMob = mob.getLocation().toVector()
                .subtract(bot.getLocation().toVector()).setY(0);
        if (toMob.lengthSquared() < 0.0001) {
            return true;
        }
        toMob.normalize();
        return lookDir.dot(toMob) >= halfFovCos;
    }

    private double fovDegrees(final CompanionTier tier) {
        return switch (tier) {
            case LOW -> 95.0;
            case MID -> 115.0;
            case HIGH -> 135.0;
            case EXTREME -> 150.0;
        };
    }

    private LivingEntity selectStragglerTarget(final CompanionHandle handle, final Player bot,
                                               final GameView view, final boolean instaKill) {
        final List<LivingEntity> all = view.liveZombies().stream()
                .filter(e -> e != null && e.isValid() && !e.isDead()
                        && e.getWorld().equals(bot.getWorld()))
                .filter(e -> !shouldHoldFireForBlob(e, bot, view, instaKill))
                .sorted(Comparator.comparingDouble(e ->
                        e.getLocation().distanceSquared(bot.getLocation())))
                .toList();
        if (all.isEmpty()) {
            return null;
        }
        final int pick = Math.min(all.size() - 1, Math.max(0, handle.slot() - 1));
        return all.get(pick);
    }

    /**
     * Commits to a straggler hunt goal for up to 5s (clear early if reached <= 2.5m
     * or target dies / becomes shootable) to eliminate oscillation. Routes to an
     * unlocked window's trigger tile whenever the straggler is within 7.0m of it!
     */
    private boolean followCommittedOrPickHunt(final CompanionHandle handle, final Player bot,
                                              final GameView view, final long now,
                                              final boolean instaKill, final boolean useFlank,
                                              final double speed, final int goalRange) {
        final Location committed = handle.committedHuntGoal();
        if (committed != null) {
            boolean valid = committed.getWorld() != null
                    && committed.getWorld().equals(bot.getWorld())
                    && now < handle.huntCommitUntilMillis()
                    && bot.getLocation().distance(committed) > 2.5;
            if (valid && handle.committedHuntTargetId() != null) {
                final Entity target = Bukkit.getEntity(handle.committedHuntTargetId());
                if (!(target instanceof LivingEntity living) || !living.isValid() || living.isDead()) {
                    valid = false;
                } else if (bot.hasLineOfSight(living)
                        && living.getLocation().distanceSquared(bot.getLocation()) <= 36.0 * 36.0) {
                    // Already in LOS (just outside current FOV) -> turn toward it so next tick shoots immediately!
                    faceTarget(bot, living.getEyeLocation());
                    handle.clearHuntCommit();
                    return true;
                }
            }
            if (valid) {
                navigator.moveToward(bot, committed, 2.5, speed, goalRange);
                return true;
            }
            handle.clearHuntCommit();
        }
        final LivingEntity straggler = selectStragglerTarget(handle, bot, view, instaKill);
        if (straggler == null) {
            return false;
        }
        final Location windowTrigger = findNearestUnlockedWindowTrigger(bot, view, straggler.getLocation(), 7.0);
        final Location goal;
        if (windowTrigger != null) {
            goal = windowTrigger;
        } else if (useFlank) {
            goal = flankPosition(handle.slot(), bot.getLocation(), straggler.getLocation(), 5.0);
        } else {
            goal = straggler.getLocation();
        }
        handle.commitHuntGoal(goal, straggler.getUniqueId(), now + HUNT_COMMIT_MILLIS);
        navigator.moveToward(bot, goal, windowTrigger != null ? 2.0 : 3.0, speed, goalRange);
        return true;
    }

    private Location findNearestUnlockedWindowTrigger(final Player bot, final GameView view,
                                                      final Location mobPos, final double maxDist) {
        if (view == null || view.map() == null || mobPos == null || bot.getWorld() == null) {
            return null;
        }
        Location best = null;
        double bestSq = maxDist * maxDist;
        for (final WindowDefinition w : view.map().windows()) {
            if (!isWindowAreaUnlocked(view, w.area())) {
                continue;
            }
            final Location triggerLoc = blockCenter(bot, w.trigger());
            final double dSq = mobPos.distanceSquared(triggerLoc);
            if (dSq <= bestSq) {
                bestSq = dSq;
                best = triggerLoc;
            }
        }
        return best;
    }

    private boolean isWindowAreaUnlocked(final GameView view, final String area) {
        if (area == null || area.isBlank()) {
            return true;
        }
        if (view.map() != null && view.map().isStartArea(area)) {
            return true;
        }
        if ("park_entrance".equalsIgnoreCase(area)) {
            return true;
        }
        if (view.map() != null) {
            for (final DoorDefinition door : view.map().doors()) {
                if (area.equalsIgnoreCase(door.area()) && isDoorOpen(view, door.id())) {
                    return true;
                }
            }
        }
        return switch (area.toLowerCase(Locale.ROOT)) {
            case "roller_coaster" -> isDoorOpen(view, DOOR_ROLLER_COASTER);
            case "ferris_wheel" -> isDoorOpen(view, DOOR_FERRIS_WHEEL);
            case "bumper_cars" -> isDoorOpen(view, DOOR_BUMPER_CARS);
            default -> false;
        };
    }

    // ------------------------------------------------------------ Helpers

    private boolean approachAndOpenDoor(final CompanionHandle handle, final Player bot,
                                        final GameView view, final String doorId) {
        final Location stand = switch (doorId) {
            case DOOR_ROLLER_COASTER -> new Location(bot.getWorld(), -11.5, 71.0, 21.5);
            case DOOR_FERRIS_WHEEL -> new Location(bot.getWorld(), 10.5, 71.0, 21.5);
            case DOOR_BUMPER_CARS -> new Location(bot.getWorld(), 10.5, 71.0, 4.5);
            default -> null;
        };
        return approachDoorStand(handle, bot, view, doorId, stand);
    }

    private boolean approachDoorStand(final CompanionHandle handle, final Player bot,
                                      final GameView view, final String doorId,
                                      final Location standOverride) {
        final DoorDefinition door = findDoor(view, doorId);
        if (door == null) {
            return false;
        }
        final Location target = standOverride != null ? standOverride : blockCenter(bot, door.trigger());
        if (isDestinationBlockedByBlob(target, view)) {
            return false;
        }
        if (bot.getLocation().distance(target) <= 3.2) {
            faceTarget(bot, blockCenter(bot, door.trigger()));
            actions.openDoor(bot, door.id());
            navigator.brake(bot);
            handle.setNextShopAtMillis(System.currentTimeMillis() + 1_200L);
            handle.setLastAction("open " + door.id());
            return true;
        }
        navigator.moveToward(bot, target, 0.85, movementSpeed(handle.tier()), standOverride != null ? 0 : 1);
        handle.setLastAction("go " + door.id());
        return true;
    }

    private boolean approachStandAndUse(final CompanionHandle handle, final Player bot,
                                        final GameView view, final Location standPos,
                                        final ComponentDefinition component,
                                        final String action, final long now) {
        return approachStandAndUse(handle, bot, view, standPos, component, action, now, -1);
    }

    private boolean approachStandAndUse(final CompanionHandle handle, final Player bot,
                                        final GameView view, final Location standPos,
                                        final ComponentDefinition component,
                                        final String action, final long now,
                                        final int requiredHotbarSlot) {
        if (isDestinationBlockedByBlob(standPos, view)) {
            return false;
        }
        if (bot.getLocation().distance(standPos) > 2.8) {
            navigator.moveToward(bot, standPos, 0.8, movementSpeed(handle.tier()), 0);
            handle.setLastAction("go " + action);
            return true;
        }
        if (requiredHotbarSlot >= 0) {
            selectHotbarSync(bot, requiredHotbarSlot);
        }
        // Only physical button/chest blocks play a hand swing; floating shops (armor/weapon/ammo) do not!
        if (component.type() == ComponentType.ULTIMATE_MACHINE
                || component.type() == ComponentType.LUCKY_CHEST) {
            swingAndFace(bot, blockCenter(bot, component.trigger()));
        } else {
            faceTarget(bot, blockCenter(bot, component.trigger()));
        }
        actions.useComponent(bot, component.id());
        ServerPlayerInput.syncEquipment(bot);
        navigator.brake(bot);
        handle.setNextShopAtMillis(now + 1_100L);
        handle.setLastAction(action);
        return true;
    }

    /** Walks to Bumper Cars Perk Vending (15.5, 71, -6.5), opens GUI, clicks the perk slot, and closes. */
    private boolean approachAndBuyPerk(final CompanionHandle handle, final Player bot,
                                       final GameView view, final ComponentDefinition vending,
                                       final PerkType perk, final long now) {
        final Location standPos = new Location(bot.getWorld(), 15.5, 71.0, -6.5);
        if (isDestinationBlockedByBlob(standPos, view)) {
            return false;
        }
        if (bot.getLocation().distance(standPos) > 2.8) {
            navigator.moveToward(bot, standPos, 0.8, movementSpeed(handle.tier()), 0);
            handle.setLastAction("go perk " + perk.getId());
            return true;
        }
        faceTarget(bot, blockCenter(bot, vending.trigger()));
        actions.useComponent(bot, vending.id());
        final int rawSlot = switch (perk) {
            case SPEED -> 11;
            case FROZEN_BULLETS -> 12;
            case QUICK_FIRE -> 13;
            case QUICK_REVIVE -> 14;
            case EXTRA_HEALTH -> 15;
            case ULTIMATE -> 16;
            default -> -1;
        };
        if (rawSlot >= 0) {
            final InventoryView invView = bot.getOpenInventory();
            if (invView != null && invView.getTopInventory().getSize() >= 27) {
                final InventoryClickEvent click = new InventoryClickEvent(
                        invView, InventoryType.SlotType.CONTAINER, rawSlot,
                        ClickType.LEFT, InventoryAction.PICKUP_ALL);
                Bukkit.getPluginManager().callEvent(click);
                bot.closeInventory();
            }
        }
        ServerPlayerInput.syncEquipment(bot);
        navigator.brake(bot);
        handle.setNextShopAtMillis(now + 1_200L);
        handle.setLastAction("buy perk " + perk.getId());
        return true;
    }

    private long extraHealthNextCost(final int currentTier) {
        return switch (currentTier) {
            case 0 -> 500L;
            case 1 -> 1_000L;
            case 2 -> 2_000L;
            case 3 -> 5_000L;
            case 4 -> 10_000L;
            default -> 20_000L;
        };
    }

    /** Secondary upgrade priority at Ferris Ultimate Machine: Rainbow Rifle III -> Gold Digger V. */
    private int findNextSecondaryUltimateSlot(final Player bot) {
        final int rainbowSlot = findUnmaxedFamilySlot(bot, WeaponFamily.RAINBOW_RIFLE);
        if (rainbowSlot >= 0) {
            return rainbowSlot;
        }
        return findUnmaxedFamilySlot(bot, WeaponFamily.GOLD_DIGGER);
    }

    private int findUnmaxedFamilySlot(final Player bot, final WeaponFamily family) {
        for (int slot = 0; slot < 9; slot++) {
            final WeaponType type = actions.weaponOf(bot.getInventory().getItem(slot));
            if (type != null && type.getFamily() == family && !type.isMaxUpgrade()) {
                return slot;
            }
        }
        return -1;
    }

    private boolean approachAndUse(final CompanionHandle handle, final Player bot,
                                   final ComponentDefinition component, final String action,
                                   final long now) {
        final Location target = blockCenter(bot, component.trigger());
        if (bot.getLocation().distance(target) > SHOP_INTERACT_RANGE) {
            navigator.moveToward(bot, target, 2.5, movementSpeed(handle.tier()), 2);
            handle.setLastAction("go " + action);
            return true;
        }
        if (component.type() == ComponentType.ULTIMATE_MACHINE
                || component.type() == ComponentType.LUCKY_CHEST) {
            swingAndFace(bot, target);
        } else {
            faceTarget(bot, target);
        }
        actions.useComponent(bot, component.id());
        ServerPlayerInput.syncEquipment(bot);
        navigator.brake(bot);
        handle.setNextShopAtMillis(now + 1_500L);
        handle.setLastAction(action);
        return true;
    }

    private boolean isDoorOpen(final GameView view, final String doorId) {
        return view.session() != null && view.session().isDoorOpen(doorId);
    }

    private DoorDefinition findDoor(final GameView view, final String doorId) {
        if (view.map() == null) {
            return null;
        }
        for (final DoorDefinition door : view.map().doors()) {
            if (door.id().equalsIgnoreCase(doorId)) {
                return door;
            }
        }
        return null;
    }

    private ComponentDefinition findComponent(final GameView view, final ComponentType type,
                                              final String preferredId) {
        if (view.map() == null) {
            return null;
        }
        ComponentDefinition fallback = null;
        for (final ComponentDefinition c : view.map().components()) {
            if (c.type() != type) {
                continue;
            }
            if (preferredId != null && c.id().equalsIgnoreCase(preferredId)) {
                return c;
            }
            if (fallback == null) {
                fallback = c;
            }
        }
        return fallback;
    }

    private ComponentDefinition nearestComponent(final Player bot, final GameView view,
                                                 final ComponentType type, final String weaponId) {
        if (view.map() == null) {
            return null;
        }
        ComponentDefinition best = null;
        double bestDistance = 40.0 * 40.0;
        for (final ComponentDefinition component : view.map().components()) {
            if (component.type() != type) {
                continue;
            }
            if (weaponId != null && !weaponId.equalsIgnoreCase(component.weaponId())) {
                continue;
            }
            final double distance = bot.getLocation().distanceSquared(
                    blockCenter(bot, component.trigger()));
            if (distance < bestDistance) {
                bestDistance = distance;
                best = component;
            }
        }
        return best;
    }

    private boolean hasGraduatedLoadout(final Player bot, final GamePlayer gp) {
        return ownsFamily(bot, WeaponFamily.ZAPPER)
                && ownsFamily(bot, WeaponFamily.RAINBOW_RIFLE)
                && ownsFamily(bot, WeaponFamily.GOLD_DIGGER)
                && gp != null && gp.getSkill() == SkillType.LIGHTNING_ROD;
    }

    private boolean ownsAnyChestWeapon(final Player bot) {
        return ownsFamily(bot, WeaponFamily.ZAPPER)
                || ownsFamily(bot, WeaponFamily.RAINBOW_RIFLE)
                || ownsFamily(bot, WeaponFamily.GOLD_DIGGER)
                || ownsFamily(bot, WeaponFamily.DOUBLE_BARREL_SHOTGUN);
    }

    private boolean ownsFamily(final Player bot, final WeaponFamily family) {
        for (int slot = 0; slot < 9; slot++) {
            final WeaponType type = actions.weaponOf(bot.getInventory().getItem(slot));
            if (type != null && type.getFamily() == family) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------ Smart Lucky Chest Claim & Ownership

    private enum ChestVisualState {
        IDLE,
        ROLLING,
        READY_TO_CLAIM
    }

    private record ChestState(ChestVisualState state, String label, UUID ownerUuid, String ownerName) {
        static final ChestState IDLE = new ChestState(ChestVisualState.IDLE, "", null, null);
    }

    private Location luckyChestCenter(final org.bukkit.World world, final ComponentDefinition chest) {
        if (chest != null && chest.allTriggers() != null && !chest.allTriggers().isEmpty()) {
            double sx = 0.0;
            double sy = 0.0;
            double sz = 0.0;
            for (final io.github.zombiesaa.map.BlockPos p : chest.allTriggers()) {
                sx += p.centerX();
                sy += p.y();
                sz += p.centerZ();
            }
            final double n = chest.allTriggers().size();
            return new Location(world, sx / n, sy / n + 1.5, sz / n);
        }
        return new Location(world, -23.5, 72.5, 32.5);
    }

    private Location luckyChestStandLocation(final org.bukkit.World world, final ComponentDefinition chest) {
        if (chest != null && DEFAULT_LUCKY_CHEST_ID.equalsIgnoreCase(chest.id())) {
            return new Location(world, -23.5, 71.0, 31.5);
        }
        if (chest != null && chest.trigger() != null) {
            return new Location(world, chest.trigger().centerX(), chest.trigger().y(), chest.trigger().centerZ() - 1.0);
        }
        return new Location(world, -23.5, 71.0, 31.5);
    }

    private void tryOpenLuckyChest(final CompanionHandle handle, final Player bot,
                                   final GamePlayer gp, final ComponentDefinition chest,
                                   final long now, final boolean shoppingSpree, final String actionName) {
        final long goldBefore = gp.getGold();
        swingAndFace(bot, luckyChestCenter(bot.getWorld(), chest));
        actions.useComponent(bot, chest.id());
        ServerPlayerInput.syncEquipment(bot);
        navigator.brake(bot);
        handle.setNextShopAtMillis(now + (shoppingSpree ? 1_500L : 1_100L));
        handle.setLastAction(actionName);
        releaseChestApproachReservation(chest.id(), bot.getUniqueId());
        if (gp.getGold() < goldBefore) {
            // Gold was deducted -> this exact companion is guaranteed to own the active roll & claim window.
            final long maxDuration = shoppingSpree ? 16_000L : 22_000L;
            luckyChestLocks.put(chest.id(), new LuckyChestLock(
                    bot.getUniqueId(), bot.getName(), now, now + maxDuration));
        }
    }

    private boolean tryReserveChestApproach(final String chestId, final Player bot,
                                            final double distSq, final long now) {
        final BotReservation existing = chestApproachReservations.get(chestId);
        if (existing != null && now <= existing.untilMillis
                && !existing.botId.equals(bot.getUniqueId())) {
            // Allow a strictly much closer companion (at least 4 blocks closer) to take over
            final Player holder = Bukkit.getPlayer(existing.botId);
            if (holder != null && holder.isOnline() && distSq + 16.0 >= existing.distanceSq) {
                return false;
            }
        }
        chestApproachReservations.put(chestId,
                new BotReservation(bot.getUniqueId(), distSq, now + CHEST_APPROACH_LEASE_MILLIS));
        return true;
    }

    private void releaseChestApproachReservation(final String chestId, final UUID botId) {
        final BotReservation existing = chestApproachReservations.get(chestId);
        if (existing != null && existing.botId.equals(botId)) {
            chestApproachReservations.remove(chestId);
        }
    }

    private boolean tryReservePowerUp(final UUID itemId, final Player bot,
                                      final double distSq, final long now) {
        final BotReservation existing = powerUpReservations.get(itemId);
        if (existing != null && now <= existing.untilMillis
                && !existing.botId.equals(bot.getUniqueId())) {
            final Player holder = Bukkit.getPlayer(existing.botId);
            if (holder != null && holder.isOnline() && distSq + 9.0 >= existing.distanceSq) {
                return false;
            }
        }
        powerUpReservations.put(itemId,
                new BotReservation(bot.getUniqueId(), distSq, now + POWERUP_CLAIM_LEASE_MILLIS));
        return true;
    }

    private void releasePowerUpReservation(final UUID itemId, final UUID botId) {
        if (itemId == null) {
            return;
        }
        final BotReservation existing = powerUpReservations.get(itemId);
        if (existing != null && existing.botId.equals(botId)) {
            powerUpReservations.remove(itemId);
        }
    }

    /**
     * Exact ownership check: prefers UUID equality, falling back to exact
     * case-insensitive player name equality (NEVER substring {@code contains},
     * which would confuse {@code AICompanion} with {@code AICompanion2}/{@code AICompanion3}).
     */
    private boolean isChestOwnedBy(final ChestState chestState, final Player bot) {
        if (chestState == null || bot == null) {
            return false;
        }
        if (chestState.ownerUuid() != null) {
            return chestState.ownerUuid().equals(bot.getUniqueId());
        }
        if (chestState.ownerName() != null && !chestState.ownerName().isBlank()) {
            return chestState.ownerName().equalsIgnoreCase(bot.getName());
        }
        return false;
    }

    /**
     * Extracts the exact opener player name from ZombiesAA's rolling hologram line:
     * {@code "<opener> 正在抽奖……"} (ZH) or {@code "<opener> is rolling..."} (EN).
     */
    private String parseRollingOpenerName(final String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        final String[] lines = text.split("\\R");
        for (final String rawLine : lines) {
            final String line = rawLine.trim();
            if (line.isEmpty()) {
                continue;
            }
            for (final String marker : new String[]{"正在抽奖", "正在抽取", "is rolling"}) {
                final int idx = line.toLowerCase(Locale.ROOT).indexOf(marker);
                if (idx > 0) {
                    final String candidate = line.substring(0, idx).trim();
                    if (!candidate.isEmpty()) {
                        return candidate;
                    }
                }
            }
        }
        return null;
    }

    private UUID resolveExactPlayerUuid(final GameView view, final String exactName) {
        if (exactName == null || exactName.isBlank()) {
            return null;
        }
        if (view != null) {
            for (final Player p : view.onlinePlayers()) {
                if (p != null && exactName.equalsIgnoreCase(p.getName())) {
                    return p.getUniqueId();
                }
            }
        }
        final Player exact = Bukkit.getPlayerExact(exactName);
        return exact != null ? exact.getUniqueId() : null;
    }

    /**
     * Inspects ArmorStand/TextDisplay holograms above the Lucky Chest across the whole map
     * (no 22-block blind spot!) and fuses them with {@link #luckyChestLocks} so every AI
     * knows both the true state (IDLE / ROLLING / READY_TO_CLAIM) and the exact owner.
     */
    private ChestState inspectLuckyChest(final org.bukkit.World world, final GameView view,
                                         final ComponentDefinition chest, final long now) {
        if (world == null || chest == null) {
            return ChestState.IDLE;
        }
        final String chestId = chest.id();
        final Location center = luckyChestCenter(world, chest);
        boolean rolling = false;
        String claimLabel = null;
        String parsedOpenerName = null;

        for (final Entity entity : world.getNearbyEntities(center, 3.8, 4.5, 3.8)) {
            if (!entity.isValid()) {
                continue;
            }
            net.kyori.adventure.text.Component comp = null;
            if (entity instanceof ArmorStand stand) {
                comp = stand.customName();
            } else if (entity instanceof TextDisplay display) {
                comp = display.text();
            }
            if (comp == null) {
                continue;
            }
            final String text = PlainTextComponentSerializer.plainText().serialize(comp);
            if (text == null || text.isBlank()) {
                continue;
            }
            final String lower = text.toLowerCase(Locale.ROOT);
            if (lower.contains("领取") || lower.contains("claim")) {
                claimLabel = lower;
                continue;
            }
            final String opener = parseRollingOpenerName(text);
            if (opener != null) {
                rolling = true;
                parsedOpenerName = opener;
            } else if (lower.contains("抽奖") || lower.contains("抽取")
                    || lower.contains("rolling") || lower.contains("……") || lower.contains("...")) {
                rolling = true;
            }
        }

        LuckyChestLock lock = luckyChestLocks.get(chestId);
        if (lock != null && now > lock.expiresAtMillis) {
            luckyChestLocks.remove(chestId);
            lock = null;
        }

        if (rolling) {
            if (parsedOpenerName != null) {
                final UUID resolvedUuid = resolveExactPlayerUuid(view, parsedOpenerName);
                if (lock == null
                        || (resolvedUuid != null && !resolvedUuid.equals(lock.ownerUuid))
                        || (lock.ownerName != null && !parsedOpenerName.equalsIgnoreCase(lock.ownerName))) {
                    lock = new LuckyChestLock(resolvedUuid, parsedOpenerName, now, now + 22_000L);
                    luckyChestLocks.put(chestId, lock);
                } else {
                    if (lock.ownerUuid == null && resolvedUuid != null) {
                        lock.ownerUuid = resolvedUuid;
                    }
                    lock.ownerName = parsedOpenerName;
                }
            }
            return new ChestState(ChestVisualState.ROLLING, "",
                    lock != null ? lock.ownerUuid : null,
                    lock != null ? lock.ownerName : parsedOpenerName);
        }

        if (claimLabel != null) {
            if (lock != null) {
                lock.revealed = true;
                // Keep lock alive for the full 10s claim window
                lock.expiresAtMillis = Math.max(lock.expiresAtMillis, now + 10_500L);
                return new ChestState(ChestVisualState.READY_TO_CLAIM, claimLabel,
                        lock.ownerUuid, lock.ownerName);
            }
            // Unknown owner (e.g. plugin reloaded mid-claim) -> never let AIs blindly steal it
            return new ChestState(ChestVisualState.READY_TO_CLAIM, claimLabel, null, null);
        }

        // Neither ROLLING nor READY_TO_CLAIM hologram present:
        // - If we already saw the reward revealed (lock.revealed == true), the claim hologram disappearing
        //   means the reward was successfully claimed or expired -> safely unlock!
        // - If NOT yet revealed (still rolling), NEVER drop a payment-confirmed lock early on a single
        //   missed hologram frame (e.g. MapRuntime price-line refresh), otherwise the owner loses claim rights!
        if (lock != null) {
            if (lock.revealed) {
                luckyChestLocks.remove(chestId);
            } else if (now - lock.openedAtMillis < 10_500L) {
                return new ChestState(ChestVisualState.ROLLING, "", lock.ownerUuid, lock.ownerName);
            } else {
                luckyChestLocks.remove(chestId);
            }
        }
        return ChestState.IDLE;
    }

    /**
     * Claims worthy Lucky Chest rewards (Zapper, Rainbow Rifle, Gold Digger,
     * Lightning Rod, Heal, DBSG, etc.) ONLY if this exact companion opened the chest,
     * while strictly rejecting Flamethrower and The Puncher!
     */
    private boolean tryHandlePendingLuckyChest(final CompanionHandle handle, final Player bot,
                                               final GamePlayer gp, final GameView view,
                                               final long now, final LivingEntity threat,
                                               final boolean holdFire) {
        final ComponentDefinition chest = findComponent(view, ComponentType.LUCKY_CHEST,
                DEFAULT_LUCKY_CHEST_ID);
        if (chest == null) {
            return false;
        }
        final ChestState chestState = inspectLuckyChest(bot.getWorld(), view, chest, now);
        if (chestState.state() != ChestVisualState.READY_TO_CLAIM) {
            return false;
        }
        // CRITICAL: Strictly ignore rewards that belong to another AI or human player!
        if (!isChestOwnedBy(chestState, bot)) {
            return false;
        }
        final int rewardRank = rewardRankFromLabel(chestState.label());
        if (rewardRank < 0) {
            // Garbage reward (Flamethrower / The Puncher) -> NEVER claim! Let it expire.
            return false;
        }
        final WeaponFamily rewardFamily = rewardFamilyFromLabel(chestState.label());
        int targetSlot = -1;

        if (rewardFamily == null) {
            // Skill reward (Lightning Rod > Heal):
            // - Always claim Lightning Rod (even if already owned -> resets skill cooldown!)
            // - Claim Heal if we have NO skill OR already hold Heal (same skill -> resets cooldown!),
            //   but NEVER overwrite Lightning Rod with Heal!
            final boolean isLightning = chestState.label().contains("电击棒")
                    || chestState.label().contains("闪电棒")
                    || chestState.label().contains("lightning");
            final SkillType currentSkill = gp.getSkill();
            if (!isLightning && currentSkill == SkillType.LIGHTNING_ROD) {
                return false; // NEVER overwrite Lightning Rod with Heal
            }
            targetSlot = bot.getInventory().getHeldItemSlot();
        } else {
            // 1. If duplicate of an already-owned gun family, select that exact slot for free ammo refill
            for (int slot = 1; slot <= 3; slot++) {
                final WeaponType existing = actions.weaponOf(bot.getInventory().getItem(slot));
                if (existing != null && existing.getFamily() == rewardFamily) {
                    targetSlot = slot;
                    break;
                }
            }
            // 2. Otherwise find an empty firearm slot (AA always has 3 gun slots: 1, 2, 3!)
            if (targetSlot < 0) {
                final boolean isAa = view.mapId() == null || "aa".equalsIgnoreCase(view.mapId());
                final int maxSlot = (isAa || gp.hasPerk(io.github.zombiesaa.core.content.PerkType.EXTRA_WEAPON)) ? 3 : 2;
                int worstSlot = -1;
                int worstRank = Integer.MAX_VALUE;
                for (int slot = 1; slot <= maxSlot; slot++) {
                    final WeaponType existing = actions.weaponOf(bot.getInventory().getItem(slot));
                    if (existing == null || !existing.isFirearm()) {
                        targetSlot = slot;
                        break;
                    }
                    final int r = weaponPriorityRank(existing);
                    if (r < worstRank) {
                        worstRank = r;
                        worstSlot = slot;
                    }
                }
                if (targetSlot < 0) {
                    if (rewardRank > worstRank) {
                        targetSlot = worstSlot;
                    } else {
                        // Worse than every gun we already hold -> skip!
                        return false;
                    }
                }
            }
        }

        final Location stand = luckyChestStandLocation(bot.getWorld(), chest);
        if (bot.getLocation().distance(stand) > 2.8) {
            navigator.moveToward(bot, stand, 0.8, movementSpeed(handle.tier()), 0);
            if (threat != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                aimAndShoot(handle, bot, gp, view, threat, now);
            }
            handle.setLastAction("claim chest reward");
            return true;
        }
        selectHotbarSync(bot, targetSlot);
        swingAndFace(bot, luckyChestCenter(bot.getWorld(), chest));
        actions.useComponent(bot, chest.id());
        ServerPlayerInput.syncEquipment(bot);
        navigator.brake(bot);
        // Do NOT delete luckyChestLocks here before confirming the claim hologram disappeared!
        // Once LuckyChestClaimService.finishClaim removes the claim display, inspectLuckyChest unlocks cleanly.
        releaseChestApproachReservation(chest.id(), bot.getUniqueId());
        handle.setNextShopAtMillis(now + 1_200L);
        handle.setLastAction("claimed reward");
        return true;
    }

    /** Returns -1 for strictly rejected garbage (Flamethrower / The Puncher). */
    private int rewardRankFromLabel(final String lower) {
        if (lower.contains("火焰喷射") || lower.contains("喷火") || lower.contains("flamethrower")
                || lower.contains("重拳") || lower.contains("puncher")) {
            return -1; // STRICTLY REJECT
        }
        if (lower.contains("电击枪") || lower.contains("zapper")) {
            return 100;
        }
        if (lower.contains("彩虹") || lower.contains("rainbow")) {
            return 85;
        }
        if (lower.contains("黄金矿") || lower.contains("gold digger")) {
            return 75;
        }
        if (lower.contains("电击棒") || lower.contains("闪电棒") || lower.contains("lightning")) {
            return 72;
        }
        if (lower.contains("治疗") || lower.contains("heal")) {
            return 60;
        }
        if (lower.contains("双管") || lower.contains("double barrel")) {
            return 50;
        }
        if (lower.contains("霰弹") || lower.contains("shotgun")) {
            return 40;
        }
        if (lower.contains("步枪") || lower.contains("rifle")) {
            return 30;
        }
        return -1;
    }

    private WeaponFamily rewardFamilyFromLabel(final String lower) {
        if (lower.contains("电击枪") || lower.contains("zapper")) {
            return WeaponFamily.ZAPPER;
        }
        if (lower.contains("彩虹") || lower.contains("rainbow")) {
            return WeaponFamily.RAINBOW_RIFLE;
        }
        if (lower.contains("黄金矿") || lower.contains("gold digger")) {
            return WeaponFamily.GOLD_DIGGER;
        }
        if (lower.contains("双管") || lower.contains("double barrel")) {
            return WeaponFamily.DOUBLE_BARREL_SHOTGUN;
        }
        if (lower.contains("霰弹") || lower.contains("shotgun")) {
            return WeaponFamily.SHOTGUN;
        }
        if (lower.contains("步枪") || lower.contains("rifle")) {
            return WeaponFamily.RIFLE;
        }
        return null; // Skill (Lightning Rod / Heal)
    }

    /** Selects the lowest-priority firearm slot before rolling/claiming Lucky Chest. */
    private void selectWorstReplaceableSlot(final Player bot) {
        int worstSlot = -1;
        int worstRank = Integer.MAX_VALUE;
        for (int slot = 1; slot <= 3; slot++) {
            final WeaponType type = actions.weaponOf(bot.getInventory().getItem(slot));
            if (type == null || !type.isFirearm()) {
                selectHotbarSync(bot, slot);
                return;
            }
            final int rank = weaponPriorityRank(type);
            if (rank < worstRank) {
                worstRank = rank;
                worstSlot = slot;
            }
        }
        if (worstSlot >= 0) {
            selectHotbarSync(bot, worstSlot);
        }
    }

    /** AiPlan weapon priority: Zapper > Rainbow Rifle > Gold Digger > DBS > Shotgun > Rifle > Pistol. */
    private int weaponPriorityRank(final WeaponType type) {
        return switch (type.getFamily()) {
            case ZAPPER -> 100 + type.getUpgradeLevel();
            case RAINBOW_RIFLE -> 80 + type.getUpgradeLevel();
            case GOLD_DIGGER -> 70 + type.getUpgradeLevel();
            case DOUBLE_BARREL_SHOTGUN -> 50 + type.getUpgradeLevel();
            case SHOTGUN -> 40 + type.getUpgradeLevel();
            case RIFLE -> 30 + type.getUpgradeLevel();
            case PISTOL -> 20 + type.getUpgradeLevel();
            case FLAMETHROWER, PUNCHER -> 1;
            default -> 35 + type.getUpgradeLevel();
        };
    }

    private double movementSpeed(final CompanionTier tier) {
        return switch (tier) {
            case LOW -> 0.18;
            case MID -> 0.21;
            case HIGH -> 0.24;
            case EXTREME -> 0.28;
        };
    }

    private Location formationAnchor(final int slot, final Location center) {
        final double angleDeg = switch (slot) {
            case 1 -> -130.0;
            case 2 -> 180.0;
            case 3 -> 130.0;
            default -> (slot * 75.0);
        };
        final double yawRad = Math.toRadians(center.getYaw() + angleDeg);
        final double dist = slot == 2 ? 3.5 : 3.2;
        final double ox = -Math.sin(yawRad) * dist;
        final double oz = Math.cos(yawRad) * dist;
        final Location desired = center.clone().add(ox, 0.0, oz);
        if (CompanionPathfinder.canStandAt(center.getWorld(),
                desired.getBlockX(), desired.getBlockY(), desired.getBlockZ(), java.util.Set.of())) {
            return desired;
        }
        return center;
    }

    private Location flankPosition(final int slot, final Location self,
                                   final Location target, final double desiredRange) {
        final double baseAngle = Math.atan2(self.getZ() - target.getZ(), self.getX() - target.getX());
        final double offsetRad = Math.toRadians((slot - 2) * 32.0);
        final double angle = baseAngle + offsetRad;
        final Location cand = new Location(target.getWorld(),
                target.getX() + Math.cos(angle) * desiredRange,
                target.getY(),
                target.getZ() + Math.sin(angle) * desiredRange);
        if (CompanionPathfinder.canStandAt(target.getWorld(),
                cand.getBlockX(), cand.getBlockY(), cand.getBlockZ(), java.util.Set.of())) {
            return cand;
        }
        return target;
    }

    private List<LivingEntity> nearbyThreats(final Player bot, final GameView view,
                                             final double radius) {
        final double radiusSquared = radius * radius;
        return view.liveZombies().stream()
                .filter(entity -> entity != null && entity.isValid()
                        && entity.getWorld().equals(bot.getWorld()))
                .filter(entity -> entity.getLocation().distanceSquared(bot.getLocation())
                        <= radiusSquared)
                .toList();
    }

    private Player owner(final Player bot, final GameView view, final UUID ownerId) {
        if (ownerId != null) {
            final Player owner = Bukkit.getPlayer(ownerId);
            if (owner != null && owner.isOnline() && view.isParticipant(ownerId)
                    && !owner.getUniqueId().equals(bot.getUniqueId())
                    && bot.getWorld().equals(owner.getWorld())) {
                return owner;
            }
        }
        for (final Player candidate : view.onlinePlayers()) {
            if (candidate != null && candidate.isOnline()
                    && !candidate.getUniqueId().equals(bot.getUniqueId())
                    && bot.getWorld().equals(candidate.getWorld())) {
                return candidate;
            }
        }
        return null;
    }

    private Player nearestDowned(final Player bot, final GameView view) {
        Player best = null;
        double bestDistance = 256.0 * 256.0;
        for (final GamePlayer member : view.players()) {
            if (!member.isDowned() || member.isDead()) {
                continue;
            }
            final Player online = Bukkit.getPlayer(member.getUuid());
            if (online == null || !online.isOnline() || online.equals(bot)
                    || !bot.getWorld().equals(online.getWorld())) {
                continue;
            }
            final double distance = bot.getLocation().distanceSquared(downedLocation(bot, online));
            if (distance < bestDistance) {
                bestDistance = distance;
                best = online;
            }
        }
        return best;
    }

    private Player nearestDownedWithin(final Player bot, final GameView view, final double maxRadius) {
        final double maxSq = maxRadius * maxRadius;
        Player best = null;
        double bestDistSq = maxSq;
        for (final GamePlayer member : view.players()) {
            if (!member.isDowned() || member.isDead()) {
                continue;
            }
            final Player online = Bukkit.getPlayer(member.getUuid());
            if (online == null || !online.isOnline() || online.equals(bot)
                    || !bot.getWorld().equals(online.getWorld())) {
                continue;
            }
            final double distSq = bot.getLocation().distanceSquared(downedLocation(bot, online));
            if (distSq <= bestDistSq) {
                bestDistSq = distSq;
                best = online;
            }
        }
        return best;
    }

    /**
     * Resolves the downed teammate's exact corpse location (ReviveService measures
     * distance to the sleeping Mannequin corpse if present, falling back to player pos).
     */
    private Location downedLocation(final Player bot, final Player downed) {
        final Location base = downed.getLocation();
        if (bot.getWorld() == null || !bot.getWorld().equals(base.getWorld())) {
            return base;
        }
        for (final Entity entity : bot.getWorld().getNearbyEntities(base, 4.0, 3.0, 4.0)) {
            if (entity instanceof org.bukkit.entity.Mannequin m && m.isValid()) {
                if (m.getLocation().distanceSquared(base) <= 3.0 * 3.0) {
                    return m.getLocation();
                }
            }
        }
        return base;
    }

    private WindowDefinition selectBrokenWindow(final CompanionHandle handle, final Player bot,
                                                final GameView view) {
        if (view.map() == null) {
            return null;
        }
        final List<WindowDefinition> broken = view.map().windows().stream()
                .filter(w -> view.session().getBrokenBoards(w.id()) > 0)
                .filter(w -> bot.getLocation().distanceSquared(blockCenter(bot, w.trigger())) <= 24.0 * 24.0)
                .sorted(Comparator.comparingDouble(w ->
                        bot.getLocation().distanceSquared(blockCenter(bot, w.trigger()))))
                .toList();
        if (broken.isEmpty()) {
            return null;
        }
        final int pick = Math.min(broken.size() - 1, Math.max(0, handle.slot() - 1));
        return broken.get(pick);
    }

    /**
     * Returns true if any zombie or Blob is either guarding the Power-Up drop
     * OR physically blocking the corridor between the bot and the Power-Up
     * (accounting for large Blob/Giant bounding widths so the bot never
     * suicide-charges into a Blob to grab a drop).
     */
    private boolean isPowerUpBlocked(final Player bot, final Location drop, final GameView view) {
        if (view != null && shouldAvoidGiantSpawns(view, view.round())
                && isNearAnyGiantSpawn(drop, view, 9.5)) {
            return true;
        }
        final Location from = bot.getLocation();
        final double segX = drop.getX() - from.getX();
        final double segZ = drop.getZ() - from.getZ();
        final double segLenSq = segX * segX + segZ * segZ;
        final double segLen = Math.sqrt(segLenSq);

        for (final LivingEntity mob : view.liveZombies()) {
            if (mob == null || !mob.isValid() || mob.isDead()
                    || !mob.getWorld().equals(drop.getWorld())) {
                continue;
            }
            final double halfWidth = mob.getWidth() * 0.5;
            final boolean highThreat = mob.getType() == EntityType.GIANT || isLateHighThreatMob(mob);
            // 1. Guarding near the Power-Up itself (Giants / high-threats guard a 10m radius, matching AiPlan!)
            final double guardRadius = highThreat ? 10.0 : (3.8 + halfWidth);
            if (mob.getLocation().distanceSquared(drop) <= guardRadius * guardRadius) {
                return true;
            }
            // 2. Blocking the straight corridor between bot and Power-Up
            if (segLen > 0.5) {
                final double relX = mob.getLocation().getX() - from.getX();
                final double relZ = mob.getLocation().getZ() - from.getZ();
                final double proj = (relX * segX + relZ * segZ) / segLen;
                if (proj > -0.5 && proj < segLen + 0.5) {
                    final double perp = Math.abs(relX * (-segZ) + relZ * segX) / segLen;
                    final double blockCorridor = highThreat ? 6.5 : (1.5 + halfWidth);
                    if (perp <= blockCorridor) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private boolean hasThreatNear(final GameView view, final Location center, final double radius) {
        final double radiusSquared = radius * radius;
        for (final LivingEntity entity : view.liveZombies()) {
            if (entity.isValid() && entity.getWorld().equals(center.getWorld())
                    && entity.getLocation().distanceSquared(center) <= radiusSquared) {
                return true;
            }
        }
        return false;
    }

    /**
     * Scans for Power-Up drops currently inside the bot's FOV + LOS (or within
     * 5.5m) and stores them in static memory so the bot doesn't forget them
     * when turning around to fight zombies.
     */
    private void observeVisiblePowerUps(final CompanionHandle handle, final Player bot, final long now) {
        if (bot.getWorld() == null) {
            return;
        }
        final double halfFovCos = Math.cos(Math.toRadians(fovDegrees(handle.tier()) * 0.5));
        final Vector lookDir = bot.getLocation().getDirection().setY(0);
        if (lookDir.lengthSquared() > 0.0001) {
            lookDir.normalize();
        }
        for (final Entity entity : bot.getWorld().getNearbyEntities(bot.getLocation(), 26.0, 5.0, 26.0)) {
            if (!(entity instanceof Item item) || !item.isValid() || item.isDead()
                    || !actions.isPowerUpItem(item)) {
                continue;
            }
            if (Math.abs(item.getLocation().getY() - bot.getLocation().getY()) > 2.5) {
                continue;
            }
            if (!bot.hasLineOfSight(item)) {
                continue;
            }
            final double distSq = item.getLocation().distanceSquared(bot.getLocation());
            if (distSq > HEARING_RADIUS * HEARING_RADIUS) {
                final Vector toItem = item.getLocation().toVector()
                        .subtract(bot.getLocation().toVector()).setY(0);
                if (toItem.lengthSquared() > 0.0001) {
                    toItem.normalize();
                    if (lookDir.dot(toItem) < halfFovCos) {
                        continue; // Outside current FOV
                    }
                }
            }
            handle.rememberPowerUp(item.getUniqueId(), item.getLocation(),
                    item.getItemStack().getType(), now);
        }
    }

    /**
     * Picks the highest-priority remembered Power-Up (pruning picked/expired
     * ones). Holds Bonus Gold until Double Gold is active or it starts blinking.
     */
    private Item selectRememberedPowerUp(final CompanionHandle handle, final Player bot,
                                         final GameView view, final long now) {
        if (bot.getWorld() == null) {
            return null;
        }
        final boolean doubleGoldActive = view.session() != null
                && view.session().isPowerUpActive(PowerUpType.DOUBLE_GOLD, now);
        Item best = null;
        double bestScore = Double.NEGATIVE_INFINITY;

        for (final CompanionHandle.RememberedPowerUp mem : handle.rememberedPowerUps()) {
            if (now - mem.firstSeenAtMillis() > 35_000L) {
                handle.forgetPowerUp(mem.entityId());
                continue;
            }
            final Entity entity = Bukkit.getEntity(mem.entityId());
            if (!(entity instanceof Item item) || !item.isValid() || item.isDead()
                    || !item.getWorld().equals(bot.getWorld())
                    || !actions.isPowerUpItem(item)) {
                handle.forgetPowerUp(mem.entityId());
                continue;
            }
            final double dist = item.getLocation().distance(bot.getLocation());
            if (dist > 28.0) {
                continue;
            }
            final Material mat = item.getItemStack().getType();
            // AiPlan rule: remember Bonus Gold, but wait until Double Gold is active or blinking (>= 23s)
            if (mat == Material.GOLD_BLOCK && !doubleGoldActive && item.getTicksLived() < 460) {
                continue;
            }
            final double priority = switch (mat) {
                case ENDER_CHEST -> 100.0; // Shopping Spree
                case SUNFLOWER -> 85.0;    // Double Gold
                case GOLD_BLOCK -> 75.0;   // Bonus Gold (when Double Gold active or blinking)
                case ARROW -> 55.0;        // Max Ammo
                case PLAYER_HEAD -> 40.0;  // Carpenter
                default -> 95.0;           // Insta Kill (skull/star)
            };
            final double score = priority - dist * 1.2;
            if (score > bestScore) {
                bestScore = score;
                best = item;
            }
        }
        return best;
    }

    /**
     * Purposeful, wall-aware idle gaze: smoothly looks toward an open sightline
     * (arena center or nearby zombie window) and holds for 2.0-3.5s instead of
     * randomly twitching or staring into a wall.
     */
    private void humanGlanceScan(final CompanionHandle handle, final Player bot,
                                 final GameView view, final long now) {
        final float currentYaw = bot.getLocation().getYaw();
        if (!handle.scanInitialized()) {
            handle.setScanTargetYaw(pickPurposefulYaw(bot, view, currentYaw));
            handle.setScanHoldUntilMillis(now + 2_200L);
            return;
        }
        if (now < handle.scanHoldUntilMillis()) {
            // If currently staring straight into a close wall, immediately pick a better sightline
            if (!isSightlineOpen(bot, currentYaw, 2.5)) {
                handle.setScanTargetYaw(pickPurposefulYaw(bot, view, currentYaw));
                handle.setScanHoldUntilMillis(now);
            }
            return;
        }
        float delta = handle.scanTargetYaw() - currentYaw;
        while (delta > 180.0f) {
            delta -= 360.0f;
        }
        while (delta < -180.0f) {
            delta += 360.0f;
        }
        if (Math.abs(delta) <= 4.0f) {
            handle.setScanTargetYaw(pickPurposefulYaw(bot, view, currentYaw));
            handle.setScanHoldUntilMillis(now + 2_000L + ThreadLocalRandom.current().nextLong(1_500L));
            return;
        }
        final float step = Math.max(-5.0f, Math.min(5.0f, delta));
        ServerPlayerInput.syncLook(bot, currentYaw + step, 0.0f);
    }

    private float pickPurposefulYaw(final Player bot, final GameView view, final float fallbackYaw) {
        final Location eye = bot.getEyeLocation();
        // Candidate 1: Open Park Entrance plaza center (0.5, 72.0, 14.5)
        final Location plaza = new Location(bot.getWorld(), 0.5, 72.0, 14.5);
        final float plazaYaw = yawToward(eye, plaza);
        // Candidate 2: A nearby window with clear sightline
        if (view.map() != null && !view.map().windows().isEmpty()) {
            final List<WindowDefinition> nearby = view.map().windows().stream()
                    .filter(w -> bot.getLocation().distanceSquared(blockCenter(bot, w.trigger())) <= 22.0 * 22.0)
                    .toList();
            if (!nearby.isEmpty() && ThreadLocalRandom.current().nextBoolean()) {
                final WindowDefinition w = nearby.get(ThreadLocalRandom.current().nextInt(nearby.size()));
                final float wy = yawToward(eye, blockCenter(bot, w.trigger()));
                if (isSightlineOpen(bot, wy, 4.0)) {
                    return wy;
                }
            }
        }
        if (isSightlineOpen(bot, plazaYaw, 4.0)) {
            return plazaYaw;
        }
        // Fallback: pick the compass angle with the deepest open sightline
        float bestYaw = fallbackYaw;
        double bestOpen = -1.0;
        for (int i = 0; i < 8; i++) {
            final float y = i * 45.0f;
            double open = 0.0;
            for (double d = 1.5; d <= 7.5; d += 1.5) {
                if (isSightlineOpen(bot, y, d)) {
                    open = d;
                } else {
                    break;
                }
            }
            if (open > bestOpen) {
                bestOpen = open;
                bestYaw = y;
            }
        }
        return bestYaw;
    }

    private boolean isSightlineOpen(final Player bot, final float yaw, final double distance) {
        final double rad = Math.toRadians(yaw);
        final double dx = -Math.sin(rad);
        final double dz = Math.cos(rad);
        final Location eye = bot.getEyeLocation();
        for (double d = 1.0; d <= distance; d += 0.9) {
            final Location sample = eye.clone().add(dx * d, 0.0, dz * d);
            if (!sample.getBlock().isPassable()) {
                return false;
            }
        }
        return true;
    }

    private float yawToward(final Location from, final Location to) {
        final double dx = to.getX() - from.getX();
        final double dz = to.getZ() - from.getZ();
        return (float) Math.toDegrees(Math.atan2(-dx, dz));
    }

    private void selectHotbarSync(final Player bot, final int slot) {
        actions.selectHotbar(bot, slot);
        ServerPlayerInput.syncHeldItem(bot, slot);
    }

    /** Faces the interacted door/shop/vending machine WITHOUT swinging main hand. */
    private void faceTarget(final Player bot, final Location target) {
        if (bot == null || !bot.isOnline()) {
            return;
        }
        if (target != null && target.getWorld() != null && target.getWorld().equals(bot.getWorld())) {
            final Location dir = target.clone().subtract(bot.getEyeLocation());
            if (dir.lengthSquared() > 0.01) {
                dir.setDirection(dir.toVector());
                final float yaw = dir.getYaw();
                final float pitch = clampPitch(dir.getPitch());
                navigator.lockAimBriefly(bot, 280L);
                ServerPlayerInput.syncLook(bot, yaw, pitch);
                actions.setLook(bot, yaw, pitch);
            }
        }
    }

    /** Faces the interacted chest/button and plays a real main-hand arm swing. */
    private void swingAndFace(final Player bot, final Location target) {
        faceTarget(bot, target);
        if (bot != null && bot.isOnline()) {
            bot.swingMainHand();
        }
    }

    /**
     * Equips Knife, faces the threat/projectile directly (required by MC 26.x
     * {@code BlocksAttacks} directional shield cone), and raises guard.
     */
    private boolean startDirectionalKnifeBlock(final CompanionHandle handle, final Player bot,
                                               final Location threatPoint, final long now,
                                               final long durationMillis) {
        final int knifeSlot = findWeaponSlot(bot, WeaponType.KNIFE);
        if (knifeSlot < 0) {
            return false;
        }
        selectHotbarSync(bot, knifeSlot);
        final Location dir = threatPoint.clone().subtract(bot.getEyeLocation());
        if (dir.lengthSquared() > 0.01) {
            dir.setDirection(dir.toVector());
            navigator.lockAimBriefly(bot, Math.max(200L, durationMillis));
            ServerPlayerInput.syncLook(bot, dir.getYaw(), clampPitch(dir.getPitch()));
            actions.setLook(bot, dir.getYaw(), clampPitch(dir.getPitch()));
        }
        actions.startUsingItem(bot, EquipmentSlot.HAND);
        if (handle.blockUntilMillis() < now + durationMillis) {
            handle.setBlockUntilMillis(now + durationMillis);
        }
        return true;
    }

    /** Detects hostile arrows/fireballs flying on an intercept course toward the bot. */
    private Projectile findIncomingProjectile(final Player bot) {
        final Location botCenter = bot.getLocation().add(0.0, 1.0, 0.0);
        Projectile mostUrgent = null;
        double bestEta = Double.MAX_VALUE;
        for (final Entity entity : bot.getWorld().getNearbyEntities(botCenter, 18.0, 8.0, 18.0)) {
            if (!(entity instanceof Projectile proj) || !proj.isValid()) {
                continue;
            }
            if (proj.getShooter() instanceof Player) {
                continue;
            }
            if (proj instanceof AbstractArrow arrow && arrow.isInBlock()) {
                continue;
            }
            if (!(proj instanceof AbstractArrow || proj instanceof Fireball || proj instanceof ShulkerBullet)) {
                continue;
            }
            final Vector vel = proj.getVelocity();
            final double speedSq = vel.lengthSquared();
            if (speedSq < 0.04) {
                continue;
            }
            final Vector rel = botCenter.toVector().subtract(proj.getLocation().toVector());
            final double t = rel.dot(vel) / speedSq;
            if (t <= 0.0 || t > 18.0) {
                continue; // Moving away or too far
            }
            final Vector closest = proj.getLocation().toVector().add(vel.clone().multiply(t));
            final double missDistSq = closest.distanceSquared(botCenter.toVector());
            if (missDistSq <= 1.45 * 1.45 && t < bestEta) {
                bestEta = t;
                mostUrgent = proj;
            }
        }
        return mostUrgent;
    }

    private LivingEntity nearestThreatAny(final Player bot, final GameView view, final double radius) {
        final double radiusSq = radius * radius;
        LivingEntity best = null;
        double bestDistSq = radiusSq;
        for (final LivingEntity mob : view.liveZombies()) {
            if (mob != null && mob.isValid() && !mob.isDead()
                    && mob.getWorld().equals(bot.getWorld())) {
                final double d = mob.getLocation().distanceSquared(bot.getLocation());
                if (d < bestDistSq) {
                    bestDistSq = d;
                    best = mob;
                }
            }
        }
        return best;
    }

    private boolean isRangedMob(final LivingEntity mob) {
        final EntityType t = mob.getType();
        if (t == EntityType.SKELETON
                || t == EntityType.STRAY
                || t == EntityType.WITHER_SKELETON
                || t == EntityType.BOGGED
                || t == EntityType.BLAZE
                || t == EntityType.GHAST
                || t == EntityType.GUARDIAN
                || t == EntityType.PILLAGER) {
            return true;
        }
        // ZombiesAA Space Blaster / Mini Space Blaster are Zombies holding horse armor / blaze rod / bow
        final org.bukkit.inventory.EntityEquipment eq = mob.getEquipment();
        if (eq != null) {
            final ItemStack hand = eq.getItemInMainHand();
            if (hand != null) {
                final Material m = hand.getType();
                return m == Material.IRON_HORSE_ARMOR
                        || m == Material.GOLDEN_HORSE_ARMOR
                        || m == Material.DIAMOND_HORSE_ARMOR
                        || m == Material.LEATHER_HORSE_ARMOR
                        || m == Material.BOW
                        || m == Material.CROSSBOW
                        || m == Material.BLAZE_ROD;
            }
        }
        return false;
    }

    private boolean hasProtectedBlobNear(final Location center, final Player bot,
                                         final GameView view, final boolean instaKill,
                                         final double radius) {
        for (final LivingEntity mob : view.liveZombies()) {
            if (mob == null || !mob.isValid() || mob.isDead()
                    || !mob.getWorld().equals(center.getWorld())) {
                continue;
            }
            if (!shouldHoldFireForBlob(mob, bot, view, instaKill)) {
                continue;
            }
            final double effectiveRadius = radius + mob.getWidth() * 0.5;
            if (mob.getLocation().distanceSquared(center) <= effectiveRadius * effectiveRadius) {
                return true;
            }
        }
        return false;
    }

    private void aimAndShoot(final CompanionHandle handle, final Player bot, final GamePlayer gp,
                             final GameView view, final LivingEntity target, final long now) {
        if (target == null || !target.isValid() || target.isDead() || !bot.hasLineOfSight(target)) {
            return;
        }
        final boolean instaKill = view.session() != null
                && view.session().isPowerUpActive(PowerUpType.INSTA_KILL, now);
        // Hard guard: never shoot a protected Blob (growing Blob, or any economy Blob during Insta-Kill)
        if (shouldHoldFireForBlob(target, bot, view, instaKill)) {
            return;
        }
        actions.clearActiveItem(bot);
        final Location eye = bot.getEyeLocation();
        final Location aimPoint = handle.has(CompanionAbility.HEADSHOT)
                && ThreadLocalRandom.current().nextDouble() < handle.tier().headshotBias()
                ? target.getEyeLocation()
                : target.getLocation().add(0.0, target.getHeight() * 0.55, 0.0);
        // Avoid Zapper chain lightning (6.0m radius + hitbox margin) splashing onto protected Blobs!
        final boolean avoidZapperSplash = hasProtectedBlobNear(
                target.getLocation(), bot, view, instaKill, 6.5);
        final WeaponType weapon = bestWeapon(handle, bot, gp, view, target, aimPoint,
                now, instaKill, avoidZapperSplash);
        if (weapon == null) {
            return;
        }
        // Final hard ray-block check using the selected weapon's actual spread cone!
        if (isShotBlockedByProtectedBlob(bot, aimPoint, target, view, instaKill,
                weapon.getSpreadDegrees() + 0.8)) {
            return;
        }
        final Location direction = aimPoint.clone().subtract(eye);
        if (direction.lengthSquared() < 0.01) {
            return;
        }
        direction.setDirection(direction.toVector());
        final double error = handle.tier().aimErrorDegrees();
        final float yaw = direction.getYaw() + (float) (
                ThreadLocalRandom.current().nextGaussian() * error);
        final float pitch = clampPitch(direction.getPitch() + (float) (
                ThreadLocalRandom.current().nextGaussian() * error * 0.55));
        navigator.lockAimBriefly(bot, 220L);
        ServerPlayerInput.syncLook(bot, yaw, pitch);
        actions.setLook(bot, yaw, pitch);

        if (handle.has(CompanionAbility.AUTO_RELOAD)
                && now >= handle.nextReloadCheckAtMillis()) {
            // Trigger background reload on any empty firearm with reserve ammo
            for (int slot = 0; slot < 9; slot++) {
                final WeaponType w = actions.weaponOf(bot.getInventory().getItem(slot));
                if (w == null || !w.isFirearm()) {
                    continue;
                }
                final WeaponState st = gp.getWeapon(w);
                if (st != null && st.getAmmoInMagazine() <= 0 && st.getReserveAmmo() > 0
                        && !st.isReloading(now)) {
                    actions.reload(bot, w.getId());
                }
            }
            handle.setNextReloadCheckAtMillis(now + 400L);
        }
        actions.fire(bot, weapon.getId());
        handle.setLastAction("shoot " + weapon.getId() + " -> " + targetName(target));
    }

    private float clampPitch(final float pitch) {
        return Math.max(-89.0f, Math.min(89.0f, pitch));
    }

    /**
     * Cooldown-aware GunSwap selector:
     * Picks the highest-priority firearm that is currently OFF cooldown, NOT
     * reloading, has ammo in the magazine, and will NOT splash/spread into a
     * protected Blob — cycling seamlessly across Zapper / Rainbow Rifle / Gold
     * Digger / Shotgun / Pistol!
     */
    private WeaponType bestWeapon(final CompanionHandle handle, final Player bot,
                                  final GamePlayer gp, final GameView view,
                                  final LivingEntity target, final Location aimPoint,
                                  final long now, final boolean instaKill,
                                  final boolean avoidZapperSplash) {
        if (!handle.has(CompanionAbility.WEAPON_SWITCH)) {
            final WeaponType held = actions.weaponOf(bot.getInventory().getItem(
                    bot.getInventory().getHeldItemSlot()));
            if (held != null && held.isFirearm()) {
                ServerPlayerInput.syncHeldItem(bot, bot.getInventory().getHeldItemSlot());
                return held;
            }
            for (int slot = 0; slot < 9; slot++) {
                final WeaponType pistol = actions.weaponOf(bot.getInventory().getItem(slot));
                if (pistol == WeaponType.PISTOL) {
                    selectHotbarSync(bot, slot);
                    return pistol;
                }
            }
            return null;
        }
        WeaponType bestReady = null;
        int bestReadySlot = -1;
        int bestReadyRank = Integer.MIN_VALUE;

        WeaponType bestFallback = null;
        int bestFallbackSlot = -1;
        int bestFallbackRank = Integer.MIN_VALUE;

        for (int slot = 0; slot < 9; slot++) {
            final ItemStack item = bot.getInventory().getItem(slot);
            final WeaponType type = actions.weaponOf(item);
            if (type == null || !type.isFirearm()) {
                continue;
            }
            if (avoidZapperSplash && type.getFamily() == WeaponFamily.ZAPPER) {
                continue; // Do not let 6.0m chain lightning arc onto protected Blobs
            }
            // If this weapon's spread cone (e.g. Shotgun 14 deg / Rainbow Rifle 2.5 deg)
            // would clip a protected Blob, prefer a pinpoint gun like Gold Digger / Pistol!
            if (isShotBlockedByProtectedBlob(bot, aimPoint, target, view, instaKill,
                    type.getSpreadDegrees() + 1.0)) {
                continue;
            }
            final WeaponState state = gp.getWeapon(type);
            if (state == null) {
                continue;
            }
            final int totalAmmo = state.getAmmoInMagazine() + state.getReserveAmmo();
            if (totalAmmo <= 0) {
                continue;
            }
            final int rank = weaponPriorityRank(type);
            final boolean ready = !state.isReloading(now)
                    && state.getAmmoInMagazine() > 0
                    && now >= state.getNextFireAtMillis();
            if (ready && rank > bestReadyRank) {
                bestReadyRank = rank;
                bestReady = type;
                bestReadySlot = slot;
            }
            if (rank > bestFallbackRank) {
                bestFallbackRank = rank;
                bestFallback = type;
                bestFallbackSlot = slot;
            }
        }
        if (bestReady != null && bestReadySlot >= 0) {
            selectHotbarSync(bot, bestReadySlot);
            return bestReady;
        }
        if (bestFallback != null && bestFallbackSlot >= 0) {
            selectHotbarSync(bot, bestFallbackSlot);
            return bestFallback;
        }
        return null;
    }

    private int findWeaponSlot(final Player bot, final WeaponType wanted) {
        for (int slot = 0; slot < 9; slot++) {
            if (actions.weaponOf(bot.getInventory().getItem(slot)) == wanted) {
                return slot;
            }
        }
        return -1;
    }

    /** Broadcasts a concise stage-change message to session players (OFF by default; toggle via /zc toggle). */
    private void announceStage(final CompanionHandle handle, final Player bot, final GamePlayer gp,
                               final GameView view, final long now, final String stageText) {
        if (!stageAnnounceEnabled) {
            return;
        }
        if (!handle.updateStage(stageText, now)) {
            return;
        }
        final Component msg = Component.text("[" + handle.name() + "] ", NamedTextColor.AQUA)
                .append(Component.text("阶段：", NamedTextColor.GRAY))
                .append(Component.text(stageText, NamedTextColor.YELLOW))
                .append(Component.text(" (金币: " + gp.getGold() + ")", NamedTextColor.DARK_GRAY));
        for (final Player viewer : view.onlinePlayers()) {
            if (viewer != null && viewer.isOnline() && !viewer.getUniqueId().equals(bot.getUniqueId())) {
                viewer.sendMessage(msg);
            }
        }
    }

    private String targetName(final LivingEntity entity) {
        return entity.getType().name().toLowerCase(Locale.ROOT);
    }

    private Location blockCenter(final Player bot, final io.github.zombiesaa.map.BlockPos pos) {
        return new Location(bot.getWorld(), pos.centerX(), pos.centerY(), pos.centerZ());
    }
}
