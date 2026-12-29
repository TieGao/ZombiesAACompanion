package io.github.zombiesaa.companion.session;

import io.github.zombiesaa.companion.model.CompanionAbility;
import io.github.zombiesaa.companion.model.CompanionTier;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Runtime state for one spawned companion. */
public final class CompanionHandle {
    private final int slot;
    private final String name;
    private final UUID uuid;
    private final Object containerHandle;
    private final UUID ownerId;
    private CompanionTier tier;
    private EnumSet<CompanionAbility> abilities;
    private long nextDecisionAtMillis;
    private long nextReloadCheckAtMillis;
    private long nextStuckCheckAtMillis;
    private long reviveBackoffUntilMillis;
    private long nextShopAtMillis;
    private long nextRefillAtMillis;
    private long nextEmergencyTeleportAtMillis;
    private long nextPowerUpAtMillis;
    private long powerUpChaseSinceMillis;
    private UUID powerUpTargetId;
    private long downedSinceMillis;
    private int lastKillCount = -1;
    private long lastKillAtMillis;
    private long lastMoveAtMillis;
    private String lastAction = "idle";
    private long lastSawTargetAtMillis;
    private org.bukkit.Location orderLocation;
    private String orderType;
    private long orderUntilMillis;
    private int orderRound = -1;
    private boolean followToggle;
    private int saveOneRound = -1;
    private float scanTargetYaw;
    private long scanHoldUntilMillis;
    private boolean scanInitialized;
    private long blockUntilMillis;
    private long blockCooldownUntilMillis;
    private boolean sawShoppingSpree;
    private boolean supportHealer;
    private boolean economyYielding;
    private long lastYieldShotAtMillis;
    private int chestDesire = 80;
    private int lastDesireRecoveryRound = -1;
    private boolean chestGaveUpThisRound;
    private boolean chestRollDecisionPending = true;
    private String lastScoredChestReveal = "";
    private String stage = "前期发育";
    private String lastAnnouncedStage = "";
    private long lastAnnounceAtMillis;
    private int lastLateRefillRound = -1;
    private int boothReachedRound = -1;
    private int boothAbandonedRound = -1;
    private long giantPeekUntilMillis;
    private Location committedHuntGoal;
    private UUID committedHuntTargetId;
    private long huntCommitUntilMillis;
    private final Map<UUID, RememberedPowerUp> rememberedPowerUps = new HashMap<>();
    private final java.util.Set<UUID> abandonedPowerUps = new java.util.HashSet<>();
    private UUID powerUpJumpTrackedId;
    private Location powerUpJumpAnchor;
    private int powerUpSameSpotJumps;
    private boolean powerUpWasAirborne;
    private long nextSprintModeRollAtMillis;
    private boolean randomSprintJumpMode;
    private boolean randomWalkOnlyMode;
    private double traineeStrafeAngle = Double.NaN;
    private long traineeStrafeUntilMillis;
    private UUID traineeMentorUuid;
    private long traineeRoamModeUntilMillis;
    private boolean traineeFollowMentorMode;
    private Location traineeRoamGoal;
    private String traineeWatchedWindowId;
    private long traineeWatchedWindowUntilMillis;
    private long midLastMimickedZapperEventAtMillis;
    private long midPendingZapperRollAtMillis;

    public record RememberedPowerUp(UUID entityId, Location location, Material material,
                                    long firstSeenAtMillis) {
    }

    public CompanionHandle(final int slot, final String name, final Player player,
                           final Object containerHandle, final UUID ownerId,
                           final CompanionTier tier, final EnumSet<CompanionAbility> abilities) {
        this.slot = slot;
        this.name = name;
        this.uuid = player.getUniqueId();
        this.containerHandle = containerHandle;
        this.ownerId = ownerId;
        this.tier = tier;
        this.abilities = EnumSet.copyOf(abilities);
    }

    public int slot() {
        return slot;
    }

    public String name() {
        return name;
    }

    public UUID uuid() {
        return uuid;
    }

    public Object containerHandle() {
        return containerHandle;
    }

    public UUID ownerId() {
        return ownerId;
    }

    public CompanionTier tier() {
        return tier;
    }

    public void setTier(final CompanionTier tier) {
        if (tier != null) {
            this.tier = tier;
        }
    }

    public EnumSet<CompanionAbility> abilities() {
        return EnumSet.copyOf(abilities);
    }

    public void setAbilities(final EnumSet<CompanionAbility> abilities) {
        if (abilities != null) {
            this.abilities = EnumSet.copyOf(abilities);
        }
    }

    public boolean has(final CompanionAbility ability) {
        return abilities.contains(ability);
    }

    public long nextDecisionAtMillis() {
        return nextDecisionAtMillis;
    }

    public void setNextDecisionAtMillis(final long value) {
        this.nextDecisionAtMillis = value;
    }

    public long nextReloadCheckAtMillis() {
        return nextReloadCheckAtMillis;
    }

    public void setNextReloadCheckAtMillis(final long value) {
        this.nextReloadCheckAtMillis = value;
    }

    public long nextStuckCheckAtMillis() {
        return nextStuckCheckAtMillis;
    }

    public void setNextStuckCheckAtMillis(final long value) {
        this.nextStuckCheckAtMillis = value;
    }

    public long reviveBackoffUntilMillis() {
        return reviveBackoffUntilMillis;
    }

    public void setReviveBackoffUntilMillis(final long value) {
        this.reviveBackoffUntilMillis = value;
    }

    public long nextShopAtMillis() {
        return nextShopAtMillis;
    }

    public void setNextShopAtMillis(final long value) {
        this.nextShopAtMillis = value;
    }

    public long nextRefillAtMillis() {
        return nextRefillAtMillis;
    }

    public void setNextRefillAtMillis(final long value) {
        this.nextRefillAtMillis = value;
    }

    public long nextEmergencyTeleportAtMillis() {
        return nextEmergencyTeleportAtMillis;
    }

    public void setNextEmergencyTeleportAtMillis(final long value) {
        this.nextEmergencyTeleportAtMillis = value;
    }

    public long nextPowerUpAtMillis() {
        return nextPowerUpAtMillis;
    }

    public void setNextPowerUpAtMillis(final long value) {
        this.nextPowerUpAtMillis = value;
    }

    public long powerUpChaseSinceMillis() {
        return powerUpChaseSinceMillis;
    }

    public UUID powerUpTargetId() {
        return powerUpTargetId;
    }

    public void beginPowerUpChase(final UUID targetId, final long now) {
        if (targetId == null || !targetId.equals(powerUpTargetId)) {
            powerUpTargetId = targetId;
            powerUpChaseSinceMillis = now;
        }
    }

    public void clearPowerUpChase() {
        powerUpTargetId = null;
        powerUpChaseSinceMillis = 0L;
        powerUpJumpTrackedId = null;
        powerUpJumpAnchor = null;
        powerUpSameSpotJumps = 0;
        powerUpWasAirborne = false;
    }

    public boolean isPowerUpAbandoned(final UUID entityId) {
        return entityId != null && abandonedPowerUps.contains(entityId);
    }

    public void abandonPowerUp(final UUID entityId) {
        if (entityId != null) {
            abandonedPowerUps.add(entityId);
            rememberedPowerUps.remove(entityId);
        }
    }

    /**
     * Tracks repeated upward jumps right beside the Power-Up (e.g. dropped behind a window barricade).
     * Only counts genuine upward jumps ({@code vy > 0.22}) while within 3.5m of the item and within
     * 1.5m of the same spot, so stepping over flowerbed curbs/slabs en route never falsely abandons!
     */
    public boolean recordPowerUpChaseJump(final UUID entityId, final Location botLoc,
                                          final Location itemLoc, final boolean onGround,
                                          final double velY) {
        if (entityId == null || botLoc == null || itemLoc == null) {
            return false;
        }
        // Only treat repeated jumping as "stuck at window" when already right next to the Power-Up (<= 3.5m)
        if (botLoc.distanceSquared(itemLoc) > 3.5 * 3.5) {
            powerUpJumpAnchor = null;
            powerUpSameSpotJumps = 0;
            powerUpWasAirborne = !onGround;
            return false;
        }
        if (!entityId.equals(powerUpJumpTrackedId) || powerUpJumpAnchor == null
                || !botLoc.getWorld().equals(powerUpJumpAnchor.getWorld())) {
            powerUpJumpTrackedId = entityId;
            powerUpJumpAnchor = botLoc.clone();
            powerUpSameSpotJumps = 0;
            powerUpWasAirborne = !onGround;
            return false;
        }
        final double dx = botLoc.getX() - powerUpJumpAnchor.getX();
        final double dz = botLoc.getZ() - powerUpJumpAnchor.getZ();
        if (dx * dx + dz * dz > 1.5 * 1.5) {
            powerUpJumpAnchor = botLoc.clone();
            powerUpSameSpotJumps = 0;
            powerUpWasAirborne = !onGround;
            return false;
        }
        final boolean airborne = !onGround;
        if (airborne && !powerUpWasAirborne && velY > 0.22) {
            powerUpSameSpotJumps++;
        }
        powerUpWasAirborne = airborne;
        if (powerUpSameSpotJumps >= 3) {
            abandonPowerUp(entityId);
            clearPowerUpChase();
            return true;
        }
        return false;
    }

    public long downedSinceMillis() {
        return downedSinceMillis;
    }

    public void setDownedSinceMillis(final long value) {
        this.downedSinceMillis = value;
    }

    public void observeKills(final int kills, final long now) {
        if (lastKillCount != kills) {
            lastKillCount = kills;
            lastKillAtMillis = now;
        } else if (lastKillAtMillis == 0L) {
            lastKillAtMillis = now;
        }
    }

    public boolean noKillFor(final long now, final long durationMillis) {
        return lastKillAtMillis > 0L && now - lastKillAtMillis >= durationMillis;
    }

    public long lastMoveAtMillis() {
        return lastMoveAtMillis;
    }

    public void setLastMoveAtMillis(final long value) {
        this.lastMoveAtMillis = value;
    }

    public String lastAction() {
        return lastAction;
    }

    public void setLastAction(final String lastAction) {
        this.lastAction = lastAction;
    }

    public long lastSawTargetAtMillis() {
        return lastSawTargetAtMillis;
    }

    public void setLastSawTargetAtMillis(final long value) {
        this.lastSawTargetAtMillis = value;
    }

    public org.bukkit.Location orderLocation() {
        return orderLocation;
    }

    public String orderType() {
        return orderType;
    }

    public long orderUntilMillis() {
        return orderUntilMillis;
    }

    public int orderRound() {
        return orderRound;
    }

    public void setOrder(final String type, final org.bukkit.Location location,
                         final long untilMillis, final int round) {
        this.orderType = type;
        this.orderLocation = location == null ? null : location.clone();
        this.orderUntilMillis = untilMillis;
        this.orderRound = round;
    }

    public void clearOrder() {
        this.orderType = null;
        this.orderLocation = null;
        this.orderUntilMillis = 0L;
        this.orderRound = -1;
    }

    public boolean followToggle() {
        return followToggle;
    }

    public void setFollowToggle(final boolean followToggle) {
        this.followToggle = followToggle;
    }

    public int saveOneRound() {
        return saveOneRound;
    }

    public void setSaveOneRound(final int saveOneRound) {
        this.saveOneRound = saveOneRound;
    }

    public float scanTargetYaw() {
        return scanTargetYaw;
    }

    public void setScanTargetYaw(final float scanTargetYaw) {
        this.scanTargetYaw = scanTargetYaw;
        this.scanInitialized = true;
    }

    public boolean scanInitialized() {
        return scanInitialized;
    }

    public long scanHoldUntilMillis() {
        return scanHoldUntilMillis;
    }

    public void setScanHoldUntilMillis(final long scanHoldUntilMillis) {
        this.scanHoldUntilMillis = scanHoldUntilMillis;
    }

    public long blockUntilMillis() {
        return blockUntilMillis;
    }

    public void setBlockUntilMillis(final long blockUntilMillis) {
        this.blockUntilMillis = blockUntilMillis;
    }

    public long blockCooldownUntilMillis() {
        return blockCooldownUntilMillis;
    }

    public void setBlockCooldownUntilMillis(final long blockCooldownUntilMillis) {
        this.blockCooldownUntilMillis = blockCooldownUntilMillis;
    }

    public boolean sawShoppingSpree() {
        return sawShoppingSpree;
    }

    public void markSawShoppingSpree() {
        this.sawShoppingSpree = true;
    }

    public boolean isSupportHealer() {
        return supportHealer;
    }

    public void setSupportHealer(final boolean supportHealer) {
        this.supportHealer = supportHealer;
    }

    public boolean isEconomyYielding() {
        return economyYielding;
    }

    public void setEconomyYielding(final boolean economyYielding) {
        this.economyYielding = economyYielding;
    }

    public long lastYieldShotAtMillis() {
        return lastYieldShotAtMillis;
    }

    public void setLastYieldShotAtMillis(final long lastYieldShotAtMillis) {
        this.lastYieldShotAtMillis = lastYieldShotAtMillis;
    }

    public int chestDesire() {
        return chestDesire;
    }

    public void adjustChestDesire(final int delta) {
        this.chestDesire = Math.max(-5, Math.min(100, this.chestDesire + delta));
    }

    /**
     * Called once per tick with the current round: recovers +10 chest desire on every new
     * round (up to 100) and resets the per-round give-up flag so the bot can evaluate
     * {@code min(100, chestDesire * 2)%} before each chest roll attempt.
     */
    public void onRoundObserved(final int round) {
        if (round <= 0 || round == lastDesireRecoveryRound) {
            return;
        }
        if (lastDesireRecoveryRound > 0 && round > lastDesireRecoveryRound) {
            adjustChestDesire(10);
        }
        lastDesireRecoveryRound = round;
        chestGaveUpThisRound = false;
        chestRollDecisionPending = true;
    }

    /**
     * Per-roll willingness check: evaluates {@code min(100, chestDesire * 2)%} once before
     * each chest roll; if the check fails, the bot gives up normal chest rolling for the
     * remainder of this round.
     */
    public boolean wantsChestRollThisRound(final int round) {
        onRoundObserved(round);
        if (chestGaveUpThisRound) {
            return false;
        }
        if (chestRollDecisionPending) {
            chestRollDecisionPending = false;
            final int chance = Math.max(0, Math.min(100, chestDesire * 2));
            if (chance <= 0 || (chance < 100
                    && java.util.concurrent.ThreadLocalRandom.current().nextInt(100) >= chance)) {
                chestGaveUpThisRound = true;
                return false;
            }
        }
        return true;
    }

    /** Marks that a normal-price chest roll was just executed so the next roll re-evaluates probability. */
    public void markChestRollAttempted() {
        this.chestRollDecisionPending = true;
    }

    public boolean markChestRevealScored(final String revealKey) {
        if (revealKey == null || revealKey.equals(lastScoredChestReveal)) {
            return false;
        }
        lastScoredChestReveal = revealKey;
        return true;
    }

    public void rememberPowerUp(final UUID entityId, final Location location,
                                final Material material, final long now) {
        if (entityId == null || location == null || material == null) {
            return;
        }
        rememberedPowerUps.compute(entityId, (id, existing) -> new RememberedPowerUp(
                entityId, location.clone(), material,
                existing != null ? existing.firstSeenAtMillis() : now));
    }

    public void forgetPowerUp(final UUID entityId) {
        rememberedPowerUps.remove(entityId);
    }

    public Collection<RememberedPowerUp> rememberedPowerUps() {
        return java.util.List.copyOf(rememberedPowerUps.values());
    }

    public String stage() {
        return stage;
    }

    public int lastLateRefillRound() {
        return lastLateRefillRound;
    }

    public void setLastLateRefillRound(final int round) {
        this.lastLateRefillRound = round;
    }

    public int boothReachedRound() {
        return boothReachedRound;
    }

    public void setBoothReachedRound(final int round) {
        this.boothReachedRound = round;
    }

    public int boothAbandonedRound() {
        return boothAbandonedRound;
    }

    public void setBoothAbandonedRound(final int round) {
        this.boothAbandonedRound = round;
    }

    public long giantPeekUntilMillis() {
        return giantPeekUntilMillis;
    }

    public void setGiantPeekUntilMillis(final long giantPeekUntilMillis) {
        this.giantPeekUntilMillis = giantPeekUntilMillis;
    }

    public Location committedHuntGoal() {
        return committedHuntGoal;
    }

    public UUID committedHuntTargetId() {
        return committedHuntTargetId;
    }

    public long huntCommitUntilMillis() {
        return huntCommitUntilMillis;
    }

    public void commitHuntGoal(final Location goal, final UUID targetId, final long untilMillis) {
        this.committedHuntGoal = goal == null ? null : goal.clone();
        this.committedHuntTargetId = targetId;
        this.huntCommitUntilMillis = untilMillis;
    }

    public void clearHuntCommit() {
        this.committedHuntGoal = null;
        this.committedHuntTargetId = null;
        this.huntCommitUntilMillis = 0L;
    }

    public boolean randomSprintJumpActive(final long now) {
        rollRandomMovementHabit(now);
        return randomSprintJumpMode;
    }

    public boolean randomWalkOnlyActive(final long now) {
        rollRandomMovementHabit(now);
        return randomWalkOnlyMode;
    }

    private void rollRandomMovementHabit(final long now) {
        if (now < nextSprintModeRollAtMillis) {
            return;
        }
        final java.util.concurrent.ThreadLocalRandom rng = java.util.concurrent.ThreadLocalRandom.current();
        nextSprintModeRollAtMillis = now + 2_200L + rng.nextLong(2_600L);
        final int roll = rng.nextInt(100);
        // Randomly alternate between flat sprinting, sporadic sprint-jumping, and casual walking
        randomSprintJumpMode = roll < 38;
        randomWalkOnlyMode = roll >= 78;
    }

    public double traineeStrafeAngle() {
        return traineeStrafeAngle;
    }

    public long traineeStrafeUntilMillis() {
        return traineeStrafeUntilMillis;
    }

    public void setTraineeStrafe(final double angle, final long untilMillis) {
        this.traineeStrafeAngle = angle;
        this.traineeStrafeUntilMillis = untilMillis;
    }

    public UUID traineeMentorUuid() {
        return traineeMentorUuid;
    }

    public boolean traineeFollowMentorMode() {
        return traineeFollowMentorMode;
    }

    public long traineeRoamModeUntilMillis() {
        return traineeRoamModeUntilMillis;
    }

    public void setTraineeRoamMode(final boolean followMentor, final UUID mentorUuid, final long untilMillis) {
        this.traineeFollowMentorMode = followMentor;
        this.traineeMentorUuid = mentorUuid;
        this.traineeRoamModeUntilMillis = untilMillis;
    }

    public Location traineeRoamGoal() {
        return traineeRoamGoal;
    }

    public void setTraineeRoamGoal(final Location goal) {
        this.traineeRoamGoal = goal == null ? null : goal.clone();
    }

    public String traineeWatchedWindowId() {
        return traineeWatchedWindowId;
    }

    public long traineeWatchedWindowUntilMillis() {
        return traineeWatchedWindowUntilMillis;
    }

    public void setTraineeWatchedWindow(final String windowId, final long untilMillis) {
        this.traineeWatchedWindowId = windowId;
        this.traineeWatchedWindowUntilMillis = untilMillis;
    }

    public void clearTraineeWatchedWindow() {
        this.traineeWatchedWindowId = null;
        this.traineeWatchedWindowUntilMillis = 0L;
    }

    public long midLastMimickedZapperEventAtMillis() {
        return midLastMimickedZapperEventAtMillis;
    }

    public void setMidLastMimickedZapperEventAtMillis(final long value) {
        this.midLastMimickedZapperEventAtMillis = value;
    }

    public long midPendingZapperRollAtMillis() {
        return midPendingZapperRollAtMillis;
    }

    public void setMidPendingZapperRollAtMillis(final long value) {
        this.midPendingZapperRollAtMillis = value;
    }

    public boolean updateStage(final String newStage, final long now) {
        if (newStage == null || newStage.isBlank()) {
            return false;
        }
        this.stage = newStage;
        if (!newStage.equals(lastAnnouncedStage) && now - lastAnnounceAtMillis >= 3_500L) {
            lastAnnouncedStage = newStage;
            lastAnnounceAtMillis = now;
            return true;
        }
        return false;
    }
}
