package io.github.zombiesaa.companion.brain;

import io.github.zombiesaa.companion.brain.CompanionPathfinder.DangerZone;
import io.github.zombiesaa.companion.brain.CompanionPathfinder.MoveType;
import io.github.zombiesaa.companion.brain.CompanionPathfinder.PathContext;
import io.github.zombiesaa.companion.brain.CompanionPathfinder.PathStep;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Server-side movement controller for fake players powered by Baritone-style
 * {@link CompanionPathfinder} and real NMS ground physics ({@link ServerPlayerInput}).
 *
 * <p>Key guarantees:</p>
 * <ul>
 *   <li>Never teleports the fake player during normal movement or unstuck.</li>
 *   <li>Never enables flight; gravity and AABB collision run every server tick.</li>
 *   <li>Tracks per-bot reserved path tiles and applies real-time ally separation
 *       so multiple companions naturally fan out instead of stacking together.</li>
 * </ul>
 */
public final class CompanionNavigator {
    /** Priority tiers for pathing leases so lower/equal-priority modules never overwrite an active path mid-move. */
    public enum NavPriority {
        IDLE(900L),
        COMBAT(800L),
        OBJECTIVE(1_100L),
        DODGE(500L),
        CRITICAL(600L);

        private final long commitMillis;

        NavPriority(final long commitMillis) {
            this.commitMillis = commitMillis;
        }

        public long commitMillis() {
            return commitMillis;
        }
    }

    private record NavLease(NavPriority priority, Location target, long untilMillis) {
    }

    /** Optional per-entity dodge weight & threat classification (matches AutoDodge.java). */
    public interface ThreatClassifier {
        double weight(LivingEntity entity, double edgeDist);

        boolean isHighThreat(LivingEntity entity);

        boolean isProtectedBlob(LivingEntity entity);
    }

    private static final double ALLY_SEPARATION_RADIUS = 2.1;
    private static final double ALLY_SEPARATION_STRENGTH = 0.085;
    private static final long REPATH_INTERVAL_MILLIS = 2_000L;
    private static final long STUCK_REPATH_MILLIS = 900L;

    private record Intent(Location target, double stopDistance, double speed,
                          boolean urgent, boolean allowSprintJump) {
    }

    private record BoothHold(Location target, double speed, boolean jumpIfLow,
                             boolean braceWallX, int braceCornerZ, float defaultYaw, float defaultPitch,
                             long untilMillis) {
    }

    private static final class PathState {
        private final Location target;
        private final List<PathStep> steps;
        private final long computedAt;
        private final double speed;
        private final double stopDistance;
        private final boolean urgent;
        private final boolean allowSprintJump;
        private int index = 1;

        private PathState(final Location target, final List<PathStep> steps,
                          final long computedAt, final double speed, final double stopDistance,
                          final boolean urgent, final boolean allowSprintJump) {
            this.target = target;
            this.steps = steps;
            this.computedAt = computedAt;
            this.speed = speed;
            this.stopDistance = stopDistance;
            this.urgent = urgent;
            this.allowSprintJump = allowSprintJump;
        }
    }

    private static final class DodgeState {
        private final Location target;
        private final long untilMillis;

        private DodgeState(final Location target, final long untilMillis) {
            this.target = target;
            this.untilMillis = untilMillis;
        }
    }

    private final Map<UUID, Intent> intents = new HashMap<>();
    private final Map<UUID, BoothHold> boothHolds = new HashMap<>();
    private final Map<UUID, PathState> paths = new HashMap<>();
    private final Map<UUID, Set<Long>> reservedByBot = new HashMap<>();
    private final Map<UUID, Float> currentYaws = new HashMap<>();
    private final Map<UUID, DodgeState> dodges = new HashMap<>();
    private final Map<UUID, NavLease> navLeases = new HashMap<>();
    private final Map<UUID, Double> lastMoveAngles = new HashMap<>();
    private final Map<UUID, Long> lastProgressAt = new HashMap<>();
    private final Map<UUID, Location> lastPositions = new HashMap<>();
    private final Map<UUID, Long> aimLockedUntil = new HashMap<>();
    private final Set<UUID> pendingLipJump = new HashSet<>();

    // Per-tick shared world state refreshed by CompanionManager before ticking bots
    private Set<Long> closedDoorBlocks = Set.of();
    private List<Player> activeCompanions = List.of();
    private List<DangerZone> dangerZones = List.of();
    private Set<UUID> ignoreDangerZoneBots = Set.of();

    public void updateFrameContext(final Set<Long> closedDoorBlocks,
                                   final List<Player> activeCompanions) {
        updateFrameContext(closedDoorBlocks, activeCompanions, List.of(), Set.of());
    }

    public void updateFrameContext(final Set<Long> closedDoorBlocks,
                                   final List<Player> activeCompanions,
                                   final List<DangerZone> dangerZones) {
        updateFrameContext(closedDoorBlocks, activeCompanions, dangerZones, Set.of());
    }

    public void updateFrameContext(final Set<Long> closedDoorBlocks,
                                   final List<Player> activeCompanions,
                                   final List<DangerZone> dangerZones,
                                   final Set<UUID> ignoreDangerZoneBots) {
        this.closedDoorBlocks = closedDoorBlocks == null ? Set.of() : closedDoorBlocks;
        this.activeCompanions = activeCompanions == null ? List.of() : activeCompanions;
        this.dangerZones = dangerZones == null ? List.of() : dangerZones;
        this.ignoreDangerZoneBots = ignoreDangerZoneBots == null ? Set.of() : ignoreDangerZoneBots;
    }

    /** Returns true if walls/doors block at least half of compass escape directions (wall-pinned or cornered). */
    public boolean isCornered(final Player player) {
        if (player == null || player.getWorld() == null) {
            return false;
        }
        int open = 0;
        for (int i = 0; i < 16; i++) {
            final double angle = (Math.PI * 2.0 * i) / 16.0;
            if (directionClearance(player, Math.cos(angle), Math.sin(angle)) > 0.0
                    && deepOpenClearance(player, Math.cos(angle), Math.sin(angle)) >= 0.30) {
                open++;
            }
        }
        return open <= 8;
    }

    public void prepare(final Player player) {
        ServerPlayerInput.prepare(player);
        if (player != null) {
            currentYaws.put(player.getUniqueId(), player.getLocation().getYaw());
            lastProgressAt.put(player.getUniqueId(), System.currentTimeMillis());
            lastPositions.put(player.getUniqueId(), player.getLocation().clone());
        }
    }

    public void syncLocale(final Player bot, final Player reference) {
        ServerPlayerInput.syncLocale(bot, reference);
    }

    public void applyClassicSteveSkin(final Player bot) {
        ServerPlayerInput.applyClassicSteveSkin(bot);
    }

    public void applyCompanionSkin(final Player bot, final int skinIndex) {
        ServerPlayerInput.applyCompanionSkin(bot, skinIndex);
    }

    public int companionSkinCount() {
        return ServerPlayerInput.companionSkinCount();
    }

    /** Synchronizes navigator's tracked yaw after an external smooth aim turn so movement never snaps back. */
    public void syncYaw(final Player player, final float yaw) {
        if (player != null) {
            currentYaws.put(player.getUniqueId(), yaw);
        }
    }

    /**
     * Returns true while the bot is actively midair during a forward sprint-jump
     * (or on a sprint-jump path while sprinting forward off the ground).
     * Brain combat/glance routines use this to avoid unnatural midair head snaps.
     */
    public boolean isSprintJumping(final Player player) {
        if (player == null || !player.isOnline()) {
            return false;
        }
        final UUID id = player.getUniqueId();
        final PathState path = paths.get(id);
        final Intent intent = intents.get(id);
        final boolean onSprintJumpRoute = (path != null && path.allowSprintJump)
                || (intent != null && intent.allowSprintJump);
        return onSprintJumpRoute && (!player.isOnGround() || player.isSprinting());
    }

    /** True whenever the bot is actively following a path, intent, or dodge vector (should look where it runs). */
    public boolean isActivelyMoving(final Player player) {
        if (player == null || !player.isOnline()) {
            return false;
        }
        final UUID id = player.getUniqueId();
        if (paths.containsKey(id) || intents.containsKey(id) || dodges.containsKey(id)) {
            return true;
        }
        if (player.isSprinting()) {
            return true;
        }
        final Vector v = player.getVelocity();
        return (v.getX() * v.getX() + v.getZ() * v.getZ()) > 0.0025;
    }

    /** Suppresses movement yaw override briefly while the bot is actively aiming at a zombie. */
    public void lockAimBriefly(final Player player, final long durationMillis) {
        if (player != null) {
            aimLockedUntil.put(player.getUniqueId(), System.currentTimeMillis() + durationMillis);
        }
    }

    /** Clears any lingering aim lock so urgent sprinting looks cleanly forward immediately. */
    public void clearAimLock(final Player player) {
        if (player != null) {
            aimLockedUntil.remove(player.getUniqueId());
        }
    }

    public void moveToward(final Player player, final Location target, final double stopDistance,
                           final double speed) {
        moveToward(player, target, stopDistance, speed, Math.max(1, (int) Math.floor(stopDistance)));
    }

    public void holdExactSpot(final Player player, final Location target, final double speed,
                              final boolean jumpIfLow, final boolean braceWallX,
                              final float defaultYaw, final float defaultPitch,
                              final long durationMillis) {
        holdExactSpot(player, target, speed, jumpIfLow, braceWallX, 0, defaultYaw, defaultPitch, durationMillis);
    }

    /**
     * Precision spot-hold controller for the Park Entrance late-game booth (y=73 ledge):
     * suppresses normal ally Boids repulsion (so 3 companions never push each other off
     * the booth!), optionally hops up onto the trapdoor/ledge, and applies world-space
     * wall+corner brace force (+X back wall + optional ±Z corner wall) completely
     * independent of where the bot is aiming so it stays wedged safely inside the corner!
     */
    public void holdExactSpot(final Player player, final Location target, final double speed,
                              final boolean jumpIfLow, final boolean braceWallX,
                              final int braceCornerZ, final float defaultYaw, final float defaultPitch,
                              final long durationMillis) {
        if (player == null || target == null || target.getWorld() == null
                || !target.getWorld().equals(player.getWorld())) {
            return;
        }
        final UUID id = player.getUniqueId();
        paths.remove(id);
        intents.remove(id);
        dodges.remove(id);
        reservedByBot.remove(id);
        navLeases.put(id, new NavLease(NavPriority.CRITICAL, target.clone(),
                System.currentTimeMillis() + Math.max(150L, durationMillis)));
        boothHolds.put(id, new BoothHold(target.clone(), speed, jumpIfLow, braceWallX, braceCornerZ,
                defaultYaw, defaultPitch, System.currentTimeMillis() + Math.max(150L, durationMillis)));
    }

    public boolean hasActiveDodge(final Player player) {
        if (player == null) {
            return false;
        }
        final DodgeState state = dodges.get(player.getUniqueId());
        return state != null && System.currentTimeMillis() < state.untilMillis;
    }

    private boolean canAcquireNavLease(final UUID id, final NavPriority priority,
                                       final Location target, final long now) {
        final NavLease lease = navLeases.get(id);
        if (lease == null || now >= lease.untilMillis) {
            return true;
        }
        final boolean hasActiveMove = paths.containsKey(id) || intents.containsKey(id) || boothHolds.containsKey(id);
        if (!hasActiveMove) {
            return true;
        }
        if (priority.ordinal() > lease.priority.ordinal()) {
            return true; // Strictly higher priority preempts immediately
        }
        if (priority.ordinal() < lease.priority.ordinal()) {
            return false; // Never let lower priority overwrite an active higher-priority path
        }
        // Equal priority: allow refreshing the SAME destination, block switching to a conflicting target mid-lease
        return lease.target != null && target != null
                && lease.target.getWorld() != null && lease.target.getWorld().equals(target.getWorld())
                && lease.target.distanceSquared(target) < 2.25;
    }

    public void clearExactSpot(final Player player) {
        if (player != null) {
            boothHolds.remove(player.getUniqueId());
        }
    }

    public void moveToward(final Player player, final Location target, final double stopDistance,
                           final double speed, final int goalRange) {
        moveToward(player, target, stopDistance, speed, goalRange, false, false, NavPriority.COMBAT);
    }

    public void moveToward(final Player player, final Location target, final double stopDistance,
                           final double speed, final int goalRange, final NavPriority priority) {
        moveToward(player, target, stopDistance, speed, goalRange, false, false,
                priority == null ? NavPriority.COMBAT : priority);
    }

    public void moveToward(final Player player, final Location target, final double stopDistance,
                           final double speed, final int goalRange, final boolean allowSprintJump,
                           final NavPriority priority) {
        moveToward(player, target, stopDistance, speed, goalRange, false, allowSprintJump,
                priority == null ? NavPriority.COMBAT : priority);
    }

    /** Forward sprint-jump pathing (rest refill / breakout): respects DangerZones, allows forward sprint-jumping. */
    public void moveTowardSprintJump(final Player player, final Location target, final double stopDistance,
                                     final double speed, final int goalRange) {
        moveToward(player, target, stopDistance, speed, goalRange, false, true, NavPriority.OBJECTIVE);
    }

    /** Urgent forward sprint-jump pathing (R40+ booth entry / pre-round refill & return): never detours for danger zones. */
    public void moveTowardUrgent(final Player player, final Location target, final double stopDistance,
                                 final double speed, final int goalRange) {
        clearAimLock(player);
        moveToward(player, target, stopDistance, speed, goalRange, true, true, NavPriority.CRITICAL);
    }

    private void moveToward(final Player player, final Location target, final double stopDistance,
                            final double speed, final int goalRange, final boolean urgent,
                            final boolean allowSprintJump, final NavPriority priority) {
        if (player == null || target == null || target.getWorld() == null
                || !target.getWorld().equals(player.getWorld())) {
            return;
        }
        final UUID id = player.getUniqueId();
        final long now = System.currentTimeMillis();
        if (!canAcquireNavLease(id, priority, target, now)) {
            return;
        }
        boothHolds.remove(id);
        final PathState previous = paths.get(id);
        // Never throw away an active path mid-sprint-jump!
        // For urgent static destinations (booth rush / rest refill), keep the computed smooth path
        // until arrival or stuck-repath; for normal paths, never repath while airborne unless in danger.
        if (previous != null && previous.urgent == urgent
                && previous.allowSprintJump == allowSprintJump
                && previous.target.distanceSquared(target) < 2.25
                && (urgent
                || (!isUpcomingPathInDanger(previous)
                && (now - previous.computedAt <= REPATH_INTERVAL_MILLIS || !player.isOnGround())))) {
            navLeases.put(id, new NavLease(priority, target.clone(), now + priority.commitMillis()));
            return;
        }
        // If we are mid-air on a jump and still have an active path to the same goal, wait until landing to repath
        if (!player.isOnGround() && previous != null && previous.target.distanceSquared(target) < 4.0) {
            return;
        }

        final PathContext context = buildPathContext(player, goalRange, urgent);
        final List<PathStep> rawSteps = CompanionPathfinder.findPathSteps(
                player.getWorld(), player.getLocation(), target, context);
        navLeases.put(id, new NavLease(priority, target.clone(), now + priority.commitMillis()));
        if (rawSteps.size() > 1) {
            final List<PathStep> smoothed = smoothPath(player.getWorld(), rawSteps, urgent);
            paths.put(id, new PathState(target.clone(), smoothed, now, speed, stopDistance, urgent, allowSprintJump));
            intents.remove(id);
            updateReservations(id, smoothed, 1);
            return;
        }

        // If already within stopDistance or right next to target, fall back to short direct steer
        paths.remove(id);
        reservedByBot.remove(id);
        intents.put(id, new Intent(target.clone(), stopDistance, speed, urgent, allowSprintJump));
    }

    /** Called exactly once per server tick per companion by CompanionManager. */
    public void tick(final Player player) {
        if (player == null || !player.isOnline()) {
            return;
        }
        final UUID id = player.getUniqueId();
        final BoothHold hold = boothHolds.get(id);
        if (hold != null) {
            if (System.currentTimeMillis() <= hold.untilMillis()) {
                stepBoothHold(player, hold);
                return;
            }
            boothHolds.remove(id);
        }
        final PathState state = paths.get(id);
        if (state != null) {
            followPath(player, state);
            return;
        }
        final Intent intent = intents.get(id);
        if (intent != null) {
            steerDirect(player, intent.target, intent.stopDistance, intent.speed,
                    MoveType.TRAVERSE, true, intent.urgent, intent.allowSprintJump);
            return;
        }
        // Even when idle/braking, apply gentle separation if overlapping another bot + gravity
        final Vector sep = computeSeparation(player);
        if (sep.lengthSquared() > 0.0004) {
            final float yaw = smoothYaw(player, sep);
            ServerPlayerInput.stepPhysics(player, sep.getX(), sep.getZ(), false, false,
                    yaw, !isAimLocked(id));
        } else {
            ServerPlayerInput.brakePhysics(player);
        }
    }

    /**
     * 16-direction reactive combat strafe with sibling-companion repulsion so
     * multiple companions fan out around threats instead of dodging into each other.
     */
    public boolean dodge(final Player player, final List<LivingEntity> threats,
                         final double preferredDistance, final double speed,
                         final long cooldownMillis) {
        return dodge(player, threats, preferredDistance, speed, cooldownMillis, null);
    }

    /**
     * 16-direction reactive combat strafe with differentiated threat weights,
     * high-threat active retreat, Coffee TNT / danger-zone repulsion, and
     * sibling-companion repulsion so bots fan out cleanly.
     */
    public boolean dodge(final Player player, final List<LivingEntity> threats,
                         final double preferredDistance, final double speed,
                         final long cooldownMillis, final ThreatClassifier classifier) {
        return dodge(player, threats, preferredDistance, speed, cooldownMillis, classifier, true);
    }

    public boolean dodge(final Player player, final List<LivingEntity> threats,
                         final double preferredDistance, final double speed,
                         final long cooldownMillis, final ThreatClassifier classifier,
                         final boolean allowSprintJumpBreakout) {
        final boolean hasZoneDanger = !dangerZones.isEmpty();
        if (player == null || ((threats == null || threats.isEmpty()) && !hasZoneDanger)) {
            return false;
        }
        final List<LivingEntity> safeThreats = threats == null ? List.of() : threats;
        final UUID id = player.getUniqueId();
        final long now = System.currentTimeMillis();
        final DodgeState existing = dodges.get(id);
        if (existing != null && now < existing.untilMillis) {
            return true;
        }

        final Location current = player.getLocation();
        double nearest = Double.MAX_VALUE;
        LivingEntity primary = null;
        double primaryUrgency = -1.0;
        double nearestHighAngle = Double.NaN;
        double nearestHighDist = Double.MAX_VALUE;
        boolean nearestBlobClose = false;
        int closeCount = 0;
        final List<Double> threatAngles = new ArrayList<>();

        for (final LivingEntity threat : safeThreats) {
            if (threat == null || !threat.isValid() || !threat.getWorld().equals(player.getWorld())) {
                continue;
            }
            final double halfWidth = threat.getWidth() * 0.5;
            final double dx = threat.getLocation().getX() - current.getX();
            final double dz = threat.getLocation().getZ() - current.getZ();
            final double edgeDist = Math.max(0.2, Math.hypot(dx, dz) - halfWidth);
            if (edgeDist > 12.0) {
                continue;
            }
            final double angle = Math.atan2(dz, dx);
            threatAngles.add(angle);
            nearest = Math.min(nearest, edgeDist);
            if (edgeDist <= 4.8) {
                closeCount++;
            }
            final boolean isHigh = classifier != null && classifier.isHighThreat(threat);
            final boolean isBlob = classifier != null && classifier.isProtectedBlob(threat);
            final double baseWeight = classifier != null
                    ? classifier.weight(threat, edgeDist)
                    : (2.0 + 8.0 / Math.max(0.8, edgeDist) + (halfWidth >= 0.8 ? 2.5 : 0.0));
            final double urgency = baseWeight / (edgeDist + 0.5);
            if (urgency > primaryUrgency) {
                primaryUrgency = urgency;
                primary = threat;
            }
            if (isHigh && edgeDist < nearestHighDist) {
                nearestHighDist = edgeDist;
                nearestHighAngle = angle;
            }
            if (isBlob && edgeDist <= 3.2) {
                nearestBlobClose = true;
            }
        }

        // Also treat lethal DangerZones (Coffee TNT bombs & active Giant spawn warnings) as high-threat retreat anchors!
        double primaryZoneAngle = Double.NaN;
        double primaryZoneUrgency = -1.0;
        for (final DangerZone zone : dangerZones) {
            if (Math.abs(current.getY() - zone.y()) > 4.5) {
                continue;
            }
            final double zdx = zone.x() - current.getX();
            final double zdz = zone.z() - current.getZ();
            final double zDist = Math.max(0.2, Math.hypot(zdx, zdz));
            if (zDist > zone.avoidRadius() + 1.0) {
                continue;
            }
            final double zAngle = Math.atan2(zdz, zdx);
            final double zWeight = Math.min(16.0, zone.penalty() * 0.12);
            final double zUrgency = zWeight / (zDist + 0.5);
            if (zUrgency > primaryZoneUrgency) {
                primaryZoneUrgency = zUrgency;
                primaryZoneAngle = zAngle;
            }
            if (zone.penalty() >= 115.0 && zDist < nearestHighDist) {
                nearestHighDist = zDist;
                nearestHighAngle = zAngle;
            }
        }

        if (nearest == Double.MAX_VALUE && Double.isNaN(primaryZoneAngle)) {
            return false;
        }
        final boolean highThreatRetreat = nearestHighDist <= 10.5 || nearestBlobClose;
        final boolean surrounded = closeCount >= 2 && angularSpread(threatAngles) > Math.toRadians(110.0);

        // Different bots orbit in alternating directions (3.2s phase + strong heading inertia prevents left-right jitter!)
        final long phase = now / 3_200L;
        final int baseSign = ((id.hashCode() & 1) == 0) ? 1 : -1;
        final int strafeSign = ((phase & 1L) == 0L) ? baseSign : -baseSign;
        final Double previousAngle = lastMoveAngles.get(id);
        final List<Location> allies = allyLocations(player);

        double bestScore = Double.NEGATIVE_INFINITY;
        double bestAngle = Double.NaN;
        int openDirections = 0;
        final double[] clearances = new double[16];
        final double[] deepClearances = new double[16];

        for (int i = 0; i < 16; i++) {
            final double angle = (Math.PI * 2.0 * i) / 16.0;
            final double ux = Math.cos(angle);
            final double uz = Math.sin(angle);
            clearances[i] = directionClearance(player, ux, uz);
            if (clearances[i] > 0.0) {
                openDirections++;
                deepClearances[i] = deepOpenClearance(player, ux, uz);
            }
        }

        // Cornered / wall-pinned / surrounded breakout:
        // Trigger when walls/dead-ends leave <= 8 deep-open directions with a close threat (<= 3.8m),
        // OR when surrounded from multiple angles with a close threat (<= 3.2m)!
        int deepOpenDirs = 0;
        for (int i = 0; i < 16; i++) {
            if (clearances[i] > 0.0 && deepClearances[i] >= 0.30) {
                deepOpenDirs++;
            }
        }
        final boolean cornered = openDirections > 0
                && ((deepOpenDirs <= 8 && nearest <= 3.8)
                || (openDirections <= 6)
                || (surrounded && nearest <= 3.2));
        if (cornered) {
            double bestBreakScore = Double.NEGATIVE_INFINITY;
            double bestBreakAngle = Double.NaN;
            for (int i = 0; i < 16; i++) {
                if (clearances[i] <= 0.0) {
                    continue;
                }
                final double angle = (Math.PI * 2.0 * i) / 16.0;
                final double ux = Math.cos(angle);
                final double uz = Math.sin(angle);
                // Strongly favor directions leading into deep open space (4-6 blocks)
                double bScore = clearances[i] * 4.0 + deepClearances[i] * 9.0;
                // Find minimum lateral clearance from zombies along this escape ray
                double minMobGap = 6.0;
                for (final LivingEntity threat : safeThreats) {
                    if (threat == null || !threat.isValid() || !threat.getWorld().equals(player.getWorld())) {
                        continue;
                    }
                    final double halfWidth = threat.getWidth() * 0.5;
                    final double dx = threat.getLocation().getX() - current.getX();
                    final double dz = threat.getLocation().getZ() - current.getZ();
                    final double proj = dx * ux + dz * uz;
                    if (proj > -halfWidth && proj < 5.5 + halfWidth) {
                        final double perp = Math.max(0.0, Math.abs(dx * (-uz) + dz * ux) - halfWidth);
                        minMobGap = Math.min(minMobGap, perp);
                    }
                }
                bScore += Math.min(4.0, minMobGap) * 3.5;
                if (minMobGap < 0.9) {
                    bScore -= 6.0; // Avoid running straight through a zombie's chest if a gap exists
                }
                if (bScore > bestBreakScore) {
                    bestBreakScore = bScore;
                    bestBreakAngle = angle;
                }
            }
            if (!Double.isNaN(bestBreakAngle)) {
                final double ux = Math.cos(bestBreakAngle);
                final double uz = Math.sin(bestBreakAngle);
                Location escapeTarget = null;
                for (final double dist : new double[]{6.0, 4.8, 3.6, 2.4}) {
                    final Location cand = current.clone().add(ux * dist, 0.0, uz * dist);
                    if (CompanionPathfinder.canStandAt(player.getWorld(),
                            cand.getBlockX(), cand.getBlockY(), cand.getBlockZ(), closedDoorBlocks)) {
                        escapeTarget = cand;
                        break;
                    }
                }
                if (escapeTarget != null) {
                    lastMoveAngles.put(id, bestBreakAngle);
                    dodges.put(id, new DodgeState(escapeTarget.clone(), now + 850L));
                    // Clear aim lock so the bot immediately faces the escape flank and breaks out!
                    clearAimLock(player);
                    if (!allowSprintJumpBreakout) {
                        moveToward(player, escapeTarget, 1.0, Math.min(0.2806, speed), 1,
                                false, false, NavPriority.DODGE);
                    } else if (deepOpenDirs <= 6 || nearest <= 2.4) {
                        moveTowardUrgent(player, escapeTarget, 1.0, Math.min(0.285, speed * 1.08), 1);
                    } else {
                        moveTowardSprintJump(player, escapeTarget, 1.0, Math.min(0.285, speed * 1.06), 1);
                    }
                    return true;
                }
            }
        }

        final double primaryAngle = primary != null
                ? Math.atan2(primary.getLocation().getZ() - current.getZ(),
                primary.getLocation().getX() - current.getX())
                : primaryZoneAngle;
        final double tangentAngle = !Double.isNaN(primaryAngle)
                ? primaryAngle + strafeSign * (Math.PI * 0.5)
                : Double.NaN;

        for (int i = 0; i < 16; i++) {
            final double clearance = clearances[i];
            if (clearance <= 0.0) {
                continue;
            }
            final double angle = (Math.PI * 2.0 * i) / 16.0;
            final double ux = Math.cos(angle);
            final double uz = Math.sin(angle);
            // Include deepOpenClearance so the bot naturally kites into open plaza instead of dead-end corners
            double score = clearance * 3.4 + deepClearances[i] * 3.2;

            double minFutureDist = Double.MAX_VALUE;
            for (final LivingEntity threat : safeThreats) {
                if (threat == null || !threat.isValid() || !threat.getWorld().equals(player.getWorld())) {
                    continue;
                }
                final double halfWidth = threat.getWidth() * 0.5;
                final double dx = threat.getLocation().getX() - current.getX();
                final double dz = threat.getLocation().getZ() - current.getZ();
                final double centerDist = Math.hypot(dx, dz);
                final double edgeDist = Math.max(0.2, centerDist - halfWidth);
                if (edgeDist > 12.0) {
                    continue;
                }
                final boolean isHigh = classifier != null && classifier.isHighThreat(threat);
                final boolean isBlob = classifier != null && classifier.isProtectedBlob(threat);
                final double weight = classifier != null
                        ? classifier.weight(threat, edgeDist)
                        : (2.0 + 8.0 / Math.max(0.8, edgeDist)
                        + (edgeDist < 3.5 ? 4.5 : 0.0)
                        + (halfWidth >= 0.8 ? 2.5 : 0.0));
                final double futureCenterDist = Math.hypot(dx - ux * 1.8, dz - uz * 1.8);
                final double futureEdgeDist = Math.max(0.0, futureCenterDist - halfWidth);
                if (futureEdgeDist < minFutureDist) {
                    minFutureDist = futureEdgeDist;
                }
                final double delta = futureEdgeDist - edgeDist;
                if (classifier != null) {
                    // Exact AutoDodge.java differentiated repulsion curve
                    final double proxFactor = weight / Math.pow(edgeDist + 0.8,
                            (isHigh || isBlob) ? 1.25 : 1.6);
                    score += delta * proxFactor * (surrounded || isHigh || isBlob ? 5.0 : 3.0);
                    if (futureEdgeDist < 1.8) {
                        score -= weight * 4.0;
                    } else if ((isHigh || isBlob) && futureEdgeDist < 5.0) {
                        score -= weight * 1.8;
                    }
                } else {
                    score += delta * weight * 2.2;
                    if (futureEdgeDist < 1.8) {
                        score -= weight * 5.0;
                    }
                }
            }

            // Repel away from dynamic DangerZones (Coffee TNT bombs, protected Blobs & Giant spawn points!)
            for (final DangerZone zone : dangerZones) {
                if (Math.abs(current.getY() - zone.y()) > 4.5) {
                    continue;
                }
                final double zdx = zone.x() - current.getX();
                final double zdz = zone.z() - current.getZ();
                final double zDist = Math.hypot(zdx, zdz);
                if (zDist > zone.avoidRadius() + 2.0) {
                    continue;
                }
                final double futureZDist = Math.hypot(zdx - ux * 1.8, zdz - uz * 1.8);
                final double zWeight = Math.min(16.0, zone.penalty() * 0.12);
                score += (futureZDist - zDist) * zWeight * 2.8;
                if (futureZDist < zone.avoidRadius() * 0.85) {
                    score -= zWeight * 2.6;
                }
            }

            if (minFutureDist < Double.MAX_VALUE) {
                score += Math.min(6.0, minFutureDist) * (surrounded ? 2.2 : 0.8);
            }

            // Repel away from sibling companions so bots spread out during combat
            for (final Location ally : allies) {
                final double adx = ally.getX() - current.getX();
                final double adz = ally.getZ() - current.getZ();
                final double allyDist = Math.hypot(adx, adz);
                if (allyDist < 5.0) {
                    final double futureAllyDist = Math.hypot(adx - ux * 1.8, adz - uz * 1.8);
                    score += (futureAllyDist - allyDist) * (4.0 / Math.max(0.8, allyDist));
                }
            }

            if (highThreatRetreat && !Double.isNaN(nearestHighAngle)) {
                score += -Math.cos(angle - nearestHighAngle) * 6.5;
                if (!Double.isNaN(tangentAngle)) {
                    score += Math.cos(angle - tangentAngle) * 0.7;
                }
            } else if (!surrounded && !Double.isNaN(primaryAngle)) {
                score += Math.cos(angle - tangentAngle) * 2.2;
                if (nearest < preferredDistance * 0.85) {
                    score += -Math.cos(angle - primaryAngle) * 2.3;
                }
            }
            if (previousAngle != null) {
                score += Math.cos(angle - previousAngle) * 2.20;
            }
            // Gently bias open-field kiting toward Park Entrance center (0, 72, 12) and discourage
            // drifting into the 3 outer areas (Roller Coaster / Ferris Wheel / Bumper Cars) unless needed.
            final double nextX = current.getX() + ux * 2.5;
            final double nextZ = current.getZ() + uz * 2.5;
            final double curCenterDist = Math.hypot(current.getX() - 0.0, current.getZ() - 12.0);
            final double nextCenterDist = Math.hypot(nextX - 0.0, nextZ - 12.0);
            if (curCenterDist > 10.0) {
                score += (curCenterDist - nextCenterDist) * (isInOuterArea(current.getX(), current.getZ()) ? 1.8 : 0.75);
            }
            if (isInOuterArea(nextX, nextZ) && !isInOuterArea(current.getX(), current.getZ())) {
                score -= 3.2;
            }
            if (score > bestScore) {
                bestScore = score;
                bestAngle = angle;
            }
        }

        if (Double.isNaN(bestAngle)) {
            return false;
        }
        final double ux = Math.cos(bestAngle);
        final double uz = Math.sin(bestAngle);
        Location target = null;
        for (final double dist : new double[]{3.0, 2.2, 1.5}) {
            final Location cand = current.clone().add(ux * dist, 0.0, uz * dist);
            if (CompanionPathfinder.canStandAt(player.getWorld(),
                    cand.getBlockX(), cand.getBlockY(), cand.getBlockZ(), closedDoorBlocks)) {
                target = cand;
                break;
            }
        }
        if (target == null) {
            return false;
        }
        if (!canAcquireNavLease(id, NavPriority.DODGE, target, now)) {
            return false;
        }
        final long dodgeHoldMs = Math.max(420L, cooldownMillis);
        lastMoveAngles.put(id, bestAngle);
        dodges.put(id, new DodgeState(target.clone(), now + dodgeHoldMs));
        navLeases.put(id, new NavLease(NavPriority.DODGE, target.clone(), now + dodgeHoldMs));
        boothHolds.remove(id);
        paths.remove(id);
        reservedByBot.remove(id);
        intents.put(id, new Intent(target.clone(), 0.55, speed, false, false));
        return true;
    }

    /**
     * True when (x, z) lies inside one of the 3 paid outer areas of Alien Arcadium
     * (Roller Coaster x < -13.5 & z >= 18, Ferris Wheel x > 12.5 & z > 17.5,
     * Bumper Cars x > 12.5 & z < 10.5) rather than the Park Entrance hub
     * (AARegions: x in [-14, 14], z in [-15, 28]).
     */
    static boolean isInOuterArea(final double x, final double z) {
        return (x < -13.5 && z >= 18.0)
                || x > 14.5
                || (x > 12.5 && (z > 17.5 || z < 10.5));
    }

    /**
     * True when (x, z) lies in the narrow Park Entrance front-gate dead-end alcove
     * around (0, 71, -6) .. (0, 70, -10). Only avoided on Blob rounds so early and
     * non-Blob rounds can freely pick up Power-Ups and fight near the front gate.
     */
    static boolean isInEntranceGateAlcove(final double x, final double z) {
        return Math.abs(x) <= 5.5 && z <= -1.5;
    }

    private static double angularSpread(final List<Double> angles) {
        double maxGap = 0.0;
        for (int i = 0; i < angles.size(); i++) {
            for (int j = i + 1; j < angles.size(); j++) {
                double diff = Math.abs(angles.get(i) - angles.get(j));
                if (diff > Math.PI) {
                    diff = 2.0 * Math.PI - diff;
                }
                if (diff > maxGap) {
                    maxGap = diff;
                }
            }
        }
        return maxGap;
    }

    /**
     * Immediate perpendicular sidestep away from an incoming arrow or fireball.
     * Picks the left or right perpendicular vector with better walkable clearance.
     */
    public boolean dodgeProjectile(final Player player, final Vector projVelocity,
                                   final double speed) {
        if (player == null || projVelocity == null) {
            return false;
        }
        final double vx = projVelocity.getX();
        final double vz = projVelocity.getZ();
        final double len = Math.hypot(vx, vz);
        if (len < 0.05) {
            return false;
        }
        // Two perpendicular unit vectors: left (-vz, vx) and right (vz, -vx)
        final double lx = -vz / len;
        final double lz = vx / len;
        final double rx = vz / len;
        final double rz = -vx / len;

        final double leftClear = directionClearance(player, lx, lz);
        final double rightClear = directionClearance(player, rx, rz);
        if (leftClear <= 0.0 && rightClear <= 0.0) {
            return false;
        }
        final boolean pickLeft = leftClear >= rightClear;
        final double ux = pickLeft ? lx : rx;
        final double uz = pickLeft ? lz : rz;
        final Location current = player.getLocation();
        Location target = null;
        for (final double dist : new double[]{2.4, 1.8, 1.2}) {
            final Location cand = current.clone().add(ux * dist, 0.0, uz * dist);
            if (CompanionPathfinder.canStandAt(player.getWorld(),
                    cand.getBlockX(), cand.getBlockY(), cand.getBlockZ(), closedDoorBlocks)) {
                target = cand;
                break;
            }
        }
        if (target == null) {
            return false;
        }
        final UUID id = player.getUniqueId();
        boothHolds.remove(id);
        paths.remove(id);
        reservedByBot.remove(id);
        dodges.put(id, new DodgeState(target.clone(), System.currentTimeMillis() + 260L));
        intents.put(id, new Intent(target.clone(), 0.45, Math.min(0.28, speed * 1.05), false, false));
        return true;
    }

    public void brake(final Player player) {
        if (player == null) {
            return;
        }
        final UUID id = player.getUniqueId();
        boothHolds.remove(id);
        intents.remove(id);
        paths.remove(id);
        reservedByBot.remove(id);
        dodges.remove(id);
        navLeases.remove(id);
        ServerPlayerInput.stop(player);
    }

    public void forget(final UUID playerId) {
        boothHolds.remove(playerId);
        intents.remove(playerId);
        paths.remove(playerId);
        reservedByBot.remove(playerId);
        currentYaws.remove(playerId);
        dodges.remove(playerId);
        navLeases.remove(playerId);
        lastMoveAngles.remove(playerId);
        lastProgressAt.remove(playerId);
        lastPositions.remove(playerId);
        aimLockedUntil.remove(playerId);
        pendingLipJump.remove(playerId);
        ServerPlayerInput.forget(playerId);
    }

    private void stepBoothHold(final Player player, final BoothHold hold) {
        final UUID id = player.getUniqueId();
        final Location current = player.getLocation();
        final double dx = hold.target().getX() - current.getX();
        final double dy = hold.target().getY() - current.getY();
        final double dz = hold.target().getZ() - current.getZ();
        final double horizDist = Math.hypot(dx, dz);

        double vx = 0.0;
        double vz = 0.0;
        if (horizDist > 0.04) {
            final double stepSpeed = Math.min(hold.speed(), Math.max(0.08, horizDist * 0.55));
            vx = (dx / horizDist) * stepSpeed;
            vz = (dz / horizDist) * stepSpeed;
        }
        // World-space corner brace on y=73 booth ledge (exact world-space equivalent of client A+S
        // corner lock, completely independent of where the bot is aiming/rotating!):
        //   - Always push firmly into +X back wall so knockback never kicks the bot off the counter.
        //   - Push into +Z (south safe corner) or -Z (north Giant DPS corner) when braceCornerZ != 0.
        if (current.getY() >= 72.75) {
            if (hold.braceWallX()) {
                // Lighter wall brace while sliding along Z (>0.35m) so full walk speed goes into Z slide!
                final double wallPush = Math.abs(dz) > 0.35 ? 0.06 : 0.14;
                vx = Math.max(vx, wallPush);
            } else if (player.isSneaking() && current.getX() + vx < 14.70) {
                // Shift+D safe west-edge clamp on y=73 stone_brick_stairs (15,72,13):
                // center at x=14.70 keeps east hitbox edge (15.00) safely on the stair!
                vx = Math.max(0.0, 14.70 - current.getX());
            }
            if (hold.braceCornerZ() > 0) {
                vz = Math.max(vz, 0.12);
            } else if (hold.braceCornerZ() < 0) {
                vz = Math.min(vz, -0.12);
            }
        }
        final boolean wantJump = hold.jumpIfLow() && dy > 0.18 && horizDist <= 2.5;
        final boolean applyLook = !isAimLocked(id);
        final float curYaw = current.getYaw();
        final float curPitch = current.getPitch();
        float yaw = curYaw;
        float pitch = curPitch;
        if (applyLook) {
            yaw = stepAngle(curYaw, hold.defaultYaw(), 22.0f);
            pitch = curPitch + Math.max(-16.0f, Math.min(16.0f, hold.defaultPitch() - curPitch));
            currentYaws.put(id, yaw);
        }
        ServerPlayerInput.stepPhysics(player, vx, vz, wantJump, false, yaw, applyLook);
        if (applyLook) {
            ServerPlayerInput.syncLook(player, yaw, pitch);
        }
    }

    private static float stepAngle(final float current, final float target, final float maxStep) {
        float delta = target - current;
        while (delta > 180.0f) {
            delta -= 360.0f;
        }
        while (delta < -180.0f) {
            delta += 360.0f;
        }
        return current + Math.max(-maxStep, Math.min(maxStep, delta));
    }

    private void followPath(final Player player, final PathState state) {
        final UUID id = player.getUniqueId();
        final Location current = player.getLocation();

        // Advance through already-reached waypoints
        final boolean airborne = !player.isOnGround();
        while (state.index < state.steps.size()) {
            final PathStep step = state.steps.get(state.index);
            final boolean isLast = state.index == state.steps.size() - 1;
            final double dx = (step.x() + 0.5) - current.getX();
            final double dz = (step.z() + 0.5) - current.getZ();
            final double dy = Math.abs(step.surfaceY() - current.getY());
            final double horizDistSq = dx * dx + dz * dz;
            final double reach = isLast ? Math.max(0.25, state.stopDistance) : (airborne ? 0.85 : 0.55);
            // Vanilla sprint-jump apex is +1.252 blocks above surfaceY: allow up to 1.55m vertical
            // clearance on flat intermediate waypoints so midair jumps NEVER miss a waypoint and
            // whip the bot's head 180° backward!
            final double maxDy = (!isLast && airborne
                    && (step.moveType() == MoveType.TRAVERSE || step.moveType() == MoveType.DIAGONAL))
                    ? 1.55 : 0.85;

            if (horizDistSq <= reach * reach && dy <= maxDy) {
                if (isLast) {
                    paths.remove(id);
                    reservedByBot.remove(id);
                    ServerPlayerInput.brakePhysics(player);
                    return;
                }
                state.index++;
                updateReservations(id, state.steps, state.index);
                continue;
            }

            // Lookahead skip: if a flat TRAVERSE/DIAGONAL step was overshot (including mid-sprint-jump!)
            // and the next step on the same floor is already closer, skip ahead smoothly without looking back
            if (!isLast && step.moveType() != MoveType.ASCEND && step.moveType() != MoveType.PARKOUR) {
                final PathStep next = state.steps.get(state.index + 1);
                if (Math.abs(next.surfaceY() - step.surfaceY()) <= 0.5 && dy <= 1.55) {
                    final double ndx = (next.x() + 0.5) - current.getX();
                    final double ndz = (next.z() + 0.5) - current.getZ();
                    final double maxOvershootSq = airborne ? 3.2 : 1.6;
                    if (ndx * ndx + ndz * ndz < horizDistSq && horizDistSq < maxOvershootSq) {
                        state.index++;
                        updateReservations(id, state.steps, state.index);
                        continue;
                    }
                }
            }

            final Location waypoint = step.toLocation(player.getWorld());
            steerDirect(player, waypoint, isLast ? state.stopDistance : 0.45, state.speed,
                    step.moveType(), isLast, state.urgent, state.allowSprintJump);
            return;
        }

        paths.remove(id);
        reservedByBot.remove(id);
        ServerPlayerInput.brakePhysics(player);
    }

    private void steerDirect(final Player player, final Location waypoint,
                             final double stopDistance, final double maxSpeed,
                             final MoveType moveType, final boolean isFinalWaypoint,
                             final boolean urgent, final boolean allowSprintJump) {
        final UUID id = player.getUniqueId();
        final Location current = player.getLocation();
        final double dx = waypoint.getX() - current.getX();
        final double dz = waypoint.getZ() - current.getZ();
        final double horizDist = Math.hypot(dx, dz);

        if (horizDist <= stopDistance && Math.abs(waypoint.getY() - current.getY()) <= 1.0) {
            intents.remove(id);
            ServerPlayerInput.brakePhysics(player);
            return;
        }

        final Vector dir = horizDist > 0.0001
                ? new Vector(dx / horizDist, 0.0, dz / horizDist)
                : new Vector(0.0, 0.0, 0.0);

        // Blend gentle Boids separation + DangerZone push when not executing a tight jump/parkour or urgent booth rush
        if (!urgent && (moveType == MoveType.TRAVERSE || moveType == MoveType.DIAGONAL)) {
            final Vector sep = computeSeparation(player);
            final Vector blobPush = computeDangerZonePush(player);
            if (sep.lengthSquared() > 0.0001 || blobPush.lengthSquared() > 0.0001) {
                dir.add(sep.multiply(2.0)).add(blobPush);
                if (dir.lengthSquared() > 0.0001) {
                    dir.normalize();
                }
            }
        }

        // Only ease down speed right as we arrive at the final destination (NEVER brake at intermediate waypoints!)
        final double speedScale;
        if (moveType == MoveType.PARKOUR) {
            speedScale = 1.08;
        } else if (isFinalWaypoint && horizDist < 1.15) {
            speedScale = Math.min(1.0, Math.max(0.50, horizDist / 1.15));
        } else {
            speedScale = 1.0;
        }
        final double desiredSpeed = Math.min(0.285, maxSpeed * speedScale);
        final double desiredVx = dir.getX() * desiredSpeed;
        final double desiredVz = dir.getZ() * desiredSpeed;

        final boolean aimLocked = isAimLocked(id);
        final Vector lookDir = computeLookaheadDirection(player, paths.get(id), dir);
        final float yaw = smoothYaw(player, lookDir);
        // Compute facingForward against the same pure-pursuit lookDir so corner turns never
        // falsely kill sprint / sprint-jump when lookahead curves ahead of the immediate waypoint!
        final float desiredMoveYaw = (float) Math.toDegrees(Math.atan2(-lookDir.getX(), lookDir.getZ()));
        final float activeYaw = aimLocked ? player.getLocation().getYaw() : yaw;
        float yawDiff = desiredMoveYaw - activeYaw;
        while (yawDiff > 180.0f) {
            yawDiff -= 360.0f;
        }
        while (yawDiff < -180.0f) {
            yawDiff += 360.0f;
        }
        final boolean facingForward = Math.abs(yawDiff) <= 45.0f;
        final boolean sprinting = facingForward && desiredSpeed >= 0.22 && (!isFinalWaypoint || horizDist > 1.35);

        boolean wantJump = pendingLipJump.remove(id);
        final double dy = waypoint.getY() - current.getY();
        if (moveType == MoveType.ASCEND && dy > 0.52 && horizDist <= 1.45) {
            wantJump = true;
        } else if (moveType == MoveType.PARKOUR && horizDist >= 1.35) {
            // Jump right as the bot reaches the takeoff edge of the gap
            wantJump = !CompanionPathfinder.canWalkOn(player.getWorld(),
                    (int) Math.floor(current.getX() + dir.getX() * 0.55),
                    current.getBlockY() - 1,
                    (int) Math.floor(current.getZ() + dir.getZ() * 0.55),
                    closedDoorBlocks);
        } else if (dy > 0.55 && horizDist <= 1.35) {
            wantJump = true;
        } else if (allowSprintJump && !aimLocked && facingForward && sprinting && !player.isSneaking()
                && !player.isHandRaised() && !player.isBlocking()
                && (moveType == MoveType.TRAVERSE || moveType == MoveType.DIAGONAL)
                && (horizDist >= 2.8 || !isFinalWaypoint)
                && Math.abs(dy) <= 0.65
                && canSprintJumpAhead(player, dir.getX(), dir.getZ())) {
            // Forward-only sprint-jump allowed strictly during rest, ammo refill & return, booth rush, or breakout!
            wantJump = true;
        }

        final ServerPlayerInput.PhysicsResult result = ServerPlayerInput.stepPhysics(
                player, desiredVx, desiredVz, wantJump, sprinting, yaw, !aimLocked);

        // If we bumped horizontally into a 1-block lip while on ground, schedule a jump for the NEXT tick (never double-step!)
        if (result.horizontalCollision() && result.onGround() && dy > 0.15) {
            pendingLipJump.add(id);
        }

        checkStuck(player, current);
    }

    /**
     * Human line-of-sight path string-pulling: collapses consecutive flat A* grid cells
     * into direct straight-line sprints across open courtyards (no robotic stair-stepping!).
     */
    private List<PathStep> smoothPath(final World world, final List<PathStep> raw, final boolean urgent) {
        if (raw.size() <= 2) {
            return raw;
        }
        final List<PathStep> out = new ArrayList<>();
        int anchor = 0;
        out.add(raw.get(0));
        while (anchor < raw.size() - 1) {
            int furthest = anchor + 1;
            final PathStep startStep = raw.get(anchor);
            if (isFlatStep(raw.get(anchor + 1))) {
                final int maxLook = Math.min(raw.size() - 1, anchor + 20);
                for (int cand = maxLook; cand > anchor + 1; cand--) {
                    final PathStep endStep = raw.get(cand);
                    if (!isFlatRange(raw, anchor + 1, cand, startStep.y())) {
                        continue;
                    }
                    if (isStraightFlatCorridorClear(world, startStep, endStep, urgent)) {
                        furthest = cand;
                        break;
                    }
                }
            }
            out.add(raw.get(furthest));
            anchor = furthest;
        }
        return out;
    }

    private boolean isFlatStep(final PathStep step) {
        return step.moveType() == MoveType.TRAVERSE || step.moveType() == MoveType.DIAGONAL;
    }

    private boolean isFlatRange(final List<PathStep> raw, final int from, final int to, final int expectedY) {
        for (int i = from; i <= to; i++) {
            final PathStep s = raw.get(i);
            if (!isFlatStep(s) || s.y() != expectedY) {
                return false;
            }
        }
        return true;
    }

    private boolean isStraightFlatCorridorClear(final World world, final PathStep a,
                                                final PathStep b, final boolean urgent) {
        final double ax = a.x() + 0.5;
        final double az = a.z() + 0.5;
        final double bx = b.x() + 0.5;
        final double bz = b.z() + 0.5;
        final double dx = bx - ax;
        final double dz = bz - az;
        final double len = Math.hypot(dx, dz);
        if (len < 0.5) {
            return true;
        }
        final double ux = dx / len;
        final double uz = dz / len;
        // Perpendicular unit vector with 0.40 shoulder margin (> 0.30 player half-width) so string-pulling
        // NEVER clips protruding half=top stair counters (e.g. Rifle shelf at (-14, 71, 11..13))!
        final double px = -uz * 0.40;
        final double pz = ux * 0.40;
        final int y = a.y();
        for (double d = 0.30; d < len; d += 0.30) {
            final double sx = ax + ux * d;
            final double sz = az + uz * d;
            final int cx = (int) Math.floor(sx);
            final int cz = (int) Math.floor(sz);
            if (!CompanionPathfinder.canStandAt(world, cx, y, cz, closedDoorBlocks)
                    || !CompanionPathfinder.canStandAt(world, (int) Math.floor(sx + px), y, (int) Math.floor(sz + pz), closedDoorBlocks)
                    || !CompanionPathfinder.canStandAt(world, (int) Math.floor(sx - px), y, (int) Math.floor(sz - pz), closedDoorBlocks)) {
                return false;
            }
            // Never string-pull a clean A* detour back into hugging a half=top stair overhang
            if (CompanionPathfinder.isAdjacentToOverhangingLip(world, cx, y, cz)) {
                return false;
            }
            if (!urgent && !dangerZones.isEmpty()) {
                for (final DangerZone zone : dangerZones) {
                    if (Math.abs(y - zone.y()) <= 3.0) {
                        final double core = Math.max(2.2, zone.avoidRadius() * 0.72);
                        if (Math.hypot(sx - zone.x(), sz - zone.z()) < core) {
                            return false;
                        }
                    }
                }
            }
        }
        return true;
    }

    /** Verifies clear floor + 3-block headroom ahead before taking off on a flat sprint-jump. */
    private boolean canSprintJumpAhead(final Player player, final double ux, final double uz) {
        final World world = player.getWorld();
        final Location cur = player.getLocation();
        final int by = cur.getBlockY();
        for (final double d : new double[]{0.6, 1.5, 2.4}) {
            final int bx = (int) Math.floor(cur.getX() + ux * d);
            final int bz = (int) Math.floor(cur.getZ() + uz * d);
            if (!CompanionPathfinder.canStandAt(world, bx, by, bz, closedDoorBlocks)) {
                return false;
            }
            // Need y+2 passable so we don't bonk our head into a 2-block-tall doorframe
            if (!world.getBlockAt(bx, by + 2, bz).isPassable()) {
                return false;
            }
        }
        return true;
    }

    private void checkStuck(final Player player, final Location current) {
        final UUID id = player.getUniqueId();
        final long now = System.currentTimeMillis();
        final Location prev = lastPositions.get(id);
        if (prev == null || !prev.getWorld().equals(current.getWorld())
                || prev.distanceSquared(current) > 0.015) {
            lastPositions.put(id, current.clone());
            lastProgressAt.put(id, now);
            return;
        }
        if (now - lastProgressAt.getOrDefault(id, now) > STUCK_REPATH_MILLIS) {
            // Force a clean repath on the next brain tick (never teleport!)
            paths.remove(id);
            reservedByBot.remove(id);
            intents.remove(id);
            lastProgressAt.put(id, now);
        }
    }

    private PathContext buildPathContext(final Player self, final int goalRange, final boolean urgent) {
        final UUID selfId = self.getUniqueId();
        final List<Location> allies = allyLocations(self);
        final Map<Long, Integer> reserved = new HashMap<>();
        for (final Map.Entry<UUID, Set<Long>> entry : reservedByBot.entrySet()) {
            if (entry.getKey().equals(selfId)) {
                continue;
            }
            for (final Long key : entry.getValue()) {
                reserved.merge(key, 1, Integer::sum);
            }
        }
        final boolean ignoreDanger = ignoreDangerZoneBots.contains(selfId);
        return new PathContext(closedDoorBlocks, allies, reserved,
                (urgent || ignoreDanger) ? List.of() : dangerZones, goalRange, true);
    }

    private boolean isUpcomingPathInDanger(final PathState state) {
        if (dangerZones.isEmpty() || state == null || state.steps == null) {
            return false;
        }
        final int end = Math.min(state.steps.size(), state.index + 5);
        for (int i = state.index; i < end; i++) {
            final PathStep step = state.steps.get(i);
            final double sx = step.x() + 0.5;
            final double sz = step.z() + 0.5;
            for (final DangerZone zone : dangerZones) {
                if (Math.abs(step.y() - zone.y()) > 3.0) {
                    continue;
                }
                final double coreRadius = Math.max(2.2, zone.avoidRadius() * 0.65);
                if (Math.hypot(sx - zone.x(), sz - zone.z()) < coreRadius) {
                    return true;
                }
            }
        }
        return false;
    }

    private Vector computeDangerZonePush(final Player self) {
        if (dangerZones.isEmpty() || (self != null && ignoreDangerZoneBots.contains(self.getUniqueId()))) {
            return new Vector(0.0, 0.0, 0.0);
        }
        final Location loc = self.getLocation();
        double pushX = 0.0;
        double pushZ = 0.0;
        for (final DangerZone zone : dangerZones) {
            if (Math.abs(loc.getY() - zone.y()) > 3.0) {
                continue;
            }
            final double dx = loc.getX() - zone.x();
            final double dz = loc.getZ() - zone.z();
            final double dist = Math.hypot(dx, dz);
            final double pushRadius = Math.max(2.6, zone.avoidRadius() * 0.72);
            if (dist >= pushRadius) {
                continue;
            }
            if (dist < 0.05) {
                final double angle = (self.getUniqueId().hashCode() & 0xFF) * (Math.PI * 2.0 / 256.0);
                pushX += Math.cos(angle) * 0.85;
                pushZ += Math.sin(angle) * 0.85;
            } else {
                final double strength = ((pushRadius - dist) / pushRadius) * 0.95;
                pushX += (dx / dist) * strength;
                pushZ += (dz / dist) * strength;
            }
        }
        return new Vector(pushX, 0.0, pushZ);
    }

    private void updateReservations(final UUID botId, final List<PathStep> steps, final int startIndex) {
        final Set<Long> tiles = new HashSet<>();
        final int end = Math.min(steps.size(), startIndex + 8);
        for (int i = startIndex; i < end; i++) {
            tiles.add(steps.get(i).blockKey());
        }
        reservedByBot.put(botId, tiles);
    }

    private List<Location> allyLocations(final Player self) {
        final List<Location> result = new ArrayList<>();
        for (final Player other : activeCompanions) {
            if (other != null && other.isOnline()
                    && !other.getUniqueId().equals(self.getUniqueId())
                    && other.getWorld().equals(self.getWorld())) {
                result.add(other.getLocation());
            }
        }
        return result;
    }

    private Vector computeSeparation(final Player self) {
        final Location loc = self.getLocation();
        double pushX = 0.0;
        double pushZ = 0.0;
        final double radiusSq = ALLY_SEPARATION_RADIUS * ALLY_SEPARATION_RADIUS;
        for (final Player other : activeCompanions) {
            if (other == null || !other.isOnline()
                    || other.getUniqueId().equals(self.getUniqueId())
                    || !other.getWorld().equals(self.getWorld())) {
                continue;
            }
            final double dx = loc.getX() - other.getLocation().getX();
            final double dz = loc.getZ() - other.getLocation().getZ();
            final double distSq = dx * dx + dz * dz;
            if (distSq >= radiusSq) {
                continue;
            }
            if (distSq < 0.0001) {
                // Deterministic tie-breaker when two bots start on the exact same spot
                final double angle = (self.getUniqueId().hashCode() & 0xFF) * (Math.PI * 2.0 / 256.0);
                pushX += Math.cos(angle) * ALLY_SEPARATION_STRENGTH;
                pushZ += Math.sin(angle) * ALLY_SEPARATION_STRENGTH;
            } else {
                final double dist = Math.sqrt(distSq);
                final double strength = ((ALLY_SEPARATION_RADIUS - dist) / ALLY_SEPARATION_RADIUS)
                        * ALLY_SEPARATION_STRENGTH;
                pushX += (dx / dist) * strength;
                pushZ += (dz / dist) * strength;
            }
        }
        return new Vector(pushX, 0.0, pushZ);
    }

    /** Measures how open a ray stays out to 6 blocks so kiting avoids dead-end alcoves. */
    private double deepOpenClearance(final Player player, final double ux, final double uz) {
        final World world = player.getWorld();
        final Location current = player.getLocation();
        double open = 0.0;
        for (final double dist : new double[]{3.2, 4.4, 5.6}) {
            final int bx = (int) Math.floor(current.getX() + ux * dist);
            final int by = current.getBlockY();
            final int bz = (int) Math.floor(current.getZ() + uz * dist);
            if (CompanionPathfinder.canStandAt(world, bx, by, bz, closedDoorBlocks)
                    || CompanionPathfinder.canStandAt(world, bx, by + 1, bz, closedDoorBlocks)
                    || CompanionPathfinder.canStandAt(world, bx, by - 1, bz, closedDoorBlocks)) {
                open += 1.0 / 3.0;
            } else {
                break;
            }
        }
        return open;
    }

    private double directionClearance(final Player player, final double ux, final double uz) {
        final World world = player.getWorld();
        final Location current = player.getLocation();
        double score = 1.0;
        for (double dist = 0.6; dist <= 2.6; dist += 0.65) {
            final int bx = (int) Math.floor(current.getX() + ux * dist);
            final int by = current.getBlockY();
            final int bz = (int) Math.floor(current.getZ() + uz * dist);
            if (CompanionPathfinder.canStandAt(world, bx, by, bz, closedDoorBlocks)) {
                continue;
            }
            if (CompanionPathfinder.canStandAt(world, bx, by + 1, bz, closedDoorBlocks)) {
                score = Math.min(score, 0.6);
                continue;
            }
            if (CompanionPathfinder.canStandAt(world, bx, by - 1, bz, closedDoorBlocks)) {
                score = Math.min(score, 0.7);
                continue;
            }
            return 0.0;
        }
        return score;
    }

    /**
     * Pure-pursuit lookahead heading along the active path (~3.0-4.5 blocks ahead):
     * eliminates ±45° left-right head wagging when A* steps alternate between
     * TRAVERSE and DIAGONAL grid cells around curbs/corners!
     */
    private Vector computeLookaheadDirection(final Player player, final PathState state, final Vector fallbackDir) {
        if (state == null || state.steps == null || state.index >= state.steps.size()) {
            return fallbackDir;
        }
        final Location current = player.getLocation();
        final PathStep curStep = state.steps.get(state.index);
        PathStep chosen = curStep;
        final int maxIdx = Math.min(state.steps.size() - 1, state.index + 5);
        for (int i = state.index + 1; i <= maxIdx; i++) {
            final PathStep s = state.steps.get(i);
            if (!isFlatStep(s) || Math.abs(s.y() - curStep.y()) > 1) {
                break;
            }
            chosen = s;
            final double distSq = Math.pow((s.x() + 0.5) - current.getX(), 2)
                    + Math.pow((s.z() + 0.5) - current.getZ(), 2);
            if (distSq >= 3.2 * 3.2) {
                break;
            }
        }
        final double dx = (chosen.x() + 0.5) - current.getX();
        final double dz = (chosen.z() + 0.5) - current.getZ();
        final double len = Math.hypot(dx, dz);
        if (len < 0.25) {
            return fallbackDir;
        }
        return new Vector(dx / len, 0.0, dz / len);
    }

    private float smoothYaw(final Player player, final Vector direction) {
        if (direction.lengthSquared() < 0.0001) {
            return currentYaws.getOrDefault(player.getUniqueId(), player.getLocation().getYaw());
        }
        final float desired = (float) Math.toDegrees(Math.atan2(-direction.getX(), direction.getZ()));
        final float previous = currentYaws.getOrDefault(player.getUniqueId(),
                player.getLocation().getYaw());
        float delta = desired - previous;
        while (delta > 180.0f) {
            delta -= 360.0f;
        }
        while (delta < -180.0f) {
            delta += 360.0f;
        }
        final float maxTurn = !player.isOnGround() ? 8.0f : 22.0f;
        final float yaw = previous + Math.max(-maxTurn, Math.min(maxTurn, delta));
        currentYaws.put(player.getUniqueId(), yaw);
        return yaw;
    }

    private boolean isAimLocked(final UUID id) {
        return System.currentTimeMillis() < aimLockedUntil.getOrDefault(id, 0L);
    }
}
