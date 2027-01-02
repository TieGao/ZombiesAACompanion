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
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Fireball;
import org.bukkit.entity.Item;
import org.bukkit.entity.LargeFireball;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.MagmaCube;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.ShulkerBullet;
import org.bukkit.entity.Slime;
import org.bukkit.entity.SmallFireball;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Zombie;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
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

import io.github.zombiesaa.companion.brain.CompanionLuckyChestHelper.ChestState;
import io.github.zombiesaa.companion.brain.CompanionLuckyChestHelper.ChestVisualState;
import static io.github.zombiesaa.companion.brain.CompanionLuckyChestHelper.DEFAULT_LUCKY_CHEST_ID;
import static io.github.zombiesaa.companion.brain.CompanionLuckyChestHelper.isChestOwnedBy;
import static io.github.zombiesaa.companion.brain.CompanionLuckyChestHelper.luckyChestCenter;
import static io.github.zombiesaa.companion.brain.CompanionLuckyChestHelper.luckyChestStandLocation;
import static io.github.zombiesaa.companion.brain.CompanionThreatRules.*;
import static io.github.zombiesaa.companion.brain.CompanionWeaponInventory.ammoRefillCost;
import static io.github.zombiesaa.companion.brain.CompanionWeaponInventory.extraHealthNextCost;
import static io.github.zombiesaa.companion.brain.CompanionWeaponInventory.isRefillWorthyWeapon;
import static io.github.zombiesaa.companion.brain.CompanionWeaponInventory.rewardFamilyFromLabel;
import static io.github.zombiesaa.companion.brain.CompanionWeaponInventory.rewardRankFromLabel;
import static io.github.zombiesaa.companion.brain.CompanionWeaponInventory.totalAmmoRatio;
import static io.github.zombiesaa.companion.brain.CompanionWeaponInventory.weaponPriorityRank;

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
    private static final long POWERUP_CLAIM_LEASE_MILLIS = 1_200L;
    private static final String DOOR_ROLLER_COASTER = "door_roller_coaster";
    private static final String DOOR_FERRIS_WHEEL = "door_ferris_wheel";
    private static final String DOOR_BUMPER_CARS = "door_bumper_cars";

    // Minecraft vanilla movement speeds (generic.movement_speed = 0.1):
    // Walk = 4.317 m/s (0.21585 b/t), Sprint = 5.612 m/s (0.2806 b/t),
    // Sprint-Jump = 7.127 m/s (achieved via vanilla jump boost while sprinting).
    private static final double VANILLA_WALK_SPEED = 0.21585;
    private static final double VANILLA_SPRINT_SPEED = 0.2806;

    // Park Entrance late-game booth tactics (ported from client AiPlan Normal R105 clear!)
    private static final double ARENA_CENTER_X = 0.0;
    private static final double ARENA_CENTER_Y = 72.0;
    private static final double ARENA_CENTER_Z = 12.0;
    /** Optimized Park Entrance Ammo Refill stand (-4 71 26): shorter round-trip for RIP 6s rest. */
    private static final double REFILL_STAND_X = -4.5;
    private static final double REFILL_STAND_Y = 71.0;
    private static final double REFILL_STAND_Z = 26.5;
    // Roller Coaster fallback refuge & exact block spots:
    // - Blob approaching (no Giant): (-23.70, 71.00, 31.76), yaw -5165.56 (234.44), pitch -1.65
    // - Blob + Giant approaching: (-23.70, 71.06, 26.01), yaw -5132.70 (267.30), pitch -9.90
    private static final double RC_BLOB_REFUGE_X = -23.70;
    private static final double RC_BLOB_REFUGE_Y = 71.00;
    private static final double RC_BLOB_REFUGE_Z = 31.76;
    private static final float RC_BLOB_BLOCK_YAW = -125.56f; // equivalent to -5165.56f (234.44 deg)
    private static final float RC_BLOB_BLOCK_PITCH = -1.65f;
    private static final double RC_GIANT_AWNING_X = -23.70;
    private static final double RC_GIANT_AWNING_Y = 71.06;
    private static final double RC_GIANT_AWNING_Z = 26.01;
    private static final float RC_GIANT_BLOCK_YAW = -92.70f; // equivalent to -5132.70f (267.30 deg)
    private static final float RC_GIANT_BLOCK_PITCH = -9.90f;

    /**
     * R1-R4 Park Entrance opening defense posts (A/B/C/D):
     * each bot is randomly assigned a non-repeating post at match start (preferring A/B/C
     * so D stays free for the human player when <= 3 bots), holds & watches its sector while
     * sneaking to repair its own window if damaged, and switches to free patrol at R5+.
     */
    private enum OpeningPost {
        A("A", 0.45, 71.06, 28.70, -140.55f, -2.70f, "win_parkentrance_s1"),
        B("B", -13.70, 71.06, 17.31, -50.85f, -2.40f, "win_parkentrance_w2"),
        C("C", -4.70, 71.00, -1.30, 45.30f, -1.20f, "win_parkentrance_n1"),
        D("D", 14.70, 71.06, 10.27, 121.65f, -2.10f, "win_parkentrance_e1");

        final String label;
        final double x;
        final double y;
        final double z;
        final float yaw;
        final float pitch;
        final String windowId;

        OpeningPost(final String label, final double x, final double y, final double z,
                    final float yaw, final float pitch, final String windowId) {
            this.label = label;
            this.x = x;
            this.y = y;
            this.z = z;
            this.yaw = yaw;
            this.pitch = pitch;
            this.windowId = windowId;
        }
    }

    /**
     * World Ender (R71 EZ / R101 Normal & RIP) endgame carpet firing positions:
     * 3 bots are randomly assigned non-repeating spots after completing their urgent refill,
     * and immediately focus-fire the World Ender boss head upon spawn.
     */
    private enum WorldEnderSpot {
        WEST("WE-W", -5.5, 72.06, 12.5),
        NORTH("WE-N", 0.5, 72.06, 6.5),
        SOUTH("WE-S", 0.5, 72.06, 18.5);

        final String label;
        final double x;
        final double y;
        final double z;

        WorldEnderSpot(final String label, final double x, final double y, final double z) {
            this.label = label;
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }
    private static final int BOOTH_START_ROUND = 40;
    private static final double BOOTH_APPROACH_X = 13.2;
    private static final double BOOTH_APPROACH_Y = 71.0;
    private static final double BOOTH_APPROACH_Z = 14.5;
    private static final double BOOTH_TRAPDOOR_X = 14.50;
    private static final double BOOTH_TRAPDOOR_Y = 72.19;
    private static final double BOOTH_TRAPDOOR_Z = 14.50;
    private static final double BOOTH_WALL_X = 15.16;
    private static final double BOOTH_GIANT_DPS_X = 14.70;
    private static final double BOOTH_LEDGE_Y = 73.00;
    private static final double BOOTH_SAFE_CORNER_Z = 15.65;
    private static final double BOOTH_GIANT_DPS_Z = 13.30;
    private static final double BOOTH_BOMB_CENTER_Z = 14.50;
    private static final double GIANT_TRAPPED_X = 16.78;
    private static final double GIANT_TRAPPED_Z = 19.09;
    private static final float BOOTH_YAW = 92.0f;
    private static final float BOOTH_PITCH = 22.0f;
    private static final float BOMB_TRAPDOOR_YAW = 90.15f;
    private static final float BOMB_TRAPDOOR_PITCH = 2.10f;
    private static final float GIANT_DPS_YAW = -2.10f;
    private static final float GIANT_DPS_PITCH = -16.05f;
    private static final double PASSIVE_REVIVE_RADIUS = 2.9;
    private static final double HANDS_FREE_REVIVE_REACH = 3.6;
    private static final long HANDS_FREE_REVIVE_LEASE_MILLIS = 2_600L;

    // Parity constants from ThreatUtils / SmartHandler / GiantWarningSequence
    private static final long GIANT_WARNING_LEAD_MILLIS = 9_000L;
    private static final long GIANT_WARNING_GRACE_MILLIS = 2_000L;
    private static final long HUNT_COMMIT_MILLIS = 5_000L;
    private static final double LIGHTNING_RANGE = 28.0;
    private static final double LIGHTNING_CHAIN_RADIUS = 10.0;
    private static final int LIGHTNING_MAX_TARGETS = 50;
    private static final double LIGHTNING_MIN_SCORE = 100.0;
    private static final org.bukkit.NamespacedKey POWERUP_PDC_KEY =
            new org.bukkit.NamespacedKey("zombiesaa", "m4_power_up");
    private static final org.bukkit.NamespacedKey GIANT_WARNING_UNTIL_KEY =
            new org.bukkit.NamespacedKey("zombiesaa", "giant_warning_until");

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
    private final CompanionLuckyChestHelper luckyChest = new CompanionLuckyChestHelper();
    private final Map<UUID, BotReservation> powerUpReservations = new HashMap<>();
    private final Map<String, BotReservation> windowRepairReservations = new HashMap<>();
    private final Map<UUID, OpeningPost> openingPostAssignments = new HashMap<>();
    private final Map<UUID, WorldEnderSpot> worldEnderSpotAssignments = new HashMap<>();
    private final Map<UUID, Integer> giantPreAimAssignments = new HashMap<>();
    private final Map<UUID, String> roundStartWindowPreAim = new HashMap<>();
    private final Map<UUID, RecentDamageMemory> recentDamageByBot = new HashMap<>();
    private final Map<String, BehindSoundRoll> behindSoundRolls = new HashMap<>();

    private record RecentDamageMemory(UUID attackerId, Location attackerLoc,
                                      long untilMillis, EntityDamageEvent lastEventRef) {
    }

    private record BehindSoundRoll(boolean heard, long untilMillis) {
    }
    private final Map<UUID, String> traineeWindowClaims = new HashMap<>();
    private final Set<UUID> grandmasterUuids = new HashSet<>();
    private final Map<UUID, UUID> activeReviversByTarget = new HashMap<>();
    private final Map<UUID, BotReservation> handsFreeRevivesByTarget = new HashMap<>();
    // Trainee (LOW) & Skilled (MID) imitation tracking: observe purchases, chest rolls, Zapper pulls, and window repairs
    private final Map<UUID, Integer> observedArmorOrderByPlayer = new HashMap<>();
    private final Set<UUID> observedShotgunOwners = new HashSet<>();
    private final Set<UUID> observedZapperOwners = new HashSet<>();
    private long recentArmorPurchaseAtMillis;
    private UUID recentArmorBuyerUuid;
    private long recentShotgunPurchaseAtMillis;
    private UUID recentShotgunBuyerUuid;
    private long recentChestOpenAtMillis;
    private UUID recentChestOpenerUuid;
    private long recentZapperPullAtMillis;
    private UUID recentZapperPullerUuid;
    private long recentWindowRepairAtMillis;
    private String recentWindowRepairId;
    private UUID recentWindowRepairerUuid;
    private UUID trackedSessionId;
    private Boolean handsFreeReviveSupported;
    private UUID doorFundCarrierUuid;
    private String doorFundCarrierName;
    private UUID spreeDoorOpenerUuid;
    private UUID spreeRollerUuid;
    private UUID spreePickupRunnerUuid;
    private UUID maxAmmoRunnerUuid;
    private UUID maxAmmoTargetItemId;
    private long maxAmmoDispatchUntilMillis;
    private boolean firstShoppingSpreeTriggered;
    /** Squad-wide coordination timestamp: set when any EXTREME/HIGH bot sees an unpicked Shopping Spree drop. */
    private long shoppingSpreeDropSeenUntilMillis;
    /** Entity UUID of the Shopping Spree drop observed by any EXTREME/HIGH bot (shared with squad). */
    private UUID observedSpreeDropId;
    /** True when all other live EXTREME/HIGH bots (besides the pickup runner) have arrived near the Lucky Chest. */
    private boolean spreeOtherBotsReadyAtChest;
    private boolean sneakedThisTick;
    private int trackedWaveRound = -1;
    private int ecoCalledOutRound = -1;
    private int o1CalledOutRound = -1;
    /** 0 = unknown, 1 = 3n-1 (R2,5,8,11,14,17,20,23), 2 = 3n (R3,6,9,12,15,18,21,24). */
    private int detectedInstaPattern = 0;
    private boolean announcedInstaPattern = false;
    private int grandmasterRefillTripId;
    private long grandmasterRefillStartedAtMillis;
    private long grandmasterRefillActiveUntilMillis;
    private final Map<UUID, TraineeRefillFollowState> traineeRefillFollows = new HashMap<>();
    private final Map<UUID, MidRefillFollowState> midRefillFollows = new HashMap<>();
    private final Map<String, Integer> lastWindowBrokenBoards = new HashMap<>();
    private final Map<String, Long> recentWindowBreakAtMillis = new HashMap<>();

    private static final double MID_BOOTH_TRAPDOOR_X = 14.50;
    private static final double MID_BOOTH_TRAPDOOR_Y = 72.19;
    private static final double MID_BOOTH_TRAPDOOR_Z = 14.50;
    private static final double LOW_BOOTH_FLOOR_X = 14.70;
    private static final double LOW_BOOTH_FLOOR_Y = 71.00;
    private static final double LOW_BOOTH_FLOOR_Z = 12.70;

    private static final class TraineeRefillFollowState {
        int tripId;
        long delayMillis;
        boolean willMimicRefill;
        boolean mimicDone;
        long nextCrouchToggleRollAtMillis;
        long uncrouchUntilMillis;
    }

    private static final class MidRefillFollowState {
        int tripId;
        boolean active;
        boolean done;
        long nextBuyAtMillis;
        long pauseUntilMillis;
        long nextJumpRollAtMillis;
        boolean sprintJumpRoll;
    }
    private long roundStartedAtMillis;
    private long allRemainingSpawnedSinceMillis;
    private boolean sawLiveZombieInTrackedRound;
    private boolean stageAnnounceEnabled = false;
    private boolean speedrunMode = false;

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

    public boolean isSpeedrunMode() {
        return speedrunMode;
    }

    public void setSpeedrunMode(final boolean speedrunMode) {
        this.speedrunMode = speedrunMode;
        CompanionThreatRules.setSpeedrunModeEnabled(speedrunMode);
    }

    private static boolean isVanillaMode(final GameView view) {
        if (view == null || view.session() == null) {
            return false;
        }
        final var opts = view.session().getGameplayOptions();
        return opts != null && !opts.ultimatePerk() && !opts.enhancedCritDamage();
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

        // Dead-end trap avoidance: Park Entrance front gate alcove (0, 71, -6)
        // ONLY on Blob rounds when an active Blob swarm (>= 3 live Blobs) is actually present!
        // When only 1-2 straggler Blobs remain (e.g. stuck in a wall), lift the gate ban so bots
        // can freely exit/enter to finish them instead of getting trapped wasting time.
        if ((view.mapId() == null || "aa".equalsIgnoreCase(view.mapId()))
                && isBlobRound(view, round)
                && countLiveBlobs(view) >= 3) {
            zones.add(new CompanionPathfinder.DangerZone(0.0, 71.0, -6.0, 5.5, 110.0));
        }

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

        // Feed thrown Coffee TNT bombs, live avoided Insta-Kill / saved Bonus Gold drops, and
        // (on Insta rounds or R6-R7 Bonus Gold opening window) Park Entrance window fallback drop
        // points (window.trigger(), pickup radius = 1.75m -> keep >= 2.25m standoff!) into DangerZones!
        if (view.world() != null) {
            final boolean allowInstaNow = round > 24
                    || ((round == 21 || round == 24) && isLastWaveReadyForInsta(view, round, now));
            final boolean doubleGoldActive = view.session() != null
                    && view.session().isPowerUpActive(PowerUpType.DOUBLE_GOLD, now);
            final boolean bonusGoldPending = view.session() == null || !view.session().hasUsedBonusGold();
            for (final Item item : view.world().getEntitiesByClass(Item.class)) {
                if (item == null || !item.isValid() || item.isDead()) {
                    continue;
                }
                if (isCoffeeTntBomb(item)) {
                    final Location loc = item.getLocation();
                    zones.add(new CompanionPathfinder.DangerZone(
                            loc.getX(), loc.getY(), loc.getZ(), 5.0, 120.0));
                } else if (!allowInstaNow && actions.isPowerUpItem(item) && isInstaKillDrop(item)) {
                    final Location loc = item.getLocation();
                    zones.add(new CompanionPathfinder.DangerZone(
                            loc.getX(), loc.getY(), loc.getZ(), 2.5, 110.0));
                } else if (!doubleGoldActive && actions.isPowerUpItem(item)
                        && item.getItemStack().getType() == Material.GOLD_BLOCK
                        && item.getTicksLived() < 460) {
                    // Save Bonus Gold for Double Gold: avoid stepping on it until Double Gold or blinking
                    final Location loc = item.getLocation();
                    zones.add(new CompanionPathfinder.DangerZone(
                            loc.getX(), loc.getY(), loc.getZ(), 2.4, 95.0));
                }
            }
            final boolean avoidWindowFallbackForBonusGold = bonusGoldPending
                    && !doubleGoldActive && (round == 6 || round == 7);
            if (((!allowInstaNow && isPotentialInstaRound(round)) || avoidWindowFallbackForBonusGold)
                    && view.map() != null) {
                for (final WindowDefinition win : view.map().windows()) {
                    if (win == null || win.trigger() == null) {
                        continue;
                    }
                    final String area = win.area();
                    if (area != null && !area.isBlank()
                            && !"park_entrance".equalsIgnoreCase(area)
                            && !"Park Entrance".equalsIgnoreCase(area)) {
                        continue;
                    }
                    zones.add(new CompanionPathfinder.DangerZone(
                            win.trigger().centerX(), win.trigger().y(), win.trigger().centerZ(),
                            2.25, 55.0));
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
        if (view == null || isBoothDefenseRound(round)) {
            return false;
        }
        // Authoritative server-synced Giant warning sound window (stays 100% accurate even with
        // EARLY_WAVE_ADVANCE, FAST_ROUND_GAP, or /zb continue!).
        if (view.world() != null) {
            final Long until = view.world().getPersistentDataContainer()
                    .get(GIANT_WARNING_UNTIL_KEY, org.bukkit.persistence.PersistentDataType.LONG);
            if (until != null && now <= until) {
                return true;
            }
        }
        if (roundStartedAtMillis <= 0L || view.map() == null || view.session() == null) {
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

    private boolean shouldAvoidGiantSpawns(final GameView view, final int round) {
        if (view == null || isBoothDefenseRound(round)) {
            return false;
        }
        return GIANT_ROUNDS.contains(round);
    }

    /**
     * True when the current round spawns Slime/Magma Blobs (or Mega Blob / Mega Magma)
     * OR any live Slime/MagmaCube is currently present in the arena.
     */
    private boolean isBlobRound(final GameView view, final int round) {
        if (view == null || round < 10) {
            return false;
        }
        for (final LivingEntity mob : view.liveZombies()) {
            if (mob != null && mob.isValid() && !mob.isDead()
                    && (mob instanceof Slime || mob instanceof MagmaCube
                    || mob.getType() == EntityType.SLIME || mob.getType() == EntityType.MAGMA_CUBE)) {
                return true;
            }
        }
        if (view.map() != null && view.session() != null) {
            final RoundDefinition roundDef = view.map().round(round, view.session().getDifficulty()).orElse(null);
            if (roundDef != null) {
                for (final WaveDefinition wave : roundDef.waves()) {
                    for (final ZombieKind kind : wave.zombies().keySet()) {
                        if (kind == ZombieKind.BLOB || kind == ZombieKind.MAGMA_BLOB
                                || kind == ZombieKind.MEGA_BLOB || kind == ZombieKind.MEGA_MAGMA) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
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
        luckyChest.reset();
        CompanionThreatRules.resetBlobHarvest();
        powerUpReservations.clear();
        windowRepairReservations.clear();
        openingPostAssignments.clear();
        worldEnderSpotAssignments.clear();
        giantPreAimAssignments.clear();
        roundStartWindowPreAim.clear();
        recentDamageByBot.clear();
        behindSoundRolls.clear();
        traineeWindowClaims.clear();
        grandmasterUuids.clear();
        activeReviversByTarget.clear();
        handsFreeRevivesByTarget.clear();
        observedArmorOrderByPlayer.clear();
        observedShotgunOwners.clear();
        observedZapperOwners.clear();
        recentArmorPurchaseAtMillis = 0L;
        recentArmorBuyerUuid = null;
        recentShotgunPurchaseAtMillis = 0L;
        recentShotgunBuyerUuid = null;
        recentChestOpenAtMillis = 0L;
        recentChestOpenerUuid = null;
        recentZapperPullAtMillis = 0L;
        recentZapperPullerUuid = null;
        recentWindowRepairAtMillis = 0L;
        recentWindowRepairId = null;
        recentWindowRepairerUuid = null;
        trackedSessionId = null;
        handsFreeReviveSupported = null;
        doorFundCarrierUuid = null;
        doorFundCarrierName = null;
        spreeDoorOpenerUuid = null;
        spreeRollerUuid = null;
        spreePickupRunnerUuid = null;
        maxAmmoRunnerUuid = null;
        maxAmmoTargetItemId = null;
        maxAmmoDispatchUntilMillis = 0L;
        firstShoppingSpreeTriggered = false;
        shoppingSpreeDropSeenUntilMillis = 0L;
        observedSpreeDropId = null;
        spreeOtherBotsReadyAtChest = false;
        trackedWaveRound = -1;
        ecoCalledOutRound = -1;
        o1CalledOutRound = -1;
        detectedInstaPattern = 0;
        announcedInstaPattern = false;
        grandmasterRefillTripId = 0;
        grandmasterRefillStartedAtMillis = 0L;
        grandmasterRefillActiveUntilMillis = 0L;
        traineeRefillFollows.clear();
        midRefillFollows.clear();
        lastWindowBrokenBoards.clear();
        recentWindowBreakAtMillis.clear();
        roundStartedAtMillis = 0L;
        allRemainingSpawnedSinceMillis = 0L;
        sawLiveZombieInTrackedRound = false;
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
        luckyChest.pruneExpired(now);
        powerUpReservations.entrySet().removeIf(e -> now > e.getValue().untilMillis);
        windowRepairReservations.entrySet().removeIf(e -> now > e.getValue().untilMillis);
        handsFreeRevivesByTarget.entrySet().removeIf(e -> {
            if (now > e.getValue().untilMillis) {
                return true;
            }
            final GamePlayer targetGp = view.player(e.getKey());
            return targetGp == null || !targetGp.isDowned() || targetGp.isDead();
        });
        activeReviversByTarget.clear();
        for (final Map.Entry<UUID, BotReservation> entry : handsFreeRevivesByTarget.entrySet()) {
            activeReviversByTarget.put(entry.getKey(), entry.getValue().botId);
        }

        // Track when all remaining zombies of the current round have spawned (server-side exact last wave!)
        final int curRound = view.round();
        if (curRound != trackedWaveRound) {
            trackedWaveRound = curRound;
            roundStartedAtMillis = now;
            allRemainingSpawnedSinceMillis = 0L;
            sawLiveZombieInTrackedRound = false;
            giantPreAimAssignments.clear();
        roundStartWindowPreAim.clear();
        recentDamageByBot.clear();
        behindSoundRolls.clear();
            announceGrandmasterSpecialRound(view, handles, curRound);
            // If R2 ended without any Insta-Kill drop, R3 immediately confirms the 3n pattern!
            if (curRound == 3 && detectedInstaPattern == 0) {
                detectedInstaPattern = 2;
                announcedInstaPattern = true;
                announceGrandmasterCallout(view, handles, "insta 3n");
            }
        }
        observeInstaKillPattern(view, handles, curRound, now);
        final int remaining = view.remainingZombies();
        final int liveCount = view.liveZombies().size();
        if (liveCount > 0) {
            sawLiveZombieInTrackedRound = true;
        }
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
            final ChestState chestState = inspectLuckyChest(view.world(), view, coasterChest, now);
            if (chestState.state() == ChestVisualState.ROLLING) {
                recentChestOpenAtMillis = now;
                recentChestOpenerUuid = chestState.ownerUuid();
            } else if (chestState.state() == ChestVisualState.READY_TO_CLAIM
                    && chestState.label() != null
                    && (chestState.label().contains("电击枪") || chestState.label().contains("zapper"))) {
                if (now - recentZapperPullAtMillis > 12_000L) {
                    recentZapperPullAtMillis = now;
                    recentZapperPullerUuid = chestState.ownerUuid();
                }
            }
        }
        observeSquadPurchasesForTraineeMimic(view, now);

        if (handles == null || handles.isEmpty()) {
            doorFundCarrierUuid = null;
            doorFundCarrierName = null;
            return;
        }

        // Record which downed players already have a companion actively sneaking right beside them
        grandmasterUuids.clear();
        for (final CompanionHandle handle : handles) {
            if (handle.tier() == CompanionTier.EXTREME || handle.tier() == CompanionTier.HIGH) {
                grandmasterUuids.add(handle.uuid());
            }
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

        // Evaluate squad-wide R25+ Healer demotion & pre-R25 economy sharing/yielding.
        // Also auto-infer firstShoppingSpreeTriggered on /zb continue (e.g. resumed at R8+ or with
        // Roller Coaster already open) so bots NEVER fall back to R1-R4 opening A/B/C/D posts mid-game!
        final boolean coasterAlreadyOpen = isDoorOpen(view, DOOR_ROLLER_COASTER);
        if (!firstShoppingSpreeTriggered
                && (coasterAlreadyOpen || view.round() >= 8
                || (view.session() != null && view.session().isPowerUpActive(PowerUpType.SHOPPING_SPREE, now)))) {
            firstShoppingSpreeTriggered = true;
        }
        if (firstShoppingSpreeTriggered) {
            for (final CompanionHandle h : handles) {
                h.markSawShoppingSpree();
            }
        }
        updateSquadRolesAndYielding(view, handles);
        updateShoppingSpreeRoles(view, handles, now);
        updateMaxAmmoBoothRunner(view, handles, now);
        observeWindowBreakSounds(view, now);

        // Early Door-Fund Yielding (applies in BOTH Normal and Speedrun modes!):
        // If Roller Coaster is still closed and NO live EXTREME companion has reached 1,500G yet,
        // prioritize the bot assigned to OpeningPost.B (-14, 71, 17, closest to Roller Coaster door)
        // as the door-fund carrier so the other two bots moderately yield economy and we never
        // end up with all 3 bots short of 1,500G!
        if (view.round() < 3 || isDoorOpen(view, DOOR_ROLLER_COASTER)) {
            doorFundCarrierUuid = null;
            doorFundCarrierName = null;
            return;
        }

        int liveCompanionCount = 0;
        long maxAiGold = -1L;
        CompanionHandle bestCandidate = null;
        CompanionHandle doorPostCandidate = null;
        CompanionHandle currentCarrier = null;
        long currentCarrierGold = -1L;

        for (final CompanionHandle handle : handles) {
            if (handle.tier() != CompanionTier.EXTREME) {
                continue;
            }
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
            if (openingPostAssignments.get(handle.uuid()) == OpeningPost.B) {
                doorPostCandidate = handle;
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

        // Prefer the OpeningPost.B (-14, 71, 17) bot (closest to door, skips early Shotgun)
        // as the door-fund carrier unless another bot leads by >= 300G.
        if (doorPostCandidate != null) {
            final GamePlayer postGp = view.player(doorPostCandidate.uuid());
            final long postGold = postGp == null ? 0L : postGp.getGold();
            if (maxAiGold < postGold + 300L) {
                doorFundCarrierUuid = doorPostCandidate.uuid();
                doorFundCarrierName = doorPostCandidate.name();
                return;
            }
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
                setBotSneaking(bot, false);
                navigator.brake(bot);
            }
            if (gp != null && gp.isDowned()) {
                handle.setLastAction("downed");
            }
            return;
        }
        if (view.phase() != io.github.zombiesaa.core.session.GamePhase.RUNNING) {
            setBotSneaking(bot, false);
            navigator.brake(bot);
            return;
        }

        // Leak-proof sneak management: any tick that does NOT explicitly call setBotSneaking(bot, true)
        // (e.g. buying Shotgun, AutoDodge, Power-Up pickup, combat kiting, moving posts) automatically
        // stands the bot back up in the finally block with zero crouch-pose flicker while repairing!
        sneakedThisTick = false;
        try {
            tickDecision(handle, bot, gp, view, now);
        } finally {
            if (!sneakedThisTick && bot.isSneaking()) {
                setBotSneaking(bot, false);
            }
        }
    }

    private void tickDecision(final CompanionHandle handle, final Player bot, final GamePlayer gp,
                              final GameView view, final long now) {

        handle.setLastAction("idle");
        handle.observeKills(gp.getKills(), now);
        observeIncomingDamage(bot, now);
        final int round = view == null ? 0 : view.round();
        handle.onRoundObserved(round);
        final Player squadOwner = owner(bot, view, handle.ownerId());
        final boolean shoppingSpree = view.session() != null
                && view.session().isPowerUpActive(PowerUpType.SHOPPING_SPREE, now);
        if (shoppingSpree) {
            final boolean spreeNeedsBoost = handle.isSupportHealer()
                    ? (!CompanionWeaponInventory.hasGraduatedWeapons(actions, bot)
                    || (round < 30 && gp.getSkill() != SkillType.HEAL))
                    : (!hasGraduatedLoadout(bot, gp)
                    || !CompanionWeaponInventory.hasGraduatedWeapons(actions, bot));
            if (spreeNeedsBoost && handle.chestDesire() < 25) {
                handle.adjustChestDesire(25 - handle.chestDesire()); // 100G Spree is cheap enough to try rolling
            }
            handle.markSawShoppingSpree();
        }
        final boolean instaKill = view.session() != null
                && view.session().isPowerUpActive(PowerUpType.INSTA_KILL, now);
        final boolean coasterOpenNow = isDoorOpen(view, DOOR_ROLLER_COASTER);
        final boolean worldEnderRound = handle.tier() == CompanionTier.EXTREME
                && handle.has(CompanionAbility.LATE_GAME)
                && isWorldEnderRound(view, round)
                && (view.mapId() == null || "aa".equalsIgnoreCase(view.mapId()));
        final boolean postWorldEnderRound = isPostWorldEnderRound(view, round);
        final boolean boothRound = (handle.tier() == CompanionTier.EXTREME
                || handle.tier() == CompanionTier.HIGH)
                && handle.has(CompanionAbility.LATE_GAME)
                && !worldEnderRound && !postWorldEnderRound
                && isBoothDefenseRound(round)
                && (view.mapId() == null || "aa".equalsIgnoreCase(view.mapId()));
        // Never allow any stale Power-Up chase to compete with R35+/booth tactics
        if ((round >= 35 || boothRound) && handle.powerUpTargetId() != null) {
            releasePowerUpReservation(handle.powerUpTargetId(), bot.getUniqueId());
            handle.clearPowerUpChase();
        }
        final boolean isDoorFundCarrier = handle.tier() == CompanionTier.EXTREME
                && doorFundCarrierUuid != null
                && doorFundCarrierUuid.equals(bot.getUniqueId());
        final boolean yieldingForDoorFund = handle.tier() == CompanionTier.EXTREME
                && doorFundCarrierUuid != null && !isDoorFundCarrier;
        final boolean saveOneActive = (handle.saveOneRound() == round)
                || (handle.tier() != CompanionTier.LOW
                && shoppingSpree && !hasGraduatedLoadout(bot, gp)
                && (coasterOpenNow || gp.getGold() >= DOOR_ROLLER_COASTER_COST));
        final boolean holdFireForSaveOne = saveOneActive && view.remainingZombies() <= 1;
        final double selfHealthRatio = bot.getHealth() / Math.max(1.0, bot.getMaxHealth());

        // Passive close-range revive (<= 2.9m, or <= 3.6m hands-free hitbox hit for Grandmaster):
        // Grandmaster bots accurately click the corpse Mannequin hitbox to trigger a hands-free
        // revive so they keep full mobility/kiting/shooting without crouching in place; lower tiers
        // (or fallback if no corpse entity is found) keep holding Shift.
        final boolean allowHandsFreeRevive = handle.tier() == CompanionTier.EXTREME;
        final Player adjacentDowned = handle.has(CompanionAbility.REVIVE)
                ? nearestDownedWithin(bot, view,
                allowHandsFreeRevive ? HANDS_FREE_REVIVE_REACH : PASSIVE_REVIVE_RADIUS) : null;
        final boolean triggeredHandsFree = adjacentDowned != null
                && allowHandsFreeRevive
                && tryHandsFreeHitboxRevive(handle, bot, adjacentDowned, now);
        final boolean passiveReviving = adjacentDowned != null && !triggeredHandsFree
                && bot.getLocation().distanceSquared(downedLocation(bot, adjacentDowned))
                <= PASSIVE_REVIVE_RADIUS * PASSIVE_REVIVE_RADIUS;
        if (passiveReviving) {
            setBotSneaking(bot, true);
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
                && !boothRound && !worldEnderRound && !postWorldEnderRound
                && isBoothDefenseRound(round + 1)
                && !isWorldEnderRound(view, round + 1)
                && !isPostWorldEnderRound(view, round + 1)
                && tryUrgentRefillAtParkEntrance(handle, bot, gp, view, now, round + 1,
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

        // World Ender Endgame Round (R71 in EZ, R101 in Normal/RIP):
        // Inherit R40+ sprint-jump ammo refill, then move to 3 random non-repeating carpet spots
        // (-6 72 12 / 0 72 6 / 0 72 18) and immediately focus-fire the World Ender boss HEAD!
        if (worldEnderRound) {
            final boolean hasExplicitOrder = handle.has(CompanionAbility.FOLLOW_ORDERS)
                    && handle.orderLocation() != null
                    && bot.getWorld().equals(handle.orderLocation().getWorld());
            if (!hasExplicitOrder && !approachingRevive) {
                final LivingEntity weVis = selectPerceivedTarget(handle, bot, view, instaKill);
                if (weVis != null) {
                    handle.setLastSawTargetAtMillis(now);
                }
                tickWorldEnderRound(handle, bot, gp, view, now, round, weVis, holdFire);
                return;
            }
        }
        // MID / LOW World Ender Endgame Round (R71 EZ, R101 Normal/RIP):
        // Follow Grandmaster onto the y=72 central platform (MID after 1s delay, LOW after 2s delay;
        // anywhere on y=72 instead of fixed 3 carpets) and focus-fire the World Ender boss head!
        if ((handle.tier() == CompanionTier.MID || handle.tier() == CompanionTier.LOW)
                && isWorldEnderRound(view, round)
                && (view.mapId() == null || "aa".equalsIgnoreCase(view.mapId()))) {
            final boolean hasExplicitOrder = handle.has(CompanionAbility.FOLLOW_ORDERS)
                    && handle.orderLocation() != null
                    && bot.getWorld().equals(handle.orderLocation().getWorld());
            if (!hasExplicitOrder && !approachingRevive) {
                final LivingEntity weVis = selectPerceivedTarget(handle, bot, view, instaKill);
                if (weVis != null) {
                    handle.setLastSawTargetAtMillis(now);
                }
                tickMidLowWorldEnderPlatform(handle, bot, gp, view, now, weVis, holdFire, passiveReviving);
                return;
            }
        }

        // ABSOLUTE HIGHEST PRIORITY on R40-R100 Booth Defense Rounds:
        // Isolate booth rounds cleanly (matching AiPlan's top-level `if (boothRound) return;`)
        // so open-combat knife-block (0b), Blob retreat (0c), and Power-Up/economy logic NEVER
        // hijack or interrupt booth entry, pre-round refill, or booth holding!
        // Passive <= 2.9m revive still runs seamlessly inside tickGrandmasterBoothDefense;
        // explicit @here/@camp orders and safe nearby rescues are still honored cleanly.
        if (boothRound) {
            final boolean hasExplicitOrder = handle.has(CompanionAbility.FOLLOW_ORDERS)
                    && handle.orderLocation() != null
                    && bot.getWorld().equals(handle.orderLocation().getWorld());
            final boolean allowActiveRescue = !hasExplicitOrder
                    && approachingRevive
                    && (isLastWaveSafeCleanup(view, now) || isOnBoothPlatform(bot.getLocation(), 72.00));
            if (!hasExplicitOrder && !allowActiveRescue) {
                final LivingEntity boothVis = selectPerceivedTarget(handle, bot, view, instaKill);
                if (boothVis != null) {
                    handle.setLastSawTargetAtMillis(now);
                }
                tickGrandmasterBoothDefense(handle, bot, gp, view, now, round,
                        boothVis, null, holdFire, instaKill, selfHealthRatio, passiveReviving);
                return;
            }
        }

        // 0. Incoming projectile defense (dodge arrows / Blaze SmallFireballs + reflex directional Knife-Block;
        //    NEVER blocks Ghast LargeFireballs, never knife-blocks on R101 World Ender, during safe
        //    last-wave cleanup, or while actively sprinting toward a downed teammate!)
        final boolean safeCleanupNow = boothRound && !isPreRoundRest(view)
                && isLastWaveSafeCleanup(view, now) && !holdFire;
        final boolean suppressCleanupBlock = safeCleanupNow && selfHealthRatio > 0.45;
        if (suppressCleanupBlock && now < handle.blockUntilMillis()) {
            handle.setBlockUntilMillis(0L);
            actions.clearActiveItem(bot);
        }
        // In open-field combat (non-booth rounds), dodge BOTH Ghast LargeFireballs AND Blaze SmallFireballs!
        // Knife-Block strictly blocks arrows / Blaze SmallFireballs / ShulkerBullets — NEVER Ghast LargeFireballs!
        // Projectile sidestep is EXTREME / HIGH only (MID keeps basic mob kiting without projectile dodge or block).
        final boolean canDodgeProjectiles = handle.has(CompanionAbility.DODGE)
                && (handle.tier() == CompanionTier.EXTREME || handle.tier() == CompanionTier.HIGH);
        final Projectile incomingProj = (!worldEnderRound && !suppressCleanupBlock
                && (canDodgeProjectiles || handle.has(CompanionAbility.KNIFE_BLOCK)))
                ? findIncomingProjectile(bot, !boothRound) : null;
        if (incomingProj != null && !(boothRound && isOnBoothPlatform(bot.getLocation(), 72.00))) {
            final boolean isGhastBall = incomingProj instanceof LargeFireball;
            final boolean blobRoundNoGiant = !boothRound && coasterOpenNow
                    && isBlobRound(view, round) && !isMegaBlobRound(round)
                    && !hasAnyLiveGiant(view) && !isGiantWarningActive(view, round, now);
            // On a Blob round with no Giant approaching, prefer holding & blocking at the
            // (-23.70, 71.00, 31.76) Blob block spot (which also blocks Ghast fireballs!).
            if (isGhastBall && blobRoundNoGiant && !approachingRevive
                    && (handle.tier() == CompanionTier.EXTREME || handle.tier() == CompanionTier.HIGH)) {
                final Location blobSpot = new Location(bot.getWorld(),
                        RC_BLOB_REFUGE_X, RC_BLOB_REFUGE_Y, RC_BLOB_REFUGE_Z);
                if (bot.getLocation().distance(blobSpot) <= 4.5 && handle.has(CompanionAbility.KNIFE_BLOCK)) {
                    if (bot.getLocation().distance(blobSpot) > 0.8) {
                        navigator.moveToward(bot, blobSpot, 0.35, movementSpeed(handle, now), 0,
                                CompanionNavigator.NavPriority.CRITICAL);
                    } else {
                        navigator.brake(bot);
                    }
                    if (startDirectionalKnifeBlock(handle, bot, incomingProj.getLocation(), now, 420L)) {
                        handle.setLastAction("block ghast fireball (blob spot)");
                        return;
                    }
                }
            }
            final boolean sidestepped = !boothRound && !approachingRevive && canDodgeProjectiles
                    && navigator.dodgeProjectile(bot, incomingProj.getVelocity(), movementSpeed(handle, now));
            final double projDistSq = incomingProj.getLocation().distanceSquared(bot.getLocation());
            final boolean blockableProj = !isGhastBall;
            if (blockableProj && !approachingRevive && handle.has(CompanionAbility.KNIFE_BLOCK)
                    && !boothRound && (!sidestepped || projDistSq <= 8.5 * 8.5)) {
                if (startDirectionalKnifeBlock(handle, bot, incomingProj.getLocation(), now, 380L)) {
                    handle.setLastAction("block projectile");
                    return;
                }
            }
            if (sidestepped) {
                // Return immediately so safe-area shelter/brake logic below never overwrites
                // the projectile sidestep in the same tick!
                final LivingEntity quickTarget = selectPerceivedTarget(handle, bot, view, instaKill);
                if (quickTarget != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                    aimAndShoot(handle, bot, gp, view, quickTarget, now);
                }
                handle.setLastAction(isGhastBall ? "dodge ghast fireball" : "dodge projectile");
                return;
            }
        }

        // 0b. Sustain an active directional Knife-Block window before counter-firing
        //     (In the elevated R40+ booth, fall through to tickGrandmasterBoothDefense so
        //      we can perform AutoBlock-style atomic shoot + immediate re-guard in the same tick!)
        if (!worldEnderRound && !approachingRevive && handle.has(CompanionAbility.KNIFE_BLOCK)
                && !(boothRound && isOnBoothPlatform(bot.getLocation(), 72.00))
                && now < handle.blockUntilMillis()) {
            final LivingEntity closestMob = nearestThreatAny(bot, view, boothRound ? 12.0 : 6.5);
            if (closestMob != null) {
                if (startDirectionalKnifeBlock(handle, bot, closestMob.getEyeLocation(),
                        now, handle.blockUntilMillis() - now)) {
                    if (boothRound && isOnBoothPlatform(bot.getLocation(), 72.00)) {
                        holdBoothPosition(handle, bot, view, round, false, false, passiveReviving, now);
                    } else if (!boothRound && handle.has(CompanionAbility.DODGE) && !passiveReviving) {
                        navigator.dodge(bot, perceivedNearbyThreats(handle, bot, view, 12.0, now), 7.5,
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
        final LivingEntity closeFarmedBlob = (!boothRound && respectsBlobFarming(handle, round))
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
                // On Blob rounds with Roller Coaster open (EXTREME / HIGH), hold & block at the
                // exact Roller Coaster block spot instead of running aimlessly in the safe area:
                // - Giant approaching: (-23.70, 71.06, 26.01), yaw -92.70, pitch -9.90
                // - No Giant approaching: (-23.70, 71.00, 31.76), yaw -125.56, pitch -1.65
                final boolean useExactBlobBlockSpot = coasterOpenNow && !isMegaBlobRound(round)
                        && (handle.tier() == CompanionTier.EXTREME || handle.tier() == CompanionTier.HIGH)
                        && handle.has(CompanionAbility.KNIFE_BLOCK);
                if (useExactBlobBlockSpot) {
                    final boolean giantApproaching = hasAnyLiveGiant(view) || isGiantWarningActive(view, round, now);
                    final Location blockSpot = giantApproaching
                            ? new Location(bot.getWorld(), RC_GIANT_AWNING_X, RC_GIANT_AWNING_Y, RC_GIANT_AWNING_Z)
                            : new Location(bot.getWorld(), RC_BLOB_REFUGE_X, RC_BLOB_REFUGE_Y, RC_BLOB_REFUGE_Z);
                    final float presetYaw = giantApproaching ? RC_GIANT_BLOCK_YAW : RC_BLOB_BLOCK_YAW;
                    final float presetPitch = giantApproaching ? RC_GIANT_BLOCK_PITCH : RC_BLOB_BLOCK_PITCH;
                    final double distToSpot = bot.getLocation().distance(blockSpot);
                    if (distToSpot > 0.95) {
                        navigator.moveToward(bot, blockSpot, 0.35, movementSpeed(handle, now), 0,
                                CompanionNavigator.NavPriority.CRITICAL);
                    } else {
                        navigator.brake(bot);
                    }
                    if (startDirectionalKnifeBlock(handle, bot, closeFarmedBlob.getEyeLocation(), now, 400L)) {
                        if (distToSpot <= 0.95) {
                            // Face the approaching Blob directly (or preset angle if centered)
                            final Location faceDiff = closeFarmedBlob.getEyeLocation().clone().subtract(bot.getEyeLocation());
                            if (faceDiff.lengthSquared() > 0.04) {
                                faceDiff.setDirection(faceDiff.toVector());
                                snapLookExact(bot, faceDiff.getYaw(), clampPitch(faceDiff.getPitch()), 450L);
                            } else {
                                snapLookExact(bot, presetYaw, presetPitch, 450L);
                            }
                        }
                        handle.setLastAction(giantApproaching ? "block blob+giant spot" : "block blob spot");
                        return;
                    }
                }
                final boolean shouldBlockBlob = handle.has(CompanionAbility.KNIFE_BLOCK)
                        && now >= handle.blockCooldownUntilMillis()
                        && blobEdgeDist <= 1.8;
                if (shouldBlockBlob && startDirectionalKnifeBlock(handle, bot,
                        closeFarmedBlob.getEyeLocation(), now, 400L)) {
                    handle.setBlockCooldownUntilMillis(now + 850L);
                    if (handle.has(CompanionAbility.DODGE)) {
                        navigator.dodge(bot, perceivedNearbyThreats(handle, bot, view, 13.0, now), 8.5,
                                movementSpeed(handle.tier()) * 0.72, 220L,
                                threatClassifier(view, instaKill));
                    }
                    // Keep facing the Blob (backpedaling S while blocking) — NEVER let dodge spin
                    // our head away from the Blob while holding Knife-Block!
                    final Location faceDiff = closeFarmedBlob.getEyeLocation().clone().subtract(bot.getEyeLocation());
                    if (faceDiff.lengthSquared() > 0.01) {
                        faceDiff.setDirection(faceDiff.toVector());
                        snapLookExact(bot, faceDiff.getYaw(), clampPitch(faceDiff.getPitch()), 450L);
                    }
                    handle.setLastAction("block & backpedal blob");
                    return;
                }
                // Outside immediate hit range (> 1.8m): drop any Knife-Block and sprint cleanly away!
                if (now < handle.blockUntilMillis() || bot.isHandRaised() || bot.isBlocking()) {
                    handle.setBlockUntilMillis(0L);
                    actions.clearActiveItem(bot);
                }
                if (handle.has(CompanionAbility.DODGE)
                        && navigator.dodge(bot, perceivedNearbyThreats(handle, bot, view, 13.0, now), 8.5,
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
        if (downed != null && now >= handle.reviveBackoffUntilMillis()
                && !handsFreeRevivesByTarget.containsKey(downed.getUniqueId())) {
            final Location corpseLoc = downedLocation(bot, downed);
            final double distance = bot.getLocation().distance(corpseLoc);
            if (allowHandsFreeRevive
                    && distance <= HANDS_FREE_REVIVE_REACH
                    && tryHandsFreeHitboxRevive(handle, bot, downed, now)) {
                // Hands-free hitbox revive triggered — do not freeze or crouch on the corpse;
                // fall through immediately to keep dodging, kiting, shooting, or holding booth.
            } else if (distance <= PASSIVE_REVIVE_RADIUS) {
                setBotSneaking(bot, true);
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
                final boolean lethalNearCorpse = hasLethalThreatNear(view, corpseLoc, 5.5)
                        || isReviveBlockedByBlobs(bot, corpseLoc, view);
                final boolean lethalNearMe = hasLethalThreatNear(view, bot.getLocation(), 5.0);
                final boolean lastWaveSafe = isLastWaveSafeCleanup(view, now);
                final boolean allowBoothRescue = !boothRound || lastWaveSafe
                        || (distance <= 6.5 && !hasLethalThreatNear(view, bot.getLocation(), 7.5));
                if (!coveredByAlly && allowBoothRescue) {
                    if (selfHealthRatio <= 0.40 || lethalNearCorpse || lethalNearMe) {
                        handle.setReviveBackoffUntilMillis(now + 3_000L);
                    } else {
                        navigator.moveToward(bot, corpseLoc, 1.8, movementSpeed(handle.tier()), 1,
                                CompanionNavigator.NavPriority.CRITICAL);
                        if (!passiveReviving) {
                            setBotSneaking(bot, false);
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
                    navigator.moveToward(bot, anchor, 1.8, movementSpeed(handle.tier()), 2,
                        CompanionNavigator.NavPriority.CRITICAL);
                    if (visibleTarget != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                        aimAndShoot(handle, bot, gp, view, visibleTarget, now);
                    }
                    handle.setLastAction("order @here");
                    return;
                }
            } else if ("camp".equals(handle.orderType())) {
                if (dist > 4.5) {
                    navigator.moveToward(bot, anchor, 2.2, movementSpeed(handle.tier()), 2,
                        CompanionNavigator.NavPriority.CRITICAL);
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
        //     - Pre-round 10s rest (Wave 0 / round clear): quick ammo refill at (-6.5, 71, 27.5) once per round,
        //       then sprint straight into the Park Entrance booth (y=73) and STAY there before Wave 1 spawns!
        //     - Mid-round: NEVER leave the booth for Lucky Chest / shops / mid-round ammo refill!
        //       All companions tuck side-by-side on y=73 (within 0.6m of each other) so everyone
        //       passively Shift-revives any downed teammate while guarding & shooting!
        //     - Last-wave safe cleanup (all remaining mobs spawned >= 10s, ZERO high threats):
        //       opportunistic refill + step out in pure GUNS mode to clear stragglers / sky Ghasts.
        if (boothRound) {
            tickGrandmasterBoothDefense(handle, bot, gp, view, now, round,
                    visibleTarget, incomingProj, holdFire, instaKill, selfHealthRatio, passiveReviving);
            return;
        }
        // R40-R100 MID & LOW danger awareness:
        // Both tiers sense R40+ is dangerous (without knowing which rounds are high- vs normal-threat).
        // - MID understands Grandmaster's o1 callout, perches on the iron trapdoor (14.50, 72.19, 14.50).
        // - LOW camps the floor corner (14.70, 71.00, 12.70) (revivable by GM), never proactively refills,
        //   and lazily follows a Grandmaster leaving for ammo refill after 2-3s (mimicking 1 gun refill,
        //   strongly preferring Flamethrower).
        if (round >= 40 && round <= 100 && !worldEnderRound
                && (view.mapId() == null || "aa".equalsIgnoreCase(view.mapId()))) {
            if (handle.tier() == CompanionTier.MID) {
                tickMidLateTrapdoorDefense(handle, bot, gp, view, now, round,
                        visibleTarget, holdFire, passiveReviving);
                return;
            }
            if (handle.tier() == CompanionTier.LOW) {
                tickLowLateFloorCornerDefense(handle, bot, gp, view, now, round,
                        visibleTarget, holdFire, passiveReviving);
                return;
            }
        }
        navigator.clearExactSpot(bot);

        final boolean knowsArenaSpots = handle.tier() == CompanionTier.EXTREME
                || handle.tier() == CompanionTier.HIGH;
        final boolean giantWarningNow = isGiantWarningActive(view, round, now);
        final boolean stuckStragglerHunt = visibleTarget == null
                && view.remainingZombies() > 0 && view.remainingZombies() <= 6
                && (now - handle.lastSawTargetAtMillis()) >= 5_000L;

        // 2a. Eco Grow Blob Round 30s Shelter Lock (EXTREME / HIGH only, NEVER on Mega Blob / Mega Magma!):
        // At the start of any standard Blob/Magma Eco Grow round (R18,23,26,29,31,33,34,39,43,47,52),
        // regardless of where the bot currently is (e.g. walking to Ferris Wheel to upgrade weapons or
        // already inside Ferris Wheel / Bumper Cars), immediately abort shopping/upgrading, sprint-jump
        // back to the Roller Coaster safe refuge, and cool down venturing out for ~30s while Blobs grow!
        final long ecoShelterDurationMillis = speedrunMode ? 10_000L : 30_000L;
        final boolean ecoGrowShelterActive = knowsArenaSpots
                && coasterOpenNow
                && !boothRound && !worldEnderRound
                && isEcoGrowBlobRound(round)
                && !isMegaBlobRound(round)
                && !isPreRoundRest(view)
                && roundStartedAtMillis > 0L
                && (now - roundStartedAtMillis) < ecoShelterDurationMillis
                && !stuckStragglerHunt;
        if (ecoGrowShelterActive) {
            final boolean giantLiveOrWarn = hasAnyLiveGiant(view) || giantWarningNow;
            final Location refuge = giantLiveOrWarn
                    ? new Location(bot.getWorld(), RC_GIANT_AWNING_X, RC_GIANT_AWNING_Y, RC_GIANT_AWNING_Z)
                    : new Location(bot.getWorld(), RC_BLOB_REFUGE_X, RC_BLOB_REFUGE_Y, RC_BLOB_REFUGE_Z);
            final boolean insideRcRefuge = bot.getLocation().getX() < -14.0
                    && bot.getLocation().getZ() >= 18.0
                    && bot.getLocation().distance(refuge) <= 6.5;
            if (!insideRcRefuge) {
                navigator.moveToward(bot, refuge, 3.0, movementSpeed(handle.tier()), 2,
                        CompanionNavigator.NavPriority.CRITICAL);
                if (visibleTarget != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                    aimAndShoot(handle, bot, gp, view, visibleTarget, now);
                }
                handle.setLastAction("eco blob retreat (30s)");
                return;
            }
            // Already safely inside Roller Coaster refuge: shoot any valid non-protected threat in LOS,
            // otherwise hold position watching the Roller Coaster doorway toward Park Entrance.
            if (visibleTarget != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                navigator.brake(bot);
                aimAndShoot(handle, bot, gp, view, visibleTarget, now);
                handle.setLastAction("eco refuge defend");
                return;
            }
            if (!hasAnyThreatWithinEdge(bot, view, 4.0)) {
                navigator.brake(bot);
                final Location rcDoorway = new Location(bot.getWorld(), -14.5, 72.0, 21.5);
                final float doorYaw = yawToward(bot.getEyeLocation(), rcDoorway);
                smoothTurnToAngles(bot, doorYaw, 0.0f, 10.0f);
                handle.setLastAction(giantLiveOrWarn ? "rc watch doorway (giant)" : "rc eco shelter (30s)");
                return;
            }
        }

        // 2b. Pending Lucky Chest reward claim (ONLY for the exact owner who rolled this chest!
        //     NEVER abandon our own rolled Zapper even if Spree just ended, NEVER run across
        //     the map for someone else's roll, and NEVER claim garbage like Flamethrower / Puncher!)
        //     Trainee (LOW) and Skilled (MID) bots that mimic-opened the chest can also claim their own revealed roll.
        if ((handle.has(CompanionAbility.LUCKY_CHEST)
                || handle.tier() == CompanionTier.LOW
                || handle.tier() == CompanionTier.MID) && coasterOpenNow) {
            if (tryHandlePendingLuckyChest(handle, bot, gp, view, now, visibleTarget, holdFire)) {
                announceStage(handle, bot, gp, view, now, "领取幸运箱奖励");
                return;
            }
        }

        // 3. Shopping Spree high-priority rush (STRICTLY pre-R40! Never rush Lucky Chest in R40+ late game!)
        // Roll whenever missing core loadout OR missing a 2nd chest DPS weapon (Rainbow / Gold Digger / DBSG),
        // or in Vanilla mode whenever missing any part of the 4-piece graduation loadout!
        final boolean vanillaSpree = isVanillaMode(view);
        final boolean spreeUsefulForRole = !handle.isSupportHealer()
                ? (!hasGraduatedLoadout(bot, gp)
                || !CompanionWeaponInventory.hasGraduatedWeapons(actions, bot)
                || (vanillaSpree && !CompanionWeaponInventory.hasFullFourPieceGraduation(actions, bot, gp)))
                : (!CompanionWeaponInventory.hasGraduatedWeapons(actions, bot) || gp.getSkill() != SkillType.HEAL);
        if (round < 40 && shoppingSpree && handle.has(CompanionAbility.LUCKY_CHEST) && spreeUsefulForRole) {
            if (tryShoppingSpreeRush(handle, bot, gp, view, now, visibleTarget, holdFire)) {
                announceStage(handle, bot, gp, view, now,
                        coasterOpenNow ? "购物狂潮：狂抽幸运箱" : "购物狂潮：开过山车门");
                return;
            }
        }
        // 3b. Coordinated Shopping Spree Chest Staging (EXTREME & HIGH only, pre-R40):
        // - When any EXTREME/HIGH bot spots a Shopping Spree drop on the ground (and Roller Coaster is open):
        //   * Non-runner teammates (including the lowest gear-score roller) immediately sprint-jump to
        //     the Lucky Chest safe area FIRST;
        //   * The assigned pickup runner waits ~3m beside the drop until the other bots arrive at the
        //     chest (or until the drop is close to expiring), then grabs Shopping Spree and rushes to the chest!
        // - Once Shopping Spree IS active, any non-roller (such as the pickup runner) also rushes over
        //   to the Lucky Chest safe area so the squad regroups cleanly around the chest.
        if (round < 40 && coasterOpenNow && knowsArenaSpots && !boothRound && !worldEnderRound) {
            final ComponentDefinition spreeChest = findComponent(view, ComponentType.LUCKY_CHEST,
                    DEFAULT_LUCKY_CHEST_ID);
            final Location chestStand = spreeChest != null
                    ? luckyChestStandLocation(bot.getWorld(), spreeChest) : null;
            if (chestStand != null && !isDestinationBlockedByBlob(chestStand, view)) {
                if (!shoppingSpree && now < shoppingSpreeDropSeenUntilMillis && spreePickupRunnerUuid != null) {
                    if (!bot.getUniqueId().equals(spreePickupRunnerUuid)) {
                        final double distChest = bot.getLocation().distance(chestStand);
                        if (distChest > 3.5) {
                            navigator.clearAimLock(bot);
                            navigator.moveTowardSprintJump(bot, chestStand, 1.2, movementSpeed(handle, now), 0);
                            if (visibleTarget != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                                aimAndShoot(handle, bot, gp, view, visibleTarget, now);
                            }
                            announceStage(handle, bot, gp, view, now, "购物狂潮前集合：赶往幸运箱");
                            handle.setLastAction("stage at chest for spree");
                            return;
                        }
                        // Arrived at chest: hold position and clear threats while waiting for Shopping Spree pickup
                        navigator.brake(bot);
                        if (visibleTarget != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                            aimAndShoot(handle, bot, gp, view, visibleTarget, now);
                        }
                        handle.setLastAction("ready at chest for spree");
                        return;
                    } else if (!spreeOtherBotsReadyAtChest && observedSpreeDropId != null) {
                        final Entity dropEntity = Bukkit.getEntity(observedSpreeDropId);
                        if (dropEntity instanceof Item dropItem && dropItem.isValid() && !dropItem.isDead()
                                && dropItem.getWorld().equals(bot.getWorld())
                                && dropItem.getTicksLived() < 480) {
                            final Location dropFloor = snapPowerUpTargetToFloor(dropItem.getLocation());
                            final double distDrop = bot.getLocation().distance(dropFloor);
                            if (distDrop > 3.8) {
                                navigator.moveToward(bot, dropFloor, 2.8, movementSpeed(handle, now), 0,
                                        CompanionNavigator.NavPriority.OBJECTIVE);
                            } else {
                                navigator.brake(bot);
                            }
                            if (visibleTarget != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                                aimAndShoot(handle, bot, gp, view, visibleTarget, now);
                            }
                            announceStage(handle, bot, gp, view, now, "等待队友到箱子再捡购物狂潮");
                            handle.setLastAction("wait squad at chest before spree");
                            return;
                        }
                    }
                } else if (shoppingSpree && !bot.getUniqueId().equals(spreeRollerUuid)) {
                    // Shopping Spree just activated: pickup runner & non-rollers also rush over to chest safe area!
                    final double distChest = bot.getLocation().distance(chestStand);
                    if (distChest > 5.5) {
                        navigator.clearAimLock(bot);
                        navigator.moveTowardSprintJump(bot, chestStand, 2.5, movementSpeed(handle, now), 0);
                        if (visibleTarget != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                            aimAndShoot(handle, bot, gp, view, visibleTarget, now);
                        }
                        announceStage(handle, bot, gp, view, now, "购物狂潮：赶往安全区箱子");
                        handle.setLastAction("regroup at chest (spree)");
                        return;
                    }
                }
            }
        }

        // 4. Main-Gun Ammo Refill (strictly prioritized ABOVE normal shopping/doors, matching AiPlan)
        if (trySmartAutoRefill(handle, bot, gp, view, now, visibleTarget)) {
            announceStage(handle, bot, gp, view, now, "补充主力枪弹药");
            return;
        }
        // 4-low. Trainee (LOW) empty-magazine refill: once ALL owned guns hit 0% ammo, run to refill!
        if (handle.tier() == CompanionTier.LOW
                && tryLowEmptyAmmoRefill(handle, bot, gp, view, now, visibleTarget)) {
            return;
        }

        // 5. Safe Power-Up observation & memory-backed pickup (blocked during 9s Giant spawn warning!)
        if (handle.has(CompanionAbility.PICKUP_POWERUPS) && round < 35) {
            observeVisiblePowerUps(handle, bot, now);
        }
        final Item powerUp = handle.has(CompanionAbility.PICKUP_POWERUPS) && round < 35 && !giantWarningNow
                ? selectRememberedPowerUp(handle, bot, view, now) : null;
        if (powerUp != null
                && now >= handle.nextPowerUpAtMillis()
                && !handle.isPowerUpAbandoned(powerUp.getUniqueId())
                && !isPowerUpBlocked(bot, powerUp.getLocation(), view)
                && tryReservePowerUp(powerUp.getUniqueId(), bot,
                bot.getLocation().distanceSquared(powerUp.getLocation()), now)) {
            handle.beginPowerUpChase(powerUp.getUniqueId(), now);
            final boolean jumpedStuck = handle.recordPowerUpChaseJump(
                    powerUp.getUniqueId(), bot.getLocation(), powerUp.getLocation(),
                    bot.isOnGround(), bot.getVelocity().getY());
            if (jumpedStuck) {
                handle.abandonPowerUp(powerUp.getUniqueId());
                handle.clearPowerUpChase();
                releasePowerUpReservation(powerUp.getUniqueId(), bot.getUniqueId());
            } else if (now - handle.powerUpChaseSinceMillis() > 8_000L) {
                // Temporary backoff only — NEVER permanently abandon a reachable Power-Up on timeout!
                handle.clearPowerUpChase();
                releasePowerUpReservation(powerUp.getUniqueId(), bot.getUniqueId());
                handle.setNextPowerUpAtMillis(now + 3_000L);
            } else {
                navigator.moveToward(bot, snapPowerUpTargetToFloor(powerUp.getLocation()),
                        0.25, movementSpeed(handle.tier()), 0,
                        CompanionNavigator.NavPriority.OBJECTIVE);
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

        // 5b. Active 9s Giant spawn warning evacuation (EXTREME / HIGH only — MID & LOW don't know Giant spawns!):
        //     sprint clear of Giant spawn points (< 9.5m) BEFORE pre-aiming or economy shopping!
        //     Note: GIANT_SAFE_ANCHOR (-4.5, 71, 24.5) is 13.0m from center Giant spawn (0.5, 72, 12.5),
        //     so using 9.5m evac radius + 1.0m stop distance ensures bots reach the safe anchor and
        //     cleanly hand off to 5c Giant Pre-Aim instead of looping in 5b!
        if (knowsArenaSpots && giantWarningNow && shouldAvoidGiantSpawns(view, round)
                && isNearAnyGiantSpawn(bot.getLocation(), view, 9.5)) {
            final Location safeAnchor = new Location(bot.getWorld(),
                    GIANT_SAFE_ANCHOR_X, GIANT_SAFE_ANCHOR_Y, GIANT_SAFE_ANCHOR_Z);
            navigator.moveToward(bot, safeAnchor, 1.0, movementSpeed(handle.tier()), 2,
                    CompanionNavigator.NavPriority.CRITICAL);
            if (visibleTarget != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                aimAndShoot(handle, bot, gp, view, visibleTarget, now);
            }
            handle.setLastAction("evacuate giant warning");
            return;
        }
        // 5c. Grandmaster (EXTREME) Giant Warning Pre-Aim (PRIORITIZED ABOVE normal shopping/economy!):
        // When the 9s Giant spawn warning sounds on non-booth rounds, each EXTREME bot holds
        // its Zapper and pre-aims its chosen Giant spawn point (non-repeating!) unless a Giant is
        // already visible to shoot or a close melee threat (< 3.5m) requires immediate self-defense.
        // Do NOT gate on selfHealthRatio <= 0.60 (`survivalThreatened`) so taking a hit from an
        // interrupting mob never prevents re-correcting back to the chosen Giant pre-aim angle!
        final boolean meleeInterruptForPreAim = !immediateThreats.isEmpty()
                || hasAnyThreatWithinEdge(bot, view, 3.5);
        if (handle.tier() == CompanionTier.EXTREME && giantWarningNow
                && !boothRound && !meleeInterruptForPreAim
                && shouldAvoidGiantSpawns(view, round)
                && (visibleTarget == null
                || (visibleTarget.getType() != EntityType.GIANT && edgeDistance(bot, visibleTarget) > 3.5))) {
            if (tryPreAimGiantSpawnWithZapper(handle, bot, view, round, now)) {
                handle.setLastAction("pre-aim giant spawn");
                return;
            }
        }

        // 6. Strict sequential AiPlan Economy Progression (hard stage gates prevent stage fighting)
        if (tryAiPlanEconomy(handle, bot, gp, view, now, visibleTarget, shoppingSpree,
                isDoorFundCarrier, yieldingForDoorFund)) {
            return;
        }
        // 6-mid. Skilled (MID) casual player economy: buys Iron Set -> Extra Health -> Quick Revive ->
        //        Quick Fire, upgrades Zapper first (knows Zapper is #1) or a random gun casually, and
        //        mimics rolling the Lucky Chest shortly after seeing someone else pull a Zapper!
        if (handle.tier() == CompanionTier.MID
                && trySkilledCasualEconomy(handle, bot, gp, view, now, visibleTarget, shoppingSpree)) {
            return;
        }
        // 6-low. Trainee (LOW) imitation behavior: mimics nearby players/bots buying armor, shotgun,
        //        or rolling Lucky Chest (and cannot tell whether it is fighting over / stealing the chest!).
        if (handle.tier() == CompanionTier.LOW
                && tryTraineeMimicBehavior(handle, bot, gp, view, now, visibleTarget, shoppingSpree)) {
            return;
        }

        // 6a. Giant-round spawn-point evacuation (EXTREME / HIGH only — MID & LOW don't know Giant spawns or RC refuge!):
        final double giantEvacRadius = giantWarningNow ? 12.5 : 10.5;
        final boolean centerFlooded = isBlobDangerNearby(bot, view);
        if (knowsArenaSpots && shouldAvoidGiantSpawns(view, round)
                && isNearAnyGiantSpawn(bot.getLocation(), view, giantEvacRadius)) {
            final Location safeAnchor = (coasterOpenNow && (centerFlooded || hasAnyLiveGiant(view)))
                    ? new Location(bot.getWorld(), RC_GIANT_AWNING_X, RC_GIANT_AWNING_Y, RC_GIANT_AWNING_Z)
                    : new Location(bot.getWorld(), GIANT_SAFE_ANCHOR_X, GIANT_SAFE_ANCHOR_Y, GIANT_SAFE_ANCHOR_Z);
            navigator.moveToward(bot, safeAnchor, 2.5, movementSpeed(handle.tier()), 2,
                    CompanionNavigator.NavPriority.CRITICAL);
            if (visibleTarget != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                aimAndShoot(handle, bot, gp, view, visibleTarget, now);
            }
            handle.setLastAction(giantWarningNow ? "evacuate giant warning" : "evacuate giant spawn");
            return;
        }
        // When Blobs flood Park Entrance center & Roller Coaster is open, prefer the Roller Coaster refuge
        // (-24, 71, 31 near chest; or -24, 71, 25 awning if a Giant is live) instead of getting boxed in center!
        // Mega Blob / Mega Magma rounds (R25, R35, R56, R57) do NOT retreat into Roller Coaster safe spot.
        // LOW (Trainee) bots do NOT know the Roller Coaster Blob refuge strategy and never retreat there.
        // Do NOT stay trapped in refuge if no target has been seen for >= 5s and <= 6 stragglers remain (e.g. wall-stuck Blob).
        if (knowsArenaSpots && coasterOpenNow && centerFlooded && !stuckStragglerHunt && !isMegaBlobRound(round)) {
            final boolean giantLive = hasAnyLiveGiant(view);
            final Location refuge = giantLive
                    ? new Location(bot.getWorld(), RC_GIANT_AWNING_X, RC_GIANT_AWNING_Y, RC_GIANT_AWNING_Z)
                    : new Location(bot.getWorld(), RC_BLOB_REFUGE_X, RC_BLOB_REFUGE_Y, RC_BLOB_REFUGE_Z);
            if (bot.getLocation().distance(refuge) > 5.5 && !hasAnyThreatWithinEdge(bot, view, 3.2)) {
                navigator.moveToward(bot, refuge, 3.0, movementSpeed(handle.tier()), 2);
                if (visibleTarget != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                    aimAndShoot(handle, bot, gp, view, visibleTarget, now);
                }
                handle.setLastAction(giantLive ? "rc giant shelter" : "rc blob refuge");
                return;
            }
            // Already at Roller Coaster refuge with no target in FOV: watch the RC doorway toward Park Entrance
            // instead of turning around to stare at the Lucky Chest / back wall!
            if (visibleTarget == null && !hasAnyThreatWithinEdge(bot, view, 4.0)
                    && bot.getLocation().getX() < -14.0 && bot.getLocation().getZ() >= 18.0) {
                navigator.brake(bot);
                final Location rcDoorway = new Location(bot.getWorld(), -14.5, 72.0, 21.5);
                final float doorYaw = yawToward(bot.getEyeLocation(), rcDoorway);
                smoothTurnToAngles(bot, doorYaw, 0.0f, 10.0f);
                handle.setLastAction(giantLive ? "rc watch doorway (giant)" : "rc watch doorway (eco)");
                return;
            }
        }

        // 6a-post. Opening Post Defense (A/B/C/D) — EXTREME / HIGH only:
        // Randomly assigned non-repeating Park Entrance posts held from R1 until the first
        // Shopping Spree triggers (or a Blob round starts as safety fallback), then switch to free patrol!
        if ((handle.tier() == CompanionTier.EXTREME || handle.tier() == CompanionTier.HIGH)
                && !firstShoppingSpreeTriggered && !isBlobRound(view, round) && !boothRound && !giantWarningNow
                && (view.mapId() == null || "aa".equalsIgnoreCase(view.mapId()))) {
            final OpeningPost post = assignOpeningPost(bot, view);
            final boolean closeMeleeDanger = survivalThreatened
                    || nearestThreatAny(bot, view, 3.2) != null;
            if (!closeMeleeDanger) {
                final Location botLoc = bot.getLocation();
                final boolean ownWindowBroken = handle.has(CompanionAbility.REPAIR_WINDOWS)
                        && visibleTarget == null
                        && selfHealthRatio >= 0.75
                        && view.session() != null
                        && view.session().getBrokenBoards(post.windowId) > 0
                        && nearestThreatAny(bot, view, 8.5) == null;
                final WindowDefinition postWin = ownWindowBroken ? findWindowById(view, post.windowId) : null;
                if (postWin != null
                        && !hasThreatNear(view, blockCenter(bot, postWin.trigger()), 7.5)
                        && !hasAvoidedPowerUpNear(bot.getWorld(), blockCenter(bot, postWin.trigger()), 2.4, view, round, now)) {
                    final Location winTarget = blockCenter(bot, postWin.trigger());
                    final double distToWin = Math.hypot(
                            botLoc.getX() - winTarget.getX(), botLoc.getZ() - winTarget.getZ());
                    if (distToWin > 1.35) {
                        navigator.moveToward(bot, winTarget, 0.60, movementSpeed(handle.tier()), 0,
                                CompanionNavigator.NavPriority.COMBAT);
                        setBotSneaking(bot, passiveReviving);
                        handle.setLastAction("repair post " + post.label);
                        return;
                    }
                    navigator.brake(bot);
                    setBotSneaking(bot, true);
                    smoothTurnToAngles(bot, post.yaw, post.pitch, 10.0f);
                    handle.setLastAction("repair post " + post.label);
                    return;
                }
                // Grandmaster (EXTREME) stands >= 2.35m from the window's Power-Up fallback carpet
                // (plugin PICKUP_RADIUS_XZ = 1.75m) on R2+ so window-relocated Insta-Kill / Bonus Gold
                // never spawns directly underfoot and triggers accidental pickup!
                final Location postLoc = (handle.tier() == CompanionTier.EXTREME && round >= 2)
                        ? safeOpeningPostLocation(bot, view, post)
                        : new Location(bot.getWorld(), post.x, post.y, post.z);
                final double horizDist = Math.hypot(botLoc.getX() - postLoc.getX(), botLoc.getZ() - postLoc.getZ());
                if (horizDist > 0.75) {
                    navigator.moveToward(bot, postLoc, 0.45, movementSpeed(handle.tier()), 0,
                            CompanionNavigator.NavPriority.COMBAT);
                    setBotSneaking(bot, passiveReviving);
                    if (visibleTarget != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                        aimAndShoot(handle, bot, gp, view, visibleTarget, now);
                    }
                    handle.setLastAction("move post " + post.label);
                    return;
                }
                navigator.brake(bot);
                setBotSneaking(bot, passiveReviving);
                if (visibleTarget != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                    aimAndShoot(handle, bot, gp, view, visibleTarget, now);
                    handle.setLastAction("hold post " + post.label + " -> " + targetName(visibleTarget));
                } else {
                    smoothTurnToAngles(bot, post.yaw, post.pitch, 10.0f);
                    handle.setLastAction("hold post " + post.label);
                }
                return;
            }
        }

        // 6a-window-sound. EXTREME (24m) / HIGH (16m) window-break sound reaction:
        // When a zombie breaks a wooden window board within hearing range (and visible LOS),
        // immediately snap/turn toward that window and shoot any zombie peeking/breaking through!
        if ((handle.tier() == CompanionTier.EXTREME || handle.tier() == CompanionTier.HIGH)
                && !giantWarningNow && !boothRound && !worldEnderRound && !survivalThreatened
                && visibleTarget == null && !holdFire && handle.has(CompanionAbility.SHOOT)
                && !navigator.isSprintJumping(bot)) {
            if (tryReactToWindowBreakSound(handle, bot, gp, view, now)) {
                handle.setLastAction("react window break sound");
                return;
            }
        }

        // 6a-window-preaim. Round-start Park Entrance window pre-aim (EXTREME / HIGH only;
        // strictly LOWER priority than Giant pre-aim above!):
        // At the start of each round (before any zombie enters FOV, up to 10s), each EXTREME/HIGH bot
        // picks a random non-repeating visible Park Entrance window and smoothly pre-aims it.
        if ((handle.tier() == CompanionTier.EXTREME || handle.tier() == CompanionTier.HIGH)
                && firstShoppingSpreeTriggered
                && !giantWarningNow && !boothRound && !worldEnderRound && !survivalThreatened
                && visibleTarget == null && !isOutsideParkEntrance(view, bot.getLocation())
                && roundStartedAtMillis > 0L && (now - roundStartedAtMillis) <= 10_000L) {
            if (tryPreAimRoundStartParkWindow(handle, bot, view)) {
                handle.setLastAction("pre-aim round window");
                return;
            }
        }

        // 6b. Active combat when a zombie is perceived in FOV / close hearing range
        if (visibleTarget != null && handle.has(CompanionAbility.SHOOT)) {
            handle.clearHuntCommit();
            final double distance = bot.getLocation().distance(visibleTarget.getLocation());
            final double preferred = 8.0 + (handle.slot() - 2) * 1.2;
            final List<LivingEntity> closeThreats = nearbyThreats(bot, view, 4.2);
            final boolean rangedDanger = isRangedMob(visibleTarget) && distance <= 22.0;

            // Directional Knife-Block when pressured in melee, vs Space Blaster in LOS, or low HP.
            // Never block on World Ender (pure GUNS DPS!); during Insta-Kill, shoot instead of turtling!
            final boolean shouldBlock = !worldEnderRound && handle.has(CompanionAbility.KNIFE_BLOCK)
                    && now >= handle.blockCooldownUntilMillis()
                    && (!instaKill || visibleTarget.getType() == EntityType.GIANT)
                    && ((distance <= 3.5 && (selfHealthRatio <= 0.72 || closeThreats.size() >= 2))
                    || (rangedDanger && selfHealthRatio <= 0.80 && distance <= 20.0)
                    || (visibleTarget.getType() == EntityType.GIANT && distance <= 4.8));
            if (shouldBlock && startDirectionalKnifeBlock(handle, bot, visibleTarget.getEyeLocation(),
                    now, rangedDanger ? 420L : 480L)) {
                handle.setBlockCooldownUntilMillis(now + (rangedDanger ? 850L : 950L));
                if (handle.has(CompanionAbility.DODGE)) {
                    navigator.dodge(bot, perceivedNearbyThreats(handle, bot, view, rangedDanger ? 22.0 : 12.0, now), preferred,
                            movementSpeed(handle.tier()) * 0.78, 220L,
                            threatClassifier(view, instaKill));
                }
                handle.setLastAction("knife block " + targetName(visibleTarget));
                return;
            }

            final double moveSpd = movementSpeed(handle, now);
            final boolean allowBreakoutSprintJump = (handle.tier() == CompanionTier.EXTREME
                    || handle.tier() == CompanionTier.HIGH)
                    || handle.randomSprintJumpActive(now);
            final boolean basicKiteTier = handle.has(CompanionAbility.DODGE)
                    || handle.tier() == CompanionTier.MID;
            if (handle.tier() == CompanionTier.LOW) {
                // Trainee (LOW): cannot break out when surrounded/cornered (panics and likely dies!);
                // when not yet surrounded, performs chaotic basic movement (retreat OR blunder into danger).
                final boolean traineeSurrounded = immediateThreats.size() >= 2 || corneredNow;
                if (traineeSurrounded) {
                    navigator.brake(bot);
                    handle.setLastAction("trainee panic (surrounded)");
                } else if (distance < 6.5) {
                    moveTraineeChaoticKite(handle, bot, visibleTarget, moveSpd, now);
                    handle.setLastAction("trainee clumsy kite");
                } else if (!holdFire && distance > preferred + 3.0) {
                    navigator.moveToward(bot, visibleTarget.getLocation(), 3.0, moveSpd, 2,
                            handle.randomSprintJumpActive(now), CompanionNavigator.NavPriority.COMBAT);
                } else if (!navigator.hasActiveDodge(bot)) {
                    navigator.brake(bot);
                }
            } else if (basicKiteTier && (distance < 9.0 || rangedDanger || holdFire)
                    && navigator.dodge(bot, perceivedNearbyThreats(handle, bot, view, rangedDanger ? 22.0 : 12.0, now),
                    preferred, moveSpd, handle.tier().dodgeReactionMillis(),
                    threatClassifier(view, instaKill), allowBreakoutSprintJump)) {
                handle.setLastAction(rangedDanger
                        ? "strafe " + targetName(visibleTarget)
                        : "dodge " + targetName(visibleTarget));
            } else if (distance < 4.5) {
                final Vector away = bot.getLocation().toVector()
                        .subtract(visibleTarget.getLocation().toVector()).setY(0);
                if (away.lengthSquared() > 0.001) {
                    away.normalize().multiply(3.5);
                    navigator.moveToward(bot, bot.getLocation().add(away), 1.0,
                            moveSpd * 0.95, 1, allowBreakoutSprintJump, CompanionNavigator.NavPriority.COMBAT);
                }
            } else if (!holdFire && distance > preferred + 2.5) {
                final Location flank = flankPosition(handle.slot(), bot.getLocation(),
                        visibleTarget.getLocation(), preferred);
                final boolean chaseSprintJump = (handle.tier() == CompanionTier.EXTREME
                        || handle.tier() == CompanionTier.HIGH)
                        ? (distance > 14.0)
                        : handle.randomSprintJumpActive(now);
                navigator.moveToward(bot, flank, 2.2, moveSpd, 2,
                        chaseSprintJump, CompanionNavigator.NavPriority.COMBAT);
            } else if (!navigator.hasActiveDodge(bot)) {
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
            if (navigator.dodge(bot, perceivedNearbyThreats(handle, bot, view, 13.0, now), 8.5,
                    movementSpeed(handle.tier()) * 0.92, 220L,
                    threatClassifier(view, instaKill))) {
                handle.setLastAction("keep distance blob");
                return;
            }
        }

        // 7a-yield. MID / LOW politely step away whenever a Grandmaster (EXTREME) bot comes to hold/repair
        //           this window or opening post so lower tiers never crowd or block Grandmaster bots!
        if (handle.tier() == CompanionTier.MID || handle.tier() == CompanionTier.LOW) {
            final Location yieldFrom = findGrandmasterClaimingMySpot(bot, view);
            if (yieldFrom != null) {
                setBotSneaking(bot, passiveReviving);
                handle.clearTraineeWatchedWindow();
                traineeWindowClaims.remove(bot.getUniqueId());
                final Vector away = bot.getLocation().toVector()
                        .subtract(yieldFrom.toVector()).setY(0.0);
                if (away.lengthSquared() < 0.01) {
                    away.setX(ARENA_CENTER_X - bot.getLocation().getX());
                    away.setZ(ARENA_CENTER_Z - bot.getLocation().getZ());
                }
                if (away.lengthSquared() > 0.01) {
                    away.normalize().multiply(5.0);
                    navigator.moveToward(bot, bot.getLocation().add(away), 1.2,
                            movementSpeed(handle, now), 1, handle.randomSprintJumpActive(now),
                            CompanionNavigator.NavPriority.IDLE);
                    handle.setLastAction("yield spot to GM");
                    return;
                }
            }
        }

        // 7a. Idle Window Repair (ONLY when truly idle & completely safe — never risk dying for a board!):
        //     Requires: healthy (>= 75% HP), no visible target, zero zombies within 11m of bot,
        //     zero zombies within 9m of the target window, and either <= 3 live zombies or >= 1.5s unseen!
        final long idleUnseenMs = handle.lastSawTargetAtMillis() == 0L
                ? 2_000L : (now - handle.lastSawTargetAtMillis());
        final boolean trulyIdleForRepair = handle.has(CompanionAbility.REPAIR_WINDOWS)
                && !boothRound && !giantWarningNow && !centerFlooded
                && !survivalThreatened
                && selfHealthRatio >= 0.75
                && visibleTarget == null
                && nearestThreatAny(bot, view, 11.0) == null
                && !navigator.hasActiveDodge(bot)
                && (view.liveZombies().size() <= 3 || idleUnseenMs >= 1_500L);
        final WindowDefinition idleWindow = trulyIdleForRepair
                ? selectBrokenWindow(handle, bot, view, now) : null;
        if (idleWindow != null
                && !((handle.tier() == CompanionTier.EXTREME || handle.tier() == CompanionTier.HIGH)
                && hasAvoidedPowerUpNear(bot.getWorld(), blockCenter(bot, idleWindow.trigger()), 2.4, view, round, now))) {
            final Location target = blockCenter(bot, idleWindow.trigger());
            final Location botLoc = bot.getLocation();
            final double horizDist = Math.hypot(botLoc.getX() - target.getX(), botLoc.getZ() - target.getZ());
            if (horizDist > 1.35) {
                navigator.moveToward(bot, target, 0.65, movementSpeed(handle.tier()), 0,
                        CompanionNavigator.NavPriority.IDLE);
                setBotSneaking(bot, passiveReviving);
            } else {
                navigator.brake(bot);
                setBotSneaking(bot, true);
                humanGlanceScan(handle, bot, view, now);
            }
            handle.setLastAction("repair " + idleWindow.id());
            return;
        }
        if (!passiveReviving) {
            setBotSneaking(bot, false);
        }

        // 7. No target currently in FOV: scan around first; only hunt stragglers after
        //    4s without seeing anything when few zombies remain (no full-map wallhack!).
        //    Uses unlocked window trigger tiles when a straggler is behind a window wall
        //    and commits to the chosen hunt goal for up to 5s to prevent oscillation.
        final long unseenMillis = handle.lastSawTargetAtMillis() == 0L
                ? 0L : (now - handle.lastSawTargetAtMillis());
        if (view.remainingZombies() > 0 && !holdFire) {
            final boolean carrierHunt = isDoorFundCarrier && unseenMillis >= 1_500L;
            final boolean lastWaveActive = allRemainingSpawnedSinceMillis > 0L
                    || isLastWaveSafeCleanup(view, now)
                    || view.remainingZombies() <= 6;
            final boolean speedrunFullMapHunt = speedrunMode
                    && handle.tier() == CompanionTier.EXTREME
                    && lastWaveActive
                    && unseenMillis >= 5_000L;
            if (speedrunFullMapHunt || carrierHunt || (view.remainingZombies() <= 6 && unseenMillis >= 4_000L)) {
                if (followCommittedOrPickHunt(handle, bot, view, now, instaKill, true,
                        movementSpeed(handle.tier()), 3)) {
                    handle.setLastAction(speedrunFullMapHunt ? "speedrun full-map hunt"
                            : (carrierHunt ? "hunt gold for door" : "search straggler"));
                    return;
                }
            } else {
                handle.clearHuntCommit();
                // Do not camp/patrol in the 3 outer areas (Roller Coaster / Ferris Wheel / Bumper Cars):
                // smoothly return to Park Entrance arena center (0, 72, 12) when no shop/chest task is active!
                // LOW (Trainee) bots never lock themselves to arena center or deliberately look at center.
                if (handle.tier() == CompanionTier.LOW) {
                    if (tickTraineeIdleRoamOrWindow(handle, bot, view, now, passiveReviving)) {
                        return;
                    }
                } else {
                    final Location curLoc = bot.getLocation();
                    if (!centerFlooded && isOutsideParkEntrance(view, curLoc)) {
                        navigator.moveToward(bot, new Location(bot.getWorld(),
                                        ARENA_CENTER_X, 71.0, ARENA_CENTER_Z),
                                5.5, movementSpeed(handle, now) * 0.92, 2,
                                CompanionNavigator.NavPriority.IDLE);
                        handle.setLastAction("return arena center");
                        return;
                    }
                    // If standing right against a wall / edge with no target, drift toward open arena center
                    if (!isSightlineOpen(bot, curLoc.getYaw(), 3.0)) {
                        navigator.moveToward(bot, new Location(bot.getWorld(),
                                        ARENA_CENTER_X, 71.0, ARENA_CENTER_Z),
                                3.5, movementSpeed(handle, now) * 0.85, 2,
                                CompanionNavigator.NavPriority.IDLE);
                    } else {
                        // Purposeful human look ONLY when stationary (never look around randomly while sprinting/moving!)
                        humanGlanceScan(handle, bot, view, now);
                    }
                }
            }
        } else {
            handle.clearHuntCommit();
        }

        // 8. (Window repair handled in 7a above before idle glance/patrol)
        if (!passiveReviving) {
            setBotSneaking(bot, false);
        }

        // 9. Follow owner ONLY if explicitly toggled via @follow (or owner far away > 28 blocks)
        if (handle.has(CompanionAbility.FOLLOW_OWNER) && squadOwner != null) {
            final Location anchor = formationAnchor(handle.slot(), squadOwner.getLocation());
            final double distance = bot.getLocation().distance(anchor);
            final boolean followSprintJump = (handle.tier() == CompanionTier.EXTREME
                    || handle.tier() == CompanionTier.HIGH)
                    ? (distance > 9.0)
                    : handle.randomSprintJumpActive(now);
            if (handle.followToggle() && distance > 3.2) {
                navigator.moveToward(bot, anchor, 2.0, movementSpeed(handle, now), 2,
                        followSprintJump, CompanionNavigator.NavPriority.COMBAT);
                handle.setLastAction("follow " + squadOwner.getName());
                return;
            } else if (!handle.followToggle() && distance > 28.0) {
                navigator.moveToward(bot, anchor, 8.0, movementSpeed(handle, now), 3,
                        followSprintJump, CompanionNavigator.NavPriority.COMBAT);
                handle.setLastAction("regroup " + squadOwner.getName());
                return;
            }
        }

        // LOW (Trainee) bots never lock themselves to Park Entrance center:
        // they follow a chosen carry ("mentor"), wander unlocked areas aimlessly, or squat at a witnessed window.
        if (handle.tier() == CompanionTier.LOW) {
            if (tickTraineeIdleRoamOrWindow(handle, bot, view, now, passiveReviving)) {
                return;
            }
            if (!navigator.hasActiveDodge(bot)) {
                navigator.brake(bot);
            }
            handle.setLastAction("trainee wander");
            return;
        }

        // Never linger/patrol inside the 3 outer areas (Roller Coaster / Ferris Wheel / Bumper Cars):
        // return to Park Entrance arena center (0, 72, 12) once shopping/upgrading is done
        // (unless Park Entrance center is flooded with Blobs and we are sheltering in Roller Coaster!).
        if (!centerFlooded && isOutsideParkEntrance(view, bot.getLocation())) {
            navigator.moveToward(bot, new Location(bot.getWorld(), ARENA_CENTER_X, 71.0, ARENA_CENTER_Z),
                    5.5, movementSpeed(handle, now) * 0.92, 2,
                    CompanionNavigator.NavPriority.IDLE);
            handle.setLastAction("return arena center");
            return;
        }
        if (!navigator.hasActiveDodge(bot)) {
            navigator.brake(bot);
        }
        handle.setLastAction("patrol");
    }

    private static boolean isCubeBlob(final LivingEntity mob) {
        return mob != null && (mob instanceof Slime || mob instanceof MagmaCube
                || mob.getType() == EntityType.SLIME || mob.getType() == EntityType.MAGMA_CUBE);
    }

    private int countLiveBlobs(final GameView view) {
        if (view == null || view.liveZombies().isEmpty()) {
            return 0;
        }
        int count = 0;
        for (final LivingEntity mob : view.liveZombies()) {
            if (mob != null && mob.isValid() && !mob.isDead() && isCubeBlob(mob)) {
                count++;
            }
        }
        return count;
    }

    /**
     * True when Slime/Magma Blobs are crowding around the bot's own local vicinity (within 14m)
     * rather than counting Blobs across the entire map — so a Grandmaster bot in Roller Coaster
     * steps out to farm grown Blobs and earn eco gold as soon as its own surroundings are clear!
     */
    private boolean isBlobDangerNearby(final Player bot, final GameView view) {
        if (bot == null || view == null || view.liveZombies().isEmpty()) {
            return false;
        }
        final Location self = bot.getLocation();
        int nearbyBlobs = 0;
        int nearbyLargeBlobs = 0;
        int veryCloseLargeBlobs = 0;
        for (final LivingEntity mob : view.liveZombies()) {
            if (mob == null || !mob.isValid() || mob.isDead()
                    || !mob.getWorld().equals(self.getWorld()) || !isCubeBlob(mob)) {
                continue;
            }
            final double dist = Math.hypot(
                    mob.getLocation().getX() - self.getX(),
                    mob.getLocation().getZ() - self.getZ());
            if (dist <= 14.0) {
                nearbyBlobs++;
                if (mob.getWidth() >= 1.8) {
                    nearbyLargeBlobs++;
                    if (dist <= 8.5) {
                        veryCloseLargeBlobs++;
                    }
                }
            }
        }
        return nearbyBlobs >= 4 || nearbyLargeBlobs >= 2 || veryCloseLargeBlobs >= 1;
    }

    private boolean hasAnyLiveGiant(final GameView view) {
        if (view == null) {
            return false;
        }
        for (final LivingEntity mob : view.liveZombies()) {
            if (mob != null && mob.isValid() && !mob.isDead() && mob.getType() == EntityType.GIANT) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------ Grandmaster Late-Game Booth Tactics (R40-R105)

    /**
     * Exact high-threat booth defense rounds (100% parity with AiPlan Normal R105 clear):
     * - R40..R60: all rounds EXCEPT breather rounds R49, R56, R57.
     * - R61..R100: X1, X4, X5, X6, X7, X8, X9, X0 (only X2/X3 are free-kite breather rounds).
     * - R101..R105: World Ender (pure GUNS) & Paper Old One -> no booth camp.
     */
    private boolean isEasyDifficulty(final GameView view) {
        return view != null && view.session() != null
                && view.session().getDifficulty() == io.github.zombiesaa.core.session.GameDifficulty.EZ;
    }

    /** World Ender boss round: R71 in EZ mode, R101 in Normal/RIP mode. */
    private boolean isWorldEnderRound(final GameView view, final int round) {
        return isEasyDifficulty(view) ? (round == 71) : (round == 101);
    }

    /** Post-World-Ender cleanup rounds (R72+ EZ, R102+ Normal/RIP): no more refill, free patrol. */
    private boolean isPostWorldEnderRound(final GameView view, final int round) {
        return isEasyDifficulty(view) ? (round >= 72) : (round >= 102);
    }

    private WorldEnderSpot assignWorldEnderSpot(final Player bot) {
        final WorldEnderSpot existing = worldEnderSpotAssignments.get(bot.getUniqueId());
        if (existing != null) {
            return existing;
        }
        final Set<WorldEnderSpot> taken = new HashSet<>(worldEnderSpotAssignments.values());
        final List<WorldEnderSpot> order = new java.util.ArrayList<>(List.of(WorldEnderSpot.values()));
        java.util.Collections.shuffle(order, ThreadLocalRandom.current());
        WorldEnderSpot chosen = null;
        for (final WorldEnderSpot candidate : order) {
            if (!taken.contains(candidate)) {
                chosen = candidate;
                break;
            }
        }
        if (chosen == null) {
            chosen = order.get(0);
        }
        worldEnderSpotAssignments.put(bot.getUniqueId(), chosen);
        return chosen;
    }

    private LivingEntity findLiveWorldEnder(final GameView view) {
        if (view == null) {
            return null;
        }
        for (final LivingEntity mob : view.liveZombies()) {
            if (mob != null && mob.isValid() && !mob.isDead() && isWorldEnder(mob)) {
                return mob;
            }
        }
        return null;
    }

    /**
     * World Ender (R71 EZ / R101 Normal &amp; RIP) endgame controller:
     * 1. Step off the R70/R100 booth ledge if still on it.
     * 2. Inherit R40+ sprint-jump ammo refill at Park Entrance (-6.5, 71, 27.5).
     * 3. Sprint-jump to one of the 3 randomly assigned non-repeating carpet spots
     *    (-6 72 12 / 0 72 6 / 0 72 18).
     * 4. Immediately focus-fire the World Ender boss HEAD in pure GUNS mode!
     */
    private void tickWorldEnderRound(final CompanionHandle handle, final Player bot,
                                     final GamePlayer gp, final GameView view,
                                     final long now, final int round,
                                     final LivingEntity visibleTarget, final boolean holdFire) {
        // Pure GUNS mode on World Ender: never turtle with Knife-Block
        if (now < handle.blockUntilMillis() || bot.isHandRaised() || bot.isBlocking()) {
            handle.setBlockUntilMillis(0L);
            actions.clearActiveItem(bot);
        }

        // 0. If still on the R70/R100 y=73 booth ledge, step cleanly down through the trapdoor first
        final Location curPos = bot.getLocation();
        if (curPos.getY() >= 72.05 && curPos.getX() >= 13.8 && curPos.getX() <= 16.5
                && curPos.getZ() >= 12.0 && curPos.getZ() <= 17.0) {
            final Location exitTarget = Math.abs(curPos.getZ() - BOOTH_TRAPDOOR_Z) > 0.40
                    ? new Location(bot.getWorld(), BOOTH_WALL_X, BOOTH_LEDGE_Y, BOOTH_TRAPDOOR_Z)
                    : new Location(bot.getWorld(), 13.0, 71.0, BOOTH_TRAPDOOR_Z);
            navigator.holdExactSpot(bot, exitTarget, movementSpeed(handle.tier()) * 0.95,
                    false, false, 0, BOOTH_YAW, 0.0f, 300L);
            handle.setLastAction("exit booth -> world ender");
            return;
        }
        navigator.clearExactSpot(bot);

        // 1. Pre-round sprint-jump ammo refill (inherited from R40+ high-threat rest refill)
        final boolean preRest = isPreRoundRest(view);
        if (preRest && shouldUrgentRefillNow(handle, bot, gp, view, now, round)
                && tryUrgentRefillAtParkEntrance(handle, bot, gp, view, now, round,
                "终局休整：补充弹药", "world ender refill", "refilled -> we spot")) {
            return;
        }

        // 2. Move to assigned World Ender firing carpet spot
        final WorldEnderSpot spot = assignWorldEnderSpot(bot);
        final LivingEntity worldEnder = findLiveWorldEnder(view);
        final Location spotLoc = new Location(bot.getWorld(), spot.x, spot.y, spot.z);
        final double horizDist = Math.hypot(curPos.getX() - spot.x, curPos.getZ() - spot.z);
        if (horizDist > 0.85) {
            if (worldEnder == null) {
                navigator.moveTowardUrgent(bot, spotLoc, 0.45, movementSpeed(handle.tier()), 0);
            } else {
                navigator.moveToward(bot, spotLoc, 0.55, movementSpeed(handle.tier()), 0,
                        CompanionNavigator.NavPriority.CRITICAL);
            }
        } else {
            navigator.brake(bot);
        }

        // 3. Immediately focus-fire World Ender boss HEAD upon spawn!
        if (worldEnder != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
            aimAndShoot(handle, bot, gp, view, worldEnder, now, true);
            handle.setLastAction("focus world ender head (" + spot.label + ")");
            return;
        }
        if (visibleTarget != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
            aimAndShoot(handle, bot, gp, view, visibleTarget, now);
            handle.setLastAction("we spot " + spot.label + " -> " + targetName(visibleTarget));
            return;
        }
        if (horizDist <= 0.85) {
            faceTarget(bot, new Location(bot.getWorld(), ARENA_CENTER_X, 75.0, ARENA_CENTER_Z));
        }
        handle.setLastAction("hold " + spot.label);
    }

    /**
     * World Ender round (R71 EZ / R101 Normal/RIP) behavior for MID (1s delay) and LOW (2s delay):
     * follows Grandmaster onto the central {@code y=72} platform (any spot on the platform, not
     * locked to the 3 fixed carpet points) and focus-fires the World Ender boss head with boosted
     * endgame accuracy.
     */
    private void tickMidLowWorldEnderPlatform(final CompanionHandle handle, final Player bot,
                                              final GamePlayer gp, final GameView view,
                                              final long now, final LivingEntity visibleTarget,
                                              final boolean holdFire, final boolean passiveReviving) {
        navigator.clearExactSpot(bot);
        final long delayMillis = handle.tier() == CompanionTier.MID ? 1_000L : 2_000L;
        final boolean readyToMove = roundStartedAtMillis <= 0L || (now - roundStartedAtMillis) >= delayMillis;
        final LivingEntity worldEnder = findLiveWorldEnder(view);

        final Location cur = bot.getLocation();
        final double distToCenter = Math.hypot(cur.getX() - ARENA_CENTER_X, cur.getZ() - ARENA_CENTER_Z);
        final boolean onCentralPlatformY72 = cur.getY() >= 71.85 && distToCenter <= 5.8;

        if (readyToMove && !onCentralPlatformY72) {
            setBotSneaking(bot, false);
            // Pick a clean non-overlapping spot on the y=72 central grass/slab platform
            final double angle = ((handle.slot() * 2.1) + 0.6) % (Math.PI * 2.0);
            final double tx = ARENA_CENTER_X + Math.cos(angle) * 2.6;
            final double tz = ARENA_CENTER_Z + Math.sin(angle) * 2.6;
            final Location platformTarget = new Location(bot.getWorld(), tx, 72.0, tz);
            navigator.moveToward(bot, platformTarget, 0.75, VANILLA_SPRINT_SPEED, 1,
                    handle.randomSprintJumpActive(now), CompanionNavigator.NavPriority.CRITICAL);
        } else {
            navigator.brake(bot);
            setBotSneaking(bot, passiveReviving);
        }

        if (worldEnder != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
            aimAndShoot(handle, bot, gp, view, worldEnder, now, false);
            handle.setLastAction((handle.tier() == CompanionTier.MID ? "mid" : "low") + " we y=72 -> boss");
            return;
        }
        if (visibleTarget != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
            aimAndShoot(handle, bot, gp, view, visibleTarget, now);
            handle.setLastAction((handle.tier() == CompanionTier.MID ? "mid" : "low")
                    + " we y=72 -> " + targetName(visibleTarget));
            return;
        }
        if (onCentralPlatformY72) {
            faceTarget(bot, new Location(bot.getWorld(), ARENA_CENTER_X, 75.0, ARENA_CENTER_Z));
        }
        handle.setLastAction(!readyToMove
                ? (handle.tier() == CompanionTier.MID ? "mid we wait 1s" : "low we wait 2s")
                : (onCentralPlatformY72 ? "we hold y=72" : "we climb y=72"));
    }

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
        if (view.session().isRoundClear()) {
            return true;
        }
        // Only true during the 10s Wave-0 countdown before Wave 1 spawns — NEVER mid-round
        // if Wave 1 is cleared early before Wave 2 spawns!
        return !sawLiveZombieInTrackedRound && view.liveZombies().isEmpty();
    }

    /**
     * Exact Meteor AiPlan last-wave safe cleanup condition:
     * 1) All waves spawned (last wave active, liveCount >= remaining) and settled for >= 10s;
     * 2) ZERO of the 6 high-threat mobs on the map (Old One / Giant / Mini Space Blaster /
     *    World Ender / Da Bomb / ignited Charged Creeper);
     * 3) No active 9-second Giant spawn warning.
     */
    private boolean isLastWaveSafeCleanup(final GameView view, final long now) {
        if (view == null || view.remainingZombies() <= 0 || view.liveZombies().isEmpty()) {
            return false;
        }
        boolean lastWaveSettled = allRemainingSpawnedSinceMillis > 0L
                && (now - allRemainingSpawnedSinceMillis) >= 6_000L;
        if (!lastWaveSettled && view.map() != null && view.session() != null && roundStartedAtMillis > 0L) {
            final RoundDefinition roundDef = view.map()
                    .round(view.round(), view.session().getDifficulty()).orElse(null);
            if (roundDef != null && !roundDef.waves().isEmpty()) {
                final long lastWaveAtMs = roundDef.waves().get(roundDef.waves().size() - 1).atSeconds() * 1_000L;
                // Wait 6s after the final wave's spawn timestamp before stepping out for safe cleanup
                lastWaveSettled = (now - roundStartedAtMillis) >= (lastWaveAtMs + 6_000L);
            }
        }
        if (!lastWaveSettled) {
            return false;
        }
        // On late X1 Zombie Wolf rounds (R61/71/81/91), do NOT step out while an active wolf PACK (>= 3)
        // is roaming on the ground (<= y=80); stray wolves (<= 2) or any wolf snagged up in the sky
        // (> y=80) MUST allow safeCleanup so bots step out and snipe them instead of deadlocking!
        if (view.round() >= 60 && view.round() % 10 == 1) {
            int groundWolves = 0;
            for (final LivingEntity mob : view.liveZombies()) {
                if (mob != null && mob.isValid() && !mob.isDead()
                        && mob.getType() == EntityType.WOLF
                        && mob.getLocation().getY() <= 80.0) {
                    groundWolves++;
                }
            }
            if (groundWolves >= 3) {
                return false;
            }
        }
        // Exact AiPlan condition: zero of the 6 high-threat mobs on the map & no active 9s Giant warning.
        return !hasAnyLateHighThreatOnMap(view) && !isGiantWarningActive(view, view.round(), now);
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

    /**
     * Aborts cross-arena revives during Blob rounds when the downed corpse is surrounded
     * by Slime/Magma Blobs or lies out in a Blob-flooded Park Entrance plaza (so a
     * Grandmaster bot never suicides into a Blob swarm to rescue a downed Trainee).
     */
    private boolean isReviveBlockedByBlobs(final Player bot, final Location corpseLoc, final GameView view) {
        if (bot == null || corpseLoc == null || corpseLoc.getWorld() == null || view == null) {
            return false;
        }
        if (!isBlobRound(view, view.round())) {
            return false;
        }
        final double distToCorpse = bot.getLocation().distance(corpseLoc);
        final boolean corpseInRollerCoaster = (corpseLoc.getX() < -14.0 && corpseLoc.getZ() >= 18.0)
                || (view.map() != null && "Roller Coaster".equalsIgnoreCase(
                        view.map().areaNameAt(corpseLoc.getX(), corpseLoc.getZ(), "en")));
        // During a Blob round, NEVER leave the Roller Coaster safe zone to rescue someone who died
        // in Park Entrance (center), Ferris Wheel, or Bumper Cars — only revive if already right next
        // to them (<= 4.5m) or inside Roller Coaster safe zone!
        if (!corpseInRollerCoaster && distToCorpse > 4.5) {
            return true;
        }
        // Check if Blobs are camping directly around the corpse (any large Blob <= 4.5m or >= 2 Blobs <= 6.0m)
        int blobsNearCorpse = 0;
        for (final LivingEntity mob : view.liveZombies()) {
            if (mob == null || !mob.isValid() || mob.isDead()
                    || !mob.getWorld().equals(corpseLoc.getWorld())
                    || !isCubeBlob(mob)) {
                continue;
            }
            final double halfWidth = mob.getWidth() * 0.5;
            final double edgeToCorpse = Math.max(0.0, mob.getLocation().distance(corpseLoc) - halfWidth);
            if (mob.getWidth() >= 1.8 && edgeToCorpse <= 4.5) {
                return true;
            }
            if (edgeToCorpse <= 6.0) {
                blobsNearCorpse++;
                if (blobsNearCorpse >= 2) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Exact Meteor AiPlan parity high-threat mob classification (6 lethal types only):
     * The Old One (non-paper), Giant, Mini Space Blaster, World Ender, Da Bomb,
     * and ignited Charged Creeper. Ordinary Space Blasters, Ghasts, Fire Lords,
     * and high-HP normal zombies are intentionally excluded so they never block
     * Giant DPS corner sliding or last-wave safe cleanup!
     */
    private boolean isLateHighThreatMob(final LivingEntity mob) {
        if (mob == null) {
            return false;
        }
        if (isDangerousOldOne(mob) || isGiant(mob) || isMiniSpaceBlaster(mob)
                || isWorldEnder(mob) || isDaBomb(mob)
                || isFireLord(mob) || isMoltenZombie(mob)) {
            return true;
        }
        return mob instanceof org.bukkit.entity.Creeper creeper
                && creeper.isPowered() && creeper.isIgnited();
    }

    private boolean isActivelyApproachingRevive(final CompanionHandle handle, final Player bot,
                                                final GameView view, final Player downed,
                                                final long now, final boolean boothRound,
                                                final double selfHealthRatio) {
        if (downed == null || now < handle.reviveBackoffUntilMillis()
                || handsFreeRevivesByTarget.containsKey(downed.getUniqueId())) {
            return false;
        }
        final Location corpseLoc = downedLocation(bot, downed);
        final double distance = bot.getLocation().distance(corpseLoc);
        final double triggerRadius = handle.tier() == CompanionTier.EXTREME
                ? HANDS_FREE_REVIVE_REACH : PASSIVE_REVIVE_RADIUS;
        if (distance <= triggerRadius) {
            return false;
        }
        final UUID activeReviver = activeReviversByTarget.get(downed.getUniqueId());
        final boolean coveredByAlly = activeReviver != null && !activeReviver.equals(bot.getUniqueId());
        final boolean lethalNearCorpse = hasLethalThreatNear(view, corpseLoc, 5.5)
                || isReviveBlockedByBlobs(bot, corpseLoc, view);
        final boolean lethalNearMe = hasLethalThreatNear(view, bot.getLocation(), 5.0);
        final boolean lastWaveSafe = isLastWaveSafeCleanup(view, now);
        final boolean allowBoothRescue = !boothRound || lastWaveSafe
                || (distance <= 6.5 && !hasLethalThreatNear(view, bot.getLocation(), 7.5));
        return !coveredByAlly && allowBoothRescue && selfHealthRatio > 0.40
                && !lethalNearCorpse && !lethalNearMe;
    }

    private boolean shouldUrgentRefillNow(final CompanionHandle handle, final Player bot,
                                          final GamePlayer gp, final GameView view,
                                          final long now, final int round) {
        if (!handle.has(CompanionAbility.AUTO_REFILL)
                || handle.lastLateRefillRound() == round
                || gp.getGold() < ammoRefillCost(round)
                || !needsAnyLateRefill(bot, gp)) {
            return false;
        }
        final Location refillStand = new Location(bot.getWorld(), REFILL_STAND_X, REFILL_STAND_Y, REFILL_STAND_Z);
        // Pre-round Wave-0 refill safety cutoff: if Wave 1 is < 2.5s away and we aren't already
        // at the refill station, abort refill and sprint straight into the booth before Wave 1 spawns!
        if (view != null && view.session() != null && !view.session().isRoundClear()
                && view.map() != null && roundStartedAtMillis > 0L
                && bot.getLocation().distance(refillStand) > 3.5) {
            final RoundDefinition roundDef = view.map()
                    .round(view.round(), view.session().getDifficulty()).orElse(null);
            if (roundDef != null && !roundDef.waves().isEmpty()) {
                final io.github.zombiesaa.core.session.GameplayOption fastGapOpt =
                        io.github.zombiesaa.core.session.GameplayOption.byId("fast_round_gap");
                final long leadReduceMs = (view.session().getDifficulty() == io.github.zombiesaa.core.session.GameDifficulty.RIP
                        && fastGapOpt != null
                        && view.session().getGameplayOptions().isEnabled(fastGapOpt)
                        && view.round() != 10
                        && roundDef.waves().get(0).atSeconds() >= 10) ? 4_000L : 0L;
                final long wave1AtMs = Math.max(0L, roundDef.waves().get(0).atSeconds() * 1_000L - leadReduceMs);
                if (wave1AtMs > 0L && (now - roundStartedAtMillis) >= wave1AtMs - 2_200L) {
                    return false;
                }
            }
        }
        ComponentDefinition station = findComponent(view, ComponentType.AMMO_REFILL,
                "real_ammo_refill_parkentrance");
        if (station == null) {
            station = nearestComponent(bot, view, ComponentType.AMMO_REFILL, null);
        }
        return station != null && !isDestinationBlockedByBlob(refillStand, view);
    }

    /**
     * Allows Grandmaster bots in R40-R100 booth rounds to spend their 10s inter-round rest
     * upgrading unmaxed weapons (Ultimate Machine), Diamond Armor, or Perks/Extra Health/Ultimate
     * before Wave 1 spawns (with a strict 3.5s safety cutoff before Wave 1 so nobody gets caught
     * outside the booth).
     */
    private boolean canRunPreRestBoothEconomy(final CompanionHandle handle, final Player bot,
                                              final GamePlayer gp, final GameView view,
                                              final long now) {
        if (!handle.has(CompanionAbility.ECONOMY) || gp == null || view == null || view.session() == null) {
            return false;
        }
        // Strict pre-wave safety cutoff: if not in round-clear break and Wave 1 is < 4.0s away,
        // stop upgrading and return straight to the booth!
        if (!view.session().isRoundClear() && view.map() != null && roundStartedAtMillis > 0L) {
            final RoundDefinition roundDef = view.map()
                    .round(view.round(), view.session().getDifficulty()).orElse(null);
            if (roundDef != null && !roundDef.waves().isEmpty()) {
                final io.github.zombiesaa.core.session.GameplayOption fastGapOpt =
                        io.github.zombiesaa.core.session.GameplayOption.byId("fast_round_gap");
                final long leadReduceMs = (view.session().getDifficulty() == io.github.zombiesaa.core.session.GameDifficulty.RIP
                        && fastGapOpt != null
                        && view.session().getGameplayOptions().isEnabled(fastGapOpt)
                        && view.round() != 10
                        && roundDef.waves().get(0).atSeconds() >= 10) ? 4_000L : 0L;
                final long wave1AtMs = Math.max(0L, roundDef.waves().get(0).atSeconds() * 1_000L - leadReduceMs);
                if (wave1AtMs > 0L && (now - roundStartedAtMillis) >= wave1AtMs - 4_000L) {
                    return false;
                }
            }
        }
        final long gold = gp.getGold();
        final int round = view.round();
        final ArmorTier currentArmor = gp.getArmorTier();
        final ArmorTier nextArmor = ArmorTier.next(currentArmor);
        final boolean coasterOpen = isDoorOpen(view, DOOR_ROLLER_COASTER);
        final boolean ferrisOpen = isDoorOpen(view, DOOR_FERRIS_WHEEL);
        final boolean bumperOpen = isDoorOpen(view, DOOR_BUMPER_CARS);
        // Must stay strictly aligned with tryAiPlanEconomy stage gates so a bot never exits the
        // booth only to have tryAiPlanEconomy return false and immediately bounce back onto the booth!
        if (!coasterOpen) {
            return gold >= DOOR_ROLLER_COASTER_COST && handle.has(CompanionAbility.OPEN_DOORS);
        }
        if (currentArmor == null || currentArmor.getOrder() < ArmorTier.IRON_SET.getOrder()) {
            return nextArmor != null && gold >= nextArmor.getCost();
        }
        if (!ownsFamily(bot, WeaponFamily.ZAPPER) && !handle.isSupportHealer()) {
            return false; // Never leave booth during R40+ 10s rest to gamble Lucky Chest
        }
        if (!ferrisOpen) {
            return gold >= 1_500L && handle.has(CompanionAbility.OPEN_DOORS);
        }
        if (findUnmaxedFamilySlot(bot, WeaponFamily.ZAPPER) >= 0) {
            return gold >= 1_500L;
        }
        if (!bumperOpen) {
            return gold >= 1_500L && handle.has(CompanionAbility.OPEN_DOORS);
        }
        final int extraHealthTier = gp.getPerkTier(PerkType.EXTRA_HEALTH);
        // Stage 7 gate: check perks in exact tryAiPlanEconomy order
        if (handle.isSupportHealer()) {
            final boolean hasFreePerkSlot = gp.getPerks().size() < GamePlayer.MAX_PERKS;
            final boolean canReplace = gp.hasPerk(PerkType.QUICK_FIRE) || gp.hasPerk(PerkType.SPEED);
            if (!gp.hasPerk(PerkType.FROZEN_BULLETS) && (hasFreePerkSlot || canReplace)) {
                return gold >= PerkType.FROZEN_BULLETS.getBaseCost();
            }
            if (!gp.hasPerk(PerkType.QUICK_REVIVE) && (hasFreePerkSlot || canReplace)) {
                return gold >= PerkType.QUICK_REVIVE.getBaseCost();
            }
            if (extraHealthTier < 4 && (extraHealthTier > 0 || hasFreePerkSlot || canReplace)) {
                return gold >= extraHealthNextCost(extraHealthTier);
            }
        } else if (!gp.hasPerk(PerkType.QUICK_FIRE) || extraHealthTier < 4) {
            final boolean hasFreePerkSlot = gp.getPerks().size() < GamePlayer.MAX_PERKS;
            final boolean canReplace = gp.hasPerk(PerkType.SPEED) || gp.hasPerk(PerkType.FROZEN_BULLETS);
            final long perkCost = !gp.hasPerk(PerkType.QUICK_FIRE)
                    ? PerkType.QUICK_FIRE.getBaseCost() : extraHealthNextCost(extraHealthTier);
            final boolean slotOk = hasFreePerkSlot
                    || (gp.hasPerk(PerkType.QUICK_FIRE) && extraHealthTier > 0) || canReplace;
            return slotOk && gold >= perkCost;
        }
        // Stage 8 gate: secondary weapon ultimate
        if (findNextSecondaryUltimateSlot(bot, handle.isSupportHealer(), round) >= 0) {
            return gold >= 1_500L;
        }
        // Stage 9 gate: Diamond Boots -> Helmet -> Leggings -> Extra Health 5 -> Diamond Chestplate
        if (nextArmor != null && nextArmor.getOrder() > ArmorTier.IRON_SET.getOrder()
                && nextArmor != ArmorTier.DIAMOND_CHESTPLATE) {
            return gold >= nextArmor.getCost();
        }
        if (extraHealthTier < 5) {
            return gold >= extraHealthNextCost(extraHealthTier);
        }
        if (nextArmor == ArmorTier.DIAMOND_CHESTPLATE) {
            return gold >= nextArmor.getCost();
        }
        // Stage 10 gate: post-Full-Diamond Extra Health 6..10 / Ultimate 1..5 / Quick Revive
        if (gp.hasFullDiamondArmor()) {
            final int playerCount = view.session().getEffectivePlayerCount();
            final boolean ultEnabled = !handle.isSupportHealer()
                    && view.session().getGameplayOptions().ultimatePerk();
            if (!ultEnabled && !gp.hasPerk(PerkType.QUICK_REVIVE)
                    && gp.getPerks().size() < GamePlayer.MAX_PERKS
                    && gold >= PerkType.QUICK_REVIVE.getBaseCost()) {
                return true;
            }
            final int ultTier = gp.getPerkTier(PerkType.ULTIMATE);
            final long ehCost = extraHealthTier < PerkType.EXTRA_HEALTH.maxTier()
                    ? PerkType.EXTRA_HEALTH.costForNextTier(extraHealthTier, playerCount) : Long.MAX_VALUE;
            final long ultCost = (ultEnabled && ultTier < PerkType.ULTIMATE.maxTier())
                    ? PerkType.ULTIMATE.costForNextTier(ultTier, playerCount) : Long.MAX_VALUE;
            if (ehCost <= ultCost) {
                return ehCost < Long.MAX_VALUE && gold >= ehCost;
            }
            if (ultCost < Long.MAX_VALUE && gold >= ultCost) {
                final boolean slotOk = ultTier > 0 || gp.getPerks().size() < GamePlayer.MAX_PERKS
                        || gp.hasPerk(PerkType.QUICK_REVIVE) || gp.hasPerk(PerkType.SPEED);
                return slotOk;
            }
        }
        return false;
    }

    private boolean tryUrgentRefillAtParkEntrance(final CompanionHandle handle, final Player bot,
                                                  final GamePlayer gp, final GameView view,
                                                  final long now, final int round,
                                                  final String stageText,
                                                  final String goAction,
                                                  final String doneAction) {
        if (!shouldUrgentRefillNow(handle, bot, gp, view, now, round)) {
            return false;
        }
        recordGrandmasterRefillActivity(handle, now);
        // Drop any Knife-Block so we sprint at full speed to the Ammo Refill station and back!
        if (now < handle.blockUntilMillis() || bot.isHandRaised() || bot.isBlocking()) {
            handle.setBlockUntilMillis(0L);
            actions.clearActiveItem(bot);
        }
        ComponentDefinition station = findComponent(view, ComponentType.AMMO_REFILL,
                "real_ammo_refill_parkentrance");
        if (station == null) {
            station = nearestComponent(bot, view, ComponentType.AMMO_REFILL, null);
        }
        final Location refillStand = new Location(bot.getWorld(), REFILL_STAND_X, REFILL_STAND_Y, REFILL_STAND_Z);
        if (station == null) {
            return false;
        }
        navigator.clearExactSpot(bot);
        announceStage(handle, bot, gp, view, now, stageText);
        if (bot.getLocation().distance(refillStand) > 2.2) {
            navigator.moveTowardUrgent(bot, refillStand, 0.7, movementSpeed(handle.tier()), 0);
            handle.setLastAction(goAction);
            return true;
        }
        // Refill ONE weapon per click (respecting M4Runtime interaction throttle) and STAY at the
        // station until EVERY worthy gun is actually topped off or gold runs out!
        final boolean allDone = refillOneFirearmStepAtStation(handle, bot, gp, station, round, now);
        if (!allDone) {
            navigator.brake(bot);
            handle.setLastAction(goAction);
            return true;
        }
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

    private boolean shouldUseGiantDpsSpot(final GameView view, final Location boothRef,
                                          final boolean currentlyInGiantDps) {
        boolean trappedGiantReady = false;
        // Hysteresis: enter Giant DPS when no non-Ghast ground mob is within 6.0m;
        // once already sliding/in Giant DPS, only retreat to Safe Corner if a ground mob closes <= 4.5m!
        final double groundMobCutoffSq = currentlyInGiantDps ? (4.5 * 4.5) : (6.0 * 6.0);
        for (final LivingEntity mob : view.liveZombies()) {
            if (mob == null || !mob.isValid() || mob.isDead()
                    || !mob.getWorld().equals(boothRef.getWorld())) {
                continue;
            }
            if (mob.getType() == EntityType.GIANT) {
                final double distToTrapped = Math.hypot(
                        mob.getLocation().getX() - GIANT_TRAPPED_X,
                        mob.getLocation().getZ() - GIANT_TRAPPED_Z);
                if (distToTrapped <= 6.0) {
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
                    && mob.getLocation().distanceSquared(boothRef) <= groundMobCutoffSq) {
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
    private boolean needsAnyLateRefill(final Player bot, final GamePlayer gp) {
        return CompanionWeaponInventory.needsAnyLateRefill(actions, bot, gp);
    }

    /**
     * Refills ONE worthy firearm per click (with 250ms throttle) so M4Runtime never drops
     * rapid same-tick clicks. Returns {@code true} only once all worthy guns are full or
     * gold is insufficient for another refill.
     */
    private boolean refillOneFirearmStepAtStation(final CompanionHandle handle, final Player bot,
                                                  final GamePlayer gp, final ComponentDefinition station,
                                                  final int round, final long now) {
        final long cost = ammoRefillCost(round);
        final WeaponFamily[] priorityOrder = {
                WeaponFamily.ZAPPER, WeaponFamily.RAINBOW_RIFLE,
                WeaponFamily.GOLD_DIGGER, WeaponFamily.DOUBLE_BARREL_SHOTGUN
        };
        int nextSlot = -1;
        for (final WeaponFamily fam : priorityOrder) {
            for (int slot = 0; slot < 9; slot++) {
                final WeaponType weapon = actions.weaponOf(bot.getInventory().getItem(slot));
                if (weapon == null || weapon.getFamily() != fam || !isRefillWorthyWeapon(weapon)) {
                    continue;
                }
                final WeaponState state = gp.getWeapon(weapon);
                if (state != null && CompanionWeaponInventory.totalAmmoRatio(weapon, state) < 0.95) {
                    nextSlot = slot;
                    break;
                }
            }
            if (nextSlot >= 0) {
                break;
            }
        }
        if (nextSlot < 0 || gp.getGold() < cost) {
            handle.setLastLateRefillRound(round);
            handle.setNextRefillAtMillis(now + 1_200L);
            return true;
        }
        if (now < handle.nextRefillAtMillis()) {
            return false; // Wait 250ms between individual gun refills
        }
        selectHotbarSync(bot, nextSlot);
        faceTarget(bot, blockCenter(bot, station.trigger()));
        actions.useComponent(bot, station.id());
        ServerPlayerInput.syncEquipment(bot);
        handle.setNextRefillAtMillis(now + 250L);
        return false; // Re-check next tick to confirm all guns are topped off!
    }

    /**
     * Squad-wide role & economy balancing:
     * <ul>
     *   <li><b>R25+ Healer demotion:</b> Any companion that still lacks core graduation
     *       (Zapper + Lightning Rod) by R25 gives up endless chest rolling and switches
     *       to Support Healer (Heal skill + Quick Revive + Frozen Bullets + Extra Health,
     *       never Quick Fire / Ultimate perk, while still upgrading weapons at Ferris).</li>
     *   <li><b>Pre-R25 economy yielding:</b> When 2+ companions are live, Roller Coaster
     *       is open, and at least one companion still lacks Zapper, the highest-scoring
     *       companion (weapon + kills score) gently throttles non-emergency DPS so lagging
     *       teammates can farm gold for Lucky Chest.</li>
     * </ul>
     */
    private void updateSquadRolesAndYielding(final GameView view,
                                             final Collection<CompanionHandle> handles) {
        final int round = view.round();
        final boolean coasterOpen = isDoorOpen(view, DOOR_ROLLER_COASTER);

        CompanionHandle existingHealer = null;
        CompanionHandle lowestUngraduatedR25 = null;
        double lowestUngraduatedWeaponScore = Double.POSITIVE_INFINITY;
        boolean anyNeedsZapperFund = false;
        long lowestMissingZapperGold = Long.MAX_VALUE;
        int liveCount = 0;

        // Only EXTREME (Grandmaster) and HIGH (Elite) bots recognize the Support Healer role,
        // and ONLY when at least 2 EXTREME/HIGH bots are in the squad!
        // Disabled in Speedrun Mode AND in Vanilla mode (no Ultimate perk -> everyone buys Fast Revive!).
        final boolean vanillaMode = isVanillaMode(view);
        int highTierBotCount = 0;
        for (final CompanionHandle h : handles) {
            if (h.tier() == CompanionTier.EXTREME || h.tier() == CompanionTier.HIGH) {
                highTierBotCount++;
            }
        }
        final boolean allowHealerRole = !speedrunMode && !vanillaMode && highTierBotCount >= 2;

        for (final CompanionHandle h : handles) {
            h.setEconomyYielding(false);
            final boolean healerEligibleTier = h.tier() == CompanionTier.EXTREME || h.tier() == CompanionTier.HIGH;
            if (!allowHealerRole || !healerEligibleTier) {
                h.setSupportHealer(false);
            }
            final Player bot = Bukkit.getPlayer(h.uuid());
            final GamePlayer gp = view.player(h.uuid());
            if (bot == null || !bot.isOnline() || gp == null || gp.isDowned() || gp.isDead()) {
                if (h.isSupportHealer()) {
                    existingHealer = h;
                }
                continue;
            }
            liveCount++;
            final boolean hasZapper = ownsFamily(bot, WeaponFamily.ZAPPER);
            final boolean weaponGrad = CompanionWeaponInventory.hasGraduatedWeapons(actions, bot);
            final boolean coreGrad = hasGraduatedLoadout(bot, gp);
            // Only treat an EXTREME/HIGH teammate as needing Zapper funnel (never throttle a solo
            // Grandmaster for MID/LOW bots — LOW Trainees literally refuse to pick up Zapper!).
            if (healerEligibleTier && !hasZapper && gp.getGold() < 1_500L) {
                anyNeedsZapperFund = true;
                if (gp.getGold() < lowestMissingZapperGold) {
                    lowestMissingZapperGold = gp.getGold();
                }
            }
            // Comeback / sanity clause: if a Support Healer hasn't locked into healer perks yet
            // (no Quick Revive / Frozen Bullets) and already landed graduated weapons or Zapper+Rod,
            // promote them back to DPS so the genuinely weakest-weapon bot takes the Healer slot!
            if (h.isSupportHealer() && (coreGrad || weaponGrad)
                    && !gp.hasPerk(PerkType.QUICK_REVIVE) && !gp.hasPerk(PerkType.FROZEN_BULLETS)) {
                h.setSupportHealer(false);
            }
            if (h.isSupportHealer()) {
                existingHealer = h;
            }
            // Use WEAPON-ONLY score (independent of kill count) so the top-kills DPS carry is never misclassified;
            // add a small tie-breaker if the bot already bought QUICK_FIRE so we avoid wasting gold replacing perks.
            final double weaponScore = CompanionWeaponInventory.weaponOnlyPowerScore(actions, bot, gp)
                    + (gp.hasPerk(PerkType.QUICK_FIRE) ? 35.0 : 0.0);
            if (allowHealerRole && healerEligibleTier
                    && !h.isSupportHealer() && round >= 25 && !coreGrad && !weaponGrad
                    && weaponScore < lowestUngraduatedWeaponScore) {
                lowestUngraduatedWeaponScore = weaponScore;
                lowestUngraduatedR25 = h;
            }
        }

        // Enforce AT MOST ONE Support Healer per game (and NEVER when only 1 AI companion exists):
        // Elected strictly at R25+ from the weakest-weapon ungraduated bot (never triggered early by low chestDesire).
        if (allowHealerRole && existingHealer == null && lowestUngraduatedR25 != null) {
            lowestUngraduatedR25.setSupportHealer(true);
            final GamePlayer gp = view.player(lowestUngraduatedR25.uuid());
            if (gp != null && gp.getSkill() != SkillType.HEAL && lowestUngraduatedR25.chestDesire() < 35) {
                lowestUngraduatedR25.adjustChestDesire(35 - lowestUngraduatedR25.chestDesire());
            }
        }

        // Economy yielding (STRICTLY pre-R25 only, EXTREME tier only, disabled in Speedrun Mode!):
        // Never starve teammates during R25-R39 when everyone must fund Ultimate Machine, Perks, & Diamond Armor!
        // Only bots that ALREADY own Zapper yield non-emergency kills when a teammate still lacks Zapper and < 1,500G.
        if (!speedrunMode && round < 25 && coasterOpen && liveCount >= 2 && anyNeedsZapperFund) {
            for (final CompanionHandle h : handles) {
                if (h.tier() != CompanionTier.EXTREME) {
                    continue;
                }
                final Player bot = Bukkit.getPlayer(h.uuid());
                final GamePlayer gp = view.player(h.uuid());
                if (bot != null && bot.isOnline() && gp != null && !gp.isDowned() && !gp.isDead()
                        && ownsFamily(bot, WeaponFamily.ZAPPER)
                        && (gp.getGold() >= lowestMissingZapperGold + 400L
                        || CompanionWeaponInventory.hasGraduatedWeapons(actions, bot))) {
                    h.setEconomyYielding(true);
                }
            }
        }
    }

    private Location boothSlotTarget(final org.bukkit.World world, final int slot,
                                     final int round, final boolean giantDps) {
        return boothSlotTarget(world, slot, round, giantDps, false);
    }

    private Location boothSlotTarget(final org.bukkit.World world, final int slot,
                                     final int round, final boolean giantDps,
                                     final boolean centerIronBarsOnly) {
        final double slotOffset = Math.max(0, Math.min(2, slot - 1)) * 0.28;
        final double x;
        final double z;
        if (isDaBombRound(round) || centerIronBarsOnly) {
            x = BOOTH_WALL_X;
            z = BOOTH_BOMB_CENTER_Z + (slot - 2) * 0.18;
        } else if (giantDps) {
            // Exact Giant DPS spot (14.70, 73.00, 13.30) — NOT pushed left against x=15.16 wall!
            x = BOOTH_GIANT_DPS_X;
            z = BOOTH_GIANT_DPS_Z + slotOffset;
        } else {
            x = BOOTH_WALL_X;
            z = BOOTH_SAFE_CORNER_Z - slotOffset;
        }
        return new Location(world, x, BOOTH_LEDGE_Y, z);
    }

    /** True when no non-Giant, non-Ghast ground mobs are near the booth (safe for Shift+D lean-out). */
    private boolean isOnlyGiantsOrGhastsAround(final GameView view, final Location boothRef) {
        for (final LivingEntity mob : view.liveZombies()) {
            if (mob == null || !mob.isValid() || mob.isDead()
                    || !mob.getWorld().equals(boothRef.getWorld())) {
                continue;
            }
            if (mob.getType() == EntityType.GIANT || mob.getType() == EntityType.GHAST) {
                continue;
            }
            if (mob.getLocation().distanceSquared(boothRef) <= 9.0 * 9.0) {
                return false;
            }
        }
        return true;
    }

    /**
     * Multi-height raytrace for Giants: Bukkit's {@code hasLineOfSight(giant)} only
     * checks {@code giant.getEyeLocation()} (y≈81.4, blocked by the booth awning!).
     * Checking upper/mid torso heights finds the exact unobstructed headshot/crit
     * angle through the fence gate (~pitch -16.05°) from (14.70, 73.00, 13.30).
     */
    private Location findClearGiantAimPoint(final Player bot, final LivingEntity giant) {
        if (bot == null || giant == null || !giant.isValid() || giant.isDead()
                || !bot.getWorld().equals(giant.getWorld())) {
            return null;
        }
        final Location eye = bot.getEyeLocation();
        final double height = Math.max(4.0, giant.getHeight());
        // A Minecraft Giant is 12 blocks tall! From the y=73 booth (eye y≈74.6, awning roof y=75),
        // ratios 0.18..0.40 (y≈73.2..75.8) are directly at eye level under the awning,
        // while 0.48..0.78 hit upper torso/head when unobstructed.
        final double[] ratios = {0.30, 0.24, 0.38, 0.18, 0.46, 0.56, 0.66, 0.76, 0.12};
        final double[] lateralOffsets = {0.0, 0.55, -0.55};
        final Location base = giant.getLocation();
        final Vector toGiant = base.toVector().subtract(eye.toVector()).setY(0.0);
        final Vector side = toGiant.lengthSquared() > 1e-4
                ? new Vector(-toGiant.getZ(), 0.0, toGiant.getX()).normalize()
                : new Vector(1.0, 0.0, 0.0);
        for (final double ratio : ratios) {
            final double aimY = base.getY() + height * ratio;
            for (final double lat : lateralOffsets) {
                final Location aim = new Location(base.getWorld(),
                        base.getX() + side.getX() * lat, aimY, base.getZ() + side.getZ() * lat);
                final Vector diff = aim.toVector().subtract(eye.toVector());
                final double dist = diff.length();
                if (dist < 0.2) {
                    return aim;
                }
                final org.bukkit.util.RayTraceResult hit = bot.getWorld().rayTraceBlocks(
                        eye, diff.normalize(), dist,
                        org.bukkit.FluidCollisionMode.NEVER, true);
                if (hit == null) {
                    return aim;
                }
            }
        }
        return null;
    }

    private void holdBoothPosition(final CompanionHandle handle, final Player bot,
                                   final GameView view, final int round, final boolean giantDps,
                                   final boolean giantPeek, final boolean passiveReviving, final long now) {
        final boolean bombWave1 = isDaBombRound(round) && isDaBombWave1Phase(view, bot, round, now);
        final Location target;
        final boolean braceWallX;
        final int braceCornerZ;
        final boolean jumpIfLow;
        final float yaw;
        final float pitch;
        boolean wantSneakLean = false;
        boolean slidingAlongWall = false;

        if (bombWave1) {
            target = new Location(bot.getWorld(), BOOTH_TRAPDOOR_X, BOOTH_TRAPDOOR_Y, BOOTH_TRAPDOOR_Z);
            braceWallX = false;
            braceCornerZ = 0;
            jumpIfLow = bot.getLocation().getY() < 72.05;
            yaw = BOMB_TRAPDOOR_YAW;
            pitch = BOMB_TRAPDOOR_PITCH;
        } else if (isDaBombRound(round) || handle.tier() == CompanionTier.HIGH) {
            // X6/X8 Da Bomb hold AND Elite (HIGH) late-game booth tactic: hold centered behind the iron bars
            // without sliding out to the north Giant DPS ledge.
            target = boothSlotTarget(bot.getWorld(), handle.slot(), round, false, true);
            braceWallX = true;
            braceCornerZ = 0;
            jumpIfLow = bot.getLocation().getY() < 72.75;
            yaw = BOMB_TRAPDOOR_YAW;
            pitch = BOMB_TRAPDOOR_PITCH;
        } else if (giantDps) {
            final double slotOffset = Math.max(0, Math.min(2, handle.slot() - 1)) * 0.28;
            final double goalZ = BOOTH_GIANT_DPS_Z + slotOffset;
            final boolean slidingNorth = bot.getLocation().getZ() > goalZ + 0.35;
            slidingAlongWall = slidingNorth;
            if (!slidingNorth && giantPeek) {
                // Safe Shift+D lean-out (x = 14.70, clamped safely on the y=73 stair) when the Giant
                // is occluded from the +X wall and zero ground threats are nearby!
                wantSneakLean = true;
                target = new Location(bot.getWorld(), BOOTH_GIANT_DPS_X, BOOTH_LEDGE_Y, goalZ);
                braceWallX = false;
            } else {
                // Slide north along +X wall (D+S) to z=13.30, then lock against +X wall & -Z corner (A+S)
                wantSneakLean = false;
                target = new Location(bot.getWorld(), BOOTH_WALL_X, BOOTH_LEDGE_Y, goalZ);
                braceWallX = true;
            }
            braceCornerZ = -1;
            jumpIfLow = false;
            yaw = slidingNorth ? BOOTH_YAW : GIANT_DPS_YAW;
            pitch = slidingNorth ? BOOTH_PITCH : GIANT_DPS_PITCH;
        } else {
            target = boothSlotTarget(bot.getWorld(), handle.slot(), round, false);
            slidingAlongWall = bot.getLocation().getZ() < target.getZ() - 0.35;
            braceWallX = true;
            braceCornerZ = 1;
            jumpIfLow = false;
            yaw = BOOTH_YAW;
            pitch = BOOTH_PITCH;
        }
        setBotSneaking(bot, passiveReviving || wantSneakLean);
        final double moveScale = wantSneakLean ? 0.65 : (slidingAlongWall ? 1.0 : 0.85);
        navigator.holdExactSpot(bot, target, movementSpeed(handle.tier()) * moveScale,
                jumpIfLow, braceWallX, braceCornerZ, yaw, pitch, 350L);
    }

    /** True only when physically within the Park Entrance booth/trapdoor X/Z footprint AND at/above {@code minY}. */
    private static boolean isOnBoothPlatform(final Location pos, final double minY) {
        return pos != null && pos.getY() >= minY
                && pos.getX() >= 13.6 && pos.getX() <= 16.5
                && pos.getZ() >= 12.0 && pos.getZ() <= 17.0;
    }

    /**
     * Picks the safest revive-friendly ground anchor when a companion gets knocked off the booth:
     * stays right under the booth ledge (13.8, 71.0, 15.2) if teammates are on the booth (within
     * 3m revive range!), or beside the nearest alive ground teammate, never wandering away.
     */
    private static Location fallenBoothTeammateAnchor(final Player bot, final GameView view) {
        final Location boothBase = new Location(bot.getWorld(), 13.8, 71.0, 15.2);
        if (view == null) {
            return boothBase;
        }
        Location nearestAlly = null;
        double bestDistSq = 14.0 * 14.0;
        for (final GamePlayer member : view.players()) {
            if (member == null || member.isDowned() || member.isDead()
                    || member.getUuid().equals(bot.getUniqueId())) {
                continue;
            }
            final Player ally = Bukkit.getPlayer(member.getUuid());
            if (ally == null || !ally.isOnline() || !ally.getWorld().equals(bot.getWorld())) {
                continue;
            }
            final double dSq = ally.getLocation().distanceSquared(bot.getLocation());
            if (dSq < bestDistSq) {
                bestDistSq = dSq;
                nearestAlly = ally.getLocation();
            }
        }
        if (nearestAlly == null || isOnBoothPlatform(nearestAlly, 72.05)) {
            return boothBase;
        }
        return nearestAlly;
    }

    private void tickGrandmasterBoothDefense(final CompanionHandle handle, final Player bot,
                                             final GamePlayer gp, final GameView view,
                                             final long now, final int round,
                                             final LivingEntity visibleTarget,
                                             final Projectile incomingProj,
                                             final boolean holdFire,
                                             final boolean instaKill, final double selfHealthRatio,
                                             final boolean passiveReviving) {
        final boolean preRest = isPreRoundRest(view);
        final boolean safeCleanup = !preRest && isLastWaveSafeCleanup(view, now) && !holdFire;
        final boolean wantRestRefill = preRest && shouldUrgentRefillNow(handle, bot, gp, view, now, round);
        final boolean wantRestUpgrade = preRest && !wantRestRefill
                && canRunPreRestBoothEconomy(handle, bot, gp, view, now);
        final boolean wantExitBooth = wantRestRefill || wantRestUpgrade || safeCleanup;

        // 0. Guaranteed booth exit ONLY when we actually need rest-refill, rest-upgrade, OR safe last-wave cleanup:
        if (wantExitBooth) {
            handle.setGiantPeekUntilMillis(0L);
            if (selfHealthRatio > 0.45 && (now < handle.blockUntilMillis() || bot.isHandRaised() || bot.isBlocking())) {
                handle.setBlockUntilMillis(0L);
                actions.clearActiveItem(bot);
            }
            final Location curPos = bot.getLocation();
            if (curPos.getY() >= 72.05 && curPos.getX() >= 13.8 && curPos.getX() <= 16.5
                    && curPos.getZ() >= 12.0 && curPos.getZ() <= 17.0) {
                final Location exitTarget = Math.abs(curPos.getZ() - BOOTH_TRAPDOOR_Z) > 0.40
                        ? new Location(bot.getWorld(), BOOTH_WALL_X, BOOTH_LEDGE_Y, BOOTH_TRAPDOOR_Z)
                        : new Location(bot.getWorld(), 13.0, 71.0, BOOTH_TRAPDOOR_Z);
                navigator.holdExactSpot(bot, exitTarget, movementSpeed(handle.tier()) * 0.95,
                        false, false, 0, BOOTH_YAW, 0.0f, 300L);
                handle.setLastAction(wantRestRefill ? "exit booth -> refill"
                        : (wantRestUpgrade ? "exit booth -> upgrade" : "exit booth -> cleanup"));
                return;
            }
        }

        // 1. Pre-round 10s rest refill ONLY (once per round, strictly between rounds — NEVER mid-round!)
        if (wantRestRefill
                && tryUrgentRefillAtParkEntrance(handle, bot, gp, view, now, round,
                "后期休整：补充弹药", "late rest refill", "late refilled -> booth")) {
            return;
        }

        // 1b. Pre-round 10s rest upgrades (Ultimate Machine / Perks / Diamond Armor) so bots keep
        //     gradually upgrading their loadout during R40-R100 instead of freezing at R40!
        //     If briefly on shop cooldown between consecutive purchases while off the booth, wait in
        //     place instead of bouncing back onto the booth for 0.5s and exiting again!
        if (wantRestUpgrade) {
            if (tryAiPlanEconomy(handle, bot, gp, view, now, null, false, false, false)) {
                return;
            }
            if (now < handle.nextShopAtMillis() && !isOnBoothPlatform(bot.getLocation(), 72.05)) {
                navigator.brake(bot);
                handle.setLastAction("late rest wait shop");
                return;
            }
        }

        // 2. Last-wave safe cleanup (zero Giants / O1 / Mini Space Blaster / World Ender):
        //    Step out of the booth in pure GUNS mode (no Knife-Block!) to finish stragglers / sky Ghasts!
        if (safeCleanup) {
            navigator.clearExactSpot(bot);
            announceStage(handle, bot, gp, view, now, "后期安全清残怪");
            // Actively sidestep incoming Ghast/Blaze fireballs while out in the open clearing sky Ghasts!
            if (handle.has(CompanionAbility.DODGE)) {
                final Projectile cleanupProj = findIncomingProjectile(bot, true);
                if (cleanupProj != null && navigator.dodgeProjectile(
                        bot, cleanupProj.getVelocity(), movementSpeed(handle.tier()))) {
                    final LivingEntity shootWhileDodge = selectBoothTarget(bot, view, instaKill);
                    if (shootWhileDodge != null && handle.has(CompanionAbility.SHOOT)) {
                        aimAndShoot(handle, bot, gp, view, shootWhileDodge, now);
                    }
                    handle.setLastAction("late cleanup dodge fireball");
                    return;
                }
            }
            if (hasOnlySkyGhastsRemaining(view)) {
                handle.clearHuntCommit();
                final Location skyPos = new Location(bot.getWorld(), 6.5, 71.0, 14.5);
                if (bot.getLocation().distance(skyPos) > 3.5) {
                    navigator.moveToward(bot, skyPos, 2.5, movementSpeed(handle.tier()), 2);
                } else {
                    navigator.brake(bot);
                }
                final LivingEntity skyTarget = selectBoothTarget(bot, view, instaKill);
                final LivingEntity shootGhast = skyTarget != null ? skyTarget : visibleTarget;
                if (shootGhast != null && handle.has(CompanionAbility.SHOOT)) {
                    aimAndShoot(handle, bot, gp, view, shootGhast, now);
                }
                handle.setLastAction("late clear ghasts");
                return;
            }
            final LivingEntity cleanupTarget = visibleTarget != null
                    ? visibleTarget : selectBoothTarget(bot, view, instaKill);
            if (cleanupTarget != null && handle.has(CompanionAbility.SHOOT)) {
                handle.clearHuntCommit();
                final double edgeDist = edgeDistance(bot, cleanupTarget);
                if (handle.has(CompanionAbility.DODGE)
                        && ((edgeDist < 7.0 && cleanupTarget.getType() != EntityType.GHAST)
                        || hasAnyThreatWithinEdge(bot, view, 5.5))) {
                    navigator.dodge(bot, perceivedNearbyThreats(handle, bot, view, 12.0, now), 8.5,
                            movementSpeed(handle.tier()), handle.tier().dodgeReactionMillis(),
                            threatClassifier(view, instaKill));
                } else if (edgeDist > 14.0 && cleanupTarget.getType() != EntityType.GHAST) {
                    navigator.moveToward(bot, cleanupTarget.getLocation(), 8.0, movementSpeed(handle.tier()), 3);
                } else {
                    navigator.brake(bot);
                }
                aimAndShoot(handle, bot, gp, view, cleanupTarget, now);
                handle.setLastAction("late cleanup shoot");
                return;
            }
            if (followCommittedOrPickHunt(handle, bot, view, now, instaKill, false,
                    movementSpeed(handle.tier()), 3)) {
                handle.setLastAction("late cleanup hunt");
            }
            return;
        }

        // 2b. Dispatched Grandmaster Max Ammo (弹药满载) quick grab & return:
        // Only the 1 randomly-assigned non-healer EXTREME runner sprints out to grab the Max Ammo
        // drop (already verified cheaper than a Refill round-trip!) and immediately returns to booth.
        if (handle.tier() == CompanionTier.EXTREME
                && bot.getUniqueId().equals(maxAmmoRunnerUuid)
                && maxAmmoTargetItemId != null
                && now <= maxAmmoDispatchUntilMillis) {
            final Entity rawItem = Bukkit.getEntity(maxAmmoTargetItemId);
            if (rawItem instanceof Item maxAmmoDrop && maxAmmoDrop.isValid() && !maxAmmoDrop.isDead()
                    && maxAmmoDrop.getWorld().equals(bot.getWorld())
                    && selfHealthRatio >= 0.55) {
                navigator.clearExactSpot(bot);
                if (now < handle.blockUntilMillis() || bot.isHandRaised() || bot.isBlocking()) {
                    handle.setBlockUntilMillis(0L);
                    actions.clearActiveItem(bot);
                }
                navigator.moveTowardUrgent(bot, snapPowerUpTargetToFloor(maxAmmoDrop.getLocation()),
                        0.45, movementSpeed(handle.tier()), 0);
                setBotSneaking(bot, false);
                announceStage(handle, bot, gp, view, now, "冲出拾取弹药满载");
                handle.setLastAction("grab max ammo -> booth");
                return;
            }
            // Picked up, despawned, or low HP -> clear dispatch and immediately return to booth!
            maxAmmoRunnerUuid = null;
            maxAmmoTargetItemId = null;
            maxAmmoDispatchUntilMillis = 0L;
        }

        // 3. Core Park Entrance Booth Defense (X6/X8 Da Bomb two-phase OR climb onto y=73 & hold together!)
        final Location pos = bot.getLocation();
        final Location boothCenterRef = new Location(bot.getWorld(), BOOTH_WALL_X, BOOTH_LEDGE_Y, BOOTH_SAFE_CORNER_Z);
        final boolean daBombRound = isDaBombRound(round);
        final boolean bombWave1 = daBombRound && isDaBombWave1Phase(view, bot, round, now);
        final boolean eliteCenterOnly = handle.tier() == CompanionTier.HIGH;
        final boolean currentlyNearGiantDps = isOnBoothPlatform(pos, 72.75) && pos.getZ() < BOOTH_BOMB_CENTER_Z;
        final boolean giantDps = !eliteCenterOnly && !daBombRound
                && shouldUseGiantDpsSpot(view, boothCenterRef, currentlyNearGiantDps);
        final Location targetSpot = boothSlotTarget(bot.getWorld(), handle.slot(), round, giantDps, eliteCenterOnly);

        final double requiredY = bombWave1 ? 72.05 : 72.75;
        final boolean onBoothLedgeOrTrapdoor = isOnBoothPlatform(pos, 72.05);
        final boolean combatActive = !preRest && (sawLiveZombieInTrackedRound || !view.liveZombies().isEmpty());

        // Track whether we already made it onto the booth this round; if knocked off onto the ground
        // during active combat, abandon re-climbing (which almost always fails under late-round mobs),
        // stay near teammates/booth base for repeat revives, and spam full-auto gunswap!
        if (isOnBoothPlatform(pos, requiredY)) {
            handle.setBoothReachedRound(round);
        } else if (combatActive && handle.boothReachedRound() == round && !onBoothLedgeOrTrapdoor) {
            handle.setBoothAbandonedRound(round);
        }

        if (combatActive && handle.boothAbandonedRound() == round && !onBoothLedgeOrTrapdoor) {
            navigator.clearExactSpot(bot);
            handle.setGiantPeekUntilMillis(0L);
            if (now < handle.blockUntilMillis() || bot.isHandRaised() || bot.isBlocking()) {
                handle.setBlockUntilMillis(0L);
                actions.clearActiveItem(bot);
            }
            setBotSneaking(bot, passiveReviving);
            announceStage(handle, bot, gp, view, now, "掉下亭子：原地切枪等救援");

            final Location reviveAnchor = fallenBoothTeammateAnchor(bot, view);
            if (pos.distance(reviveAnchor) > 3.2) {
                navigator.moveToward(bot, reviveAnchor, 1.8, movementSpeed(handle.tier()), 0);
            } else {
                navigator.brake(bot);
            }

            final LivingEntity shootMob = selectFallenBoothTarget(handle, bot, view, instaKill, now);
            boolean fired = false;
            if (shootMob != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                // Humanized smooth aim + gunswap (NO 1-tick snapLookExact spinbot!)
                fired = aimAndShoot(handle, bot, gp, view, shootMob, now);
            } else {
                // No target currently in real FOV: if recently damaged, smoothly turn toward where
                // the hit came from; otherwise smoothly scan inside the open plaza arc [-3.75°, +183°].
                final RecentDamageMemory dmg = recentDamageByBot.get(bot.getUniqueId());
                if (dmg != null && now <= dmg.untilMillis() && dmg.attackerLoc() != null
                        && dmg.attackerLoc().getWorld().equals(bot.getWorld())) {
                    final float dmgYaw = yawToward(bot.getEyeLocation(), dmg.attackerLoc());
                    smoothTurnToAngles(bot, dmgYaw, 0.0f, aimTurnSpeedYaw(handle.tier()) * 0.75f);
                } else {
                    final float scanYaw = 90.0f + (float) (Math.sin(now / 900.0 + handle.slot()) * 65.0);
                    smoothTurnToAngles(bot, scanYaw, 0.0f, 12.0f);
                }
            }
            handle.setLastAction(fired
                    ? "fallen gunswap"
                    : (shootMob != null ? "fallen track" : "fallen hold near ally"));
            return;
        }

        if (!isOnBoothPlatform(pos, requiredY)) {
            // Pure uninterrupted full-speed sprint-jump straight into the booth:
            // NEVER turn head back to shoot (aimAndShoot kills forward sprint-jump!) and drop any block/sneak!
            if (now < handle.blockUntilMillis() || bot.isHandRaised() || bot.isBlocking()) {
                handle.setBlockUntilMillis(0L);
                actions.clearActiveItem(bot);
            }
            if (!passiveReviving && bot.isSneaking()) {
                setBotSneaking(bot, false);
            }
            announceStage(handle, bot, gp, view, now,
                    bombWave1 ? "后期战术：活板门清第1波" : "后期战术：进亭子防守");
            final double distToBooth = pos.distance(boothCenterRef);
            if (distToBooth > 4.8 && !onBoothLedgeOrTrapdoor) {
                navigator.moveTowardUrgent(bot,
                        new Location(bot.getWorld(), BOOTH_APPROACH_X, BOOTH_APPROACH_Y, BOOTH_APPROACH_Z),
                        0.9, movementSpeed(handle.tier()), 0);
                handle.setLastAction("go booth");
                return;
            }
            // Precision 2-step climb: ground -> iron trapdoor (14.5, 72.19, 14.5) -> y=73 booth ledge!
            // Face forward toward the climb target while climbing (never walk backward facing BOOTH_YAW=92°!).
            final Location climbTarget = (bombWave1 || !onBoothLedgeOrTrapdoor)
                    ? new Location(bot.getWorld(), BOOTH_TRAPDOOR_X, BOOTH_TRAPDOOR_Y, BOOTH_TRAPDOOR_Z)
                    : targetSpot;
            final float climbYaw = yawToward(pos, climbTarget);
            navigator.holdExactSpot(bot, climbTarget, movementSpeed(handle.tier()),
                    true, false, climbYaw, 10.0f, 350L);
            handle.setLastAction(bombWave1 ? "climb bomb trapdoor" : "climb booth");
            return;
        }

        // Perched cleanly (either y=72.19 trapdoor on Da Bomb Wave 1 or y=73 inside the booth!)
        final boolean slidingInBooth = !daBombRound && Math.abs(pos.getZ() - targetSpot.getZ()) > 0.35;
        final boolean onlyGiantsOrGhasts = isOnlyGiantsOrGhastsAround(view, boothCenterRef);

        // Select unobstructed booth target strictly within the booth's real player visual FOV
        // (no full-map ESP wallhack!) BEFORE deciding Shift+D Giant peek
        final LivingEntity shootTarget = selectBoothTarget(bot, view, instaKill, giantDps);

        // Safe Shift+D Giant lean-out with hysteresis:
        // If we are in Giant DPS spot with ZERO ground threats around and the Giant is occluded
        // from the +X wall (shootTarget == null), lean out to x=14.70 with Shift held so we clear
        // the iron bar/pillar occlusion and melt the Giant instead of deadlocking!
        if (giantDps && !slidingInBooth && onlyGiantsOrGhasts) {
            if (shootTarget == null || now < handle.giantPeekUntilMillis()) {
                handle.setGiantPeekUntilMillis(now + 1_500L);
            }
        } else {
            handle.setGiantPeekUntilMillis(0L);
        }
        final boolean giantPeek = giantDps && !slidingInBooth && onlyGiantsOrGhasts
                && now < handle.giantPeekUntilMillis();

        announceStage(handle, bot, gp, view, now,
                bombWave1 ? "后期战术：活板门清第1波"
                        : (daBombRound ? "后期战术：亭子中心防炸"
                        : (giantPeek ? "后期战术：探身打巨人"
                        : (giantDps ? "后期战术：亭子北角打巨人" : "后期战术：亭子安全格挡"))));
        holdBoothPosition(handle, bot, view, round, giantDps, giantPeek, passiveReviving, now);

        // Drop Knife-Block immediately when sliding AS<->DS (avoids 0.2x using-item speed penalty!),
        // when in safe Giant DPS mode (HP > 45%), or when axe-disabled by an Old One!
        final boolean swordDisabled = isKnifeGuardDisabled(bot);
        final CompanionBlockAngleSolver.ThreatSummary blockSummary = CompanionBlockAngleSolver.evaluate(bot, view);
        if (swordDisabled
                || slidingInBooth
                || (giantDps && selfHealthRatio > 0.45 && !blockSummary.incomingProjectileThreat())) {
            if (now < handle.blockUntilMillis() || bot.isHandRaised() || bot.isBlocking()) {
                handle.setBlockUntilMillis(0L);
                actions.clearActiveItem(bot);
            }
        }

        // Combat inside the booth (exact Meteor AutoBlock Atomic1Tick multi-gun burst!):
        // 1. Fire ALL ready guns (up to 3: Zapper -> Rainbow -> Gold Digger) in 1 atomic tick!
        // 2. Immediately re-raise Knife-Block at BlockAngleSolver's optimal yaw (pitch = 0.0f)
        //    in the SAME tick (never while sliding or when axe-disabled!).
        int shotsFired = 0;
        if (shootTarget != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
            if (now < handle.blockUntilMillis() || bot.isHandRaised() || bot.isBlocking()) {
                actions.clearActiveItem(bot);
            }
            shotsFired = fireBoothAtomicBurst(handle, bot, gp, view, shootTarget, giantDps, now);
        }
        final boolean firedThisTick = shotsFired > 0;

        final boolean wantBlock = handle.has(CompanionAbility.KNIFE_BLOCK)
                && !swordDisabled
                && !isWorldEnderRound(view, round)
                && !slidingInBooth
                && blockSummary.blockYaw() != null
                && (blockSummary.incomingProjectileThreat()
                || (blockSummary.blockThreatPresent()
                && (giantDps
                ? (selfHealthRatio <= 0.45)
                : (!instaKill || blockSummary.hasOldOne() || selfHealthRatio <= 0.65
                || hasGiantNearBooth(view, boothCenterRef)))));

        if (wantBlock) {
            if (startDirectionalKnifeBlockYaw(handle, bot, blockSummary.blockYaw(), 0.0f, now, 250L)) {
                handle.setLastAction(firedThisTick
                        ? (passiveReviving ? "booth burst+guard & revive" : "booth burst(" + shotsFired + ")+guard")
                        : (blockSummary.incomingProjectileThreat() ? "booth block proj"
                        : (passiveReviving ? "booth block & revive" : "booth guard")));
                return;
            }
        } else if (bot.isHandRaised() || bot.isBlocking()) {
            handle.setBlockUntilMillis(0L);
            actions.clearActiveItem(bot);
        }

        if (firedThisTick) {
            handle.setLastAction(passiveReviving ? "booth shoot & revive"
                    : (giantPeek ? "booth giant peek dps"
                    : (giantDps ? "booth giant dps" : "booth counterfire(" + shotsFired + ")")));
            return;
        }
        handle.setLastAction(passiveReviving ? "booth revive"
                : (slidingInBooth ? (giantDps ? "booth slide -> ds" : "booth slide -> as")
                : (giantPeek ? "booth giant peek" : "booth hold")));
    }

    private boolean isKnifeGuardDisabled(final Player bot) {
        return bot != null && bot.hasCooldown(Material.IRON_SWORD);
    }

    private boolean hasGiantNearBooth(final GameView view, final Location boothRef) {
        for (final LivingEntity mob : view.liveZombies()) {
            if (mob != null && mob.isValid() && !mob.isDead()
                    && mob.getType() == EntityType.GIANT
                    && mob.getWorld().equals(boothRef.getWorld())
                    && mob.getLocation().distanceSquared(boothRef) <= 10.0 * 10.0) {
                return true;
            }
        }
        return false;
    }

    /**
     * True Meteor {@code AutoBlock.runAtomicCounterBurst} port:
     * fires up to 3 ready firearms (Zapper / Rainbow / Gold Digger) in a single atomic tick
     * with exact per-gun ray verification, leaving zero multi-tick turn lag.
     */
    private int fireBoothAtomicBurst(final CompanionHandle handle, final Player bot,
                                     final GamePlayer gp, final GameView view,
                                     final LivingEntity primaryTarget, final long now) {
        return fireBoothAtomicBurst(handle, bot, gp, view, primaryTarget, false, now);
    }

    private int fireBoothAtomicBurst(final CompanionHandle handle, final Player bot,
                                     final GamePlayer gp, final GameView view,
                                     final LivingEntity primaryTarget, final boolean giantDps,
                                     final long now) {
        if (handle.has(CompanionAbility.AUTO_RELOAD) && now >= handle.nextReloadCheckAtMillis()) {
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

        final boolean emergencyCreeper = isIgnitedChargedCreeper(primaryTarget)
                && edgeDistance(bot, primaryTarget) <= 4.5;
        final List<CompanionWeaponInventory.ReadyGun> readyGuns =
                CompanionWeaponInventory.readyFirearmsForAtomicBurst(
                        actions, handle, bot, gp, emergencyCreeper, now);
        if (readyGuns.isEmpty()) {
            return 0;
        }

        final Location eye = bot.getEyeLocation();
        final boolean preferHeadshot = handle.has(CompanionAbility.HEADSHOT);
        int fired = 0;
        LivingEntity curTarget = primaryTarget;

        for (final CompanionWeaponInventory.ReadyGun rg : readyGuns) {
            if (fired >= 3) {
                break;
            }
            if (curTarget == null || !curTarget.isValid() || curTarget.isDead()) {
                curTarget = selectBoothTarget(bot, view, false, giantDps);
                if (curTarget == null) {
                    break;
                }
            }
            final double range = CompanionShotSimulator.weaponRange(rg.weapon());
            final Location aimPoint = CompanionShotSimulator.findBestAimPoint(
                    bot, curTarget, range, 0.35, preferHeadshot);
            if (aimPoint == null) {
                continue;
            }
            final Location dirLoc = aimPoint.clone().subtract(eye);
            if (dirLoc.lengthSquared() < 0.01) {
                continue;
            }
            final Vector exactDir = dirLoc.toVector().normalize();
            final CompanionShotSimulator.ShotResult sim = CompanionShotSimulator.simulateShot(
                    bot, rg.weapon(), exactDir, view.liveZombies());
            if (!sim.hitsAny()) {
                continue;
            }
            dirLoc.setDirection(exactDir);
            selectHotbarSync(bot, rg.slot());
            snapLookExact(bot, dirLoc.getYaw(), dirLoc.getPitch(), 300L);
            actions.fire(bot, rg.weapon().getId());
            fired++;
        }
        return fired;
    }

    private boolean startDirectionalKnifeBlockYaw(final CompanionHandle handle, final Player bot,
                                                  final float blockYaw, final float blockPitch,
                                                  final long now, final long durationMillis) {
        if (isKnifeGuardDisabled(bot)) {
            return false;
        }
        final int knifeSlot = findWeaponSlot(bot, WeaponType.KNIFE);
        if (knifeSlot < 0) {
            return false;
        }
        selectHotbarSync(bot, knifeSlot);
        snapLookExact(bot, blockYaw, blockPitch, Math.max(200L, durationMillis));
        actions.startUsingItem(bot, EquipmentSlot.HAND);
        if (handle.blockUntilMillis() < now + durationMillis) {
            handle.setBlockUntilMillis(now + durationMillis);
        }
        return true;
    }

    /**
     * Picks the highest-priority visible hostile from the booth, strictly constrained to the
     * measured real-player visual FOV from (15.137, 73.0, 15.700) (or Giant DPS north corner)
     * so the AI never uses full-map ESP to lock onto mobs outside its real sightlines.
     */
    private LivingEntity selectBoothTarget(final Player bot, final GameView view, final boolean instaKill) {
        return selectBoothTarget(bot, view, instaKill, false);
    }

    private LivingEntity selectBoothTarget(final Player bot, final GameView view,
                                           final boolean instaKill, final boolean giantDps) {
        final boolean onBooth = isOnBoothPlatform(bot.getLocation(), 72.75);
        final boolean sneaking = bot.isSneaking();
        LivingEntity best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (final LivingEntity mob : view.liveZombies()) {
            if (mob == null || !mob.isValid() || mob.isDead()
                    || !mob.getWorld().equals(bot.getWorld())
                    || mob.getLocation().distanceSquared(bot.getLocation()) > 32.0 * 32.0
                    || shouldHoldFireForBlob(mob, bot, view, instaKill)) {
                continue;
            }
            final boolean ignitedCreeper = isIgnitedChargedCreeper(mob);
            final double dist = bot.getLocation().distance(mob.getLocation());
            if (ignitedCreeper && edgeDistance(bot, mob) > 4.5) {
                continue; // Invulnerable fuse from afar: never waste bullets
            }
            final Location aimPoint = CompanionShotSimulator.findBestAimPoint(
                    bot, mob, 32.0, 0.35, true);
            if (aimPoint == null) {
                continue;
            }
            if (onBooth && !isWithinBoothVisualFov(bot, aimPoint, giantDps, sneaking)) {
                continue; // Outside real player booth sightlines -> no ESP target lock!
            }
            if (!onBooth && !isWithinFallenBoothArc(bot, aimPoint)) {
                continue; // Never 360-degree ESP lock behind the booth wall when off the ledge
            }
            if (isShotBlockedByProtectedBlob(bot, aimPoint, mob, view, instaKill, 1.2)) {
                continue;
            }
            double score = 200.0;
            if (isWorldEnder(mob)) {
                score = 5000.0;
            } else if (ignitedCreeper) {
                score = 4500.0;
            } else if (isOldOne(mob)) {
                score = isPaperOldOne(mob) ? 50.0 : 2200.0;
            } else if (isGiant(mob) || isMiniSpaceBlaster(mob)) {
                score = 1600.0;
            } else if (mob.getType() == EntityType.WOLF && view.round() >= 60) {
                score = 1350.0; // Late X1 Zombie Wolf packs deal heavy burst damage
            } else if (isMoltenZombie(mob) || isFireLord(mob)) {
                score = 1300.0;
            } else if (mob.getType() == EntityType.IRON_GOLEM) {
                score = 1.0;
            }
            score -= dist * 16.0;
            if (dist <= 4.0) {
                score += 250.0;
            }
            if (score > bestScore) {
                bestScore = score;
                best = mob;
            }
        }
        return best;
    }

    /**
     * Measured open visual yaw arc from the booth floor corner {@code (14.70, 71.00, 12.70)}:
     * leftmost edge {@code -363.75°} ({@code -3.75°}, South) through West ({@code +90°}, open plaza)
     * to rightmost edge {@code -177.00°} ({@code +183.00°}, North). Anything behind the +X booth wall
     * ({@code (-177.00°, -3.75°)}) is strictly excluded.
     */
    private static boolean isWithinFallenBoothArc(final Player bot, final Location aimPoint) {
        if (bot == null || aimPoint == null) {
            return false;
        }
        final Location eye = bot.getEyeLocation();
        final Vector diff = aimPoint.toVector().subtract(eye.toVector());
        if (diff.lengthSquared() < 0.04) {
            return true;
        }
        final Location dirLoc = eye.clone();
        dirLoc.setDirection(diff);
        float yaw = dirLoc.getYaw();
        while (yaw > 180.0f) yaw -= 360.0f;
        while (yaw < -180.0f) yaw += 360.0f;
        return yaw >= -3.75f || yaw <= -177.00f;
    }

    /**
     * Target selection when a Grandmaster/Elite bot has fallen off the booth onto the floor:
     * strictly constrained to the measured booth-floor visual arc {@code [-3.75°, +183°]} AND
     * the bot's real forward camera FOV (or a mob that just dealt damage so the bot reacts to
     * where the hit came from), never 360-degree instant-lock ESP.
     */
    private LivingEntity selectFallenBoothTarget(final CompanionHandle handle, final Player bot,
                                                 final GameView view, final boolean instaKill,
                                                 final long now) {
        final double halfFovCos = Math.cos(Math.toRadians(fovDegrees(handle.tier(), true) * 0.5));
        final Vector lookDir = bot.getLocation().getDirection().setY(0);
        if (lookDir.lengthSquared() > 0.0001) {
            lookDir.normalize();
        }
        LivingEntity best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (final LivingEntity mob : view.liveZombies()) {
            if (mob == null || !mob.isValid() || mob.isDead()
                    || !mob.getWorld().equals(bot.getWorld())
                    || mob.getLocation().distanceSquared(bot.getLocation()) > 32.0 * 32.0
                    || shouldHoldFireForBlob(mob, bot, view, instaKill)) {
                continue;
            }
            final boolean ignitedCreeper = isIgnitedChargedCreeper(mob);
            final double dist = bot.getLocation().distance(mob.getLocation());
            if (ignitedCreeper && edgeDistance(bot, mob) > 4.5) {
                continue;
            }
            final boolean recentAttacker = isRecentAttacker(bot, mob, now);
            if (!recentAttacker && !isWithinPerception(handle, bot, lookDir, halfFovCos, mob, now)) {
                continue;
            }
            final Location aimPoint = CompanionShotSimulator.findBestAimPoint(
                    bot, mob, 32.0, 0.35, true);
            if (aimPoint == null) {
                continue;
            }
            if (!recentAttacker && !isWithinFallenBoothArc(bot, aimPoint)) {
                continue;
            }
            if (isShotBlockedByProtectedBlob(bot, aimPoint, mob, view, instaKill, 1.2)) {
                continue;
            }
            double score = 200.0;
            if (recentAttacker) {
                score += 400.0; // Immediately notice & turn toward whoever just damaged us
            }
            if (isWorldEnder(mob)) {
                score = 5000.0;
            } else if (ignitedCreeper) {
                score = 4500.0;
            } else if (isOldOne(mob)) {
                score = isPaperOldOne(mob) ? 50.0 : 2200.0;
            } else if (isGiant(mob) || isMiniSpaceBlaster(mob)) {
                score = 1600.0;
            } else if (mob.getType() == EntityType.WOLF && view.round() >= 60) {
                score = 1350.0;
            } else if (isMoltenZombie(mob) || isFireLord(mob)) {
                score = 1300.0;
            } else if (mob.getType() == EntityType.IRON_GOLEM) {
                score = 1.0;
            }
            score -= dist * 16.0;
            if (dist <= 4.0) {
                score += 250.0;
            }
            if (score > bestScore) {
                bestScore = score;
                best = mob;
            }
        }
        return best;
    }

    private void observeIncomingDamage(final Player bot, final long now) {
        if (bot == null) {
            return;
        }
        final EntityDamageEvent ev = bot.getLastDamageCause();
        if (ev == null) {
            return;
        }
        final RecentDamageMemory prev = recentDamageByBot.get(bot.getUniqueId());
        if (prev != null && prev.lastEventRef() == ev) {
            return;
        }
        LivingEntity attacker = null;
        if (ev instanceof EntityDamageByEntityEvent byEntity) {
            if (byEntity.getDamager() instanceof LivingEntity living) {
                attacker = living;
            } else if (byEntity.getDamager() instanceof Projectile proj
                    && proj.getShooter() instanceof LivingEntity shooter) {
                attacker = shooter;
            }
        }
        if (attacker != null && attacker.isValid() && !attacker.isDead()
                && !attacker.getUniqueId().equals(bot.getUniqueId())) {
            recentDamageByBot.put(bot.getUniqueId(), new RecentDamageMemory(
                    attacker.getUniqueId(), attacker.getLocation().clone(), now + 2_500L, ev));
        }
    }

    private boolean isRecentAttacker(final Player bot, final LivingEntity mob, final long now) {
        if (bot == null || mob == null) {
            return false;
        }
        final RecentDamageMemory mem = recentDamageByBot.get(bot.getUniqueId());
        return mem != null && now <= mem.untilMillis() && mob.getUniqueId().equals(mem.attackerId());
    }

    /**
     * Measured real-player visual FOV envelope from the Park Entrance booth (15.137, 73.0, 15.700):
     * <ul>
     *   <li>Yaw arc (Safe Corner): {@code [24.6°, 171.6°]} (blind behind the +X back wall!).</li>
     *   <li>Downward pitch limit: {@code 81.6°} standing / {@code 80.0°} sneaking.</li>
     *   <li>Upward pitch ceiling (awning/fence-gate profile):
     *       {@code 24.6°..59.4°} -> {@code -44.0°/-50.4°} (gap above gate) down to {@code 14.1°/6.5°};
     *       {@code 59.4°..164.7°} -> {@code 14.1°/6.5°} to {@code 4.2°/1.8°};
     *       {@code 164.7°..171.6°} -> {@code 4.2°/1.8°} to {@code -10.1°/-12.6°}.</li>
     *   <li>Giant DPS north corner ({@code z ≈ 13.30}): allows South-facing {@code [-15°, 171.6°]}
     *       with upward pitch down to {@code -30°} through the fence gate &amp; iron bars.</li>
     * </ul>
     */
    private static boolean isWithinBoothVisualFov(final Player bot, final Location aimPoint,
                                                  final boolean giantDps, final boolean sneaking) {
        final Location eye = bot.getEyeLocation();
        final Vector diff = aimPoint.toVector().subtract(eye.toVector());
        if (diff.lengthSquared() < 0.04) {
            return true;
        }
        final Location dirLoc = eye.clone();
        dirLoc.setDirection(diff);
        float yaw = dirLoc.getYaw();
        while (yaw > 180.0f) yaw -= 360.0f;
        while (yaw < -180.0f) yaw += 360.0f;
        final float pitch = dirLoc.getPitch();

        final float maxPitch = sneaking ? 80.0f : 81.6f;
        if (pitch > maxPitch + 2.0f) {
            return false;
        }

        if (giantDps) {
            // North Giant DPS corner faces South (+Z, yaw ~0°) through the gate & iron bars
            if (yaw < -18.0f || yaw > 171.6f) {
                return false;
            }
            return pitch >= -32.0f;
        }

        // Safe Corner (15.137, 73.0, 15.700): [24.6°, 171.6°] with ±4° margin for slot 2/3 z-offset
        if (yaw < 20.6f || yaw > 175.6f) {
            return false;
        }

        // Piecewise linear upper pitch boundary (with 3° margin for entity hitbox edges)
        final float minPitch;
        if (yaw < 59.4f) {
            // South-West gap above fence gate: -44.0° (stand) / -50.4° (sneak)
            minPitch = sneaking ? -50.4f : -44.0f;
        } else if (yaw <= 164.7f) {
            final float t = (yaw - 59.4f) / (164.7f - 59.4f);
            final float startP = sneaking ? 6.5f : 14.1f;
            final float endP = sneaking ? 1.8f : 4.2f;
            minPitch = startP + t * (endP - startP);
        } else {
            final float t = (yaw - 164.7f) / (171.6f - 164.7f);
            final float startP = sneaking ? 1.8f : 4.2f;
            final float endP = sneaking ? -12.6f : -10.1f;
            minPitch = startP + t * (endP - startP);
        }
        return pitch >= (minPitch - 3.0f);
    }

    // ------------------------------------------------------------ AiPlan Economy

    private boolean tryShoppingSpreeRush(final CompanionHandle handle, final Player bot,
                                         final GamePlayer gp, final GameView view, final long now,
                                         final LivingEntity threat, final boolean holdFire) {
        final boolean coasterOpen = isDoorOpen(view, DOOR_ROLLER_COASTER);
        if (!coasterOpen) {
            final boolean isExtreme = handle.tier() == CompanionTier.EXTREME;
            final boolean assignedOpener = !isExtreme
                    || spreeDoorOpenerUuid == null
                    || spreeDoorOpenerUuid.equals(bot.getUniqueId());
            if (assignedOpener && gp.getGold() >= 1_500L && handle.has(CompanionAbility.OPEN_DOORS)) {
                if (isExtreme) {
                    navigator.clearAimLock(bot);
                    return approachAndOpenDoorSprintJump(handle, bot, view, DOOR_ROLLER_COASTER);
                }
                return approachAndOpenDoor(handle, bot, view, DOOR_ROLLER_COASTER);
            }
            // Two-AI Shopping Spree split (EXTREME only): while the door opener sprints to open Roller Coaster,
            // the designated chest roller ALSO sprint-jumps straight to the Roller Coaster doorway
            // simultaneously so it can dash straight to the Lucky Chest the instant the door opens!
            if (isExtreme
                    && spreeDoorOpenerUuid != null
                    && spreeRollerUuid != null
                    && spreeRollerUuid.equals(bot.getUniqueId())
                    && !spreeRollerUuid.equals(spreeDoorOpenerUuid)) {
                final Location doorStand = doorStandOverride(bot, DOOR_ROLLER_COASTER);
                if (doorStand != null && !isDestinationBlockedByBlob(doorStand, view)) {
                    final double distDoor = bot.getLocation().distance(doorStand);
                    // If the pre-staging roller arrives first AND also has >= 1,500G, open immediately!
                    if (distDoor <= 3.2 && gp.getGold() >= DOOR_ROLLER_COASTER_COST
                            && handle.has(CompanionAbility.OPEN_DOORS)) {
                        spreeDoorOpenerUuid = bot.getUniqueId();
                        return approachAndOpenDoorSprintJump(handle, bot, view, DOOR_ROLLER_COASTER);
                    }
                    if (distDoor > 2.2) {
                        navigator.clearAimLock(bot);
                        navigator.moveTowardSprintJump(bot, doorStand, 1.2, movementSpeed(handle.tier()), 0);
                    } else {
                        navigator.brake(bot);
                        if (threat != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                            aimAndShoot(handle, bot, gp, view, threat, now);
                        }
                    }
                    handle.setLastAction("spree pre-stage door");
                    return true;
                }
            }
            return false;
        }
        // Only the single designated chest roller rushes/rolls the Lucky Chest during Shopping Spree!
        if (spreeRollerUuid != null && !spreeRollerUuid.equals(bot.getUniqueId())) {
            releaseChestApproachReservation(DEFAULT_LUCKY_CHEST_ID, bot.getUniqueId());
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
        final long chestCost = view.session() == null
                ? 100L : view.session().getLuckyChestCost(1_000L, now);
        final double distToStand = bot.getLocation().distance(stand);
        final ChestState chestState = inspectLuckyChest(bot.getWorld(), view, chest, now);

        // If THIS bot owns the currently spinning/revealing chest during Shopping Spree,
        // stay right beside the chest instead of running back out to Park Entrance!
        if (chestState.state() != ChestVisualState.IDLE) {
            if (isChestOwnedBy(chestState, bot)) {
                if (distToStand > 2.8) {
                    navigator.clearAimLock(bot);
                    navigator.moveTowardSprintJump(bot, stand, 0.8, movementSpeed(handle.tier()), 0);
                } else {
                    navigator.brake(bot);
                    if (threat != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                        aimAndShoot(handle, bot, gp, view, threat, now);
                    }
                }
                handle.setLastAction("spree wait chest");
                return true;
            }
            releaseChestApproachReservation(chest.id(), bot.getUniqueId());
            return false;
        }

        if (gp.getGold() < chestCost) {
            releaseChestApproachReservation(chest.id(), bot.getUniqueId());
            return false;
        }
        // Only one companion should walk up to roll an idle chest at a time
        if (!tryReserveChestApproach(chest.id(), bot, distToStand * distToStand, now)) {
            return false;
        }
        // Brief post-claim/post-roll cooldown while already standing at the chest:
        // hold position and immediately re-roll instead of running away and coming back!
        if (now < handle.nextShopAtMillis()) {
            if (distToStand <= 4.5) {
                navigator.brake(bot);
                if (threat != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                    aimAndShoot(handle, bot, gp, view, threat, now);
                }
                handle.setLastAction("spree ready re-roll");
                return true;
            }
            return false;
        }
        if (distToStand > 2.8) {
            // Shopping Spree rush: EXTREME uses straight sprint-jumping; lower tiers walk normally.
            if (handle.tier() == CompanionTier.EXTREME) {
                navigator.clearAimLock(bot);
                navigator.moveTowardSprintJump(bot, stand, 0.8, movementSpeed(handle.tier()), 0);
            } else {
                navigator.moveToward(bot, stand, 0.8, movementSpeed(handle.tier()), 0);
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
        if (!handle.has(CompanionAbility.ECONOMY) || shoppingSpree) {
            return false;
        }
        final boolean veryCloseThreat = hasAnyThreatWithinEdge(bot, view, 3.0)
                || (threat != null && threat.getLocation().distanceSquared(bot.getLocation()) < 10.24);
        final boolean onShopCooldown = now < handle.nextShopAtMillis();
        final Location perkVendingStand = new Location(bot.getWorld(), 15.5, 71.0, -6.5);
        final boolean waitingAtPerkVending = onShopCooldown && !veryCloseThreat
                && bot.getLocation().distanceSquared(perkVendingStand) <= 3.5 * 3.5;
        if (onShopCooldown && !waitingAtPerkVending) {
            return false;
        }
        final long gold = gp.getGold();
        final int round = view == null ? 0 : view.round();
        final boolean coasterOpen = isDoorOpen(view, DOOR_ROLLER_COASTER);
        final boolean ferrisOpen = isDoorOpen(view, DOOR_FERRIS_WHEEL);
        final boolean bumperOpen = isDoorOpen(view, DOOR_BUMPER_CARS);

        // Early Shotgun purchase (500G, matching AiPlan):
        // Buy immediately whenever affordable without jeopardizing the 1,500G Roller Coaster door fund.
        // Granular early strategy: the bot assigned to OpeningPost.B (-14, 71, 17, closest to the door)
        // skips buying Shotgun until BOTH Shopping Spree has happened AND Roller Coaster door is open!
        final boolean isDoorPostBot = openingPostAssignments.get(bot.getUniqueId()) == OpeningPost.B;
        final boolean doorPostSkipShotgun = isDoorPostBot && (!handle.sawShoppingSpree() || !coasterOpen);
        final boolean needEarlyShotgun = !ownsFamily(bot, WeaponFamily.SHOTGUN)
                && !ownsAnyChestWeapon(bot);
        final boolean safeToBuyShotgun = !doorPostSkipShotgun && gold >= 500L && (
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

        // Stage 3: Farm Lucky Chest!
        // - Without Zapper: MUST roll until securing Zapper.
        // - Once Zapper IS owned: only do normal-price chest rolls BEFORE Ferris Wheel is open
        //   (and before R18); NEVER let endless chest rolling hard-block Ultimate Zapper (Stage 5),
        //   Quick Fire / Extra Health (Stage 7), Secondary Weapon Ultimate (Stage 8), or Diamond Armor!
        final boolean vanillaMode = isVanillaMode(view);
        final boolean hasZapperNow = ownsFamily(bot, WeaponFamily.ZAPPER);
        final boolean earlyChestWindow = !ferrisOpen && round < 18;
        // In Speedrun mode: as soon as Zapper is secured, IMMEDIATELY move on to Ferris Wheel ->
        // Ultimate Zapper -> Bumper Cars -> Quick Fire instead of stalling at Lucky Chest for 4-piece!
        final boolean wantOptionalEarlyChest = speedrunMode
                ? false
                : (handle.isSupportHealer()
                ? (round < 25 && gp.getSkill() != SkillType.HEAL)
                : (earlyChestWindow && (vanillaMode
                ? !CompanionWeaponInventory.hasFullFourPieceGraduation(actions, bot, gp)
                : !hasGraduatedLoadout(bot, gp))));
        final boolean needChestRoll = round < 40 && (!hasZapperNow || wantOptionalEarlyChest);
        final boolean holdChestForSpreeDrop = !shoppingSpree
                && (handle.tier() == CompanionTier.EXTREME || handle.tier() == CompanionTier.HIGH)
                && now < shoppingSpreeDropSeenUntilMillis;
        if (handle.has(CompanionAbility.LUCKY_CHEST) && needChestRoll && !holdChestForSpreeDrop) {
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
                        && (vanillaMode || !hasZapperNow || handle.wantsChestRollThisRound(round))
                        && isClosestEligibleChestRoller(bot, view, stand)
                        && tryReserveChestApproach(chest.id(), bot,
                        bot.getLocation().distanceSquared(stand), now)) {
                    if (threat != null && handle.has(CompanionAbility.SHOOT)) {
                        aimAndShoot(handle, bot, gp, view, threat, now);
                    }
                    announceStage(handle, bot, gp, view, now,
                            handle.isSupportHealer()
                                    ? (!hasZapperNow ? "奶妈位：补抽电击枪" : "奶妈位：抽治疗术")
                                    : "刷幸运箱冲电击枪+电击棒");
                    if (bot.getLocation().distance(stand) > 2.8) {
                        navigator.moveToward(bot, stand, 0.8, movementSpeed(handle.tier()), 0);
                        handle.setLastAction("go farm lucky chest");
                        return true;
                    }
                    tryOpenLuckyChest(handle, bot, gp, chest, now, false, "farm lucky chest");
                    return true;
                }
            }
            // Only hard-gate progression if the DPS bot STILL lacks Zapper (or is in early pre-Ferris window)
            if (!handle.isSupportHealer() && !hasZapperNow) {
                return false;
            }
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

        // Stage 7: Bumper Cars Perks!
        // - Support Healer: Frozen Bullets -> Quick Revive -> Extra Health 1..4 (NEVER Quick Fire / Ultimate perk!)
        //   If all 3 perk slots are already full because the bot bought Quick Fire / Speed earlier,
        //   safely replace ONLY Quick Fire / Speed (NEVER Extra Health!).
        // - Standard DPS: Quick Fire -> Extra Health 1..4
        final boolean hasQuickRevive = gp.hasPerk(PerkType.QUICK_REVIVE);
        final boolean hasFrozenBullets = gp.hasPerk(PerkType.FROZEN_BULLETS);
        final boolean hasQuickFire = gp.hasPerk(PerkType.QUICK_FIRE);
        final int extraHealthTier = gp.getPerkTier(PerkType.EXTRA_HEALTH);
        if (handle.isSupportHealer()) {
            final boolean hasFreePerkSlot = gp.getPerks().size() < GamePlayer.MAX_PERKS;
            final PerkType unwantedHealerPerk = gp.hasPerk(PerkType.QUICK_FIRE) ? PerkType.QUICK_FIRE
                    : (gp.hasPerk(PerkType.SPEED) ? PerkType.SPEED : null);
            PerkType healerPerk = null;
            PerkType replacePerk = null;
            long healerPerkCost = Long.MAX_VALUE;
            String healerStageLabel = null;
            if (!hasFrozenBullets && (hasFreePerkSlot || unwantedHealerPerk != null)) {
                healerPerk = PerkType.FROZEN_BULLETS;
                replacePerk = hasFreePerkSlot ? null : unwantedHealerPerk;
                healerPerkCost = PerkType.FROZEN_BULLETS.getBaseCost();
                healerStageLabel = "奶妈位：购买冰冻子弹";
            } else if (!hasQuickRevive && (hasFreePerkSlot || unwantedHealerPerk != null)) {
                healerPerk = PerkType.QUICK_REVIVE;
                replacePerk = hasFreePerkSlot ? null : unwantedHealerPerk;
                healerPerkCost = PerkType.QUICK_REVIVE.getBaseCost();
                healerStageLabel = "奶妈位：购买快速复活";
            } else if (extraHealthTier < 4 && (extraHealthTier > 0 || hasFreePerkSlot || unwantedHealerPerk != null)) {
                healerPerk = PerkType.EXTRA_HEALTH;
                replacePerk = (extraHealthTier > 0 || hasFreePerkSlot) ? null : unwantedHealerPerk;
                healerPerkCost = extraHealthNextCost(extraHealthTier);
                healerStageLabel = "奶妈位：升级额外生命 (" + (extraHealthTier + 1) + "/4)";
            }
            if (healerPerk != null) {
                if (gold >= healerPerkCost) {
                    final ComponentDefinition vending = findComponent(view,
                            ComponentType.PERK_VENDING, "real_perk_vending_bumper");
                    if (vending != null) {
                        if (threat != null && handle.has(CompanionAbility.SHOOT)) {
                            aimAndShoot(handle, bot, gp, view, threat, now);
                        }
                        announceStage(handle, bot, gp, view, now, healerStageLabel);
                        return approachAndBuyPerk(handle, bot, gp, view, vending, healerPerk, replacePerk, now);
                    }
                }
                return false;
            }
        } else if (!hasQuickFire || (vanillaMode && !hasQuickRevive) || extraHealthTier < 4) {
            final boolean hasFreePerkSlot = gp.getPerks().size() < GamePlayer.MAX_PERKS;
            final PerkType unwantedDpsPerk = gp.hasPerk(PerkType.SPEED) ? PerkType.SPEED
                    : (gp.hasPerk(PerkType.FROZEN_BULLETS) ? PerkType.FROZEN_BULLETS : null);
            final PerkType wantedPerk = !hasQuickFire ? PerkType.QUICK_FIRE
                    : ((vanillaMode && !hasQuickRevive) ? PerkType.QUICK_REVIVE : PerkType.EXTRA_HEALTH);
            final PerkType replacePerk = (hasFreePerkSlot
                    || (wantedPerk == PerkType.EXTRA_HEALTH && extraHealthTier > 0)) ? null : unwantedDpsPerk;
            final long perkCost = wantedPerk == PerkType.QUICK_FIRE ? PerkType.QUICK_FIRE.getBaseCost()
                    : (wantedPerk == PerkType.QUICK_REVIVE ? PerkType.QUICK_REVIVE.getBaseCost()
                    : extraHealthNextCost(extraHealthTier));
            // Speedrun mode: always rush Quick Fire immediately; after Quick Fire is owned, only
            // detour to Bumper Cars for Extra Health / Fast Revive when already nearby (<= 18m),
            // during pre-round rest, or at R36+ pre-booth prep (never waste time running back & forth!).
            final boolean nearBumperNow = bot.getLocation().distance(
                    new Location(bot.getWorld(), 10.5, 71.0, 4.5)) <= 18.0;
            final boolean speedrunSkipPerkDetour = speedrunMode
                    && hasQuickFire
                    && !nearBumperNow
                    && !isPreRoundRest(view)
                    && round < 36;
            if (!speedrunSkipPerkDetour) {
                if (gold >= perkCost && (hasFreePerkSlot || (wantedPerk == PerkType.EXTRA_HEALTH && extraHealthTier > 0)
                        || replacePerk != null)) {
                    final ComponentDefinition vending = findComponent(view,
                            ComponentType.PERK_VENDING, "real_perk_vending_bumper");
                    if (vending != null) {
                        if (threat != null && handle.has(CompanionAbility.SHOOT)) {
                            aimAndShoot(handle, bot, gp, view, threat, now);
                        }
                        announceStage(handle, bot, gp, view, now,
                                wantedPerk == PerkType.QUICK_FIRE ? "碰碰车：购买快速射击"
                                        : (wantedPerk == PerkType.QUICK_REVIVE ? "碰碰车：购买快速复活"
                                        : "碰碰车：升级额外生命 (" + (extraHealthTier + 1) + "/4)"));
                        return approachAndBuyPerk(handle, bot, gp, view, vending, wantedPerk, replacePerk, now);
                    }
                }
                if (!speedrunMode || !hasQuickFire) {
                    return false;
                }
            }
        }

        // Stage 7.5: Pre-R40 DPS Weapon Core Back-Fill!
        // Guarantee EVERY AI enters R40 with Zapper + at least one strong chest secondary
        // (Rainbow Rifle > Gold Digger > Double Barrel Shotgun).
        // In Vanilla / Speedrun mode: assemble the full 4-piece graduation loadout
        // (Zapper + Rainbow Rifle + Gold Digger + Lightning Rod) after Ultimate Zapper + Quick Fire!
        final boolean hasGradWeaponsNow = CompanionWeaponInventory.hasGraduatedWeapons(actions, bot);
        final boolean hasTopSecondary = ownsFamily(bot, WeaponFamily.RAINBOW_RIFLE)
                || ownsFamily(bot, WeaponFamily.GOLD_DIGGER);
        final boolean hasFull4Piece = CompanionWeaponInventory.hasFullFourPieceGraduation(actions, bot, gp);
        if (round < 40 && handle.has(CompanionAbility.LUCKY_CHEST) && gold >= 1_000L && !holdChestForSpreeDrop) {
            final boolean needBackfillWeapon = !hasGradWeaponsNow || ((vanillaMode || speedrunMode) && !hasFull4Piece);
            final boolean wantUpgradeDbsgToTop = hasGradWeaponsNow && !hasTopSecondary
                    && round < 36 && gold >= 2_500L && handle.chestDesire() >= 40;
            if (needBackfillWeapon || wantUpgradeDbsgToTop) {
                final ComponentDefinition chest = findComponent(view, ComponentType.LUCKY_CHEST,
                        DEFAULT_LUCKY_CHEST_ID);
                if (chest != null) {
                    final ChestState chestState = inspectLuckyChest(bot.getWorld(), view, chest, now);
                    final Location stand = luckyChestStandLocation(bot.getWorld(), chest);
                    final boolean forcedPreR40 = vanillaMode || speedrunMode || (needBackfillWeapon && round >= 28);
                    if (chestState.state() == ChestVisualState.IDLE
                            && !isDestinationBlockedByBlob(stand, view)
                            && (forcedPreR40 || handle.wantsChestRollThisRound(round))
                            && isClosestEligibleChestRoller(bot, view, stand)
                            && tryReserveChestApproach(chest.id(), bot,
                            bot.getLocation().distanceSquared(stand), now)) {
                        if (threat != null && handle.has(CompanionAbility.SHOOT)) {
                            aimAndShoot(handle, bot, gp, view, threat, now);
                        }
                        announceStage(handle, bot, gp, view, now,
                                (vanillaMode || speedrunMode) ? "补抽毕业四件套 (电击枪/彩虹/矿枪/电击棒)"
                                        : (!hasGradWeaponsNow ? "补抽成型副武器 (彩虹/矿枪/双管)" : "补抽彩虹步枪/黄金矿枪"));
                        if (bot.getLocation().distance(stand) > 2.8) {
                            navigator.moveToward(bot, stand, 0.8, movementSpeed(handle.tier()), 0);
                            handle.setLastAction("backfill lucky chest");
                            return true;
                        }
                        tryOpenLuckyChest(handle, bot, gp, chest, now, false, "backfill lucky chest");
                        return true;
                    }
                }
            }
        }

        // Stage 8: Upgrade Rainbow Rifle -> III, Gold Digger -> V, DBSG -> III
        // In Speedrun mode: NEVER run back and forth across the map just to upgrade secondary weapons;
        // only upgrade opportunistically when already near Ferris Wheel (<= 18m), during pre-round rest,
        // or at R36+ pre-booth prep!
        final int secondaryUltSlot = findNextSecondaryUltimateSlot(bot, handle.isSupportHealer(), round);
        if (secondaryUltSlot >= 0) {
            final Location ferrisUltStand = new Location(bot.getWorld(), 21.5, 71.0, 30.5);
            final boolean speedrunSkipUltDetour = speedrunMode
                    && bot.getLocation().distance(ferrisUltStand) > 18.0
                    && !isPreRoundRest(view)
                    && round < 36;
            if (!speedrunSkipUltDetour) {
                if (gold >= 1_500L) {
                    final ComponentDefinition ult = findComponent(view,
                            ComponentType.ULTIMATE_MACHINE, "real_ultimate_ferris");
                    if (ult != null) {
                        if (threat != null && handle.has(CompanionAbility.SHOOT)) {
                            aimAndShoot(handle, bot, gp, view, threat, now);
                        }
                        announceStage(handle, bot, gp, view, now,
                                handle.isSupportHealer() ? "奶妈位：强化武器" : "强化彩虹步枪/黄金矿枪");
                        return approachStandAndUse(handle, bot, view,
                                ferrisUltStand, ult, "ultimate secondary", now, secondaryUltSlot);
                    }
                }
                if (!speedrunMode) {
                    return false;
                }
            }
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
                    return approachAndBuyPerk(handle, bot, gp, view, vending, PerkType.EXTRA_HEALTH, null, now);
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
            // Support Healers NEVER buy ULTIMATE perk — they keep Quick Revive + Extra Health!
            final boolean ultEnabled = !handle.isSupportHealer()
                    && view.session().getGameplayOptions().ultimatePerk();
            final ComponentDefinition vending = findComponent(view,
                    ComponentType.PERK_VENDING, "real_perk_vending_bumper");
            if (vending != null) {
                if (!ultEnabled && !gp.hasPerk(PerkType.QUICK_REVIVE) && gp.getPerks().size() < GamePlayer.MAX_PERKS
                        && gold >= PerkType.QUICK_REVIVE.getBaseCost()) {
                    announceStage(handle, bot, gp, view, now, "碰碰车：购买快速复活");
                    return approachAndBuyPerk(handle, bot, gp, view, vending, PerkType.QUICK_REVIVE, null, now);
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
                    final PerkType replaceForEndgame = (nextEndgamePerk == PerkType.ULTIMATE
                            && ultTier == 0 && gp.getPerks().size() >= GamePlayer.MAX_PERKS)
                            ? (gp.hasPerk(PerkType.QUICK_REVIVE) ? PerkType.QUICK_REVIVE
                            : (gp.hasPerk(PerkType.SPEED) ? PerkType.SPEED : null))
                            : null;
                    if (nextEndgamePerk == PerkType.ULTIMATE && ultTier == 0
                            && gp.getPerks().size() >= GamePlayer.MAX_PERKS && replaceForEndgame == null) {
                        return false;
                    }
                    if (threat != null && handle.has(CompanionAbility.SHOOT)) {
                        aimAndShoot(handle, bot, gp, view, threat, now);
                    }
                    announceStage(handle, bot, gp, view, now,
                            nextEndgamePerk == PerkType.ULTIMATE
                                    ? "碰碰车：升级终极增益 (" + (ultTier + 1) + "/5)"
                                    : "碰碰车：升级额外生命 (" + (extraHealthTier + 1) + "/10)");
                    return approachAndBuyPerk(handle, bot, gp, view, vending, nextEndgamePerk, replaceForEndgame, now);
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
        return CompanionWeaponInventory.findUrgentRefillSlot(actions, bot, gp);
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
        // R72+ (EZ) / R102+ (Normal/RIP): no more ammo refills — free patrol cleanup to finish!
        if (isPostWorldEnderRound(view, round)) {
            return false;
        }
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
        final Location standPos = new Location(bot.getWorld(), REFILL_STAND_X, REFILL_STAND_Y, REFILL_STAND_Z);
        if (isDestinationBlockedByBlob(standPos, view)) {
            return false;
        }
        final double distToStation = bot.getLocation().distance(standPos);
        recordGrandmasterRefillActivity(handle, now);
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
     * Trainee (LOW) empty-ammo refill: once ALL owned firearms are completely dry (0% ammo),
     * the Trainee walks/sprints to the Park Entrance ammo refill station to buy ammo (favoring
     * Flamethrower first if owned).
     */
    private int findTraineeEmptyRefillSlot(final Player bot, final GamePlayer gp) {
        if (bot == null || gp == null) {
            return -1;
        }
        boolean hasFirearm = false;
        int flameEmptySlot = -1;
        int firstEmptySlot = -1;
        for (int slot = 1; slot <= 3; slot++) {
            final WeaponType weapon = actions.weaponOf(bot.getInventory().getItem(slot));
            if (weapon == null || !weapon.isFirearm()) {
                continue;
            }
            hasFirearm = true;
            final WeaponState state = gp.getWeapon(weapon);
            if (state == null || CompanionWeaponInventory.totalAmmoRatio(weapon, state) > 0.0) {
                // Still has at least one gun with ammo remaining -> not completely dry yet
                return -1;
            }
            if (weapon.getFamily() == WeaponFamily.FLAMETHROWER && flameEmptySlot < 0) {
                flameEmptySlot = slot;
            }
            if (firstEmptySlot < 0) {
                firstEmptySlot = slot;
            }
        }
        if (!hasFirearm) {
            return -1;
        }
        return flameEmptySlot >= 0 ? flameEmptySlot : firstEmptySlot;
    }

    private boolean tryLowEmptyAmmoRefill(final CompanionHandle handle, final Player bot,
                                          final GamePlayer gp, final GameView view, final long now,
                                          final LivingEntity threat) {
        final int round = view == null ? 0 : view.round();
        if (isPostWorldEnderRound(view, round)) {
            return false;
        }
        final long refillCost = ammoRefillCost(round);
        if (now < handle.nextRefillAtMillis() || gp.getGold() < refillCost) {
            return false;
        }
        if (isOwnLuckyChestBusy(bot, view, now)) {
            return false;
        }
        if (findTraineeEmptyRefillSlot(bot, gp) < 0) {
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
        final Location standPos = new Location(bot.getWorld(), REFILL_STAND_X, REFILL_STAND_Y, REFILL_STAND_Z);
        if (isDestinationBlockedByBlob(standPos, view)) {
            return false;
        }
        final double distToStation = bot.getLocation().distance(standPos);
        if (distToStation > 3.6) {
            if (hasAnyThreatWithinEdge(bot, view, 3.0)) {
                return false;
            }
            setBotSneaking(bot, false);
            navigator.moveToward(bot, standPos, 1.0, movementSpeed(handle, now), 1,
                    handle.randomSprintJumpActive(now), CompanionNavigator.NavPriority.OBJECTIVE);
            handle.setLastAction("low empty refill");
            return true;
        }
        faceTarget(bot, blockCenter(bot, station.trigger()));
        boolean refilledAny = false;
        for (int tries = 0; tries < 3; tries++) {
            int slot = -1;
            int firstEmpty = -1;
            for (int s = 1; s <= 3; s++) {
                final WeaponType w = actions.weaponOf(bot.getInventory().getItem(s));
                if (w == null || !w.isFirearm()) {
                    continue;
                }
                final WeaponState st = gp.getWeapon(w);
                if (st != null && CompanionWeaponInventory.totalAmmoRatio(w, st) <= 0.0) {
                    if (w.getFamily() == WeaponFamily.FLAMETHROWER) {
                        slot = s;
                        break;
                    }
                    if (firstEmpty < 0) {
                        firstEmpty = s;
                    }
                }
            }
            if (slot < 0) {
                slot = firstEmpty;
            }
            if (slot < 0 || gp.getGold() < refillCost) {
                break;
            }
            final long goldBefore = gp.getGold();
            selectHotbarSync(bot, slot);
            actions.useComponent(bot, station.id());
            if (gp.getGold() < goldBefore) {
                refilledAny = true;
            } else {
                break;
            }
        }
        ServerPlayerInput.syncEquipment(bot);
        navigator.brake(bot);
        handle.setNextRefillAtMillis(now + (refilledAny ? 2_000L : 800L));
        handle.setLastAction("low ammo refill");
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
            boolean teammateHurt = false;
            for (final Player ally : view.onlinePlayers()) {
                if (ally == null || !ally.isOnline() || ally.getUniqueId().equals(bot.getUniqueId())
                        || !ally.getWorld().equals(bot.getWorld())) {
                    continue;
                }
                final GamePlayer allyGp = view.player(ally.getUniqueId());
                if (allyGp != null && !allyGp.isDowned() && !allyGp.isDead()
                        && ally.getLocation().distanceSquared(bot.getLocation()) <= 8.0 * 8.0) {
                    final double allyRatio = ally.getHealth() / Math.max(1.0, ally.getMaxHealth());
                    if (allyRatio <= 0.72) {
                        teammateHurt = true;
                        break;
                    }
                }
            }
            if (hpRatio <= 0.60 || teammateHurt) {
                actions.useSkill(bot, "heal");
            }
            return;
        }
        if (equipped != SkillType.LIGHTNING_ROD || holdFireForSaveOne || navigator.isSprintJumping(bot)) {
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

            // NEVER waste economy by using Lightning Rod on Slime/Magma Blobs during Eco / Mega Eco
            // rounds (R10-R39, R43, R47, R52, R56, R57) unless true near-death emergency (HP <= 35%).
            // In R40+ non-eco late-game rounds (e.g. R67), blast Blobs freely with Lightning Rod!
            if (hpRatio > 0.35 && isExplicitEcoRound(view.round())) {
                boolean hitsBlob = false;
                for (final LivingEntity hit : hitSet) {
                    if (isProtectedBlob(hit, view, instaKill) || isCubeBlob(hit)) {
                        hitsBlob = true;
                        break;
                    }
                }
                if (hitsBlob) {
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

    // ------------------------------------------------------------ Humanized Perception

    /**
     * Humanized target selection: requires line of sight AND either inside the
     * tier's FOV cone OR within close hearing radius (5.5 blocks). Never targets
     * protected Blobs (growing Blobs, or any economy Blob during Insta-Kill) and
     * skips zombies whose central shot line passes right through a protected Blob!
     */
    private LivingEntity selectPerceivedTarget(final CompanionHandle handle, final Player bot,
                                               final GameView view, final boolean instaKill) {
        final boolean boothRestricted = view != null && isBoothDefenseRound(view.round());
        final double halfFovCos = Math.cos(Math.toRadians(fovDegrees(handle.tier(), boothRestricted) * 0.5));
        final Vector lookDir = bot.getLocation().getDirection().setY(0);
        if (lookDir.lengthSquared() > 0.0001) {
            lookDir.normalize();
        }
        final boolean isTrainee = handle.tier() == CompanionTier.LOW;
        final boolean isHighOrExtreme = handle.tier() == CompanionTier.EXTREME
                || handle.tier() == CompanionTier.HIGH;
        final boolean protectBlobs = respectsBlobFarming(handle, view.round());
        final long now = System.currentTimeMillis();
        final boolean speedrunLastWaveVision = speedrunMode
                && handle.tier() == CompanionTier.EXTREME
                && (allRemainingSpawnedSinceMillis > 0L || view.remainingZombies() <= 6)
                && handle.lastSawTargetAtMillis() > 0L
                && (now - handle.lastSawTargetAtMillis()) >= 5_000L;
        final List<LivingEntity> candidates = view.liveZombies().stream()
                .filter(e -> e != null && e.isValid() && !e.isDead()
                        && e.getWorld().equals(bot.getWorld()))
                .filter(e -> e.getLocation().distanceSquared(bot.getLocation()) <= 40.0 * 40.0)
                .filter(e -> bot.hasLineOfSight(e)
                        || (isHighOrExtreme && isCubeBlob(e)
                        && CompanionShotSimulator.findBestAimPoint(bot, e, 32.0, 0.35, false) != null))
                .filter(e -> speedrunLastWaveVision || isWithinPerception(handle, bot, lookDir, halfFovCos, e, now))
                .filter(e -> !protectBlobs || !shouldHoldFireForBlob(e, bot, view, instaKill))
                .filter(e -> !protectBlobs || !isShotBlockedByProtectedBlob(bot,
                        e.getLocation().add(0.0, e.getHeight() * 0.55, 0.0), e, view, instaKill, 1.2))
                .toList();
        if (candidates.isEmpty()) {
            return null;
        }
        LivingEntity best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (final LivingEntity mob : candidates) {
            final double dist = bot.getLocation().distance(mob.getLocation());
            if (isTrainee) {
                // Trainee (LOW) simply shoots whichever visible mob is closest (no Giant/ranged priority or squad split-fire!)
                final double score = -dist;
                if (score > bestScore) {
                    bestScore = score;
                    best = mob;
                }
                continue;
            }
            double score = 30.0 - dist;
            if (mob.getType() == EntityType.GIANT) {
                score += 22.0;
            } else if (isRangedMob(mob) && dist <= 22.0) {
                score += 12.0; // Prioritize skeletons / blazes / ghasts shooting from afar
            } else if (dist < 5.5) {
                score += 18.0;
            }
            if (isHighOrExtreme && dist >= 6.0 && mob.getType() != EntityType.GIANT) {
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
     * Filters threats passed to AutoDodge so bots NEVER dodge unseen mobs behind their FOV,
     * unless they heard footsteps/mob sounds (EXTREME 100%, HIGH 70%) or just took damage (100%).
     */
    private List<LivingEntity> perceivedNearbyThreats(final CompanionHandle handle, final Player bot,
                                                      final GameView view, final double radius,
                                                      final long now) {
        final List<LivingEntity> raw = nearbyThreats(bot, view, radius);
        if (raw.isEmpty()) {
            return raw;
        }
        final boolean boothRestricted = view != null && isBoothDefenseRound(view.round());
        final double halfFovCos = Math.cos(Math.toRadians(fovDegrees(handle.tier(), boothRestricted) * 0.5));
        final Vector lookDir = bot.getLocation().getDirection().setY(0);
        if (lookDir.lengthSquared() > 0.0001) {
            lookDir.normalize();
        }
        final List<LivingEntity> out = new java.util.ArrayList<>(raw.size());
        for (final LivingEntity mob : raw) {
            if (isWithinPerception(handle, bot, lookDir, halfFovCos, mob, now)) {
                out.add(mob);
            }
        }
        return out;
    }

    private boolean canHearBehindMob(final CompanionHandle handle, final Player bot,
                                     final LivingEntity mob, final long now) {
        if (handle == null || bot == null || mob == null) {
            return false;
        }
        if (handle.tier() == CompanionTier.EXTREME) {
            return true; // Grandmaster 100% hears footsteps / mob sounds within HEARING_RADIUS
        }
        if (handle.tier() == CompanionTier.HIGH) {
            // Elite weakened sound localization: 70% trigger probability per mob (cached 3s to prevent tick spam)
            final String key = bot.getUniqueId().toString() + ":" + mob.getUniqueId();
            final BehindSoundRoll existing = behindSoundRolls.get(key);
            if (existing != null && now <= existing.untilMillis()) {
                return existing.heard();
            }
            final boolean heard = ThreadLocalRandom.current().nextDouble() < 0.70;
            behindSoundRolls.put(key, new BehindSoundRoll(heard, now + 3_000L));
            return heard;
        }
        return false; // MID / LOW have no behind-FOV sound localization
    }

    private boolean isWithinPerception(final CompanionHandle handle, final Player bot,
                                       final Vector lookDir, final double halfFovCos,
                                       final LivingEntity mob, final long now) {
        if (isRecentAttacker(bot, mob, now)) {
            return true; // 100% aware of any attacker that just damaged us!
        }
        final double distSq = mob.getLocation().distanceSquared(bot.getLocation());
        if (distSq <= 1.6 * 1.6) {
            return true; // Physical body-bump contact
        }
        final Vector toMob = mob.getLocation().toVector()
                .subtract(bot.getLocation().toVector()).setY(0);
        if (toMob.lengthSquared() < 0.0001) {
            return true;
        }
        toMob.normalize();
        if (lookDir.dot(toMob) >= halfFovCos) {
            return true; // Inside forward camera FOV cone
        }
        // Behind FOV: only perceived if within hearing range AND bot's tier hears mob footsteps/sounds
        return distSq <= HEARING_RADIUS * HEARING_RADIUS && canHearBehindMob(handle, bot, mob, now);
    }

    private double fovDegrees(final CompanionTier tier) {
        return fovDegrees(tier, false);
    }

    private double fovDegrees(final CompanionTier tier, final boolean boothRestricted) {
        if (boothRestricted) {
            return switch (tier) {
                case LOW -> 85.0;
                case MID -> 95.0;
                case HIGH -> 105.0;
                case EXTREME -> 110.0;
            };
        }
        return switch (tier) {
            case LOW -> 85.0;
            case MID -> 105.0;
            case HIGH -> 125.0;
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
                } else if (living.getLocation().distanceSquared(bot.getLocation()) <= 36.0 * 36.0
                        && (bot.hasLineOfSight(living)
                        || (isCubeBlob(living)
                        && CompanionShotSimulator.findBestAimPoint(bot, living, 32.0, 0.35, false) != null))) {
                    // Already shootable (just outside current FOV or protruding from a wall) -> turn toward it immediately!
                    final Location lookAt = isCubeBlob(living)
                            ? CompanionShotSimulator.findBestAimPoint(bot, living, 32.0, 0.35, false)
                            : living.getEyeLocation();
                    faceTarget(bot, lookAt != null ? lookAt : living.getEyeLocation());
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
        final long commitMs;
        if (isCubeBlob(straggler)) {
            // Slime / Magma Blobs can wedge half-inside walls/shops: rotate across multiple standable
            // firing angles & distances every 2.5s so bots actively probe for an unobstructed shot angle!
            goal = pickBlobProbePosition(handle.slot(), bot, straggler, now);
            commitMs = 2_500L;
        } else if (windowTrigger != null) {
            goal = windowTrigger;
            commitMs = HUNT_COMMIT_MILLIS;
        } else if (useFlank) {
            goal = flankPosition(handle.slot(), bot.getLocation(), straggler.getLocation(), 5.0);
            commitMs = HUNT_COMMIT_MILLIS;
        } else {
            goal = straggler.getLocation();
            commitMs = HUNT_COMMIT_MILLIS;
        }
        handle.commitHuntGoal(goal, straggler.getUniqueId(), now + commitMs);
        navigator.moveToward(bot, goal, (windowTrigger != null && !isCubeBlob(straggler)) ? 2.0 : 2.2,
                speed, goalRange);
        return true;
    }

    /**
     * Picks a standable firing-angle probe position around a potentially wall-wedged Slime/Magma Blob,
     * cycling through 8 angles &amp; multiple distances over time so bots never stall staring at one wall.
     */
    private Location pickBlobProbePosition(final int slot, final Player bot,
                                           final LivingEntity blob, final long now) {
        final Location blobLoc = blob.getLocation();
        final Location botLoc = bot.getLocation();
        final int phase = (int) ((now / 2_500L) + slot * 3L);
        final double[] radii = {3.2, 5.2, 7.5};
        final double radius = radii[Math.floorMod(phase / 4, radii.length)];
        for (int attempt = 0; attempt < 8; attempt++) {
            final double angle = Math.toRadians(((phase + attempt) % 8) * 45.0);
            final double cx = blobLoc.getX() + Math.cos(angle) * radius;
            final double cz = blobLoc.getZ() + Math.sin(angle) * radius;
            final Location cand = new Location(blobLoc.getWorld(), cx, Math.floor(botLoc.getY()), cz);
            if (cand.distanceSquared(botLoc) < 2.2 * 2.2) {
                continue; // Pick a genuinely different spot from where we're currently stuck
            }
            if (CompanionPathfinder.canStandAt(blobLoc.getWorld(),
                    cand.getBlockX(), cand.getBlockY(), cand.getBlockZ(), java.util.Set.of())) {
                return cand;
            }
        }
        return flankPosition(slot, botLoc, blobLoc, 4.5);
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
        return approachDoorStand(handle, bot, view, doorId, doorStandOverride(bot, doorId), false);
    }

    private boolean approachAndOpenDoorSprintJump(final CompanionHandle handle, final Player bot,
                                                  final GameView view, final String doorId) {
        return approachDoorStand(handle, bot, view, doorId, doorStandOverride(bot, doorId), true);
    }

    private Location doorStandOverride(final Player bot, final String doorId) {
        return switch (doorId) {
            case DOOR_ROLLER_COASTER -> new Location(bot.getWorld(), -11.5, 71.0, 21.5);
            case DOOR_FERRIS_WHEEL -> new Location(bot.getWorld(), 10.5, 71.0, 21.5);
            case DOOR_BUMPER_CARS -> new Location(bot.getWorld(), 10.5, 71.0, 4.5);
            default -> null;
        };
    }

    private boolean approachDoorStand(final CompanionHandle handle, final Player bot,
                                      final GameView view, final String doorId,
                                      final Location standOverride) {
        return approachDoorStand(handle, bot, view, doorId, standOverride, false);
    }

    private boolean approachDoorStand(final CompanionHandle handle, final Player bot,
                                      final GameView view, final String doorId,
                                      final Location standOverride, final boolean sprintJump) {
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
            handle.setNextShopAtMillis(System.currentTimeMillis() + (sprintJump ? 400L : 1_200L));
            handle.setLastAction("open " + door.id());
            return true;
        }
        if (sprintJump) {
            navigator.clearAimLock(bot);
            navigator.moveTowardSprintJump(bot, target, 0.85, movementSpeed(handle.tier()),
                    standOverride != null ? 0 : 1);
        } else {
            navigator.moveToward(bot, target, 0.85, movementSpeed(handle.tier()), standOverride != null ? 0 : 1,
                    CompanionNavigator.NavPriority.OBJECTIVE);
        }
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
        final double distStand = bot.getLocation().distance(standPos);
        if (distStand > 2.8) {
            final boolean shopJump = (handle.tier() == CompanionTier.EXTREME || handle.tier() == CompanionTier.HIGH)
                    ? (distStand > 10.0)
                    : handle.randomSprintJumpActive(now);
            navigator.moveToward(bot, standPos, 0.8, movementSpeed(handle, now), 0,
                    shopJump, CompanionNavigator.NavPriority.OBJECTIVE);
            handle.setLastAction("go " + action);
            return true;
        }
        // Stay right at the machine while waiting for the brief interaction cooldown so multi-level
        // Ultimate Machine upgrades (Rainbow I->III, Gold Digger I->V) never bounce out of Ferris Wheel!
        if (now < handle.nextShopAtMillis()) {
            navigator.brake(bot);
            faceTarget(bot, blockCenter(bot, component.trigger()));
            handle.setLastAction("wait " + action);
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
        final long cooldownMs = component.type() == ComponentType.ULTIMATE_MACHINE ? 450L : 850L;
        handle.setNextShopAtMillis(now + cooldownMs);
        handle.setLastAction(action);
        return true;
    }

    /**
     * Walks to Bumper Cars Perk Vending (15.5, 71, -6.5), opens GUI, clicks the perk slot,
     * and if all 3 perk slots are full and {@code replacePerk} is specified (NEVER EXTRA_HEALTH!),
     * clicks the matching slot in PerkReplacementMenu (slots 11/13/15 in PerkType.values() order).
     */
    private boolean approachAndBuyPerk(final CompanionHandle handle, final Player bot,
                                       final GamePlayer gp, final GameView view,
                                       final ComponentDefinition vending, final PerkType perk,
                                       final PerkType replacePerk, final long now) {
        final Location standPos = new Location(bot.getWorld(), 15.5, 71.0, -6.5);
        if (isDestinationBlockedByBlob(standPos, view)) {
            return false;
        }
        final double distPerk = bot.getLocation().distance(standPos);
        if (distPerk > 2.8) {
            final boolean perkJump = (handle.tier() == CompanionTier.EXTREME || handle.tier() == CompanionTier.HIGH)
                    ? (distPerk > 10.0)
                    : handle.randomSprintJumpActive(now);
            navigator.moveToward(bot, standPos, 0.8, movementSpeed(handle, now), 0,
                    perkJump, CompanionNavigator.NavPriority.OBJECTIVE);
            handle.setLastAction("go perk " + perk.getId());
            return true;
        }
        // If already standing at the Perk Vending during the brief multi-tier cooldown,
        // hold position in place until all affordable perk tiers finish upgrading (no center yo-yo)!
        if (now < handle.nextShopAtMillis()) {
            navigator.brake(bot);
            handle.setLastAction("wait perk " + perk.getId());
            return true;
        }
        // Never waste gold replacing Extra Health!
        final PerkType safeReplace = replacePerk == PerkType.EXTRA_HEALTH ? null : replacePerk;
        int replaceSlot = -1;
        if (safeReplace != null && gp != null && gp.getPerks().size() >= GamePlayer.MAX_PERKS
                && gp.hasPerk(safeReplace)) {
            int idx = 0;
            for (final PerkType p : PerkType.values()) {
                if (gp.hasPerk(p)) {
                    if (p == safeReplace) {
                        replaceSlot = 11 + idx * 2;
                        break;
                    }
                    idx++;
                }
            }
        }
        faceTarget(bot, blockCenter(bot, vending.trigger()));
        actions.useComponent(bot, vending.id());
        final int rawSlot = switch (perk) {
            case SPEED -> 11;
            case FROZEN_BULLETS -> 12;
            case QUICK_FIRE -> 13;
            case QUICK_REVIVE -> 14;
            case EXTRA_HEALTH -> 15;
            case ULTIMATE -> 4;
            default -> -1;
        };
        if (rawSlot >= 0) {
            final InventoryView invView = bot.getOpenInventory();
            if (invView != null && invView.getTopInventory().getSize() >= 27) {
                final InventoryClickEvent click = new InventoryClickEvent(
                        invView, InventoryType.SlotType.CONTAINER, rawSlot,
                        ClickType.LEFT, InventoryAction.PICKUP_ALL);
                Bukkit.getPluginManager().callEvent(click);
                if (replaceSlot >= 0) {
                    final InventoryView replaceView = bot.getOpenInventory();
                    if (replaceView != null && replaceView.getTopInventory().getSize() >= 27) {
                        final InventoryClickEvent replaceClick = new InventoryClickEvent(
                                replaceView, InventoryType.SlotType.CONTAINER, replaceSlot,
                                ClickType.LEFT, InventoryAction.PICKUP_ALL);
                        Bukkit.getPluginManager().callEvent(replaceClick);
                    }
                }
                bot.closeInventory();
            }
        }
        ServerPlayerInput.syncEquipment(bot);
        navigator.brake(bot);
        handle.setNextShopAtMillis(now + 450L);
        handle.setLastAction("buy perk " + perk.getId());
        return true;
    }

    private int findNextSecondaryUltimateSlot(final Player bot, final boolean supportHealer, final int round) {
        return CompanionWeaponInventory.findNextSecondaryUltimateSlot(actions, bot, supportHealer, round);
    }

    private int findUnmaxedFamilySlot(final Player bot, final WeaponFamily family) {
        return CompanionWeaponInventory.findUnmaxedFamilySlot(actions, bot, family);
    }

    private boolean approachAndUse(final CompanionHandle handle, final Player bot,
                                   final ComponentDefinition component, final String action,
                                   final long now) {
        if (now < handle.nextShopAtMillis()) {
            return false;
        }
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
        return CompanionWeaponInventory.hasGraduatedLoadout(actions, bot, gp);
    }

    private boolean ownsAnyChestWeapon(final Player bot) {
        return CompanionWeaponInventory.ownsAnyChestWeapon(actions, bot);
    }

    private boolean ownsFamily(final Player bot, final WeaponFamily family) {
        return CompanionWeaponInventory.ownsFamily(actions, bot, family);
    }

    // ------------------------------------------------------------ Smart Lucky Chest Claim & Ownership

    private void tryOpenLuckyChest(final CompanionHandle handle, final Player bot,
                                   final GamePlayer gp, final ComponentDefinition chest,
                                   final long now, final boolean shoppingSpree, final String actionName) {
        final long goldBefore = gp.getGold();
        swingAndFace(bot, luckyChestCenter(bot.getWorld(), chest));
        actions.useComponent(bot, chest.id());
        ServerPlayerInput.syncEquipment(bot);
        navigator.brake(bot);
        handle.setNextShopAtMillis(now + (shoppingSpree ? 350L : 1_100L));
        handle.setLastAction(actionName);
        luckyChest.releaseChestApproachReservation(chest.id(), bot.getUniqueId());
        if (gp.getGold() < goldBefore) {
            luckyChest.recordOpenedLock(chest.id(), bot, now, shoppingSpree);
            if (!shoppingSpree) {
                handle.markChestRollAttempted();
            }
        }
    }

    private boolean tryReserveChestApproach(final String chestId, final Player bot,
                                            final double distSq, final long now) {
        return luckyChest.tryReserveChestApproach(chestId, bot, distSq, now);
    }

    private void releaseChestApproachReservation(final String chestId, final UUID botId) {
        luckyChest.releaseChestApproachReservation(chestId, botId);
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

    private ChestState inspectLuckyChest(final org.bukkit.World world, final GameView view,
                                         final ComponentDefinition chest, final long now) {
        return luckyChest.inspectLuckyChest(world, view, chest, now);
    }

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
        if (!isChestOwnedBy(chestState, bot)) {
            return false;
        }
        final Location stand = luckyChestStandLocation(bot.getWorld(), chest);
        // If our own Lucky Chest roll is still rising (e.g. Shopping Spree JUST ended right after
        // our final 100G roll!), stay at the chest and wait for it to finish rising and be claimed!
        if (chestState.state() == ChestVisualState.ROLLING) {
            if (bot.getLocation().distance(stand) > 2.8) {
                navigator.moveToward(bot, stand, 0.8, movementSpeed(handle, now), 0);
            } else {
                navigator.brake(bot);
            }
            if (threat != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                aimAndShoot(handle, bot, gp, view, threat, now);
            } else {
                faceTarget(bot, luckyChestCenter(bot.getWorld(), chest));
            }
            handle.setLastAction("wait chest roll");
            return true;
        }
        if (chestState.state() != ChestVisualState.READY_TO_CLAIM) {
            return false;
        }
        // Score this revealed roll once to update Lucky Chest desire (shit=-25, dup=-15, first Zapper=+25, etc.)
        updateChestDesireOnReveal(handle, bot, gp, chest.id(), chestState.label());
        final int targetSlot = CompanionLuckyChestHelper.resolveClaimTargetSlot(
                actions, bot, gp, view, chestState.label(), handle.isSupportHealer(),
                handle.tier() == CompanionTier.LOW);
        final boolean spreeNow = view.session() != null
                && view.session().isPowerUpActive(PowerUpType.SHOPPING_SPREE, now);
        if (targetSlot < 0) {
            // Unwanted reward (Flamethrower / Puncher / unneeded Heal):
            // ONLY Shift+Right-Click discard during Shopping Spree (when standing beside the chest
            // rapid-rolling). Outside Shopping Spree, simply ignore unwanted rolls and let them
            // expire naturally instead of wasting time running back to discard!
            final io.github.zombiesaa.core.session.GameplayOption discardOpt =
                    io.github.zombiesaa.core.session.GameplayOption.byId("lucky_chest_sneak_discard");
            final boolean canSneakDiscard = spreeNow
                    && discardOpt != null
                    && view.session() != null
                    && view.session().getGameplayOptions().isEnabled(discardOpt);
            if (!canSneakDiscard) {
                return false;
            }
            if (bot.getLocation().distance(stand) > 2.8) {
                if (spreeNow || handle.tier() == CompanionTier.EXTREME) {
                    navigator.clearAimLock(bot);
                    navigator.moveTowardSprintJump(bot, stand, 0.8, movementSpeed(handle, now), 0);
                } else {
                    navigator.moveToward(bot, stand, 0.8, movementSpeed(handle, now), 0);
                }
                handle.setLastAction("go discard chest");
                return true;
            }
            if (now < handle.nextShopAtMillis()) {
                navigator.brake(bot);
                handle.setLastAction("wait discard chest");
                return true;
            }
            setBotSneaking(bot, true);
            try {
                swingAndFace(bot, luckyChestCenter(bot.getWorld(), chest));
                actions.useComponent(bot, chest.id());
            } finally {
                setBotSneaking(bot, false);
            }
            ServerPlayerInput.syncEquipment(bot);
            navigator.brake(bot);
            if (!spreeNow) {
                releaseChestApproachReservation(chest.id(), bot.getUniqueId());
            }
            handle.setNextShopAtMillis(now + (spreeNow ? 300L : 800L));
            handle.setLastAction("discard chest reward");
            return true;
        }
        if (bot.getLocation().distance(stand) > 2.8) {
            if (spreeNow || handle.tier() == CompanionTier.EXTREME) {
                navigator.clearAimLock(bot);
                navigator.moveTowardSprintJump(bot, stand, 0.8, movementSpeed(handle, now), 0);
            } else {
                navigator.moveToward(bot, stand, 0.8, movementSpeed(handle, now), 0);
                if (threat != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                    aimAndShoot(handle, bot, gp, view, threat, now);
                }
            }
            handle.setLastAction("claim chest reward");
            return true;
        }
        selectHotbarSync(bot, targetSlot);
        swingAndFace(bot, luckyChestCenter(bot.getWorld(), chest));
        actions.useComponent(bot, chest.id());
        ServerPlayerInput.syncEquipment(bot);
        navigator.brake(bot);
        if (!spreeNow) {
            releaseChestApproachReservation(chest.id(), bot.getUniqueId());
        }
        handle.setNextShopAtMillis(now + (spreeNow ? 350L : 1_200L));
        handle.setLastAction("claimed reward");
        return true;
    }

    /**
     * Updates the bot's Lucky Chest desire (0..100, starts at 80) once per revealed roll:
     * <ul>
     *   <li>First Zapper: +30</li>
     *   <li>First Rainbow Rifle: +15</li>
     *   <li>First desired role skill (Lightning Rod for DPS / Heal for Healer): +15</li>
     *   <li>First Gold Digger / Double Barrel Shotgun: +8</li>
     *   <li>Off-role skill (Heal for DPS / Lightning Rod for Healer): -5</li>
     *   <li>Duplicate owned weapon or skill: -15</li>
     *   <li>Garbage (Flamethrower / The Puncher / starter Rifle/Shotgun): -20</li>
     * </ul>
     */
    private void updateChestDesireOnReveal(final CompanionHandle handle, final Player bot,
                                           final GamePlayer gp, final String chestId,
                                           final String claimLabel) {
        if (claimLabel == null || claimLabel.isBlank()) {
            return;
        }
        final String key = chestId + ":" + claimLabel + ":" + (System.currentTimeMillis() / 4_000L);
        if (!handle.markChestRevealScored(key)) {
            return;
        }
        final String lower = claimLabel.toLowerCase(Locale.ROOT);
        final int rank = rewardRankFromLabel(lower);
        final WeaponFamily family = rewardFamilyFromLabel(lower);
        final int delta;
        if (rank < 0 || family == WeaponFamily.SHOTGUN || family == WeaponFamily.RIFLE) {
            delta = -20; // Shit roll (Flamethrower / Puncher / basic wall gun)
        } else if (family == null) {
            final boolean isLightning = lower.contains("电击棒") || lower.contains("闪电棒")
                    || lower.contains("lightning");
            final SkillType rolledSkill = isLightning ? SkillType.LIGHTNING_ROD : SkillType.HEAL;
            final SkillType wantedSkill = handle.isSupportHealer()
                    ? SkillType.HEAL : SkillType.LIGHTNING_ROD;
            if (gp != null && gp.getSkill() == rolledSkill) {
                delta = -15; // Duplicate skill
            } else if (rolledSkill == wantedSkill) {
                delta = 15;  // Desired role skill!
            } else {
                delta = -5;  // Off-role skill
            }
        } else if (ownsFamily(bot, family)) {
            delta = -15; // Duplicate weapon
        } else if (family == WeaponFamily.ZAPPER) {
            delta = 30;  // First Zapper!
        } else if (family == WeaponFamily.RAINBOW_RIFLE) {
            delta = 15;  // First Rainbow Rifle
        } else {
            delta = 8;   // First Gold Digger / Double Barrel Shotgun
        }
        handle.adjustChestDesire(delta);
    }

    private void selectWorstReplaceableSlot(final Player bot) {
        CompanionWeaponInventory.selectWorstReplaceableSlot(actions, bot);
    }

    /**
     * Minecraft vanilla player movement speeds (base attribute {@code generic.movement_speed = 0.1}):
     * Walk = 4.317 m/s (0.21585 b/t), Sprint = 5.612 m/s (0.2806 b/t), Sprint-Jump = 7.127 m/s.
     * All tiers share vanilla player physics rather than artificial slow-walk handicaps;
     * EXTREME &amp; HIGH sprint &amp; sprint-jump deliberately at optimal moments, while MID &amp; LOW
     * mix flat walking/sprinting and random sprint-jumping unpredictably.
     */
    private double movementSpeed(final CompanionTier tier) {
        return VANILLA_SPRINT_SPEED;
    }

    private double movementSpeed(final CompanionHandle handle, final long now) {
        if (handle == null) {
            return VANILLA_SPRINT_SPEED;
        }
        if (handle.tier() == CompanionTier.MID || handle.tier() == CompanionTier.LOW) {
            return handle.randomWalkOnlyActive(now) ? VANILLA_WALK_SPEED : VANILLA_SPRINT_SPEED;
        }
        return VANILLA_SPRINT_SPEED;
    }

    /** Tracks armor/shotgun purchases by players and other bots so Trainee (LOW) bots can mimic them. */
    private void observeSquadPurchasesForTraineeMimic(final GameView view, final long now) {
        if (view == null) {
            return;
        }
        for (final GamePlayer member : view.players()) {
            if (member == null) {
                continue;
            }
            final UUID uid = member.getUuid();
            final ArmorTier tier = member.getArmorTier();
            final int order = tier == null ? 0 : tier.getOrder();
            final Integer prev = observedArmorOrderByPlayer.put(uid, order);
            if (prev != null && order > prev) {
                recentArmorPurchaseAtMillis = now;
                recentArmorBuyerUuid = uid;
            }
            final Player online = Bukkit.getPlayer(uid);
            if (online != null && online.isOnline()) {
                if (ownsFamily(online, WeaponFamily.SHOTGUN)) {
                    if (observedShotgunOwners.add(uid) && view.round() >= 1) {
                        recentShotgunPurchaseAtMillis = now;
                        recentShotgunBuyerUuid = uid;
                    }
                }
                if (ownsFamily(online, WeaponFamily.ZAPPER)) {
                    if (observedZapperOwners.add(uid) && view.round() >= 1) {
                        recentZapperPullAtMillis = now;
                        recentZapperPullerUuid = uid;
                    }
                }
                // Observe someone crouching right next to a broken window (repairing it)
                if (online.isSneaking() && view.map() != null && view.session() != null) {
                    for (final WindowDefinition w : view.map().windows()) {
                        if (view.session().getBrokenBoards(w.id()) <= 0) {
                            continue;
                        }
                        final Location trig = blockCenter(online, w.trigger());
                        if (online.getWorld().equals(trig.getWorld())
                                && online.getLocation().distanceSquared(trig) <= 2.4 * 2.4) {
                            recentWindowRepairAtMillis = now;
                            recentWindowRepairId = w.id();
                            recentWindowRepairerUuid = uid;
                            break;
                        }
                    }
                }
            }
        }
    }

    /**
     * True during the post-spawn grace window of a Giant wave ({@code elapsed >= waveAtMillis + 350ms}),
     * meaning the Giant(s) for this wave have already materialized.
     */
    private boolean hasActiveGiantWaveSpawned(final GameView view, final int round, final long now) {
        if (view == null || view.map() == null || view.session() == null || roundStartedAtMillis <= 0L) {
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
            if (elapsed >= waveAtMillis + 350L && elapsed <= waveAtMillis + GIANT_WARNING_GRACE_MILLIS) {
                return true;
            }
        }
        return false;
    }

    /**
     * Grandmaster (EXTREME) Giant warning pre-aim: assigns each EXTREME bot one of the 3
     * Giant spawn points without duplicates, equips Zapper, and pre-aims the spawn point
     * so the Giant is blasted the instant it materializes. If the Giant spawns at one of
     * the OTHER 2 points (pre-aim miss), immediately sweeps the remaining 2 points instead
     * of staring blankly at the empty spot!
     */
    private boolean tryPreAimGiantSpawnWithZapper(final CompanionHandle handle, final Player bot,
                                                  final GameView view, final int round, final long now) {
        final List<Location> spawns = collectGiantSpawnLocations(bot.getWorld(), view);
        if (spawns.isEmpty()) {
            return false;
        }
        int assignedIdx = giantPreAimAssignments.getOrDefault(bot.getUniqueId(), -1);
        if (assignedIdx < 0 || assignedIdx >= spawns.size()) {
            final Set<Integer> taken = new HashSet<>(giantPreAimAssignments.values());
            final List<Integer> candidates = new java.util.ArrayList<>();
            for (int i = 0; i < spawns.size(); i++) {
                candidates.add(i);
            }
            java.util.Collections.shuffle(candidates, ThreadLocalRandom.current());
            assignedIdx = -1;
            // Prefer an unassigned spawn point that actually has line-of-sight from the bot's position
            for (final int idx : candidates) {
                if (!taken.contains(idx) && hasBlockLineOfSight(bot.getEyeLocation(),
                        spawns.get(idx).clone().add(0.0, 3.2, 0.0))) {
                    assignedIdx = idx;
                    break;
                }
            }
            if (assignedIdx < 0) {
                for (final int idx : candidates) {
                    if (!taken.contains(idx)) {
                        assignedIdx = idx;
                        break;
                    }
                }
            }
            if (assignedIdx < 0) {
                assignedIdx = candidates.get(0);
            }
            giantPreAimAssignments.put(bot.getUniqueId(), assignedIdx);
        }

        // If the Giant wave has already spawned (or a Giant is already live) and our pre-aimed spot
        // is empty, immediately sweep the remaining 2 Giant spawn points instead of staring at thin air!
        final boolean waveSpawned = hasActiveGiantWaveSpawned(view, round, now);
        final boolean anyGiantLive = hasAnyLiveGiant(view);
        if (waveSpawned || anyGiantLive) {
            final Location currentSpot = spawns.get(assignedIdx);
            boolean giantAtCurrentSpot = false;
            int liveGiantSpotIdx = -1;
            for (final LivingEntity mob : view.liveZombies()) {
                if (mob == null || !mob.isValid() || mob.isDead() || mob.getType() != EntityType.GIANT) {
                    continue;
                }
                if (mob.getWorld().equals(currentSpot.getWorld())
                        && mob.getLocation().distanceSquared(currentSpot) <= 6.5 * 6.5) {
                    giantAtCurrentSpot = true;
                    break;
                }
                if (liveGiantSpotIdx < 0) {
                    for (int i = 0; i < spawns.size(); i++) {
                        if (i != assignedIdx && mob.getWorld().equals(spawns.get(i).getWorld())
                                && mob.getLocation().distanceSquared(spawns.get(i)) <= 8.5 * 8.5) {
                            liveGiantSpotIdx = i;
                            break;
                        }
                    }
                }
            }
            if (giantAtCurrentSpot) {
                // Giant is right at our pre-aimed spot — hand off immediately to combat so we shoot it!
                return false;
            }
            if (liveGiantSpotIdx >= 0) {
                // Pre-aim missed: Giant spawned at one of the other 2 points -> snap immediately to it!
                assignedIdx = liveGiantSpotIdx;
                giantPreAimAssignments.put(bot.getUniqueId(), assignedIdx);
            } else if (waveSpawned && spawns.size() > 1) {
                // Wave timer passed and our spot is empty -> rapidly cycle the remaining 2 spawn points every 550ms
                final int step = (int) ((now / 550L) % spawns.size());
                assignedIdx = (assignedIdx + (step == 0 ? 1 : step)) % spawns.size();
            }
        }
        Location spawnLoc = spawns.get(assignedIdx);
        Location aimPoint = spawnLoc.clone().add(0.0, 3.2, 0.0);
        if (!hasBlockLineOfSight(bot.getEyeLocation(), aimPoint)) {
            // Temporarily occluded (e.g. after dodging an interrupting mob): aim at a visible fallback
            // WITHOUT overwriting `giantPreAimAssignments` so we immediately re-correct back to our
            // originally chosen pre-aim point as soon as line-of-sight clears!
            int visibleFallback = -1;
            for (int i = 0; i < spawns.size(); i++) {
                if (i != assignedIdx && hasBlockLineOfSight(bot.getEyeLocation(),
                        spawns.get(i).clone().add(0.0, 3.2, 0.0))) {
                    visibleFallback = i;
                    break;
                }
            }
            if (visibleFallback < 0) {
                // Currently behind a wall/stall with no LOS to any Giant spawn point: step toward
                // GIANT_SAFE_ANCHOR (-4.5, 71, 24.5) which has clear sightlines to all 3 Giant spawns!
                final Location safeAnchor = new Location(bot.getWorld(),
                        GIANT_SAFE_ANCHOR_X, GIANT_SAFE_ANCHOR_Y, GIANT_SAFE_ANCHOR_Z);
                if (bot.getLocation().distance(safeAnchor) > 1.5) {
                    navigator.moveToward(bot, safeAnchor, 1.2, movementSpeed(handle.tier()), 1,
                            CompanionNavigator.NavPriority.COMBAT);
                    return true;
                }
                return false;
            }
            spawnLoc = spawns.get(visibleFallback);
            aimPoint = spawnLoc.clone().add(0.0, 3.2, 0.0);
        }
        // Switch hotbar to Zapper (highest-priority burst weapon against Giant spawn!)
        for (int slot = 1; slot <= 3; slot++) {
            final WeaponType w = actions.weaponOf(bot.getInventory().getItem(slot));
            if (w != null && w.getFamily() == WeaponFamily.ZAPPER) {
                selectHotbarSync(bot, slot);
                break;
            }
        }
        navigator.brake(bot);
        final Location dir = aimPoint.clone().subtract(bot.getEyeLocation());
        if (dir.lengthSquared() > 0.01) {
            dir.setDirection(dir.toVector());
            smoothLookToward(bot, dir.getYaw(), clampPitch(dir.getPitch()),
                    48.0f, 36.0f, 4.0f, 400L);
        }
        return true;
    }

    private static boolean hasBlockLineOfSight(final Location eye, final Location target) {
        if (eye == null || target == null || eye.getWorld() == null
                || !eye.getWorld().equals(target.getWorld())) {
            return false;
        }
        final Vector delta = target.toVector().subtract(eye.toVector());
        final double dist = delta.length();
        if (dist < 1.0) {
            return true;
        }
        final org.bukkit.util.RayTraceResult hit = eye.getWorld().rayTraceBlocks(
                eye, delta.normalize(), Math.max(0.5, dist - 0.85),
                org.bukkit.FluidCollisionMode.NEVER, true);
        return hit == null;
    }

    private List<Location> collectGiantSpawnLocations(final org.bukkit.World world, final GameView view) {
        final List<Location> out = new java.util.ArrayList<>(3);
        if (world == null) {
            return out;
        }
        final List<io.github.zombiesaa.map.SpawnPos> configured = view != null && view.map() != null
                ? view.map().giantSpawnPoints() : List.of();
        if (!configured.isEmpty()) {
            for (final io.github.zombiesaa.map.SpawnPos sp : configured) {
                out.add(new Location(world, sp.x(), sp.y(), sp.z()));
            }
            return out;
        }
        if (view == null || view.mapId() == null || "aa".equalsIgnoreCase(view.mapId())) {
            for (final double[] sp : DEFAULT_AA_GIANT_SPAWNS) {
                out.add(new Location(world, sp[0], sp[1], sp[2]));
            }
        }
        return out;
    }

    /**
     * Trainee (LOW) idle ecology:
     * 1. Occasionally copies a player/bot repairing a window right in front of it (<= 14m),
     *    squatting at that window for 12-26s before randomly getting bored and leaving — never
     *    deliberately hunting across the map for broken windows!
     * 2. Otherwise alternates between following a chosen carry ("mentor") anywhere on the map
     *    and wandering aimlessly across unlocked areas (never looking at or locking to center).
     */
    private boolean tickTraineeIdleRoamOrWindow(final CompanionHandle handle, final Player bot,
                                                final GameView view, final long now,
                                                final boolean passiveReviving) {
        final double spd = movementSpeed(handle, now);
        final boolean randJump = handle.randomSprintJumpActive(now);

        // 1. Witnessed window-repair imitation: inspired by seeing someone repair nearby, pick a
        //    DIFFERENT nearby unlocked window (<= 16m) that is NOT used by any Grandmaster/Elite
        //    opening post or another Trainee, so Trainees never crowd or disrupt Grandmaster posts!
        if (handle.traineeWatchedWindowId() == null
                && recentWindowRepairId != null
                && (now - recentWindowRepairAtMillis) <= 10_000L
                && !bot.getUniqueId().equals(recentWindowRepairerUuid)) {
            final WindowDefinition picked = pickUnclaimedNearbyWindowForTrainee(bot, view, now);
            if (picked != null) {
                final long holdMs = 12_000L + ThreadLocalRandom.current().nextLong(14_000L);
                handle.setTraineeWatchedWindow(picked.id(), now + holdMs);
                traineeWindowClaims.put(bot.getUniqueId(), picked.id());
            }
        }
        if (handle.traineeWatchedWindowId() != null) {
            final WindowDefinition win = findWindowById(view, handle.traineeWatchedWindowId());
            final boolean crowdedByHighTier = win != null
                    && isWindowOccupiedByHighTierOrAlly(bot, view, win, now);
            if (win == null
                    || now > handle.traineeWatchedWindowUntilMillis()
                    || hasAnyThreatWithinEdge(bot, view, 4.5)
                    || crowdedByHighTier) {
                handle.clearTraineeWatchedWindow();
                traineeWindowClaims.remove(bot.getUniqueId());
            } else {
                final Location trig = blockCenter(bot, win.trigger());
                final double horiz = Math.hypot(
                        bot.getLocation().getX() - trig.getX(),
                        bot.getLocation().getZ() - trig.getZ());
                if (horiz > 1.45) {
                    navigator.moveToward(bot, trig, 0.75, spd, 0, randJump,
                            CompanionNavigator.NavPriority.IDLE);
                    setBotSneaking(bot, passiveReviving);
                } else {
                    navigator.brake(bot);
                    setBotSneaking(bot, true);
                }
                handle.setLastAction("trainee squat window");
                return true;
            }
        }

        // 2. Periodically pick between following a chosen carry ("mentor") or wandering aimlessly
        if (now >= handle.traineeRoamModeUntilMillis()) {
            final ThreadLocalRandom rng = ThreadLocalRandom.current();
            final boolean followMentor = rng.nextInt(100) < 55;
            UUID chosenMentor = null;
            if (followMentor && view != null) {
                int bestKills = -1;
                for (final GamePlayer member : view.players()) {
                    if (member == null || member.isDowned() || member.isDead()
                            || member.getUuid().equals(bot.getUniqueId())) {
                        continue;
                    }
                    final Player candidate = Bukkit.getPlayer(member.getUuid());
                    if (candidate == null || !candidate.isOnline()
                            || !candidate.getWorld().equals(bot.getWorld())) {
                        continue;
                    }
                    // Slight preference for human owner or highest-kill carry
                    final int score = member.getKills() + (member.getUuid().equals(handle.ownerId()) ? 15 : 0);
                    if (score > bestKills) {
                        bestKills = score;
                        chosenMentor = member.getUuid();
                    }
                }
            }
            final long duration = 14_000L + rng.nextLong(16_000L);
            handle.setTraineeRoamMode(followMentor && chosenMentor != null, chosenMentor, now + duration);
            handle.setTraineeRoamGoal(null);
        }

        if (handle.traineeFollowMentorMode() && handle.traineeMentorUuid() != null) {
            final Player mentor = Bukkit.getPlayer(handle.traineeMentorUuid());
            if (mentor != null && mentor.isOnline() && mentor.getWorld().equals(bot.getWorld())) {
                final Location anchor = formationAnchor(handle.slot(), mentor.getLocation());
                if (bot.getLocation().distance(anchor) > 4.2) {
                    navigator.moveToward(bot, anchor, 2.8, spd, 2, randJump,
                            CompanionNavigator.NavPriority.IDLE);
                    handle.setLastAction("trainee follow " + mentor.getName());
                    return true;
                }
                navigator.brake(bot);
                handle.setLastAction("trainee hang with " + mentor.getName());
                return true;
            }
        }

        // Aimless wandering across unlocked areas (never forces Park Entrance center or center gaze!)
        Location roamGoal = handle.traineeRoamGoal();
        if (roamGoal == null || !roamGoal.getWorld().equals(bot.getWorld())
                || bot.getLocation().distanceSquared(roamGoal) <= 2.5 * 2.5) {
            roamGoal = pickTraineeRandomWanderSpot(bot, view);
            handle.setTraineeRoamGoal(roamGoal);
        }
        if (roamGoal != null) {
            navigator.moveToward(bot, roamGoal, 1.8, spd, 2, randJump,
                    CompanionNavigator.NavPriority.IDLE);
            handle.setLastAction("trainee wander");
            return true;
        }
        return false;
    }

    private WindowDefinition pickUnclaimedNearbyWindowForTrainee(final Player bot,
                                                                 final GameView view,
                                                                 final long now) {
        if (view == null || view.map() == null || bot == null) {
            return null;
        }
        final List<WindowDefinition> candidates = new java.util.ArrayList<>();
        for (final WindowDefinition w : view.map().windows()) {
            if (w == null || !isWindowAreaUnlocked(view, w.area())) {
                continue;
            }
            if (w.id().equalsIgnoreCase(recentWindowRepairId)) {
                continue; // Never pile onto the exact window someone else is already repairing!
            }
            final Location trig = blockCenter(bot, w.trigger());
            if (!bot.getWorld().equals(trig.getWorld())
                    || bot.getLocation().distanceSquared(trig) > 16.0 * 16.0) {
                continue;
            }
            if (isWindowOccupiedByHighTierOrAlly(bot, view, w, now)) {
                continue;
            }
            candidates.add(w);
        }
        if (candidates.isEmpty()) {
            return null;
        }
        return candidates.get(ThreadLocalRandom.current().nextInt(candidates.size()));
    }

    private boolean isWindowOccupiedByHighTierOrAlly(final Player self, final GameView view,
                                                    final WindowDefinition w, final long now) {
        // 1. Never take any window assigned as a Grandmaster/Elite opening post
        if (!firstShoppingSpreeTriggered) {
            for (final OpeningPost post : openingPostAssignments.values()) {
                if (post.windowId.equalsIgnoreCase(w.id())) {
                    return true;
                }
            }
        }
        // 2. Never take a window already reserved for repair by another bot
        final BotReservation res = windowRepairReservations.get(w.id());
        if (res != null && now <= res.untilMillis && !res.botId.equals(self.getUniqueId())) {
            return true;
        }
        // 3. Never duplicate another Trainee's claimed window
        for (final Map.Entry<UUID, String> e : traineeWindowClaims.entrySet()) {
            if (!e.getKey().equals(self.getUniqueId()) && w.id().equalsIgnoreCase(e.getValue())) {
                return true;
            }
        }
        // 4. Never crowd a window where another player/bot is already standing right beside it (<= 3.2m)
        final Location trig = blockCenter(self, w.trigger());
        for (final Player other : view.onlinePlayers()) {
            if (other != null && other.isOnline()
                    && !other.getUniqueId().equals(self.getUniqueId())
                    && other.getWorld().equals(trig.getWorld())
                    && other.getLocation().distanceSquared(trig) <= 3.2 * 3.2) {
                return true;
            }
        }
        return false;
    }

    private Location pickTraineeRandomWanderSpot(final Player bot, final GameView view) {
        final List<Location> pool = new java.util.ArrayList<>();
        final org.bukkit.World w = bot.getWorld();
        // Scattered spots around Park Entrance (deliberately NOT focused on center 0,72,12)
        pool.add(new Location(w, -10.5, 71.0, 22.5));
        pool.add(new Location(w, 10.5, 71.0, 22.5));
        pool.add(new Location(w, -9.5, 71.0, 4.5));
        pool.add(new Location(w, 9.5, 71.0, 4.5));
        pool.add(new Location(w, 0.5, 71.0, 25.5));
        pool.add(new Location(w, -2.5, 71.0, -1.5));
        if (isDoorOpen(view, DOOR_ROLLER_COASTER)) {
            pool.add(new Location(w, -22.5, 71.0, 28.5));
            pool.add(new Location(w, -19.5, 71.0, 21.5));
        }
        if (isDoorOpen(view, DOOR_FERRIS_WHEEL)) {
            pool.add(new Location(w, 19.5, 71.0, 27.5));
            pool.add(new Location(w, 17.5, 71.0, 21.5));
        }
        if (isDoorOpen(view, DOOR_BUMPER_CARS)) {
            pool.add(new Location(w, 17.5, 71.0, -2.5));
            pool.add(new Location(w, 18.5, 71.0, 6.5));
        }
        return pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
    }

    /**
     * Skilled (MID) casual-player economy (no WR saving/funneling):
     * <ul>
     *   <li>Buys Shotgun casually at 500G; buys Iron Set first, then casually upgrades Diamond pieces later.</li>
     *   <li>Perks (once Bumper Cars opens): Extra Health (1..3) -> Quick Revive -> Quick Fire -> Extra Health 4+.</li>
     *   <li>Upgrades (once Ferris opens): knows Zapper is #1 and upgrades it first; otherwise upgrades a random gun!</li>
     *   <li>Lucky Chest: if another player/bot pulls a Zapper, waits 3-8s and then goes to roll the chest once
     *       (respecting chest approach reservations).</li>
     * </ul>
     */
    private boolean trySkilledCasualEconomy(final CompanionHandle handle, final Player bot,
                                            final GamePlayer gp, final GameView view,
                                            final long now, final LivingEntity threat,
                                            final boolean shoppingSpree) {
        if (gp == null || hasAnyThreatWithinEdge(bot, view, 3.2)) {
            return false;
        }
        final boolean onCooldown = now < handle.nextShopAtMillis();
        final Location perkStand = new Location(bot.getWorld(), 15.5, 71.0, -6.5);
        final boolean waitingAtPerk = onCooldown && bot.getLocation().distanceSquared(perkStand) <= 3.5 * 3.5;
        if (onCooldown && !waitingAtPerk) {
            return false;
        }
        final long gold = gp.getGold();
        final boolean coasterOpen = isDoorOpen(view, DOOR_ROLLER_COASTER);
        final boolean ferrisOpen = isDoorOpen(view, DOOR_FERRIS_WHEEL);
        final boolean bumperOpen = isDoorOpen(view, DOOR_BUMPER_CARS);

        // 1. Mimic Lucky Chest roll once after seeing someone else pull a Zapper (delayed 3-8s)
        if (coasterOpen && !ownsFamily(bot, WeaponFamily.ZAPPER)
                && recentZapperPullAtMillis > 0L
                && recentZapperPullAtMillis != handle.midLastMimickedZapperEventAtMillis()
                && !bot.getUniqueId().equals(recentZapperPullerUuid)) {
            if (handle.midPendingZapperRollAtMillis() == 0L) {
                // Schedule a casual 3-8s delay before wandering over to try its luck
                handle.setMidPendingZapperRollAtMillis(now + 3_000L + ThreadLocalRandom.current().nextLong(5_000L));
            }
            if (now >= handle.midPendingZapperRollAtMillis()) {
                final long chestCost = view.session() == null
                        ? (shoppingSpree ? 100L : 1_000L)
                        : view.session().getLuckyChestCost(1_000L, now);
                final ComponentDefinition chest = findComponent(view, ComponentType.LUCKY_CHEST,
                        DEFAULT_LUCKY_CHEST_ID);
                if (chest != null && gold >= chestCost) {
                    final ChestState state = inspectLuckyChest(bot.getWorld(), view, chest, now);
                    final Location stand = luckyChestStandLocation(bot.getWorld(), chest);
                    if (state.state() == ChestVisualState.IDLE
                            && tryReserveChestApproach(chest.id(), bot,
                            bot.getLocation().distanceSquared(stand), now)) {
                        if (bot.getLocation().distance(stand) > 2.8) {
                            navigator.moveToward(bot, stand, 0.8, movementSpeed(handle, now), 0,
                                    handle.randomSprintJumpActive(now), CompanionNavigator.NavPriority.OBJECTIVE);
                            handle.setLastAction("mid mimic zapper chest");
                            return true;
                        }
                        tryOpenLuckyChest(handle, bot, gp, chest, now, shoppingSpree, "mid mimic roll");
                        handle.setMidLastMimickedZapperEventAtMillis(recentZapperPullAtMillis);
                        handle.setMidPendingZapperRollAtMillis(0L);
                        return true;
                    }
                } else if (now - handle.midPendingZapperRollAtMillis() > 20_000L) {
                    // Couldn't afford or chest stayed busy too long -> forget this mimic urge
                    handle.setMidLastMimickedZapperEventAtMillis(recentZapperPullAtMillis);
                    handle.setMidPendingZapperRollAtMillis(0L);
                }
            }
        }

        // 2. Casual early Shotgun (500G — doesn't save for R5 1500G WR timing!)
        if (!ownsFamily(bot, WeaponFamily.SHOTGUN) && !ownsAnyChestWeapon(bot) && gold >= 500L) {
            ComponentDefinition shotgun = findComponent(view, ComponentType.WEAPON_SHOP,
                    "real_shotgun_shop_parkentrance");
            if (shotgun == null) {
                shotgun = nearestComponent(bot, view, ComponentType.WEAPON_SHOP, "shotgun");
            }
            if (shotgun != null) {
                return approachStandAndUse(handle, bot, view,
                        new Location(bot.getWorld(), 4.5, 71.0, -3.5),
                        shotgun, "mid buy shotgun", now);
            }
        }

        // 3. Buy Iron Set first (Leather -> Gold -> Iron Set)
        final ArmorTier currentArmor = gp.getArmorTier();
        final ArmorTier nextArmor = ArmorTier.next(currentArmor);
        if (nextArmor != null && nextArmor.getOrder() <= ArmorTier.IRON_SET.getOrder()
                && gold >= nextArmor.getCost()) {
            final ComponentDefinition armorShop = findComponent(view, ComponentType.ARMOR_SHOP,
                    "real_armor_shop_parkentrance");
            if (armorShop != null) {
                return approachStandAndUse(handle, bot, view,
                        new Location(bot.getWorld(), 5.5, 71.0, 26.5),
                        armorShop, "mid buy " + nextArmor.getId(), now);
            }
        }

        // 0. R39+ Grandmaster/Elite directive: MID MUST secure Quick Revive before R40+ booth rounds!
        if (bumperOpen && !grandmasterUuids.isEmpty() && view.round() >= 39
                && !gp.hasPerk(PerkType.QUICK_REVIVE)
                && gold >= PerkType.QUICK_REVIVE.getBaseCost()) {
            final PerkType replace = gp.getPerks().size() < GamePlayer.MAX_PERKS ? null
                    : (gp.hasPerk(PerkType.SPEED) ? PerkType.SPEED
                    : (gp.hasPerk(PerkType.FROZEN_BULLETS) ? PerkType.FROZEN_BULLETS
                    : (gp.hasPerk(PerkType.QUICK_FIRE) ? PerkType.QUICK_FIRE : null)));
            if (gp.getPerks().size() < GamePlayer.MAX_PERKS || replace != null) {
                final ComponentDefinition vending = findComponent(view,
                        ComponentType.PERK_VENDING, "real_perk_vending_bumper");
                if (vending != null) {
                    return approachAndBuyPerk(handle, bot, gp, view, vending,
                            PerkType.QUICK_REVIVE, replace, now);
                }
            }
        }

        // 4. Casual Perks once Bumper Cars is open: Extra Health (1..3) -> Quick Revive -> Quick Fire
        if (bumperOpen) {
            final int ehTier = gp.getPerkTier(PerkType.EXTRA_HEALTH);
            final boolean hasFreeSlot = gp.getPerks().size() < GamePlayer.MAX_PERKS;
            PerkType wantedPerk = null;
            long perkCost = Long.MAX_VALUE;
            if (ehTier < 3 && (ehTier > 0 || hasFreeSlot)) {
                wantedPerk = PerkType.EXTRA_HEALTH;
                perkCost = extraHealthNextCost(ehTier);
            } else if (!gp.hasPerk(PerkType.QUICK_REVIVE) && hasFreeSlot) {
                wantedPerk = PerkType.QUICK_REVIVE;
                perkCost = PerkType.QUICK_REVIVE.getBaseCost();
            } else if (!gp.hasPerk(PerkType.QUICK_FIRE) && hasFreeSlot) {
                wantedPerk = PerkType.QUICK_FIRE;
                perkCost = PerkType.QUICK_FIRE.getBaseCost();
            }
            if (wantedPerk != null && gold >= perkCost) {
                final ComponentDefinition vending = findComponent(view,
                        ComponentType.PERK_VENDING, "real_perk_vending_bumper");
                if (vending != null) {
                    return approachAndBuyPerk(handle, bot, gp, view, vending, wantedPerk, null, now);
                }
            }
        }

        // 5. Casual Ultimate Machine upgrades once Ferris Wheel is open:
        //    Always knows Zapper is #1 -> upgrades Zapper first; otherwise picks a random unmaxed gun!
        if (ferrisOpen && gold >= 1_500L) {
            int upgradeSlot = findUnmaxedFamilySlot(bot, WeaponFamily.ZAPPER);
            if (upgradeSlot < 0) {
                final List<Integer> unmaxed = new java.util.ArrayList<>(3);
                for (int slot = 1; slot <= 3; slot++) {
                    final WeaponType w = actions.weaponOf(bot.getInventory().getItem(slot));
                    if (w != null && w.isFirearm() && !w.isMaxUpgrade()
                            && w.getFamily() != WeaponFamily.FLAMETHROWER
                            && w.getFamily() != WeaponFamily.PUNCHER) {
                        unmaxed.add(slot);
                    }
                }
                if (!unmaxed.isEmpty()) {
                    // Deterministic per-round casual pick so it doesn't flip slots mid-walk
                    final int pick = Math.floorMod(bot.getUniqueId().hashCode() ^ view.round(), unmaxed.size());
                    upgradeSlot = unmaxed.get(pick);
                }
            }
            if (upgradeSlot >= 0) {
                final ComponentDefinition ult = findComponent(view,
                        ComponentType.ULTIMATE_MACHINE, "real_ultimate_ferris");
                if (ult != null) {
                    return approachStandAndUse(handle, bot, view,
                            new Location(bot.getWorld(), 21.5, 71.0, 30.5),
                            ult, "mid casual upgrade", now, upgradeSlot);
                }
            }
        }

        // 6. Later on, casually buy Diamond Armor pieces when rolling in extra gold
        if (nextArmor != null && nextArmor.getOrder() > ArmorTier.IRON_SET.getOrder()
                && gold >= nextArmor.getCost()) {
            final ComponentDefinition armorShop = findComponent(view, ComponentType.ARMOR_SHOP,
                    "real_armor_shop_parkentrance");
            if (armorShop != null) {
                return approachStandAndUse(handle, bot, view,
                        new Location(bot.getWorld(), 5.5, 71.0, 26.5),
                        armorShop, "mid buy " + nextArmor.getId(), now);
            }
        }
        return false;
    }

    /**
     * Trainee (LOW) imitation behavior: copies nearby players/bots buying armor, shotgun,
     * or rolling the Lucky Chest — notably WITHOUT checking chest approach reservations or
     * polite yielding, so trainees clumsily crowd/fight over the Lucky Chest just like beginners.
     */
    private boolean tryTraineeMimicBehavior(final CompanionHandle handle, final Player bot,
                                            final GamePlayer gp, final GameView view,
                                            final long now, final LivingEntity threat,
                                            final boolean shoppingSpree) {
        if (gp == null || now < handle.nextShopAtMillis() || hasAnyThreatWithinEdge(bot, view, 3.2)) {
            return false;
        }
        final long gold = gp.getGold();
        final double spd = movementSpeed(handle, now);
        final boolean randJump = handle.randomSprintJumpActive(now);

        // 0. R39+ Grandmaster/Elite directive for Trainee (LOW):
        // Trainees never buy perks on their own before R39, but when paired with EXTREME/HIGH at R39+,
        // they obey the directive to buy Quick Revive first, and if they still have enough gold,
        // 100% also buy Frozen Bullets and low-tier Extra Health (capped at Tier 2).
        if (!grandmasterUuids.isEmpty() && view.round() >= 39
                && isDoorOpen(view, DOOR_BUMPER_CARS)) {
            final boolean hasFreeSlot = gp.getPerks().size() < GamePlayer.MAX_PERKS;
            final int ehTier = gp.getPerkTier(PerkType.EXTRA_HEALTH);
            PerkType wantedPerk = null;
            PerkType replacePerk = null;
            long perkCost = Long.MAX_VALUE;
            if (!gp.hasPerk(PerkType.QUICK_REVIVE)) {
                wantedPerk = PerkType.QUICK_REVIVE;
                perkCost = PerkType.QUICK_REVIVE.getBaseCost();
                if (!hasFreeSlot) {
                    replacePerk = gp.hasPerk(PerkType.SPEED) ? PerkType.SPEED
                            : (gp.hasPerk(PerkType.QUICK_FIRE) ? PerkType.QUICK_FIRE : null);
                }
            } else if (!gp.hasPerk(PerkType.FROZEN_BULLETS) && hasFreeSlot) {
                wantedPerk = PerkType.FROZEN_BULLETS;
                perkCost = PerkType.FROZEN_BULLETS.getBaseCost();
            } else if (ehTier < 2 && (ehTier > 0 || hasFreeSlot)) {
                wantedPerk = PerkType.EXTRA_HEALTH;
                perkCost = extraHealthNextCost(ehTier);
            }
            if (wantedPerk != null && (hasFreeSlot || ehTier > 0 || replacePerk != null)
                    && gold >= perkCost) {
                final ComponentDefinition vending = findComponent(view,
                        ComponentType.PERK_VENDING, "real_perk_vending_bumper");
                if (vending != null) {
                    return approachAndBuyPerk(handle, bot, gp, view, vending, wantedPerk, replacePerk, now);
                }
            }
        }

        // 1. Mimic Lucky Chest rolling (within 22s of another player/bot rolling — ignores chest reservation!)
        if (isDoorOpen(view, DOOR_ROLLER_COASTER)
                && recentChestOpenAtMillis > 0L && (now - recentChestOpenAtMillis) <= 22_000L
                && !bot.getUniqueId().equals(recentChestOpenerUuid)) {
            final long chestCost = view.session() == null
                    ? (shoppingSpree ? 100L : 1_000L)
                    : view.session().getLuckyChestCost(1_000L, now);
            final ComponentDefinition chest = findComponent(view, ComponentType.LUCKY_CHEST,
                    DEFAULT_LUCKY_CHEST_ID);
            if (chest != null && gold >= chestCost) {
                final ChestState curChest = inspectLuckyChest(bot.getWorld(), view, chest, now);
                // Trainee hates Zapper: if someone else just rolled a Zapper at the chest, lose interest and walk away!
                if (curChest.state() == ChestVisualState.READY_TO_CLAIM
                        && curChest.label() != null
                        && (curChest.label().contains("电击枪") || curChest.label().contains("zapper"))) {
                    return false;
                }
                // Don't spam-click a chest whose revealed reward belongs to someone else
                if (curChest.state() == ChestVisualState.READY_TO_CLAIM && !isChestOwnedBy(curChest, bot)) {
                    return false;
                }
                final Location stand = luckyChestStandLocation(bot.getWorld(), chest);
                if (bot.getLocation().distance(stand) > 2.8) {
                    navigator.moveToward(bot, stand, 0.8, spd, 0, randJump,
                            CompanionNavigator.NavPriority.OBJECTIVE);
                    handle.setLastAction("trainee mimic chest");
                    return true;
                }
                // Deliberately does NOT check tryReserveChestApproach or whether someone else wants it!
                tryOpenLuckyChest(handle, bot, gp, chest, now, shoppingSpree, "trainee mimic roll");
                return true;
            }
        }

        // 2. Mimic armor purchase (within 25s of another player/bot upgrading armor)
        if (recentArmorPurchaseAtMillis > 0L && (now - recentArmorPurchaseAtMillis) <= 25_000L
                && !bot.getUniqueId().equals(recentArmorBuyerUuid)) {
            final ArmorTier nextArmor = ArmorTier.next(gp.getArmorTier());
            if (nextArmor != null && gold >= nextArmor.getCost()) {
                final ComponentDefinition armorShop = findComponent(view, ComponentType.ARMOR_SHOP,
                        "real_armor_shop_parkentrance");
                if (armorShop != null) {
                    final Location stand = new Location(bot.getWorld(), 5.5, 71.0, 26.5);
                    if (bot.getLocation().distance(stand) > 2.8) {
                        navigator.moveToward(bot, stand, 0.8, spd, 0, randJump,
                                CompanionNavigator.NavPriority.OBJECTIVE);
                        handle.setLastAction("trainee mimic armor");
                        return true;
                    }
                    faceTarget(bot, blockCenter(bot, armorShop.trigger()));
                    actions.useComponent(bot, armorShop.id());
                    ServerPlayerInput.syncEquipment(bot);
                    navigator.brake(bot);
                    handle.setNextShopAtMillis(now + 1_500L);
                    handle.setLastAction("trainee buy " + nextArmor.getId());
                    return true;
                }
            }
        }

        // 3. Mimic early Shotgun purchase (within 25s of another player/bot buying shotgun)
        if (recentShotgunPurchaseAtMillis > 0L && (now - recentShotgunPurchaseAtMillis) <= 25_000L
                && !bot.getUniqueId().equals(recentShotgunBuyerUuid)
                && !ownsFamily(bot, WeaponFamily.SHOTGUN) && gold >= 500L) {
            ComponentDefinition shotgun = findComponent(view, ComponentType.WEAPON_SHOP,
                    "real_shotgun_shop_parkentrance");
            if (shotgun == null) {
                shotgun = nearestComponent(bot, view, ComponentType.WEAPON_SHOP, "shotgun");
            }
            if (shotgun != null) {
                final Location stand = new Location(bot.getWorld(), 4.5, 71.0, -3.5);
                if (bot.getLocation().distance(stand) > 2.8) {
                    navigator.moveToward(bot, stand, 0.8, spd, 0, randJump,
                            CompanionNavigator.NavPriority.OBJECTIVE);
                    handle.setLastAction("trainee mimic shotgun");
                    return true;
                }
                faceTarget(bot, blockCenter(bot, shotgun.trigger()));
                actions.useComponent(bot, shotgun.id());
                ServerPlayerInput.syncEquipment(bot);
                navigator.brake(bot);
                handle.setNextShopAtMillis(now + 1_500L);
                handle.setLastAction("trainee buy shotgun");
                return true;
            }
        }
        return false;
    }

    /**
     * Trainee (LOW) clumsy movement: ~65% backs away from the threat, ~35% veers wildly or
     * blunders straight toward the side/mob — never executes structured breakout.
     */
    private void moveTraineeChaoticKite(final CompanionHandle handle, final Player bot,
                                        final LivingEntity threat, final double speed, final long now) {
        final Location botLoc = bot.getLocation();
        final Location mobLoc = threat.getLocation();
        double angle;
        if (now < handle.traineeStrafeUntilMillis() && !Double.isNaN(handle.traineeStrafeAngle())) {
            angle = handle.traineeStrafeAngle();
        } else {
            final double awayAngle = Math.atan2(botLoc.getZ() - mobLoc.getZ(),
                    botLoc.getX() - mobLoc.getX());
            final ThreadLocalRandom rng = ThreadLocalRandom.current();
            if (rng.nextInt(100) < 65) {
                // Clumsy retreat with +/- 35 deg drift
                angle = awayAngle + Math.toRadians((rng.nextDouble() - 0.5) * 70.0);
            } else {
                // Panicked blunder: random direction (may even run sideways or head-first into danger!)
                angle = rng.nextDouble() * Math.PI * 2.0;
            }
            handle.setTraineeStrafe(angle, now + 900L + rng.nextLong(700L));
        }
        final Location dest = botLoc.clone().add(Math.cos(angle) * 3.5, 0.0, Math.sin(angle) * 3.5);
        navigator.moveToward(bot, dest, 1.0, speed, 1,
                handle.randomSprintJumpActive(now), CompanionNavigator.NavPriority.COMBAT);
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
        final org.bukkit.entity.Mannequin corpse = findDownedCorpseMannequin(bot, downed);
        return corpse != null ? corpse.getLocation() : downed.getLocation();
    }

    private org.bukkit.entity.Mannequin findDownedCorpseMannequin(final Player bot, final Player downed) {
        if (bot == null || downed == null || bot.getWorld() == null
                || !bot.getWorld().equals(downed.getWorld())) {
            return null;
        }
        final Location base = downed.getLocation();
        org.bukkit.entity.Mannequin best = null;
        double bestDistSq = 3.5 * 3.5;
        for (final Entity entity : bot.getWorld().getNearbyEntities(base, 4.0, 3.5, 4.0)) {
            if (entity instanceof org.bukkit.entity.Mannequin m && m.isValid()) {
                final double distSq = m.getLocation().distanceSquared(base);
                if (distSq <= bestDistSq) {
                    bestDistSq = distSq;
                    best = m;
                }
            }
        }
        return best;
    }

    /**
     * Triggers the server's hands-free hitbox revive by aiming directly at the downed
     * teammate's sleeping Mannequin bounding-box center and firing an entity interaction.
     * Once started, the reviver does not need to crouch or stay locked in place.
     */
    private boolean tryHandsFreeHitboxRevive(final CompanionHandle handle, final Player bot,
                                             final Player downed, final long now) {
        if (downed == null || Boolean.FALSE.equals(handsFreeReviveSupported)) {
            return false;
        }
        final BotReservation existing = handsFreeRevivesByTarget.get(downed.getUniqueId());
        if (existing != null && now <= existing.untilMillis) {
            return true;
        }
        final org.bukkit.entity.Mannequin corpse = findDownedCorpseMannequin(bot, downed);
        if (corpse == null || !corpse.isValid() || !bot.getWorld().equals(corpse.getWorld())) {
            return false;
        }
        final org.bukkit.util.Vector center = corpse.getBoundingBox().getCenter();
        final Location hitboxCenter = new Location(corpse.getWorld(), center.getX(), center.getY(), center.getZ());
        if (bot.getEyeLocation().distanceSquared(hitboxCenter) > (HANDS_FREE_REVIVE_REACH + 0.6) * (HANDS_FREE_REVIVE_REACH + 0.6)
                && bot.getLocation().distanceSquared(corpse.getLocation()) > HANDS_FREE_REVIVE_REACH * HANDS_FREE_REVIVE_REACH) {
            return false;
        }
        final org.bukkit.event.player.PlayerInteractEntityEvent interactEvent =
                new org.bukkit.event.player.PlayerInteractEntityEvent(
                        bot, corpse, org.bukkit.inventory.EquipmentSlot.HAND);
        Bukkit.getPluginManager().callEvent(interactEvent);
        // Only lease hands-free revive & play one arm swing if the server actually handled the corpse hit!
        // On older ZombiesAA builds without hands-free corpse revive, remember unsupported for this session
        // and fall back cleanly to Shift revive without repeatedly swinging at the corpse.
        if (!interactEvent.isCancelled()) {
            handsFreeReviveSupported = Boolean.FALSE;
            return false;
        }
        handsFreeReviveSupported = Boolean.TRUE;
        swingAndFace(bot, hitboxCenter);
        handsFreeRevivesByTarget.put(downed.getUniqueId(),
                new BotReservation(bot.getUniqueId(), 0.0, now + HANDS_FREE_REVIVE_LEASE_MILLIS));
        activeReviversByTarget.put(downed.getUniqueId(), bot.getUniqueId());
        handle.setLastAction("hands-free revive " + downed.getName());
        return true;
    }

    /**
     * Coordinates Shopping Spree roles across all live companions so they never fight over
     * the Lucky Chest or all chase the same Shopping Spree Power-Up:
     * <ul>
     *   <li><b>Door Opener</b>: when Roller Coaster is closed, the richest bot with >= 1,500G opens it.</li>
     *   <li><b>Single Chest Roller</b>: only ONE bot rolls the chest — if the door opener has >= 1,800G
     *       and more post-door gold than others, it rolls too; if it only has ~1,500G to open the door,
     *       the 2nd-richest bot with gold is assigned to roll the chest!</li>
     *   <li><b>Spree Power-Up Runner</b>: broke / non-roller bots (or a bot already right next to the
     *       drop <= 6m) are assigned to pick up the Shopping Spree Power-Up.</li>
     * </ul>
     */
    private void updateShoppingSpreeRoles(final GameView view, final Collection<CompanionHandle> handles,
                                          final long now) {
        spreeDoorOpenerUuid = null;
        spreePickupRunnerUuid = null;
        spreeOtherBotsReadyAtChest = true;
        final boolean coasterOpen = isDoorOpen(view, DOOR_ROLLER_COASTER);
        final long chestCost = view.session() == null
                ? 100L : view.session().getLuckyChestCost(1_000L, now);

        record BotEcon(UUID id, Player bot, CompanionHandle handle, long gold,
                       boolean wantsChest, double weaponScore) {
        }
        final List<BotEcon> alive = new java.util.ArrayList<>();
        for (final CompanionHandle h : handles) {
            final Player b = Bukkit.getPlayer(h.uuid());
            final GamePlayer gp = view.player(h.uuid());
            if (b == null || !b.isOnline() || b.isDead()
                    || gp == null || gp.isDowned() || gp.isDead()) {
                continue;
            }
            final boolean wants = h.has(CompanionAbility.LUCKY_CHEST) && (!h.isSupportHealer()
                    ? (!hasGraduatedLoadout(b, gp) || !CompanionWeaponInventory.hasGraduatedWeapons(actions, b))
                    : (!CompanionWeaponInventory.hasGraduatedWeapons(actions, b) || gp.getSkill() != SkillType.HEAL));
            final double wScore = CompanionWeaponInventory.weaponOnlyPowerScore(actions, b, gp);
            alive.add(new BotEcon(b.getUniqueId(), b, h, gp.getGold(), wants, wScore));
        }
        if (alive.isEmpty()) {
            spreeRollerUuid = null;
            return;
        }
        // Sort by LOWEST weapon gear score first (tie-break: higher gold) so the bot with the weakest
        // weapons ALWAYS gets top priority to roll the Lucky Chest during Shopping Spree!
        alive.sort((a, b) -> {
            final int cmp = Double.compare(a.weaponScore, b.weaponScore);
            return cmp != 0 ? cmp : Long.compare(b.gold, a.gold);
        });

        // 1. Door opener & single Lucky Chest roller (lowest weapon gear score first!)
        if (!coasterOpen) {
            final Location rcDoorPos = view.world() != null
                    ? new Location(view.world(), -11.5, 71.0, 21.5) : null;
            final List<BotEcon> canOpen = new java.util.ArrayList<>();
            for (final BotEcon be : alive) {
                if (be.gold >= DOOR_ROLLER_COASTER_COST && be.handle.has(CompanionAbility.OPEN_DOORS)) {
                    canOpen.add(be);
                }
            }
            BotEcon opener = null;
            if (!canOpen.isEmpty()) {
                if (rcDoorPos != null && canOpen.size() >= 2) {
                    canOpen.sort(Comparator.comparingDouble(be ->
                            be.bot.getLocation().distanceSquared(rcDoorPos)));
                }
                opener = canOpen.get(0);
            }
            if (opener != null) {
                spreeDoorOpenerUuid = opener.id;
                final long openerLeftover = opener.gold - DOOR_ROLLER_COASTER_COST;
                BotEcon bestNonOpenerRoller = null;
                for (final BotEcon be : alive) {
                    if (!be.id.equals(opener.id) && be.wantsChest && be.gold >= 100L) {
                        bestNonOpenerRoller = be;
                        break; // alive is already sorted by lowest weaponScore first!
                    }
                }
                if (bestNonOpenerRoller != null
                        && (openerLeftover < 100L || !opener.wantsChest
                        || bestNonOpenerRoller.weaponScore <= opener.weaponScore)) {
                    spreeRollerUuid = bestNonOpenerRoller.id;
                } else if (opener.wantsChest && openerLeftover >= 100L) {
                    spreeRollerUuid = opener.id;
                } else if (bestNonOpenerRoller != null) {
                    spreeRollerUuid = bestNonOpenerRoller.id;
                } else {
                    spreeRollerUuid = null;
                }
            } else {
                spreeRollerUuid = alive.stream()
                        .filter(be -> be.wantsChest && be.gold >= 100L)
                        .map(be -> be.id).findFirst().orElse(null);
            }
        } else {
            // Always prioritize the bot with the LOWEST weapon gear score that wants chest & can afford 100G!
            final long effectiveCost = Math.min(chestCost, 100L);
            spreeRollerUuid = alive.stream()
                    .filter(be -> be.wantsChest && be.gold >= effectiveCost)
                    .map(be -> be.id).findFirst().orElse(null);
        }

        // 2. Shopping Spree Power-Up pickup runner & squad-wide communication (EXTREME & HIGH):
        //    - When any EXTREME/HIGH bot sees a Shopping Spree drop, notify the closest EXTREME/HIGH bot
        //      to pick it up (even if it wasn't in that bot's own FOV!).
        //    - However, if that closest bot is the lowest gear-score roller (spreeRollerUuid) and another
        //      EXTREME/HIGH bot is available, assign the closest OTHER bot to pick it up instead so the
        //      lowest gear-score bot can sprint straight to the Lucky Chest!
        if (view.world() != null) {
            Item spreeDrop = null;
            if (observedSpreeDropId != null) {
                final Entity e = Bukkit.getEntity(observedSpreeDropId);
                if (e instanceof Item it && it.isValid() && !it.isDead()
                        && it.getItemStack().getType() == Material.ENDER_CHEST
                        && actions.isPowerUpItem(it)) {
                    spreeDrop = it;
                } else {
                    observedSpreeDropId = null;
                }
            }
            if (spreeDrop == null) {
                for (final Item item : view.world().getEntitiesByClass(Item.class)) {
                    if (item != null && item.isValid() && !item.isDead()
                            && item.getItemStack().getType() == Material.ENDER_CHEST
                            && actions.isPowerUpItem(item)) {
                        spreeDrop = item;
                        break;
                    }
                }
            }
            if (spreeDrop != null) {
                final Location dropLoc = spreeDrop.getLocation();
                final boolean squadSawSpree = now < shoppingSpreeDropSeenUntilMillis;
                BotEcon bestNonLowestRunner = null;
                double bestNonLowestDist = Double.MAX_VALUE;
                BotEcon bestFallbackRunner = null;
                double bestFallbackDist = Double.MAX_VALUE;
                for (final BotEcon be : alive) {
                    if (!be.handle.has(CompanionAbility.PICKUP_POWERUPS)
                            || be.handle.isPowerUpAbandoned(spreeDrop.getUniqueId())) {
                        continue;
                    }
                    final boolean isSmartTier = be.handle.tier() == CompanionTier.EXTREME
                            || be.handle.tier() == CompanionTier.HIGH;
                    final double dist = be.bot.getLocation().distance(dropLoc);
                    if (dist > 40.0) {
                        continue;
                    }
                    final boolean isLowestRoller = be.id.equals(spreeRollerUuid);
                    if (isSmartTier && !isLowestRoller && !be.id.equals(spreeDoorOpenerUuid)) {
                        if (dist < bestNonLowestDist) {
                            bestNonLowestDist = dist;
                            bestNonLowestRunner = be;
                        }
                    }
                    if (dist < bestFallbackDist) {
                        bestFallbackDist = dist;
                        bestFallbackRunner = be;
                    }
                }
                final BotEcon chosenRunner = bestNonLowestRunner != null ? bestNonLowestRunner : bestFallbackRunner;
                if (chosenRunner != null) {
                    spreePickupRunnerUuid = chosenRunner.id;
                    // Communicate drop location directly to the chosen runner even if it didn't see it in FOV!
                    if (squadSawSpree && (chosenRunner.handle.tier() == CompanionTier.EXTREME
                            || chosenRunner.handle.tier() == CompanionTier.HIGH)) {
                        observedSpreeDropId = spreeDrop.getUniqueId();
                        chosenRunner.handle.rememberPowerUp(spreeDrop.getUniqueId(),
                                dropLoc, Material.ENDER_CHEST, now);
                    }
                }
                // Check whether all other live EXTREME/HIGH bots have arrived near the Lucky Chest
                if (coasterOpen && squadSawSpree && spreePickupRunnerUuid != null) {
                    final ComponentDefinition chest = findComponent(view, ComponentType.LUCKY_CHEST,
                            DEFAULT_LUCKY_CHEST_ID);
                    final Location chestStand = chest != null
                            ? luckyChestStandLocation(view.world(), chest) : null;
                    if (chestStand != null) {
                        boolean allOthersReady = true;
                        for (final BotEcon be : alive) {
                            if (be.id.equals(spreePickupRunnerUuid)) {
                                continue;
                            }
                            if (be.handle.tier() != CompanionTier.EXTREME
                                    && be.handle.tier() != CompanionTier.HIGH) {
                                continue;
                            }
                            if (be.bot.getLocation().distance(chestStand) > 6.5) {
                                allOthersReady = false;
                                break;
                            }
                        }
                        spreeOtherBotsReadyAtChest = allOthersReady;
                    }
                }
            }
        }
    }

    private void setBotSneaking(final Player bot, final boolean sneaking) {
        if (sneaking) {
            sneakedThisTick = true;
        }
        actions.setSneaking(bot, sneaking);
        ServerPlayerInput.syncSneakPose(bot);
    }

    private static WindowDefinition findWindowById(final GameView view, final String windowId) {
        if (view == null || view.map() == null || windowId == null) {
            return null;
        }
        for (final WindowDefinition w : view.map().windows()) {
            if (windowId.equalsIgnoreCase(w.id())) {
                return w;
            }
        }
        return null;
    }

    private OpeningPost assignOpeningPost(final Player bot, final GameView view) {
        final OpeningPost existing = openingPostAssignments.get(bot.getUniqueId());
        if (existing != null) {
            return existing;
        }
        final Set<OpeningPost> taken = new HashSet<>(openingPostAssignments.values());
        // Randomly shuffle A/B/C first so 1-3 bots spread across A/B/C without colliding
        // with each other or with the human player (who typically holds D); D is used for a 4th bot.
        final List<OpeningPost> primary = new java.util.ArrayList<>(List.of(
                OpeningPost.A, OpeningPost.B, OpeningPost.C));
        java.util.Collections.shuffle(primary, ThreadLocalRandom.current());
        final List<OpeningPost> order = new java.util.ArrayList<>(primary);
        order.add(OpeningPost.D);

        OpeningPost chosen = null;
        for (final OpeningPost candidate : order) {
            if (!taken.contains(candidate)) {
                chosen = candidate;
                break;
            }
        }
        if (chosen == null) {
            chosen = order.get(0);
        }
        openingPostAssignments.put(bot.getUniqueId(), chosen);
        return chosen;
    }

    private void smoothTurnToAngles(final Player bot, final float targetYaw,
                                    final float targetPitch, final float maxStepDeg) {
        final Location loc = bot.getLocation();
        float deltaYaw = targetYaw - loc.getYaw();
        while (deltaYaw > 180.0f) {
            deltaYaw -= 360.0f;
        }
        while (deltaYaw < -180.0f) {
            deltaYaw += 360.0f;
        }
        final float stepYaw = Math.max(-maxStepDeg, Math.min(maxStepDeg, deltaYaw));
        final float deltaPitch = targetPitch - loc.getPitch();
        final float stepPitch = Math.max(-maxStepDeg * 0.6f, Math.min(maxStepDeg * 0.6f, deltaPitch));
        final float newYaw = loc.getYaw() + stepYaw;
        final float newPitch = Math.max(-89.0f, Math.min(89.0f, loc.getPitch() + stepPitch));
        ServerPlayerInput.syncLook(bot, newYaw, newPitch);
        navigator.syncYaw(bot, newYaw);
    }

    /**
     * Returns the location of a Grandmaster (EXTREME) bot if a MID/LOW bot is currently
     * crowding a Grandmaster's opening post or standing beside a window that a Grandmaster
     * is approaching/holding, so the lower-tier bot politely steps away.
     */
    private Location findGrandmasterClaimingMySpot(final Player bot, final GameView view) {
        if (bot == null || view == null || grandmasterUuids.isEmpty()) {
            return null;
        }
        final Location botLoc = bot.getLocation();
        // 1. Crowding a Grandmaster's assigned opening post before first Shopping Spree
        if (!firstShoppingSpreeTriggered) {
            for (final Map.Entry<UUID, OpeningPost> entry : openingPostAssignments.entrySet()) {
                if (!grandmasterUuids.contains(entry.getKey())) {
                    continue;
                }
                final OpeningPost post = entry.getValue();
                final double postDistSq = Math.pow(botLoc.getX() - post.x, 2)
                        + Math.pow(botLoc.getZ() - post.z, 2);
                if (postDistSq <= 3.8 * 3.8) {
                    return new Location(bot.getWorld(), post.x, post.y, post.z);
                }
            }
        }
        // 2. Standing right beside a window while a Grandmaster bot is within 4.8m of that window
        if (view.map() != null) {
            for (final WindowDefinition w : view.map().windows()) {
                final Location trig = blockCenter(bot, w.trigger());
                if (!bot.getWorld().equals(trig.getWorld())
                        || botLoc.distanceSquared(trig) > 3.2 * 3.2) {
                    continue;
                }
                for (final UUID gmId : grandmasterUuids) {
                    final Player gm = Bukkit.getPlayer(gmId);
                    if (gm != null && gm.isOnline() && gm.getWorld().equals(trig.getWorld())
                            && gm.getLocation().distanceSquared(trig) <= 4.8 * 4.8) {
                        return gm.getLocation();
                    }
                }
            }
        }
        return null;
    }

    private WindowDefinition selectBrokenWindow(final CompanionHandle handle, final Player bot,
                                                final GameView view, final long now) {
        if (view.map() == null || view.session() == null) {
            return null;
        }
        final boolean lowerTier = handle.tier() == CompanionTier.MID || handle.tier() == CompanionTier.LOW;
        final List<WindowDefinition> broken = view.map().windows().stream()
                .filter(w -> view.session().getBrokenBoards(w.id()) > 0)
                // Only repair Park Entrance windows — never wander into the 3 outer areas just to repair!
                .filter(w -> w.area() == null || w.area().isBlank()
                        || "park_entrance".equalsIgnoreCase(w.area()))
                .filter(w -> !CompanionNavigator.isInOuterArea(w.trigger().centerX(), w.trigger().centerZ()))
                .filter(w -> bot.getLocation().distanceSquared(blockCenter(bot, w.trigger())) <= 32.0 * 32.0)
                // MID / LOW never take a window assigned to a Grandmaster post or where a Grandmaster is nearby!
                .filter(w -> !lowerTier || !isWindowReservedForGrandmaster(bot, w))
                // Never walk to a window that has any zombie near it (breaking/exiting/camping)!
                .filter(w -> !hasThreatNear(view, blockCenter(bot, w.trigger()), 9.0))
                .sorted(Comparator.comparingDouble(w ->
                        bot.getLocation().distanceSquared(blockCenter(bot, w.trigger()))))
                .toList();
        if (broken.isEmpty()) {
            return null;
        }
        // Prefer a broken window not already reserved by another bot (WindowRepairRules allows 1 repairer/window)
        for (final WindowDefinition candidate : broken) {
            final BotReservation res = windowRepairReservations.get(candidate.id());
            if (res == null || now > res.untilMillis || res.botId.equals(bot.getUniqueId())) {
                final double distSq = bot.getLocation().distanceSquared(blockCenter(bot, candidate.trigger()));
                windowRepairReservations.put(candidate.id(),
                        new BotReservation(bot.getUniqueId(), distSq, now + 1_500L));
                return candidate;
            }
        }
        return null;
    }

    private boolean isWindowReservedForGrandmaster(final Player bot, final WindowDefinition w) {
        if (w == null || grandmasterUuids.isEmpty()) {
            return false;
        }
        if (!firstShoppingSpreeTriggered) {
            for (final Map.Entry<UUID, OpeningPost> entry : openingPostAssignments.entrySet()) {
                if (grandmasterUuids.contains(entry.getKey())
                        && entry.getValue().windowId.equalsIgnoreCase(w.id())) {
                    return true;
                }
            }
        }
        final Location trig = blockCenter(bot, w.trigger());
        for (final UUID gmId : grandmasterUuids) {
            final Player gm = Bukkit.getPlayer(gmId);
            if (gm != null && gm.isOnline() && gm.getWorld().equals(trig.getWorld())
                    && gm.getLocation().distanceSquared(trig) <= 5.0 * 5.0) {
                return true;
            }
        }
        return false;
    }

    /**
     * Snaps a hovering Power-Up item's target Y down to the walkable floor surface beneath it.
     * Power-Up items float ~0.6–1.2 blocks above the ground; passing the raw floating Y into
     * {@link CompanionNavigator#moveToward} causes {@code steerDirect}'s {@code dy > 0.55} check
     * to trigger a pointless arrival jump on completely flat ground.
     */
    private static Location snapPowerUpTargetToFloor(final Location raw) {
        if (raw == null || raw.getWorld() == null) {
            return raw;
        }
        final org.bukkit.World world = raw.getWorld();
        final int bx = raw.getBlockX();
        final int by = raw.getBlockY();
        final int bz = raw.getBlockZ();
        for (int dy = 0; dy >= -2; dy--) {
            final int y = by + dy;
            if (CompanionPathfinder.canStandAt(world, bx, y, bz, null)) {
                final double floorY = CompanionPathfinder.surfaceY(world, bx, y, bz);
                return new Location(world, raw.getX(), floorY, raw.getZ());
            }
        }
        return raw;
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
            final boolean isBlob = isCubeBlob(mob);
            // 1. Guarding near the Power-Up itself:
            //    - Giants / high-threats: 10m; Blobs: 3.4m + halfWidth (avoid bumping farmed Blobs);
            //    - Ordinary zombies: only block if practically standing ON the drop (<= 2.0m) AND
            //      NOT behind a window barricade (so zombies inside a window never block an outside drop!).
            if (!highThreat && !isBlob) {
                if (mob.getLocation().distanceSquared(drop) <= (2.0 + halfWidth) * (2.0 + halfWidth)
                        && bot.hasLineOfSight(mob)) {
                    return true;
                }
                continue;
            }
            final double guardRadius = highThreat ? 10.0 : (3.4 + halfWidth);
            if (mob.getLocation().distanceSquared(drop) <= guardRadius * guardRadius) {
                return true;
            }
            // 2. Blocking the straight corridor between bot and Power-Up (only for high threats & Blobs)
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
        for (final Entity entity : bot.getWorld().getNearbyEntities(bot.getLocation(), 34.0, 5.0, 34.0)) {
            if (!(entity instanceof Item item) || !item.isValid() || item.isDead()
                    || !actions.isPowerUpItem(item)
                    || handle.isPowerUpAbandoned(item.getUniqueId())) {
                continue;
            }
            if (Math.abs(item.getLocation().getY() - bot.getLocation().getY()) > 3.5) {
                continue;
            }
            final double distSq = item.getLocation().distanceSquared(bot.getLocation());
            final boolean inParkEntrance = !CompanionNavigator.isInOuterArea(
                    item.getLocation().getX(), item.getLocation().getZ());
            final boolean blinking = item.getTicksLived() >= 360;
            // Park Entrance Power-Ups (which emit glowing holograms/particles in the open plaza) are
            // noticed within 26m even if a flowerbed/slab slightly clips low-height raytrace or behind back;
            // outer-area Power-Ups still require direct LOS + FOV/hearing.
            final boolean openPlazaCue = inParkEntrance && (blinking || distSq <= 26.0 * 26.0);
            if (!openPlazaCue) {
                if (!bot.hasLineOfSight(item)) {
                    continue;
                }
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
            }
            handle.rememberPowerUp(item.getUniqueId(), item.getLocation(),
                    item.getItemStack().getType(), now);
            // Squad-wide Shopping Spree coordination (EXTREME & HIGH):
            // Notify teammates to pause opening the Lucky Chest until any in-flight roll finishes
            // and this Shopping Spree Power-Up is picked up!
            if (item.getItemStack().getType() == Material.ENDER_CHEST
                    && (handle.tier() == CompanionTier.EXTREME || handle.tier() == CompanionTier.HIGH)) {
                shoppingSpreeDropSeenUntilMillis = Math.max(shoppingSpreeDropSeenUntilMillis, now + 2_500L);
                observedSpreeDropId = item.getUniqueId();
            }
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
            if (handle.isPowerUpAbandoned(mem.entityId())
                    || now - mem.firstSeenAtMillis() > 35_000L) {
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
            if (dist > 34.0) {
                continue;
            }
            final Material mat = item.getItemStack().getType();
            // Shopping Spree Power-Up:
            // 1. Early game (before Roller Coaster door is open): if NOBODY in the team has
            //    accumulated 1,500G yet, hold off picking it up until it starts blinking (>= 21s)!
            // 2. EXTREME & HIGH chest-sync tactic: if someone is currently opening the Lucky Chest
            //    or a roll is still rising/waiting to claim, hold off picking up Shopping Spree
            //    (unless it is about to despawn >= 26s) and signal teammates not to start new rolls!
            // 3. Only the designated runner (broke / non-roller or closest <= 6m) picks it up.
            if (mat == Material.ENDER_CHEST) {
                final boolean smartSpreeSync = handle.tier() == CompanionTier.EXTREME
                        || handle.tier() == CompanionTier.HIGH;
                if (smartSpreeSync) {
                    shoppingSpreeDropSeenUntilMillis = Math.max(shoppingSpreeDropSeenUntilMillis, now + 2_500L);
                    observedSpreeDropId = item.getUniqueId();
                    final ComponentDefinition chest = findComponent(view, ComponentType.LUCKY_CHEST,
                            DEFAULT_LUCKY_CHEST_ID);
                    if (chest != null && item.getTicksLived() < 520) {
                        final ChestState chestState = inspectLuckyChest(bot.getWorld(), view, chest, now);
                        if (chestState.state() != ChestVisualState.IDLE) {
                            continue;
                        }
                    }
                    // Wait until the other EXTREME/HIGH bots have arrived near the Lucky Chest
                    // before triggering Shopping Spree (unless the drop is close to expiring >= 24s)!
                    if (isDoorOpen(view, DOOR_ROLLER_COASTER) && !spreeOtherBotsReadyAtChest
                            && item.getTicksLived() < 480) {
                        continue;
                    }
                }
                if (!isDoorOpen(view, DOOR_ROLLER_COASTER)) {
                    boolean anyoneHasDoorMoney = false;
                    for (final GamePlayer p : view.players()) {
                        if (p != null && !p.isDowned() && !p.isDead()
                                && p.getGold() >= DOOR_ROLLER_COASTER_COST) {
                            anyoneHasDoorMoney = true;
                            break;
                        }
                    }
                    if (!anyoneHasDoorMoney && item.getTicksLived() < 420) {
                        continue;
                    }
                }
                if (spreePickupRunnerUuid != null && !spreePickupRunnerUuid.equals(bot.getUniqueId())) {
                    continue;
                }
            }
            // Avoid trekking into the 3 outer areas just for a distant non-Spree Power-Up
            if (mat != Material.ENDER_CHEST && dist > 8.0
                    && CompanionNavigator.isInOuterArea(item.getLocation().getX(), item.getLocation().getZ())) {
                continue;
            }
            // On Blob rounds with an active Blob swarm (>= 3 Blobs), skip non-Spree drops inside
            // the front-gate dead-end alcove so bots don't get boxed in.
            if (mat != Material.ENDER_CHEST
                    && isBlobRound(view, view.round())
                    && countLiveBlobs(view) >= 3
                    && CompanionNavigator.isInEntranceGateAlcove(item.getLocation().getX(), item.getLocation().getZ())) {
                continue;
            }
            // Save Insta tactic (EXTREME & HIGH only):
            // - R2..R20, R23 (and R25+): strictly avoid picking up Insta-Kill (protects headshot eco & Blobs!)
            // - R21 & R24: save Insta until the last wave (or blinking) to shred Chgluglu / final wave!
            final boolean isInsta = isInstaKillDrop(item);
            if (isInsta && (handle.tier() == CompanionTier.EXTREME || handle.tier() == CompanionTier.HIGH)) {
                final int r = view.round();
                final boolean isPickupExceptionRound = (r == 21 || r == 24);
                if (!isPickupExceptionRound) {
                    continue;
                }
                if (!isLastWaveReadyForInsta(view, r, now) && item.getTicksLived() < 460) {
                    continue;
                }
            }
            // AiPlan rule (EXTREME & HIGH only): remember Bonus Gold and wait until Double Gold is active
            // or blinking (>= 23s). MID bots just grab any Power-Up they see immediately!
            if (mat == Material.GOLD_BLOCK
                    && (handle.tier() == CompanionTier.EXTREME || handle.tier() == CompanionTier.HIGH)
                    && !doubleGoldActive && item.getTicksLived() < 460) {
                continue;
            }
            final double priority = isInsta ? 95.0 : switch (mat) {
                case ENDER_CHEST -> 100.0; // Shopping Spree
                case SUNFLOWER -> 85.0;    // Double Gold
                case GOLD_BLOCK -> 75.0;   // Bonus Gold (when Double Gold active or blinking)
                case ARROW -> 55.0;        // Max Ammo
                case PLAYER_HEAD -> 40.0;  // Carpenter
                default -> 50.0;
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
        if (navigator.isSprintJumping(bot) || navigator.isActivelyMoving(bot)) {
            return;
        }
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

    /**
     * True when {@code loc} is outside Park Entrance (in Bumper Cars, Roller Coaster, or Ferris Wheel),
     * combining {@link CompanionNavigator#isInOuterArea} with the map's exact {@code areaNameAt} check
     * so bots never linger in Bumper Cars / Roller Coaster / Ferris Wheel after buying perks or armor.
     */
    private static boolean isOutsideParkEntrance(final GameView view, final Location loc) {
        if (loc == null) {
            return false;
        }
        if (CompanionNavigator.isInOuterArea(loc.getX(), loc.getZ())) {
            return true;
        }
        if (view != null && view.map() != null) {
            final String area = view.map().areaNameAt(loc.getX(), loc.getZ(), "en");
            if (area != null && !area.isBlank() && !"Park Entrance".equalsIgnoreCase(area.trim())) {
                return true;
            }
        }
        return false;
    }

    /** Tracks per-window broken board increments so EXTREME/HIGH bots react to wood-break sounds. */
    private void observeWindowBreakSounds(final GameView view, final long now) {
        if (view == null || !view.active() || view.map() == null || view.session() == null) {
            lastWindowBrokenBoards.clear();
            recentWindowBreakAtMillis.clear();
            return;
        }
        recentWindowBreakAtMillis.entrySet().removeIf(e -> now - e.getValue() > 3_200L);
        for (final WindowDefinition w : view.map().windows()) {
            final int broken = view.session().getBrokenBoards(w.id());
            final Integer prev = lastWindowBrokenBoards.put(w.id(), broken);
            if (prev != null && broken > prev) {
                recentWindowBreakAtMillis.put(w.id(), now);
            }
        }
    }

    /**
     * EXTREME (24m) / HIGH (16m) reaction to hearing a window board break: turns head toward the
     * nearest visible breaking window and immediately opens fire on any zombie at that window.
     */
    private boolean tryReactToWindowBreakSound(final CompanionHandle handle, final Player bot,
                                               final GamePlayer gp, final GameView view,
                                               final long now) {
        if (view == null || view.map() == null || recentWindowBreakAtMillis.isEmpty()) {
            return false;
        }
        final double hearRadius = handle.tier() == CompanionTier.EXTREME ? 24.0 : 16.0;
        final double hearRadiusSq = hearRadius * hearRadius;
        final Location botLoc = bot.getLocation();
        WindowDefinition bestWin = null;
        double bestDistSq = hearRadiusSq;
        for (final Map.Entry<String, Long> entry : recentWindowBreakAtMillis.entrySet()) {
            if (now - entry.getValue() > 2_800L) {
                continue;
            }
            final WindowDefinition w = findWindowById(view, entry.getKey());
            if (w == null) {
                continue;
            }
            final Location winLoc = blockCenter(bot, w.trigger()).add(0.0, 1.0, 0.0);
            final double distSq = botLoc.distanceSquared(winLoc);
            if (distSq <= bestDistSq && hasWindowSightline(bot, winLoc)) {
                bestDistSq = distSq;
                bestWin = w;
            }
        }
        if (bestWin == null) {
            return false;
        }
        final Location winAim = blockCenter(bot, bestWin.trigger()).add(0.0, 1.1, 0.0);
        // Find any live zombie right at/behind this breaking window and fire immediately!
        LivingEntity windowZombie = null;
        double bestZombieDistSq = 6.0 * 6.0;
        for (final LivingEntity mob : view.liveZombies()) {
            if (mob == null || !mob.isValid() || mob.isDead()
                    || !mob.getWorld().equals(bot.getWorld())) {
                continue;
            }
            final double dSq = mob.getLocation().distanceSquared(winAim);
            if (dSq <= bestZombieDistSq) {
                bestZombieDistSq = dSq;
                windowZombie = mob;
            }
        }
        if (windowZombie != null) {
            aimAndShoot(handle, bot, gp, view, windowZombie, now);
            return true;
        }
        // Even if the zombie is still tucked behind the wood frame, snap/turn head toward the sound!
        final Vector delta = winAim.toVector().subtract(bot.getEyeLocation().toVector());
        final double horiz = Math.hypot(delta.getX(), delta.getZ());
        final float yaw = (float) Math.toDegrees(Math.atan2(-delta.getX(), delta.getZ()));
        final float pitch = (float) Math.toDegrees(-Math.atan2(delta.getY(), Math.max(0.01, horiz)));
        smoothTurnToAngles(bot, yaw, pitch, 14.0f);
        return true;
    }

    /**
     * Round-start pre-aim for EXTREME / HIGH bots: picks a random non-repeating Park Entrance window
     * that is genuinely visible in line-of-sight and smoothly aims at it while waiting for Wave 1.
     */
    private boolean tryPreAimRoundStartParkWindow(final CompanionHandle handle, final Player bot,
                                                  final GameView view) {
        if (view == null || view.map() == null || view.map().windows().isEmpty()) {
            return false;
        }
        final Location eye = bot.getEyeLocation();
        final List<WindowDefinition> visibleParkWindows = new java.util.ArrayList<>();
        for (final WindowDefinition w : view.map().windows()) {
            final String area = w.area();
            final boolean inParkArea = (area != null && !area.isBlank())
                    ? ("park_entrance".equalsIgnoreCase(area) || "Park Entrance".equalsIgnoreCase(area))
                    : (w.trigger().centerX() >= -14.0 && w.trigger().centerX() <= 14.0
                    && w.trigger().centerZ() >= -14.0 && w.trigger().centerZ() <= 26.0);
            if (!inParkArea || CompanionNavigator.isInOuterArea(w.trigger().centerX(), w.trigger().centerZ())) {
                continue;
            }
            final Location winLoc = blockCenter(bot, w.trigger()).add(0.0, 1.0, 0.0);
            if (eye.distanceSquared(winLoc) <= 24.0 * 24.0 && hasWindowSightline(bot, winLoc)) {
                visibleParkWindows.add(w);
            }
        }
        if (visibleParkWindows.isEmpty()) {
            return false;
        }
        final String assignedId = roundStartWindowPreAim.get(bot.getUniqueId());
        WindowDefinition chosen = null;
        if (assignedId != null) {
            for (final WindowDefinition w : visibleParkWindows) {
                if (assignedId.equals(w.id())) {
                    chosen = w;
                    break;
                }
            }
        }
        if (chosen == null) {
            final Set<String> taken = new HashSet<>(roundStartWindowPreAim.values());
            final List<WindowDefinition> free = visibleParkWindows.stream()
                    .filter(w -> !taken.contains(w.id()))
                    .toList();
            final List<WindowDefinition> pool = free.isEmpty() ? visibleParkWindows : free;
            chosen = pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
            roundStartWindowPreAim.put(bot.getUniqueId(), chosen.id());
        }
        navigator.brake(bot);
        final Location target = blockCenter(bot, chosen.trigger()).add(0.0, 1.15, 0.0);
        final Vector delta = target.toVector().subtract(eye.toVector());
        final double horiz = Math.hypot(delta.getX(), delta.getZ());
        final float yaw = (float) Math.toDegrees(Math.atan2(-delta.getX(), delta.getZ()));
        final float pitch = (float) Math.toDegrees(-Math.atan2(delta.getY(), Math.max(0.01, horiz)));
        smoothTurnToAngles(bot, yaw, pitch, 10.0f);
        return true;
    }

    /** True when the bot has an unobstructed block line-of-sight to {@code target}. */
    private static boolean hasWindowSightline(final Player bot, final Location target) {
        if (bot == null || target == null || !bot.getWorld().equals(target.getWorld())) {
            return false;
        }
        final Location eye = bot.getEyeLocation();
        final Vector delta = target.toVector().subtract(eye.toVector());
        final double dist = delta.length();
        if (dist < 1.5) {
            return true;
        }
        final org.bukkit.util.RayTraceResult hit = bot.getWorld().rayTraceBlocks(
                eye, delta.normalize(), Math.max(0.5, dist - 0.85), org.bukkit.FluidCollisionMode.NEVER, true);
        return hit == null;
    }

    private float pickPurposefulYaw(final Player bot, final GameView view, final float fallbackYaw) {
        final Location eye = bot.getEyeLocation();
        // When sheltering inside Roller Coaster (e.g. R18/R23/R26 Blob refuge), ALWAYS watch the
        // Roller Coaster doorway toward Park Entrance (-14.5, 72, 21.5) instead of facing the back wall!
        if (eye.getX() < -14.0 && eye.getZ() >= 18.0) {
            final Location rcDoorway = new Location(bot.getWorld(), -14.5, 72.0, 21.5);
            final float doorYaw = yawToward(eye, rcDoorway);
            final float jitter = (float) ((ThreadLocalRandom.current().nextDouble() - 0.5) * 24.0);
            return isSightlineOpen(bot, doorYaw + jitter, 3.5) ? (doorYaw + jitter) : doorYaw;
        }
        final Location arenaCenter = new Location(bot.getWorld(), ARENA_CENTER_X, ARENA_CENTER_Y, ARENA_CENTER_Z);
        final double distToCenter = Math.hypot(eye.getX() - ARENA_CENTER_X, eye.getZ() - ARENA_CENTER_Z);
        final float centerYaw = yawToward(eye, arenaCenter);
        final boolean centerOpen = isSightlineOpen(bot, centerYaw, 4.0);

        // Collect ONLY Park Entrance windows that are actually visible in line-of-sight (never occluded
        // behind walls/pillars and never windows belonging to Roller Coaster / Ferris Wheel / Bumper Cars!).
        final List<WindowDefinition> visibleParkWindows = new java.util.ArrayList<>();
        if (view.map() != null && !view.map().windows().isEmpty()) {
            for (final WindowDefinition w : view.map().windows()) {
                final String area = w.area();
                final boolean inParkArea = (area != null && !area.isBlank())
                        ? ("park_entrance".equalsIgnoreCase(area) || "Park Entrance".equalsIgnoreCase(area))
                        : (w.trigger().centerX() >= -14.0 && w.trigger().centerX() <= 14.0
                        && w.trigger().centerZ() >= -14.0 && w.trigger().centerZ() <= 26.0);
                if (!inParkArea || CompanionNavigator.isInOuterArea(w.trigger().centerX(), w.trigger().centerZ())) {
                    continue;
                }
                final Location winLoc = blockCenter(bot, w.trigger()).add(0.0, 1.0, 0.0);
                if (eye.distanceSquared(winLoc) <= 24.0 * 24.0 && hasWindowSightline(bot, winLoc)) {
                    visibleParkWindows.add(w);
                }
            }
        }

        // Standard Grandmaster watch pattern:
        // - Outside the central flowerbed (> 5.0m): ~65% watch arena center, ~35% glance at a visible Park window.
        // - Right on the central flowerbed (<= 5.0m): glance between truly visible Park Entrance windows.
        if (distToCenter > 5.0 && centerOpen && (visibleParkWindows.isEmpty() || ThreadLocalRandom.current().nextInt(3) != 0)) {
            return centerYaw;
        }
        if (!visibleParkWindows.isEmpty()) {
            final WindowDefinition w = visibleParkWindows.get(ThreadLocalRandom.current().nextInt(visibleParkWindows.size()));
            return yawToward(eye, blockCenter(bot, w.trigger()));
        }
        if (centerOpen) {
            return centerYaw;
        }
        // Fallback: pick the open sightline closest to arena center (0, 72, 12)
        float bestYaw = fallbackYaw;
        double bestScore = Double.NEGATIVE_INFINITY;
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
            final double centerAlign = Math.cos(Math.toRadians(wrapAngleDelta(y, centerYaw)));
            final double score = open + centerAlign * 2.5;
            if (score > bestScore) {
                bestScore = score;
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

    private static float wrapAngleDelta(final float from, final float to) {
        float delta = to - from;
        while (delta > 180.0f) {
            delta -= 360.0f;
        }
        while (delta < -180.0f) {
            delta += 360.0f;
        }
        return delta;
    }

    /**
     * Smoothly rotates the companion's look angle toward {@code desiredYaw/desiredPitch}
     * at a bounded human-like angular speed instead of snapping instantaneously.
     * Returns true when the remaining angular error is within {@code alignToleranceDeg}.
     */
    private boolean smoothLookToward(final Player bot, final float desiredYaw, final float desiredPitch,
                                     final float maxYawStep, final float maxPitchStep,
                                     final float alignToleranceDeg, final long lockMillis) {
        final float curYaw = bot.getLocation().getYaw();
        final float curPitch = bot.getLocation().getPitch();
        final float yawDelta = wrapAngleDelta(curYaw, desiredYaw);
        final float pitchDelta = desiredPitch - curPitch;
        final float stepYaw = Math.max(-maxYawStep, Math.min(maxYawStep, yawDelta));
        final float stepPitch = Math.max(-maxPitchStep, Math.min(maxPitchStep, pitchDelta));
        final float nextYaw = curYaw + stepYaw;
        final float nextPitch = clampPitch(curPitch + stepPitch);
        navigator.lockAimBriefly(bot, lockMillis);
        navigator.syncYaw(bot, nextYaw);
        ServerPlayerInput.syncLook(bot, nextYaw, nextPitch);
        actions.setLook(bot, nextYaw, nextPitch);
        return Math.abs(yawDelta - stepYaw) <= alignToleranceDeg
                && Math.abs(pitchDelta - stepPitch) <= alignToleranceDeg;
    }

    private static float aimTurnSpeedYaw(final CompanionTier tier) {
        return switch (tier) {
            case LOW -> 12.0f;
            case MID -> 18.0f;
            case HIGH -> 24.0f;
            case EXTREME -> 36.0f;
        };
    }

    private static float aimTurnSpeedPitch(final CompanionTier tier) {
        return switch (tier) {
            case LOW -> 10.0f;
            case MID -> 14.0f;
            case HIGH -> 18.0f;
            case EXTREME -> 28.0f;
        };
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
                smoothLookToward(bot, dir.getYaw(), clampPitch(dir.getPitch()), 38.0f, 28.0f, 15.0f, 280L);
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

    private void snapLookExact(final Player bot, final float desiredYaw, final float desiredPitch,
                               final long lockMillis) {
        final float clampedPitch = clampPitch(desiredPitch);
        navigator.lockAimBriefly(bot, lockMillis);
        navigator.syncYaw(bot, desiredYaw);
        ServerPlayerInput.syncLook(bot, desiredYaw, clampedPitch);
        actions.setLook(bot, desiredYaw, clampedPitch);
    }

    /**
     * Equips Knife, turns toward the threat/projectile (required by MC 26.x
     * {@code BlocksAttacks} directional shield cone), and raises guard.
     */
    private boolean startDirectionalKnifeBlock(final CompanionHandle handle, final Player bot,
                                               final Location threatPoint, final long now,
                                               final long durationMillis) {
        return startDirectionalKnifeBlock(handle, bot, threatPoint, now, durationMillis, false);
    }

    private boolean startDirectionalKnifeBlock(final CompanionHandle handle, final Player bot,
                                               final Location threatPoint, final long now,
                                               final long durationMillis, final boolean instantSnap) {
        if (isKnifeGuardDisabled(bot)) {
            return false;
        }
        final int knifeSlot = findWeaponSlot(bot, WeaponType.KNIFE);
        if (knifeSlot < 0) {
            return false;
        }
        selectHotbarSync(bot, knifeSlot);
        final Location dir = threatPoint.clone().subtract(bot.getEyeLocation());
        if (dir.lengthSquared() > 0.01) {
            dir.setDirection(dir.toVector());
            if (instantSnap) {
                snapLookExact(bot, dir.getYaw(), dir.getPitch(), Math.max(200L, durationMillis));
            } else {
                smoothLookToward(bot, dir.getYaw(), clampPitch(dir.getPitch()),
                        50.0f, 35.0f, 30.0f, Math.max(200L, durationMillis));
            }
        }
        actions.startUsingItem(bot, EquipmentSlot.HAND);
        if (handle.blockUntilMillis() < now + durationMillis) {
            handle.setBlockUntilMillis(now + durationMillis);
        }
        return true;
    }

    /**
     * Detects hostile arrows / Blaze SmallFireballs / ShulkerBullets (and optionally Ghast LargeFireballs
     * for open-field dodging — NEVER for booth Knife-Block!).
     */
    private Projectile findIncomingProjectile(final Player bot, final boolean includeGhastFireball) {
        final Location botCenter = bot.getLocation().add(0.0, 1.0, 0.0);
        Projectile mostUrgent = null;
        double bestEta = Double.MAX_VALUE;
        for (final Entity entity : bot.getWorld().getNearbyEntities(botCenter, 24.0, 20.0, 24.0)) {
            if (!(entity instanceof Projectile proj) || !proj.isValid()) {
                continue;
            }
            if (proj.getShooter() instanceof Player) {
                continue;
            }
            if (proj instanceof AbstractArrow arrow && arrow.isInBlock()) {
                continue;
            }
            final boolean isFireballMatch = includeGhastFireball
                    ? (proj instanceof Fireball)
                    : (proj instanceof SmallFireball);
            if (!(proj instanceof AbstractArrow || isFireballMatch || proj instanceof ShulkerBullet)) {
                continue;
            }
            final Vector vel = proj.getVelocity();
            final double speedSq = vel.lengthSquared();
            if (speedSq < 0.04) {
                continue;
            }
            final Vector rel = botCenter.toVector().subtract(proj.getLocation().toVector());
            final double t = rel.dot(vel) / speedSq;
            final double maxEta = (proj instanceof LargeFireball) ? 28.0 : 18.0;
            if (t <= 0.0 || t > maxEta) {
                continue; // Moving away or too far
            }
            final Vector closest = proj.getLocation().toVector().add(vel.clone().multiply(t));
            final double missDistSq = closest.distanceSquared(botCenter.toVector());
            final double hitRadius = (proj instanceof LargeFireball) ? 3.2 : 1.45;
            if (missDistSq <= hitRadius * hitRadius && t < bestEta) {
                // Ignore projectiles blocked by a solid roof/wall (e.g. sky Ghast fireballs
                // hitting the Park Entrance booth awning roof above the bot!).
                final Vector projToBot = botCenter.toVector().subtract(proj.getLocation().toVector());
                final double projDist = projToBot.length();
                if (projDist > 0.6) {
                    final org.bukkit.util.RayTraceResult roofBlock = bot.getWorld().rayTraceBlocks(
                            proj.getLocation(), projToBot.multiply(1.0 / projDist), projDist - 0.35,
                            org.bukkit.FluidCollisionMode.NEVER, true);
                    if (roofBlock != null && roofBlock.getHitBlock() != null
                            && roofBlock.getHitBlock().getType().isSolid()) {
                        continue;
                    }
                }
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

    private boolean aimAndShoot(final CompanionHandle handle, final Player bot, final GamePlayer gp,
                                final GameView view, final LivingEntity target, final long now) {
        return aimAndShoot(handle, bot, gp, view, target, now, false);
    }

    private boolean aimAndShoot(final CompanionHandle handle, final Player bot, final GamePlayer gp,
                                final GameView view, final LivingEntity target, final long now,
                                final boolean atomicSnap) {
        if (target == null || !target.isValid() || target.isDead()) {
            return false;
        }
        final boolean worldEnderTarget = isWorldEnder(target);
        final boolean weRoundBoost = view != null && isWorldEnderRound(view, view.round());
        final double effectiveHeadshotBias = weRoundBoost
                ? switch (handle.tier()) {
                    case MID -> CompanionTier.HIGH.headshotBias() * 0.85;
                    case LOW -> CompanionTier.HIGH.headshotBias() * 0.70;
                    default -> handle.tier().headshotBias();
                }
                : handle.tier().headshotBias();
        final boolean canHeadshotNow = handle.has(CompanionAbility.HEADSHOT)
                || (weRoundBoost && handle.tier() == CompanionTier.LOW);
        final boolean preferHeadshot = worldEnderTarget
                || (canHeadshotNow && ThreadLocalRandom.current().nextDouble() < effectiveHeadshotBias);
        Location simulatedAim = CompanionShotSimulator.findBestAimPoint(
                bot, target, worldEnderTarget ? 48.0 : 32.0, 0.35, preferHeadshot);
        if (simulatedAim == null && worldEnderTarget) {
            simulatedAim = target.getEyeLocation();
        }
        if (simulatedAim == null) {
            return false;
        }
        final boolean instaKill = view.session() != null
                && view.session().isPowerUpActive(PowerUpType.INSTA_KILL, now);
        // Pre-R25 economy sharing: highest-scoring bot throttles fire slightly when safe so
        // lower-economy teammates can farm gold for Lucky Chest!
        if (handle.isEconomyYielding() && !instaKill && target.getType() != EntityType.GIANT
                && !isLateHighThreatMob(target)) {
            final double hpRatio = bot.getHealth() / Math.max(1.0, bot.getMaxHealth());
            final double targetDistSq = target.getLocation().distanceSquared(bot.getLocation());
            if (hpRatio > 0.72 && targetDistSq > 4.5 * 4.5
                    && now - handle.lastYieldShotAtMillis() < 650L) {
                return false;
            }
            handle.setLastYieldShotAtMillis(now);
        }
        final boolean protectBlobs = respectsBlobFarming(handle, view.round());
        final boolean isHighOrExtreme = handle.tier() == CompanionTier.EXTREME
                || handle.tier() == CompanionTier.HIGH;
        // Hard guard: never shoot a protected Blob (growing Blob, or any economy Blob during Insta-Kill)
        // EXTREME & HIGH always know; MID only obeys if a Grandmaster called out "eco" in chat this round; LOW never obeys!
        if (protectBlobs && shouldHoldFireForBlob(target, bot, view, instaKill)) {
            return false;
        }
        actions.clearActiveItem(bot);
        final Location eye = bot.getEyeLocation();
        final Location aimPoint = simulatedAim;
        // Avoid Zapper chain lightning (6.0m radius + hitbox margin) splashing onto protected Blobs!
        final boolean avoidZapperSplash = protectBlobs && hasProtectedBlobNear(
                target.getLocation(), bot, view, instaKill, 6.5);
        final WeaponType weapon = bestWeapon(handle, bot, gp, view, target, aimPoint,
                now, instaKill, avoidZapperSplash);
        if (weapon == null) {
            return false;
        }
        // Final hard ray-block check using the selected weapon's actual spread cone!
        if (protectBlobs && isShotBlockedByProtectedBlob(bot, aimPoint, target, view, instaKill,
                weapon.getSpreadDegrees() + 0.8)) {
            return false;
        }
        final Location direction = aimPoint.clone().subtract(eye);
        if (direction.lengthSquared() < 0.01) {
            return false;
        }
        direction.setDirection(direction.toVector());
        final double baseError = weRoundBoost
                ? switch (handle.tier()) {
                    case MID -> CompanionTier.HIGH.aimErrorDegrees() / 0.85;
                    case LOW -> CompanionTier.HIGH.aimErrorDegrees() / 0.70;
                    default -> handle.tier().aimErrorDegrees();
                }
                : handle.tier().aimErrorDegrees();
        final double error = atomicSnap ? 0.0 : baseError;
        final float desiredYaw = direction.getYaw() + (float) (
                ThreadLocalRandom.current().nextGaussian() * error);
        final float desiredPitch = clampPitch(direction.getPitch() + (float) (
                ThreadLocalRandom.current().nextGaussian() * error * 0.55));

        // Never whip head away from travel direction mid-sprint-jump or while sprinting on a path!
        // Only shoot targets already within a forward cone so sprinting is never broken by looking back.
        if (!atomicSnap && navigator.isSprintJumping(bot)) {
            final float forwardDiff = Math.abs(wrapAngleDelta(bot.getLocation().getYaw(), desiredYaw));
            if (forwardDiff > 24.0f) {
                return false;
            }
        } else if (!atomicSnap && bot.isSprinting() && edgeDistance(bot, target) > 4.5) {
            final float forwardDiff = Math.abs(wrapAngleDelta(bot.getLocation().getYaw(), desiredYaw));
            if (forwardDiff > 55.0f) {
                return false;
            }
        }

        if (atomicSnap) {
            // 1-Tick Atomic booth counter-fire: snap crosshair directly onto the unobstructed aimPoint
            // so fire + same-tick Knife-Block re-guard never fight each other across ticks!
            snapLookExact(bot, desiredYaw, desiredPitch, 350L);
        } else {
            // Smooth human-like angular tracking; only pull the trigger once crosshair has turned onto target!
            final boolean aligned = smoothLookToward(bot, desiredYaw, desiredPitch,
                    aimTurnSpeedYaw(handle.tier()), aimTurnSpeedPitch(handle.tier()), 16.0f, 450L);
            if (!aligned) {
                handle.setLastAction("track -> " + targetName(target));
                return false;
            }
        }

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
        // Pre-shot bullet simulation along the bot's actual post-turn ray (mirrors ShotSimulator + WeaponFxService):
        // EXTREME & HIGH verify rays; MID & LOW skip ray-simulation and occasionally waste shots into fences/pillars.
        if (isHighOrExtreme) {
            final Vector shotDir = atomicSnap
                    ? direction.toVector().normalize()
                    : bot.getEyeLocation().getDirection();
            final CompanionShotSimulator.ShotResult sim = CompanionShotSimulator.simulateShot(
                    bot, weapon, shotDir, view.liveZombies());
            if (!sim.hitsAny()) {
                handle.setLastAction("hold shot (blocked)");
                return false;
            }
        }

        actions.fire(bot, weapon.getId());
        if (view != null && CompanionThreatRules.isEconomyBlob(target, view)) {
            CompanionThreatRules.markBlobHarvestStarted(view.round());
        }
        handle.setLastAction("shoot " + weapon.getId() + " -> " + targetName(target));
        return true;
    }

    /**
     * Mid/late-game Lucky Chest assignment: when multiple bots still need chest weapons
     * and can afford a 1,000G roll, prefer the bot closest to the Lucky Chest (with a small
     * 3m hysteresis) so distant bots don't waste time running across the map.
     */
    private boolean isClosestEligibleChestRoller(final Player bot, final GameView view,
                                                 final Location chestStand) {
        if (bot == null || view == null || chestStand == null || bot.getWorld() == null) {
            return true;
        }
        final double myDist = bot.getLocation().distance(chestStand);
        for (final Player other : view.onlinePlayers()) {
            if (other == null || !other.isOnline() || other.getUniqueId().equals(bot.getUniqueId())) {
                continue;
            }
            if (!grandmasterUuids.contains(other.getUniqueId())) {
                continue;
            }
            final GamePlayer otherGp = view.player(other.getUniqueId());
            if (otherGp == null || otherGp.isDowned() || otherGp.isDead() || otherGp.getGold() < 1_000L) {
                continue;
            }
            if (CompanionWeaponInventory.hasGraduatedWeapons(actions, other)) {
                continue;
            }
            if (other.getWorld().equals(chestStand.getWorld())) {
                final double otherDist = other.getLocation().distance(chestStand);
                if (otherDist + 3.0 < myDist) {
                    return false;
                }
            }
        }
        return true;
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
        return CompanionWeaponInventory.bestWeapon(actions, handle, bot, gp, view, target, aimPoint,
                now, instaKill, avoidZapperSplash);
    }

    private int findWeaponSlot(final Player bot, final WeaponType wanted) {
        return CompanionWeaponInventory.findWeaponSlot(actions, bot, wanted);
    }

    /**
     * During R40-R100 booth defense rounds, scans for a dropped {@code MAX_AMMO} (弹药满载 / ARROW)
     * Power-Up and compares its round-trip path + threat risk cost against the standard booth ->
     * Park Entrance Ammo Refill round-trip cost. If worthwhile, dispatches ONE random live
     * Grandmaster (EXTREME) runner (preferring non-Healer DPS bots!) to grab it and immediately
     * sprint-jump back to the booth.
     */
    private void updateMaxAmmoBoothRunner(final GameView view,
                                          final Collection<CompanionHandle> handles,
                                          final long now) {
        if (view == null || !view.active() || handles == null || handles.isEmpty()) {
            maxAmmoRunnerUuid = null;
            maxAmmoTargetItemId = null;
            maxAmmoDispatchUntilMillis = 0L;
            return;
        }
        final int round = view.round();
        if (!isBoothDefenseRound(round) || isWorldEnderRound(view, round) || isPostWorldEnderRound(view, round)) {
            maxAmmoRunnerUuid = null;
            maxAmmoTargetItemId = null;
            maxAmmoDispatchUntilMillis = 0L;
            return;
        }
        // Keep active dispatch if the item is still valid and runner is alive & healthy
        if (maxAmmoRunnerUuid != null && maxAmmoTargetItemId != null && now <= maxAmmoDispatchUntilMillis) {
            final Entity raw = Bukkit.getEntity(maxAmmoTargetItemId);
            final Player runner = Bukkit.getPlayer(maxAmmoRunnerUuid);
            final GamePlayer runnerGp = view.player(maxAmmoRunnerUuid);
            if (raw instanceof Item it && it.isValid() && !it.isDead()
                    && runner != null && runner.isOnline()
                    && runnerGp != null && !runnerGp.isDowned() && !runnerGp.isDead()) {
                return;
            }
            maxAmmoRunnerUuid = null;
            maxAmmoTargetItemId = null;
            maxAmmoDispatchUntilMillis = 0L;
        }
        // Collect eligible live EXTREME runners (prefer non-Healer DPS; only use Healer if no DPS alive)
        final List<Player> nonHealerRunners = new java.util.ArrayList<>();
        final List<Player> healerRunners = new java.util.ArrayList<>();
        boolean anyNeedsAmmo = isPreRoundRest(view);
        org.bukkit.World arenaWorld = null;
        for (final CompanionHandle h : handles) {
            if (h.tier() != CompanionTier.EXTREME || !h.has(CompanionAbility.PICKUP_POWERUPS)
                    || !h.has(CompanionAbility.LATE_GAME)) {
                continue;
            }
            final Player bot = Bukkit.getPlayer(h.uuid());
            final GamePlayer gp = view.player(h.uuid());
            if (bot == null || !bot.isOnline() || gp == null || gp.isDowned() || gp.isDead()) {
                continue;
            }
            arenaWorld = bot.getWorld();
            if (needsAnyLateRefill(bot, gp) || findUrgentRefillSlot(bot, gp, round) >= 0) {
                anyNeedsAmmo = true;
            }
            final org.bukkit.attribute.AttributeInstance maxAttr =
                    bot.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
            final double maxHp = maxAttr != null ? Math.max(1.0, maxAttr.getValue()) : 20.0;
            if (bot.getHealth() / maxHp < 0.65) {
                continue;
            }
            if (h.isSupportHealer()) {
                healerRunners.add(bot);
            } else {
                nonHealerRunners.add(bot);
            }
        }
        final List<Player> candidates = !nonHealerRunners.isEmpty() ? nonHealerRunners : healerRunners;
        if (arenaWorld == null || candidates.isEmpty() || !anyNeedsAmmo) {
            return;
        }

        final Location boothRef = new Location(arenaWorld, BOOTH_WALL_X, BOOTH_LEDGE_Y, BOOTH_SAFE_CORNER_Z);
        final Location refillRef = new Location(arenaWorld, REFILL_STAND_X, REFILL_STAND_Y, REFILL_STAND_Z);
        final double refillRoundTripCost = boothRef.distance(refillRef) * 2.0;

        Item bestDrop = null;
        double bestDropCost = Double.MAX_VALUE;
        for (final Entity entity : arenaWorld.getNearbyEntities(boothRef, 30.0, 6.0, 30.0)) {
            if (!(entity instanceof Item item) || !item.isValid() || item.isDead()
                    || !actions.isPowerUpItem(item)
                    || item.getItemStack().getType() != Material.ARROW) {
                continue;
            }
            final Location dropLoc = item.getLocation();
            final double roundTripDist = boothRef.distance(dropLoc) * 2.0;
            // Risk penalty from live mobs near the drop or blocking the booth -> drop corridor
            double riskPenalty = 0.0;
            boolean lethalOnDrop = false;
            final double segX = dropLoc.getX() - boothRef.getX();
            final double segZ = dropLoc.getZ() - boothRef.getZ();
            final double segLenSq = segX * segX + segZ * segZ;
            for (final LivingEntity mob : view.liveZombies()) {
                if (mob == null || !mob.isValid() || mob.isDead()
                        || !mob.getWorld().equals(arenaWorld)) {
                    continue;
                }
                final Location mLoc = mob.getLocation();
                final double distDrop = mLoc.distance(dropLoc);
                final boolean highThreat = isLateHighThreatMob(mob);
                if (highThreat && distDrop <= 4.0 + mob.getWidth() * 0.5) {
                    lethalOnDrop = true;
                    break;
                }
                if (distDrop <= 6.5) {
                    riskPenalty += highThreat ? 14.0 : 3.0;
                } else if (segLenSq > 1.0) {
                    final double t = Math.max(0.0, Math.min(1.0,
                            ((mLoc.getX() - boothRef.getX()) * segX + (mLoc.getZ() - boothRef.getZ()) * segZ) / segLenSq));
                    final double px = boothRef.getX() + segX * t;
                    final double pz = boothRef.getZ() + segZ * t;
                    if (Math.hypot(mLoc.getX() - px, mLoc.getZ() - pz) <= 3.2) {
                        riskPenalty += highThreat ? 10.0 : 2.0;
                    }
                }
            }
            if (lethalOnDrop) {
                continue;
            }
            final double totalCost = roundTripDist + riskPenalty;
            // Ignore Max Ammo if its round-trip + risk cost is noticeably higher than a Refill round-trip!
            if (totalCost <= refillRoundTripCost * 1.15 && totalCost < bestDropCost) {
                bestDropCost = totalCost;
                bestDrop = item;
            }
        }
        if (bestDrop == null) {
            return;
        }
        final Player chosenRunner = candidates.get(ThreadLocalRandom.current().nextInt(candidates.size()));
        maxAmmoRunnerUuid = chosenRunner.getUniqueId();
        maxAmmoTargetItemId = bestDrop.getUniqueId();
        maxAmmoDispatchUntilMillis = now + 5_500L;
    }

    private void recordGrandmasterRefillActivity(final CompanionHandle handle, final long now) {
        if (handle == null || handle.tier() != CompanionTier.EXTREME) {
            return;
        }
        if (now > grandmasterRefillActiveUntilMillis + 1_500L) {
            grandmasterRefillStartedAtMillis = now;
            grandmasterRefillTripId++;
        }
        grandmasterRefillActiveUntilMillis = now + 2_200L;
    }

    /**
     * R40-R100 Skilled (MID) defense:
     * <ul>
     *   <li>Senses R40+ is dangerous (and hears Grandmaster's {@code o1} callout).</li>
     *   <li>During inter-round rest, when any gun reaches its ammo threshold and a Grandmaster
     *       headed out to refill at least {@code 1.25s} ago, follows to the ammo station learning
     *       sprint-jumps ({@code 40%} chance per jump attempt), refills ONLY threshold guns at a
     *       slightly slower cadence ({@code 350ms} per gun), pauses {@code 0.75s} after buying,
     *       then returns to the iron trapdoor {@code (14.50, 72.19, 14.50)}.</li>
     * </ul>
     */
    private void tickMidLateTrapdoorDefense(final CompanionHandle handle, final Player bot,
                                            final GamePlayer gp, final GameView view,
                                            final long now, final int round,
                                            final LivingEntity visibleTarget,
                                            final boolean holdFire, final boolean passiveReviving) {
        final boolean o1Alert = o1CalledOutRound == round;
        final boolean preRest = isPreRoundRest(view);
        // If MID missed buying Quick Revive on R39 (e.g. /zb continue or low gold), grab it during rest!
        if (preRest && !grandmasterUuids.isEmpty() && !gp.hasPerk(PerkType.QUICK_REVIVE)
                && isDoorOpen(view, DOOR_BUMPER_CARS)
                && gp.getGold() >= PerkType.QUICK_REVIVE.getBaseCost()
                && trySkilledCasualEconomy(handle, bot, gp, view, now, visibleTarget, false)) {
            return;
        }
        final Location refillStand = new Location(bot.getWorld(), REFILL_STAND_X, REFILL_STAND_Y, REFILL_STAND_Z);
        final UUID id = bot.getUniqueId();
        final long refillCost = ammoRefillCost(round);
        final boolean hasThresholdGun = handle.has(CompanionAbility.AUTO_REFILL)
                && gp.getGold() >= refillCost
                && findUrgentRefillSlot(bot, gp, round) >= 0;

        MidRefillFollowState midRefill = midRefillFollows.get(id);
        final boolean gmDepartedOver1250ms = grandmasterRefillTripId > 0
                && (now - grandmasterRefillStartedAtMillis) >= 1_250L
                && now <= grandmasterRefillActiveUntilMillis + 3_500L;
        if (preRest && hasThresholdGun && gmDepartedOver1250ms
                && (midRefill == null || midRefill.tripId != grandmasterRefillTripId)) {
            midRefill = new MidRefillFollowState();
            midRefill.tripId = grandmasterRefillTripId;
            midRefill.active = true;
            midRefillFollows.put(id, midRefill);
        }

        if (midRefill != null && midRefill.active && !midRefill.done) {
            // Post-purchase 0.75s pause at the ammo station before running back
            if (midRefill.pauseUntilMillis > 0L) {
                if (now < midRefill.pauseUntilMillis) {
                    navigator.brake(bot);
                    setBotSneaking(bot, passiveReviving);
                    if (visibleTarget != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                        aimAndShoot(handle, bot, gp, view, visibleTarget, now);
                    }
                    handle.setLastAction("mid refill pause");
                    return;
                }
                midRefill.done = true;
                midRefill.active = false;
            } else if (!preRest && bot.getLocation().distance(refillStand) > 4.2) {
                // Rest ended before we reached the station -> abort and hurry back to iron trapdoor
                midRefill.done = true;
                midRefill.active = false;
            } else {
                navigator.clearExactSpot(bot);
                final double distToStation = bot.getLocation().distance(refillStand);
                if (distToStation > 3.6) {
                    // Learn sprint-jumping from Grandmaster: 40% chance per jump opportunity (~550ms)
                    if (now >= midRefill.nextJumpRollAtMillis) {
                        midRefill.sprintJumpRoll = ThreadLocalRandom.current().nextDouble() < 0.40;
                        midRefill.nextJumpRollAtMillis = now + 550L;
                    }
                    navigator.moveToward(bot, refillStand, 0.9, VANILLA_SPRINT_SPEED, 0,
                            midRefill.sprintJumpRoll, CompanionNavigator.NavPriority.OBJECTIVE);
                    setBotSneaking(bot, passiveReviving);
                    if (visibleTarget != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                        aimAndShoot(handle, bot, gp, view, visibleTarget, now);
                    }
                    handle.setLastAction("mid follow gm refill");
                    return;
                }
                // At ammo station: refill ONLY threshold guns, slightly slower (1 gun per 350ms), then pause 0.75s
                navigator.brake(bot);
                setBotSneaking(bot, passiveReviving);
                ComponentDefinition station = findComponent(view, ComponentType.AMMO_REFILL,
                        "real_ammo_refill_parkentrance");
                if (station == null) {
                    station = nearestComponent(bot, view, ComponentType.AMMO_REFILL, null);
                }
                final int urgentSlot = findUrgentRefillSlot(bot, gp, round);
                if (station == null || urgentSlot < 0 || gp.getGold() < refillCost) {
                    midRefill.pauseUntilMillis = now + 750L;
                    handle.setLastAction("mid refill pause");
                    return;
                }
                faceTarget(bot, blockCenter(bot, station.trigger()));
                if (now >= midRefill.nextBuyAtMillis) {
                    final long goldBefore = gp.getGold();
                    selectHotbarSync(bot, urgentSlot);
                    actions.useComponent(bot, station.id());
                    ServerPlayerInput.syncEquipment(bot);
                    if (gp.getGold() < goldBefore) {
                        midRefill.nextBuyAtMillis = now + 350L;
                        if (findUrgentRefillSlot(bot, gp, round) < 0 || gp.getGold() < refillCost) {
                            midRefill.pauseUntilMillis = now + 750L;
                        }
                    } else {
                        midRefill.pauseUntilMillis = now + 750L;
                    }
                }
                handle.setLastAction("mid refill threshold gun");
                return;
            }
        }

        final Location trapdoorSpot = new Location(bot.getWorld(),
                MID_BOOTH_TRAPDOOR_X, MID_BOOTH_TRAPDOOR_Y, MID_BOOTH_TRAPDOOR_Z);
        final Location cur = bot.getLocation();
        final double horizDist = Math.hypot(cur.getX() - MID_BOOTH_TRAPDOOR_X, cur.getZ() - MID_BOOTH_TRAPDOOR_Z);
        if (horizDist > 2.2) {
            navigator.clearExactSpot(bot);
            final Location approach = new Location(bot.getWorld(),
                    MID_BOOTH_TRAPDOOR_X, 71.0, MID_BOOTH_TRAPDOOR_Z);
            boolean returnSprintJump = handle.randomSprintJumpActive(now);
            if (midRefill != null && midRefill.done && now <= midRefill.pauseUntilMillis + 8_000L) {
                if (now >= midRefill.nextJumpRollAtMillis) {
                    midRefill.sprintJumpRoll = ThreadLocalRandom.current().nextDouble() < 0.40;
                    midRefill.nextJumpRollAtMillis = now + 550L;
                }
                returnSprintJump = midRefill.sprintJumpRoll;
            }
            navigator.moveToward(bot, approach, 0.55, VANILLA_SPRINT_SPEED, 0,
                    returnSprintJump, CompanionNavigator.NavPriority.OBJECTIVE);
        } else {
            // Hop cleanly onto the y=72.19 iron trapdoor and hold position facing west toward the plaza
            navigator.holdExactSpot(bot, trapdoorSpot, 0.18, true, false, 90.0f, 0.0f, 300L);
        }
        setBotSneaking(bot, passiveReviving);
        if (visibleTarget != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
            aimAndShoot(handle, bot, gp, view, visibleTarget, now);
            handle.setLastAction((o1Alert ? "mid o1 trapdoor -> " : "mid trapdoor -> ") + targetName(visibleTarget));
        } else {
            handle.setLastAction(o1Alert ? "mid hold trapdoor (o1!)" : "mid hold trapdoor");
        }
    }

    /**
     * R40-R100 Trainee (LOW) defense: thinks the floor corner {@code (14.70, 71.00, 12.70)} beside
     * the booth is safe (where a Grandmaster can easily revive them), never wanders aimlessly or
     * proactively refills, and lazily follows a Grandmaster leaving to refill after a 2-3s delay
     * (with clumsy random walk/sprint/sprint-jump and a chance to mimic-refill 1 gun, favoring
     * Flamethrower).
     */
    private void tickLowLateFloorCornerDefense(final CompanionHandle handle, final Player bot,
                                               final GamePlayer gp, final GameView view,
                                               final long now, final int round,
                                               final LivingEntity visibleTarget,
                                               final boolean holdFire, final boolean passiveReviving) {
        final Location safeCorner = new Location(bot.getWorld(),
                LOW_BOOTH_FLOOR_X, LOW_BOOTH_FLOOR_Y, LOW_BOOTH_FLOOR_Z);
        // If LOW missed the R39 Quick Revive / Frozen Bullets / EH1-2 directive (e.g. /zb continue), buy during rest!
        if (isPreRoundRest(view) && !grandmasterUuids.isEmpty()
                && isDoorOpen(view, DOOR_BUMPER_CARS)
                && (!gp.hasPerk(PerkType.QUICK_REVIVE)
                || !gp.hasPerk(PerkType.FROZEN_BULLETS)
                || gp.getPerkTier(PerkType.EXTRA_HEALTH) < 2)
                && tryTraineeMimicBehavior(handle, bot, gp, view, now, visibleTarget, false)) {
            setBotSneaking(bot, false);
            return;
        }
        // If LOW's guns are completely empty (0% ammo), run out to refill during rest or when locally safe
        if ((isPreRoundRest(view) || !hasAnyThreatWithinEdge(bot, view, 6.0))
                && tryLowEmptyAmmoRefill(handle, bot, gp, view, now, visibleTarget)) {
            setBotSneaking(bot, false);
            return;
        }
        final Location refillStand = new Location(bot.getWorld(), REFILL_STAND_X, REFILL_STAND_Y, REFILL_STAND_Z);
        final UUID id = bot.getUniqueId();
        final boolean gmRefillLive = grandmasterRefillTripId > 0
                && now <= grandmasterRefillActiveUntilMillis + 2_000L;

        TraineeRefillFollowState follow = traineeRefillFollows.get(id);
        if (gmRefillLive && (follow == null || follow.tripId != grandmasterRefillTripId)) {
            follow = new TraineeRefillFollowState();
            follow.tripId = grandmasterRefillTripId;
            follow.delayMillis = 2_000L + ThreadLocalRandom.current().nextLong(1_001L);
            follow.willMimicRefill = ThreadLocalRandom.current().nextDouble() < 0.70;
            follow.mimicDone = false;
            traineeRefillFollows.put(id, follow);
        }

        final boolean shouldFollowGmToRefill = follow != null
                && !follow.mimicDone
                && follow.tripId == grandmasterRefillTripId
                && (now - grandmasterRefillStartedAtMillis) >= follow.delayMillis
                && (now <= grandmasterRefillActiveUntilMillis + 3_500L
                || bot.getLocation().distance(refillStand) <= 5.5);

        if (shouldFollowGmToRefill) {
            navigator.clearExactSpot(bot);
            final double distToStation = bot.getLocation().distance(refillStand);
            if (distToStation > 3.6) {
                // Clumsy random walk / flat sprint / sprint-jump — ALWAYS cancel sneaking while running out!
                setBotSneaking(bot, false);
                navigator.moveToward(bot, refillStand, 1.0, movementSpeed(handle, now), 1,
                        handle.randomSprintJumpActive(now), CompanionNavigator.NavPriority.OBJECTIVE);
                if (visibleTarget != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
                    aimAndShoot(handle, bot, gp, view, visibleTarget, now);
                }
                handle.setLastAction("low follow gm refill");
                return;
            }
            // Reached ammo station: mimic refilling 1 gun (strongly favoring Flamethrower, else random gun)
            follow.mimicDone = true;
            if (follow.willMimicRefill && gp.getGold() >= ammoRefillCost(round)) {
                ComponentDefinition station = findComponent(view, ComponentType.AMMO_REFILL,
                        "real_ammo_refill_parkentrance");
                if (station == null) {
                    station = nearestComponent(bot, view, ComponentType.AMMO_REFILL, null);
                }
                final int pickSlot = pickTraineeMimicRefillSlot(bot);
                if (station != null && pickSlot >= 1) {
                    faceTarget(bot, blockCenter(bot, station.trigger()));
                    selectHotbarSync(bot, pickSlot);
                    actions.useComponent(bot, station.id());
                    ServerPlayerInput.syncEquipment(bot);
                    navigator.brake(bot);
                    handle.setLastAction("low mimic refill");
                    return;
                }
            }
        }

        // Hold the "safe" floor corner (14.70, 71.00, 12.70) — never wander off!
        navigator.clearExactSpot(bot);
        final Location cur = bot.getLocation();
        final double horizDist = Math.hypot(cur.getX() - LOW_BOOTH_FLOOR_X, cur.getZ() - LOW_BOOTH_FLOOR_Z);
        boolean wantCornerSneak = passiveReviving;
        if (horizDist > 0.75) {
            // Returning to safe corner: cancel sneaking so we run normally!
            setBotSneaking(bot, passiveReviving);
            navigator.moveToward(bot, safeCorner, 0.45, movementSpeed(handle, now), 0,
                    handle.randomSprintJumpActive(now), CompanionNavigator.NavPriority.OBJECTIVE);
        } else {
            navigator.brake(bot);
            if (visibleTarget == null) {
                smoothTurnToAngles(bot, 90.0f, 0.0f, 8.0f);
            }
            // Grandmaster/Elite told Trainee to crouch here to revive teammates (no knife-blocking):
            // mostly stays crouched, with a funny chance to repeatedly crouch-uncrouch (sometimes
            // interrupting revives, sometimes succeeding!).
            if (!grandmasterUuids.isEmpty()) {
                if (follow == null) {
                    follow = new TraineeRefillFollowState();
                    traineeRefillFollows.put(id, follow);
                }
                if (now >= follow.nextCrouchToggleRollAtMillis) {
                    follow.nextCrouchToggleRollAtMillis = now + 1_000L + ThreadLocalRandom.current().nextLong(1_400L);
                    if (ThreadLocalRandom.current().nextDouble() < 0.28) {
                        follow.uncrouchUntilMillis = now + 250L + ThreadLocalRandom.current().nextLong(300L);
                    }
                }
                wantCornerSneak = now >= follow.uncrouchUntilMillis;
            }
            setBotSneaking(bot, wantCornerSneak);
        }
        if (visibleTarget != null && !holdFire && handle.has(CompanionAbility.SHOOT)) {
            aimAndShoot(handle, bot, gp, view, visibleTarget, now);
            handle.setLastAction("low safe corner -> " + targetName(visibleTarget));
        } else {
            handle.setLastAction("low hold safe corner");
        }
    }

    /** Picks 1 firearm slot for Trainee mimic-refill: ~80% Flamethrower if owned, otherwise 1 random owned gun. */
    private int pickTraineeMimicRefillSlot(final Player bot) {
        int flameSlot = -1;
        final List<Integer> gunSlots = new java.util.ArrayList<>();
        for (int slot = 1; slot <= 3; slot++) {
            final WeaponType weapon = actions.weaponOf(bot.getInventory().getItem(slot));
            if (weapon != null && weapon.isFirearm()) {
                gunSlots.add(slot);
                if (weapon.getFamily() == WeaponFamily.FLAMETHROWER) {
                    flameSlot = slot;
                }
            }
        }
        if (gunSlots.isEmpty()) {
            return -1;
        }
        if (flameSlot >= 1 && ThreadLocalRandom.current().nextDouble() < 0.80) {
            return flameSlot;
        }
        return gunSlots.get(ThreadLocalRandom.current().nextInt(gunSlots.size()));
    }

    /**
     * At the start of special Alien Arcadium rounds (Eco Grow / Mega Eco / Old One o1 / World Ender),
     * randomly picks one online Grandmaster (EXTREME) bot to send an authentic English callout
     * visible only to real human players in the current match.
     */
    /**
     * Shifts an Opening Post A/B/C/D holding spot slightly inward toward the plaza center so
     * horizontal distance from the window's Power-Up fallback carpet ({@code window.trigger()})
     * is at least {@code 2.35} blocks (strictly outside {@code PowerUpDisplayRules.PICKUP_RADIUS_XZ = 1.75}).
     */
    private Location safeOpeningPostLocation(final Player bot, final GameView view, final OpeningPost post) {
        final Location base = new Location(bot.getWorld(), post.x, post.y, post.z);
        final WindowDefinition win = findWindowById(view, post.windowId);
        if (win == null || win.trigger() == null) {
            return base;
        }
        final double tx = win.trigger().centerX();
        final double tz = win.trigger().centerZ();
        if (Math.hypot(post.x - tx, post.z - tz) >= 2.30) {
            return base;
        }
        final double dx = ARENA_CENTER_X - tx;
        final double dz = ARENA_CENTER_Z - tz;
        final double len = Math.hypot(dx, dz);
        if (len < 0.1) {
            return base;
        }
        final double standoff = 2.35;
        return new Location(bot.getWorld(), tx + (dx / len) * standoff, 71.0, tz + (dz / len) * standoff);
    }

    private boolean isPotentialInstaRound(final int round) {
        if (round < 2 || round > 24) {
            return false;
        }
        if (detectedInstaPattern == 1) {
            return round % 3 == 2;
        }
        if (detectedInstaPattern == 2) {
            return round % 3 == 0;
        }
        return round == 2 || round == 3;
    }

    private boolean hasAvoidedPowerUpNear(final org.bukkit.World world, final Location center,
                                          final double radius, final GameView view,
                                          final int round, final long now) {
        if (world == null || center == null) {
            return false;
        }
        final boolean avoidInsta = round <= 24
                && !((round == 21 || round == 24) && isLastWaveReadyForInsta(view, round, now));
        final boolean doubleGoldActive = view != null && view.session() != null
                && view.session().isPowerUpActive(PowerUpType.DOUBLE_GOLD, now);
        final double rSq = radius * radius;
        for (final Item item : world.getEntitiesByClass(Item.class)) {
            if (!item.isValid() || item.isDead() || !actions.isPowerUpItem(item)
                    || item.getLocation().distanceSquared(center) > rSq) {
                continue;
            }
            if (avoidInsta && isInstaKillDrop(item)) {
                return true;
            }
            if (!doubleGoldActive
                    && item.getItemStack().getType() == Material.GOLD_BLOCK
                    && item.getTicksLived() < 460) {
                return true;
            }
        }
        return false;
    }

    private static boolean isInstaKillDrop(final Item item) {
        if (item == null || item.getItemStack() == null || !item.getItemStack().hasItemMeta()) {
            return false;
        }
        final String id = item.getItemStack().getItemMeta().getPersistentDataContainer()
                .get(POWERUP_PDC_KEY, org.bukkit.persistence.PersistentDataType.STRING);
        return "insta_kill".equalsIgnoreCase(id);
    }

    private boolean isLastWaveReadyForInsta(final GameView view, final int round, final long now) {
        if (allRemainingSpawnedSinceMillis > 0L) {
            return true;
        }
        if (view == null || view.map() == null || view.session() == null || roundStartedAtMillis <= 0L) {
            return false;
        }
        final RoundDefinition roundDef = view.map().round(round, view.session().getDifficulty()).orElse(null);
        if (roundDef == null || roundDef.waves().isEmpty()) {
            return false;
        }
        final long lastWaveAtMs = roundDef.waves().get(roundDef.waves().size() - 1).atSeconds() * 1_000L;
        return (now - roundStartedAtMillis) >= lastWaveAtMs;
    }

    private void observeInstaKillPattern(final GameView view,
                                         final Collection<CompanionHandle> handles,
                                         final int round, final long now) {
        if (announcedInstaPattern || view == null || round < 2 || round > 24) {
            return;
        }
        if (view.mapId() != null && !"aa".equalsIgnoreCase(view.mapId())) {
            return;
        }
        boolean sawInsta = view.session() != null
                && view.session().isPowerUpActive(PowerUpType.INSTA_KILL, now);
        if (!sawInsta && view.world() != null) {
            for (final Item item : view.world().getEntitiesByClass(Item.class)) {
                if (item.isValid() && !item.isDead()
                        && actions.isPowerUpItem(item) && isInstaKillDrop(item)) {
                    sawInsta = true;
                    break;
                }
            }
        }
        if (!sawInsta) {
            return;
        }
        if (round % 3 == 2) {
            detectedInstaPattern = 1;
            announcedInstaPattern = true;
            announceGrandmasterCallout(view, handles, "insta 3n-1");
        } else if (round % 3 == 0) {
            detectedInstaPattern = 2;
            announcedInstaPattern = true;
            announceGrandmasterCallout(view, handles, "insta 3n");
        }
    }

    private void announceGrandmasterCallout(final GameView view,
                                            final Collection<CompanionHandle> handles,
                                            final String callout) {
        if (view == null || handles == null || handles.isEmpty() || callout == null || callout.isBlank()) {
            return;
        }
        final List<CompanionHandle> grandmasters = new java.util.ArrayList<>();
        final Set<UUID> companionUuids = new HashSet<>();
        for (final CompanionHandle h : handles) {
            companionUuids.add(h.uuid());
            if (h.tier() == CompanionTier.EXTREME) {
                final Player p = Bukkit.getPlayer(h.uuid());
                if (p != null && p.isOnline()) {
                    grandmasters.add(h);
                }
            }
        }
        if (grandmasters.isEmpty()) {
            return;
        }
        final CompanionHandle speaker = grandmasters.get(
                ThreadLocalRandom.current().nextInt(grandmasters.size()));
        final Player speakerPlayer = Bukkit.getPlayer(speaker.uuid());
        final NamedTextColor speakerNameColor = companionNameColor(speakerPlayer);
        for (final Player viewer : view.onlinePlayers()) {
            if (viewer == null || !viewer.isOnline() || companionUuids.contains(viewer.getUniqueId())) {
                continue;
            }
            final boolean zh = io.github.zombiesaa.i18n.TextLang.isChinese(
                    io.github.zombiesaa.i18n.LocalizedText.lang(viewer));
            final Component chatLine = Component.empty()
                    .append(speaker.tier().prefixComponent(zh))
                    .append(Component.text(speaker.name(), speakerNameColor))
                    .append(Component.text(": ", NamedTextColor.GRAY))
                    .append(Component.text(callout, NamedTextColor.WHITE));
            viewer.sendMessage(chatLine);
        }
    }

    private void announceGrandmasterSpecialRound(final GameView view,
                                                 final Collection<CompanionHandle> handles,
                                                 final int round) {
        if (view == null || handles == null || handles.isEmpty() || round <= 0) {
            return;
        }
        if (view.mapId() != null && !"aa".equalsIgnoreCase(view.mapId())) {
            return;
        }
        final String callout = pickSpecialRoundCallout(view, round);
        if (callout == null) {
            return;
        }
        final List<CompanionHandle> grandmasters = new java.util.ArrayList<>();
        final Set<UUID> companionUuids = new HashSet<>();
        for (final CompanionHandle h : handles) {
            companionUuids.add(h.uuid());
            if (h.tier() == CompanionTier.EXTREME) {
                final Player p = Bukkit.getPlayer(h.uuid());
                if (p != null && p.isOnline()) {
                    grandmasters.add(h);
                }
            }
        }
        if (grandmasters.isEmpty()) {
            return;
        }
        final CompanionHandle speaker = grandmasters.get(
                ThreadLocalRandom.current().nextInt(grandmasters.size()));
        final Player speakerPlayer = Bukkit.getPlayer(speaker.uuid());
        final NamedTextColor speakerNameColor = companionNameColor(speakerPlayer);
        if (callout.contains("eco") || callout.contains("blob") || callout.contains("magma")) {
            ecoCalledOutRound = round;
        }
        if (callout.contains("o1")) {
            o1CalledOutRound = round;
        }
        for (final Player viewer : view.onlinePlayers()) {
            if (viewer == null || !viewer.isOnline() || companionUuids.contains(viewer.getUniqueId())) {
                continue;
            }
            final boolean zh = io.github.zombiesaa.i18n.TextLang.isChinese(
                    io.github.zombiesaa.i18n.LocalizedText.lang(viewer));
            final Component chatLine = Component.empty()
                    .append(speaker.tier().prefixComponent(zh))
                    .append(Component.text(speaker.name(), speakerNameColor))
                    .append(Component.text(": ", NamedTextColor.GRAY))
                    .append(Component.text(callout, NamedTextColor.WHITE));
            viewer.sendMessage(chatLine);
        }
    }

    private String pickSpecialRoundCallout(final GameView view, final int round) {
        if (isWorldEnderRound(view, round)) {
            return "we";
        }
        final boolean isGrowEco = round == 18 || round == 23 || round == 26
                || round == 29 || round == 31 || round == 33 || round == 34
                || round == 39 || round == 43 || round == 47 || round == 52;
        final boolean isMegaBlob = round == 25 || round == 56;
        final boolean isMegaMagma = round == 35 || round == 57;
        final boolean isO1 = (round >= 40 && round <= 60
                && (round == 40 || round == 45 || round == 46 || round == 47 || round == 48
                || round == 50 || round == 54 || round == 55 || round == 58 || round == 59 || round == 60))
                || (round >= 61 && round <= 100
                && (round % 10 == 4 || round % 10 == 8 || round % 10 == 9 || round % 10 == 0));

        if (isMegaBlob || isMegaMagma) {
            return "eco";
        }
        if (isGrowEco && isO1) {
            return "eco o1";
        }
        if (isGrowEco) {
            return "eco";
        }
        if (isO1) {
            return "o1";
        }
        return null;
    }

    /**
     * Whether this bot obeys AA Eco Blob-growing rules this round:
     * EXTREME &amp; HIGH always know; MID only obeys if a Grandmaster sent an "eco" callout
     * in chat this round (Elites don't call out!); LOW never obeys.
     */
    /** True on the 11 standard Blob/Magma Grow Eco rounds (excludes Mega Blob / Mega Magma rounds). */
    private static boolean isEcoGrowBlobRound(final int round) {
        return round == 18 || round == 23 || round == 26
                || round == 29 || round == 31 || round == 33 || round == 34
                || round == 39 || round == 43 || round == 47 || round == 52;
    }

    /** True on Mega Blob / Mega Magma boss rounds (R25, R35, R56, R57) — no Roller Coaster safe-spot retreat. */
    private static boolean isMegaBlobRound(final int round) {
        return round == 25 || round == 35 || round == 56 || round == 57;
    }

    /** True on pre-R40 rounds or explicit R40+ Eco / Mega Eco rounds (R43, R47, R52, R56, R57). */
    private static boolean isExplicitEcoRound(final int round) {
        if (round < 40) {
            return true;
        }
        return round == 43 || round == 47 || round == 52 || round == 56 || round == 57;
    }

    private boolean respectsBlobFarming(final CompanionHandle handle, final int round) {
        if (handle == null) {
            return false;
        }
        // In R40+ late game, NEVER farm/protect Blobs unless it is an explicit Eco round!
        if (round >= 40 && !isExplicitEcoRound(round)) {
            return false;
        }
        return switch (handle.tier()) {
            case EXTREME, HIGH -> true;
            case MID -> ecoCalledOutRound == round && round > 0;
            case LOW -> false;
        };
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

    /**
     * Name colour for companion callout lines. ArcadeCore mirrors each player's
     * rank team onto every scoreboard, so a ranked bot inherits its rank colour;
     * unranked bots (and ordinary companion bots) stay pure white.
     */
    private static NamedTextColor companionNameColor(final Player bot) {
        if (bot == null) {
            return NamedTextColor.WHITE;
        }
        final org.bukkit.scoreboard.Scoreboard board = bot.getScoreboard();
        org.bukkit.scoreboard.Team team = board == null ? null : board.getEntryTeam(bot.getName());
        if (team == null && Bukkit.getScoreboardManager() != null) {
            team = Bukkit.getScoreboardManager().getMainScoreboard().getEntryTeam(bot.getName());
        }
        if (team != null && team.hasColor()
                && team.color() instanceof NamedTextColor color) {
            return color;
        }
        return NamedTextColor.WHITE;
    }

    private Location blockCenter(final Player bot, final io.github.zombiesaa.map.BlockPos pos) {
        return new Location(bot.getWorld(), pos.centerX(), pos.centerY(), pos.centerZ());
    }
}
