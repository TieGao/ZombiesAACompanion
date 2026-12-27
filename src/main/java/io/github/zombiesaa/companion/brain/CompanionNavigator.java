package io.github.zombiesaa.companion.brain;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Server-side movement helper for fake players.
 *
 * <p>Baritone's full engine is client/NMS-bound. This helper keeps the useful
 * server-side part: a bounded walkability A* (step-up/drop, diagonal corner
 * checks), path smoothing, a small acceleration/turn profile and a per-tick
 * position step. The step is deliberately a short interpolated movement rather
 * than a long teleport so remote observers see walking-style motion; one-block
 * lips use a short vertical hop before the horizontal step.</p>
 *
 * <p>The movement contract is intentionally single-owner: {@link #moveToward}
 * only sets the goal, and {@link #tick} is the one place that advances the
 * player. This avoids the old double-advance bug where a brain decision and
 * the manager's tick each moved the same player in one server tick.</p>
 */
public final class CompanionNavigator {
    private static final double BODY_RADIUS = 0.30;
    private static final double MIN_SPEED = 0.035;
    private static final double ACCEL = 0.022;
    private static final double DECEL = 0.060;

    private record Intent(Location target, double stopDistance, double speed) {
    }

    private static final class PathState {
        private final Location target;
        private final List<Location> waypoints;
        private final long computedAt;
        private final double speed;
        private final double stopDistance;
        private int index = 1;

        private PathState(final Location target, final List<Location> waypoints,
                          final long computedAt, final double speed, final double stopDistance) {
            this.target = target;
            this.waypoints = waypoints;
            this.computedAt = computedAt;
            this.speed = speed;
            this.stopDistance = stopDistance;
        }
    }

    private static final class DodgeState {
        private final Location target;
        private final double directionX;
        private final double directionZ;
        private final long untilMillis;

        private DodgeState(final Location target, final double directionX,
                           final double directionZ, final long untilMillis) {
            this.target = target;
            this.directionX = directionX;
            this.directionZ = directionZ;
            this.untilMillis = untilMillis;
        }
    }

    private final Map<UUID, Intent> intents = new HashMap<>();
    private final Map<UUID, PathState> paths = new HashMap<>();
    private final Map<UUID, Long> lastProgressAt = new HashMap<>();
    private final Map<UUID, Location> lastPositions = new HashMap<>();
    private final Map<UUID, Long> lastNudgeAt = new HashMap<>();
    private final Map<UUID, Double> currentSpeeds = new HashMap<>();
    private final Map<UUID, Float> currentYaws = new HashMap<>();
    private final Map<UUID, Integer> jumpTicks = new HashMap<>();
    private final Map<UUID, DodgeState> dodges = new HashMap<>();
    private final Map<UUID, Double> lastMoveAngles = new HashMap<>();

    /** Sets up the fake player's internal flags without touching its position. */
    public void prepare(final Player player) {
        ServerPlayerInput.prepare(player);
        if (player != null) {
            currentSpeeds.put(player.getUniqueId(), 0.0);
            currentYaws.put(player.getUniqueId(), player.getLocation().getYaw());
        }
    }

    /**
     * Sets/replaces the movement goal. It intentionally does not apply a step:
     * {@link #tick} is called exactly once by the manager each server tick.
     */
    public void moveToward(final Player player, final Location target, final double stopDistance,
                           final double speed) {
        if (player == null || target == null || target.getWorld() == null
                || !target.getWorld().equals(player.getWorld())) {
            return;
        }
        final long now = System.currentTimeMillis();
        final PathState previous = paths.get(player.getUniqueId());
        if (previous != null && previous.target.distanceSquared(target) < 2.25
                && now - previous.computedAt <= 850L) {
            return;
        }
        final Intent previousIntent = intents.get(player.getUniqueId());
        if (previousIntent != null
                && previousIntent.target.distanceSquared(target) < 0.81
                && Math.abs(previousIntent.speed - speed) < 0.001) {
            return;
        }
        final List<Location> raw = CompanionPathfinder.findPath(
                player.getWorld(), player.getLocation(), target);
        if (raw.size() > 1) {
            final List<Location> smooth = smoothPath(player.getWorld(), raw,
                    player.getLocation());
            paths.put(player.getUniqueId(), new PathState(target.clone(),
                    smooth, now, speed, stopDistance));
            intents.remove(player.getUniqueId());
            return;
        }
        paths.remove(player.getUniqueId());
        intents.put(player.getUniqueId(), new Intent(target.clone(), stopDistance, speed));
    }

    /** Called every server tick by the companion manager to sustain movement. */
    public void tick(final Player player) {
        if (player == null) {
            return;
        }
        if (paths.containsKey(player.getUniqueId())) {
            followPath(player);
            return;
        }
        final Intent intent = intents.get(player.getUniqueId());
        if (intent != null) {
            apply(player, intent);
        }
    }

    /**
     * Short reactive strafe away from one or more visible threats. The chosen
     * direction is scored over 16 compass directions for body clearance,
     * threat separation and a gentle tangential orbit; it is refreshed only
     * after {@code cooldownMillis} so the bot does not jitter every decision.
     */
    public boolean dodge(final Player player, final List<LivingEntity> threats,
                         final double preferredDistance, final double speed,
                         final long cooldownMillis) {
        if (player == null || threats == null || threats.isEmpty()) {
            return false;
        }
        final long now = System.currentTimeMillis();
        final DodgeState existing = dodges.get(player.getUniqueId());
        if (existing != null && now < existing.untilMillis) {
            return true;
        }

        final Location current = player.getLocation();
        double nearest = Double.MAX_VALUE;
        for (final LivingEntity threat : threats) {
            if (threat == null || !threat.isValid() || threat.getWorld() != player.getWorld()) {
                continue;
            }
            nearest = Math.min(nearest, current.distance(threat.getLocation()));
        }
        if (nearest == Double.MAX_VALUE) {
            return false;
        }

        final long phase = now / 1_150L;
        final int baseSign = ((player.getUniqueId().hashCode() & 1) == 0) ? 1 : -1;
        final int strafeSign = ((phase & 1L) == 0L) ? baseSign : -baseSign;
        final Double previousAngle = lastMoveAngles.get(player.getUniqueId());
        double bestScore = Double.NEGATIVE_INFINITY;
        double bestAngle = Double.NaN;
        double bestClearance = 0.0;

        for (int i = 0; i < 16; i++) {
            final double angle = (Math.PI * 2.0 * i) / 16.0;
            final double ux = Math.cos(angle);
            final double uz = Math.sin(angle);
            final double clearance = directionClearance(player, ux, uz);
            if (clearance <= 0.0) {
                continue;
            }
            double score = clearance * 3.4;
            for (final LivingEntity threat : threats) {
                if (threat == null || !threat.isValid() || threat.getWorld() != player.getWorld()) {
                    continue;
                }
                final double dx = threat.getLocation().getX() - current.getX();
                final double dz = threat.getLocation().getZ() - current.getZ();
                final double distance = Math.hypot(dx, dz);
                if (distance > 12.0) {
                    continue;
                }
                final double weight = 2.0 + 8.0 / Math.max(1.0, distance)
                        + (distance < 3.5 ? 4.0 : 0.0);
                final double futureX = dx - ux * 1.6;
                final double futureZ = dz - uz * 1.6;
                final double futureDistance = Math.hypot(futureX, futureZ);
                score += (futureDistance - distance) * weight * 2.15;
                if (futureDistance < 1.65) {
                    score -= weight * 4.5;
                }
            }

            // Skeleton-style tangential orbit around the closest weighted threat.
            LivingEntity primary = null;
            double primaryUrgency = -1.0;
            for (final LivingEntity threat : threats) {
                if (threat == null || !threat.isValid() || threat.getWorld() != player.getWorld()) {
                    continue;
                }
                final double distance = current.distance(threat.getLocation());
                if (distance > 12.0) {
                    continue;
                }
                final double urgency = (2.0 + 8.0 / Math.max(1.0, distance)) / (distance + 0.5);
                if (urgency > primaryUrgency) {
                    primaryUrgency = urgency;
                    primary = threat;
                }
            }
            if (primary != null) {
                final double primaryAngle = Math.atan2(
                        primary.getLocation().getZ() - current.getZ(),
                        primary.getLocation().getX() - current.getX());
                final double tangentAngle = primaryAngle + strafeSign * (Math.PI * 0.5);
                score += Math.cos(angle - tangentAngle) * 2.25;
                if (nearest < preferredDistance * 0.85) {
                    score += -Math.cos(angle - primaryAngle) * 2.3;
                }
            }
            if (previousAngle != null) {
                score += Math.cos(angle - previousAngle) * 1.35;
            }
            if (score > bestScore) {
                bestScore = score;
                bestAngle = angle;
                bestClearance = clearance;
            }
        }
        if (Double.isNaN(bestAngle) || bestClearance <= 0.0) {
            return false;
        }

        final double ux = Math.cos(bestAngle);
        final double uz = Math.sin(bestAngle);
        Location target = null;
        for (final double distance : new double[]{2.6, 2.1, 1.6, 1.1}) {
            final Location candidate = current.clone().add(ux * distance, 0.0, uz * distance);
            if (canStandAt(candidate)) {
                target = candidate;
                break;
            }
        }
        if (target == null) {
            return false;
        }
        lastMoveAngles.put(player.getUniqueId(), bestAngle);
        dodges.put(player.getUniqueId(), new DodgeState(target.clone(), ux, uz,
                now + Math.max(220L, cooldownMillis)));
        intents.remove(player.getUniqueId());
        paths.remove(player.getUniqueId());
        jumpTicks.remove(player.getUniqueId());
        moveToward(player, target, 0.65, speed);
        return true;
    }

    /** Temporarily hand control back to vanilla knockback/physics. */
    public void pause(final Player player) {
        if (player == null) {
            return;
        }
        intents.remove(player.getUniqueId());
        paths.remove(player.getUniqueId());
        dodges.remove(player.getUniqueId());
        jumpTicks.remove(player.getUniqueId());
        currentSpeeds.put(player.getUniqueId(), 0.0);
        ServerPlayerInput.stop(player);
        player.setSprinting(false);
    }

    /** Last-resort safe teleport for a single stuck straggler after pathing fails. */
    public boolean teleportNear(final Player player, final Location target, final double radius) {
        if (player == null || target == null || target.getWorld() == null
                || !target.getWorld().equals(player.getWorld())) {
            return false;
        }
        for (final double dy : new double[]{0.0, 1.0, -1.0}) {
            for (final double dx : new double[]{2.5, -2.5, 0.0, 1.5, -1.5}) {
                for (final double dz : new double[]{2.5, -2.5, 0.0, 1.5, -1.5}) {
                    final Location candidate = target.clone().add(dx, dy, dz);
                    if (canStandAt(candidate)) {
                        player.teleport(candidate);
                        ServerPlayerInput.grounded(player);
                        return true;
                    }
                }
            }
        }
        final Location direct = target.clone();
        if (canStandAt(direct)) {
            player.teleport(direct);
            ServerPlayerInput.grounded(player);
            return true;
        }
        return false;
    }

    private void followPath(final Player player) {
        final PathState state = paths.get(player.getUniqueId());
        if (state == null) {
            return;
        }
        while (state.index < state.waypoints.size()) {
            final Location waypoint = state.waypoints.get(state.index);
            final double distanceSquared = player.getLocation().distanceSquared(waypoint);
            final double stop = state.index == state.waypoints.size() - 1
                    ? state.stopDistance : 0.45;
            if (distanceSquared <= stop * stop) {
                if (state.index == state.waypoints.size() - 1) {
                    paths.remove(player.getUniqueId());
                    intents.remove(player.getUniqueId());
                    brake(player);
                    return;
                }
                state.index++;
                continue;
            }
            apply(player, new Intent(waypoint, stop, state.speed));
            return;
        }
        paths.remove(player.getUniqueId());
        intents.remove(player.getUniqueId());
        brake(player);
    }

    private void apply(final Player player, final Intent intent) {
        if (!player.isOnline() || intent.target.getWorld() == null
                || !intent.target.getWorld().equals(player.getWorld())) {
            intents.remove(player.getUniqueId());
            return;
        }
        final Location current = player.getLocation();
        final double fullDistance = current.distance(intent.target);
        if (fullDistance <= intent.stopDistance) {
            intents.remove(player.getUniqueId());
            brake(player);
            return;
        }

        final Vector horizontal = intent.target.toVector().subtract(current.toVector());
        horizontal.setY(0.0);
        final double horizontalDistance = horizontal.length();
        if (horizontalDistance < 0.0001) {
            brake(player);
            return;
        }
        horizontal.normalize();
        final double desired = intent.speed * Math.min(1.0,
                Math.max(0.38, horizontalDistance / 1.35));
        final double speed = accelerate(player.getUniqueId(), desired);
        final float yaw = smoothYaw(player, horizontal);
        player.setRotation(yaw, 0.0f);
        player.setSprinting(speed >= 0.235 && fullDistance > 1.8);

        // One-block step-up: only start the hop once the next waypoint is the
        // adjacent higher cell (<= 1.0 blocks away). Jumping earlier would
        // lift the body above flat ground with no support underneath.
        // Once a hop is in progress, finish the remaining 0.34-block lifts even
        // though the target delta becomes smaller than 0.65 after the first lift.
        if (jumpTicks.getOrDefault(player.getUniqueId(), 0) > 0) {
            if (intent.target.getY() > current.getY() + 0.05
                    && continueOrStartJump(player, current, intent.target)) {
                return;
            }
            jumpTicks.remove(player.getUniqueId());
        }
        if (intent.target.getY() > current.getY() + 0.65 && horizontalDistance <= 1.0
                && continueOrStartJump(player, current, intent.target)) {
            return;
        }
        // One-block drop: descend in small visual steps while moving into the
        // lower cell, instead of floating at the old Y forever.
        if (intent.target.getY() < current.getY() - 0.05) {
            final Location drop = current.clone().add(horizontal.clone().multiply(
                    Math.min(speed, horizontalDistance)));
            drop.setY(Math.max(intent.target.getY(), current.getY() - 0.36));
            if (hasRoomAt(drop)) {
                player.teleport(drop);
                ServerPlayerInput.grounded(player);
                updateProgress(player, current);
                return;
            }
            // Still straddling the upper ledge: a real player walks off the
            // edge first (briefly unsupported) and only then falls. A pure
            // canStandAt check refuses that step forever, so allow horizontal
            // motion at the current level while the body has room and the
            // planned drop target is below.
            final Location edgeStep = current.clone().add(horizontal.clone().multiply(
                    Math.min(speed, horizontalDistance)));
            if (hasRoomAt(edgeStep) && !canStandAt(edgeStep)) {
                player.teleport(edgeStep);
                ServerPlayerInput.grounded(player);
                updateProgress(player, current);
                return;
            }
        }

        final double stepDistance = Math.min(speed, horizontalDistance);
        final Location candidate = current.clone().add(horizontal.clone().multiply(stepDistance));
        if (canStandAt(candidate) || (intent.target.getY() > current.getY() + 0.65
                && hasRoomAt(candidate))) {
            // While stepping up, briefly straddling the lower column is fine as
            // long as one foot corner overlaps the higher block (any support).
            player.teleport(candidate);
            ServerPlayerInput.grounded(player);
            updateProgress(player, current);
            return;
        }
        // A diagonal corner can fail the square-body test while a smaller
        // forward nudge is safe; try that before declaring a stuck tick.
        if (!nudgeForward(player, current, horizontal)) {
            currentSpeeds.put(player.getUniqueId(), 0.0);
        }
        updateProgress(player, current);
    }

    /**
     * Three short vertical steps (0.34 blocks each) over three ticks; no
     * horizontal movement until the feet clear the higher block. The current
     * column is air from the feet upward and the destination column has support
     * one block lower, so this cannot clip through a wall.
     */
    private boolean continueOrStartJump(final Player player, final Location current,
                                        final Location target) {
        final Integer remaining = jumpTicks.get(player.getUniqueId());
        if (remaining != null && remaining > 0) {
            final double nextY = Math.min(target.getY(), current.getY() + 0.34);
            final Location lift = current.clone();
            lift.setY(nextY);
            if (hasRoomAt(lift)) {
                player.teleport(lift);
            }
            player.setSprinting(false);
            if (remaining <= 1) {
                jumpTicks.remove(player.getUniqueId());
            } else {
                jumpTicks.put(player.getUniqueId(), remaining - 1);
            }
            return true;
        }
        if (!player.isOnGround()) {
            return false;
        }
        final Location first = current.clone();
        first.setY(current.getY() + 0.34);
        if (!hasRoomAt(first)) {
            return false;
        }
        player.teleport(first);
        player.setSprinting(false);
        jumpTicks.put(player.getUniqueId(), 2);
        return true;
    }

    private double accelerate(final UUID playerId, final double desired) {
        final double current = currentSpeeds.getOrDefault(playerId, 0.0);
        double next;
        if (current < desired) {
            next = Math.min(desired, current + ACCEL);
        } else {
            next = Math.max(desired, current - DECEL);
        }
        currentSpeeds.put(playerId, next);
        return next;
    }

    private float smoothYaw(final Player player, final Vector direction) {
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
        final float maxTurn = 28.0f;
        final float yaw = previous + Math.max(-maxTurn, Math.min(maxTurn, delta));
        currentYaws.put(player.getUniqueId(), yaw);
        return yaw;
    }

    private void updateProgress(final Player player, final Location before) {
        final long now = System.currentTimeMillis();
        final Location previous = lastPositions.put(player.getUniqueId(), before.clone());
        if (previous == null || previous.distanceSquared(before) > 0.0004) {
            lastProgressAt.put(player.getUniqueId(), now);
        } else if (now - lastProgressAt.getOrDefault(player.getUniqueId(), now) > 1_200L
                && now - lastNudgeAt.getOrDefault(player.getUniqueId(), 0L) > 450L
                && jumpTicks.getOrDefault(player.getUniqueId(), 0) <= 0) {
            final Location current = player.getLocation();
            final Vector direction = intents.containsKey(player.getUniqueId())
                    ? intents.get(player.getUniqueId()).target.toVector()
                    .subtract(current.toVector()).setY(0)
                    : new Vector(0, 0, 0);
            if (direction.lengthSquared() > 0.0001 && nudgeForward(player, current, direction.normalize())) {
                lastNudgeAt.put(player.getUniqueId(), now);
                lastProgressAt.put(player.getUniqueId(), now);
            }
        }
    }

    private boolean nudgeForward(final Player player, final Location current, final Vector direction) {
        for (final double step : new double[]{0.30, 0.48}) {
            final Location candidate = current.clone().add(direction.clone().multiply(step));
            if (canStandAt(candidate)) {
                player.teleport(candidate);
                ServerPlayerInput.grounded(player);
                return true;
            }
            final Location raised = candidate.clone().add(0.0, 1.0, 0.0);
            if (hasRoomAt(raised) && hasSupportAt(raised)) {
                player.teleport(raised);
                ServerPlayerInput.grounded(player);
                return true;
            }
        }
        return false;
    }

    private final List<Location> smoothPath(final World world, final List<Location> raw,
                                            final Location actualStart) {
        if (raw.size() <= 2) {
            return raw;
        }
        final List<Location> result = new ArrayList<>();
        int anchor = 0;
        result.add(raw.get(0));
        while (anchor < raw.size() - 1) {
            int farthest = raw.size() - 1;
            // The first shortcut must be validated from where the player really
            // is, not from the cell centre. Off-centre positions otherwise
            // "shortcut" through a wall corner that the centre line clears.
            final Location from = anchor == 0 ? actualStart : raw.get(anchor);
            while (farthest > anchor + 1
                    && !sameLevelClear(world, from, raw.get(farthest))) {
                farthest--;
            }
            if (anchor == 0 && !sameLevelClear(world, from, raw.get(farthest))) {
                // No straight seg
                return raw;
            }
            result.add(raw.get(farthest));
            anchor = farthest;
        }
        return result;
    }

    /** True when a straight, same-level run is clear for the whole body. */
    private boolean sameLevelClear(final World world, final Location from, final Location to) {
        if (from.getWorld() != world || to.getWorld() != world
                || Math.abs(from.getY() - to.getY()) > 0.01) {
            return false;
        }
        final double dx = to.getX() - from.getX();
        final double dz = to.getZ() - from.getZ();
        final double distance = Math.hypot(dx, dz);
        final int steps = Math.max(1, (int) Math.ceil(distance / 0.30));
        for (int i = 1; i <= steps; i++) {
            final double t = (double) i / steps;
            final Location sample = new Location(world, from.getX() + dx * t,
                    from.getY(), from.getZ() + dz * t);
            // Centre support (not merely a corner) keeps a smoothed shortcut
            // away from ledges and one-block holes.
            if (!hasRoomAt(sample) || !hasCenterSupportAt(sample)) {
                return false;
            }
        }
        return true;
    }

    private double directionClearance(final Player player, final double ux, final double uz) {
        final Location current = player.getLocation();
        double score = 1.0;
        for (double distance = 0.45; distance <= 2.65; distance += 0.45) {
            final Location sample = current.clone().add(ux * distance, 0.0, uz * distance);
            if (canStandAt(sample)) {
                continue;
            }
            final Location raised = sample.clone().add(0.0, 1.0, 0.0);
            if (hasRoomAt(raised) && hasSupportAt(raised)) {
                score = Math.min(score, 0.55);
                continue;
            }
            return 0.0;
        }
        return score;
    }

    private boolean canStandAt(final Location location) {
        return location != null && hasRoomAt(location) && hasAnySupportAt(location);
    }

    private boolean hasRoomAt(final Location location) {
        if (location == null || location.getWorld() == null) {
            return false;
        }
        final World world = location.getWorld();
        final double y = location.getY();
        for (final double dx : new double[]{-BODY_RADIUS, BODY_RADIUS}) {
            for (final double dz : new double[]{-BODY_RADIUS, BODY_RADIUS}) {
                final Block feet = world.getBlockAt(
                        floor(location.getX() + dx), floor(y), floor(location.getZ() + dz));
                final Block head = world.getBlockAt(
                        floor(location.getX() + dx), floor(y) + 1,
                        floor(location.getZ() + dz));
                if (!feet.isPassable() || !head.isPassable()) {
                    return false;
                }
            }
        }
        return true;
    }

    private boolean hasSupportAt(final Location location) {
        if (location == null || location.getWorld() == null) {
            return false;
        }
        final World world = location.getWorld();
        for (final double dx : new double[]{-BODY_RADIUS, BODY_RADIUS}) {
            for (final double dz : new double[]{-BODY_RADIUS, BODY_RADIUS}) {
                final Block below = world.getBlockAt(
                        floor(location.getX() + dx), floor(location.getY()) - 1,
                        floor(location.getZ() + dz));
                if (!below.getType().isSolid()) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * At least one corner of the 0.6-wide body footprint has a solid block
     * directly below. This is what lets a landing body straddle the lower and
     * higher columns of a one-block step; flat-ground standing still has all
     * four corners supported.
     */
    private boolean hasAnySupportAt(final Location location) {
        if (location == null || location.getWorld() == null) {
            return false;
        }
        final World world = location.getWorld();
        final int y = floor(location.getY()) - 1;
        for (final double dx : new double[]{-BODY_RADIUS, BODY_RADIUS}) {
            for (final double dz : new double[]{-BODY_RADIUS, BODY_RADIUS}) {
                final Block below = world.getBlockAt(
                        floor(location.getX() + dx), y, floor(location.getZ() + dz));
                if (below.getType().isSolid()) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Strict centre-column support used by path smoothing (never hug ledges). */
    private boolean hasCenterSupportAt(final Location location) {
        if (location == null || location.getWorld() == null) {
            return false;
        }
        final Block below = location.getWorld().getBlockAt(
                floor(location.getX()), floor(location.getY()) - 1,
                floor(location.getZ()));
        return below.getType().isSolid();
    }

    private static int floor(final double value) {
        return (int) Math.floor(value);
    }

    public void brake(final Player player) {
        if (player == null) {
            return;
        }
        intents.remove(player.getUniqueId());
        paths.remove(player.getUniqueId());
        dodges.remove(player.getUniqueId());
        jumpTicks.remove(player.getUniqueId());
        currentSpeeds.put(player.getUniqueId(), 0.0);
        ServerPlayerInput.stop(player);
        player.setSprinting(false);
        final Vector velocity = player.getVelocity();
        player.setVelocity(new Vector(0.0, velocity.getY(), 0.0));
    }

    public void forget(final UUID playerId) {
        intents.remove(playerId);
        paths.remove(playerId);
        lastProgressAt.remove(playerId);
        lastPositions.remove(playerId);
        lastNudgeAt.remove(playerId);
        currentSpeeds.remove(playerId);
        currentYaws.remove(playerId);
        jumpTicks.remove(playerId);
        dodges.remove(playerId);
        lastMoveAngles.remove(playerId);
    }
}
