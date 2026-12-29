package io.github.zombiesaa.companion.brain;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Openable;
import org.bukkit.block.data.type.Slab;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.block.data.type.TrapDoor;
import org.bukkit.util.BoundingBox;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * Server-side port of Baritone's core ground pathfinding engine.
 *
 * <p>Implements Baritone's tick-calibrated {@code ActionCosts}, cardinal
 * traversal, corner-checked diagonals, head-cleared 1-block ascents, 1-3 block
 * safe descents, 1-2 block parkour jumps, {@code GoalNear} tolerance, and
 * {@code bestSoFar} partial-path fallback. Also accepts closed-door blocks and
 * sibling-companion positions/reserved tiles so multiple bots naturally route
 * along distinct lanes instead of stacking on one path.</p>
 */
public final class CompanionPathfinder {
    // Baritone ActionCosts (in server ticks per move)
    private static final double WALK_ONE_BLOCK_COST = 20.0 / 4.317;
    private static final double SPRINT_ONE_BLOCK_COST = 20.0 / 5.612;
    private static final double WALK_OFF_BLOCK_COST = WALK_ONE_BLOCK_COST * 0.8;
    private static final double CENTER_AFTER_FALL_COST = WALK_ONE_BLOCK_COST - WALK_OFF_BLOCK_COST;
    private static final double SQRT_2 = Math.sqrt(2.0);
    private static final double JUMP_ONE_BLOCK_COST = distanceToTicks(1.25) - distanceToTicks(0.25);
    private static final double[] FALL_N_BLOCKS_COST = {
            0.0,
            distanceToTicks(1.0),
            distanceToTicks(2.0),
            distanceToTicks(3.0),
            distanceToTicks(4.0)
    };
    private static final double PARKOUR_1_COST = SPRINT_ONE_BLOCK_COST * 2.15 + 2.0;
    private static final double PARKOUR_2_COST = SPRINT_ONE_BLOCK_COST * 3.30 + 3.5;

    private static final int MAX_NODES = 2_600;
    private static final int MAX_HORIZONTAL_DISTANCE = 72;
    private static final int MAX_VERTICAL_DISTANCE = 18;
    private static final int MAX_FALL_HEIGHT = 3;

    private static final double ALLY_TILE_PENALTY = 14.0;
    private static final double ALLY_ADJACENT_PENALTY = 5.0;
    private static final double RESERVED_TILE_PENALTY = 6.5;

    private static final int[][] CARDINALS = {
            {1, 0}, {-1, 0}, {0, 1}, {0, -1}
    };
    private static final int[][] DIAGONALS = {
            {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
    };

    public enum MoveType {
        START,
        TRAVERSE,
        DIAGONAL,
        ASCEND,
        DESCEND,
        PARKOUR
    }

    public record PathStep(int x, int y, int z, double surfaceY, MoveType moveType) {
        public Location toLocation(final World world) {
            return new Location(world, x + 0.5, surfaceY, z + 0.5);
        }

        public long blockKey() {
            return packKey(x, y, z);
        }
    }

    public record DangerZone(double x, double y, double z, double avoidRadius, double penalty) {
    }

    public record PathContext(
            Set<Long> blockedBlocks,
            List<Location> allyPositions,
            Map<Long, Integer> reservedTiles,
            List<DangerZone> dangerZones,
            int goalRange,
            boolean allowParkour
    ) {
        public PathContext(final Set<Long> blockedBlocks, final List<Location> allyPositions,
                           final Map<Long, Integer> reservedTiles, final int goalRange,
                           final boolean allowParkour) {
            this(blockedBlocks, allyPositions, reservedTiles, List.of(), goalRange, allowParkour);
        }

        public static final PathContext DEFAULT = new PathContext(
                Set.of(), List.of(), Map.of(), List.of(), 1, true);
    }

    private CompanionPathfinder() {
    }

    /** Backwards-compatible overload for callers without extra context. */
    public static List<Location> findPath(final World world, final Location start,
                                          final Location goal) {
        final List<PathStep> steps = findPathSteps(world, start, goal, PathContext.DEFAULT);
        if (steps.isEmpty()) {
            return List.of();
        }
        final List<Location> locations = new ArrayList<>(steps.size());
        for (final PathStep step : steps) {
            locations.add(step.toLocation(world));
        }
        return locations;
    }

    /**
     * Computes a Baritone-style ground path from {@code start} to within
     * {@code context.goalRange()} blocks of {@code goal}.
     */
    public static List<PathStep> findPathSteps(final World world, final Location start,
                                               final Location goal, final PathContext context) {
        if (world == null || start == null || goal == null || goal.getWorld() == null
                || !world.equals(goal.getWorld())) {
            return List.of();
        }
        final PathContext ctx = context == null ? PathContext.DEFAULT : context;
        final int[] startCell = snapStart(world, start, ctx.blockedBlocks());
        if (startCell == null) {
            return List.of();
        }
        final int sx = startCell[0];
        final int sy = startCell[1];
        final int sz = startCell[2];

        final int gx = goal.getBlockX();
        final int gy = goal.getBlockY();
        final int gz = goal.getBlockZ();
        if (Math.abs(gx - sx) > MAX_HORIZONTAL_DISTANCE
                || Math.abs(gz - sz) > MAX_HORIZONTAL_DISTANCE
                || Math.abs(gy - sy) > MAX_VERTICAL_DISTANCE) {
            return List.of();
        }

        final int goalRangeSq = Math.max(0, ctx.goalRange()) * Math.max(0, ctx.goalRange());
        final Set<Long> allyOccupied = new HashSet<>();
        final Set<Long> allyAdjacent = new HashSet<>();
        if (ctx.allyPositions() != null) {
            for (final Location ally : ctx.allyPositions()) {
                if (ally == null || ally.getWorld() == null || !world.equals(ally.getWorld())) {
                    continue;
                }
                final int ax = ally.getBlockX();
                final int ay = ally.getBlockY();
                final int az = ally.getBlockZ();
                allyOccupied.add(packKey(ax, ay, az));
                for (final int[] dir : CARDINALS) {
                    allyAdjacent.add(packKey(ax + dir[0], ay, az + dir[1]));
                }
            }
        }

        final Map<Long, Node> nodes = new HashMap<>(512);
        final PriorityQueue<Node> open = new PriorityQueue<>(
                (a, b) -> Double.compare(a.f, b.f));
        final Set<Long> closed = new HashSet<>(512);

        final double startH = heuristic(sx, sy, sz, gx, gy, gz);
        final double startSurfaceY = surfaceY(world, sx, sy, sz);
        final Node startNode = new Node(sx, sy, sz, startSurfaceY, MoveType.START, null, 0.0, startH);
        nodes.put(packKey(sx, sy, sz), startNode);
        open.add(startNode);

        Node bestSoFar = startNode;
        double bestHeuristic = startH;
        int expanded = 0;

        while (!open.isEmpty() && expanded < MAX_NODES) {
            final Node current = open.poll();
            final long currentKey = packKey(current.x, current.y, current.z);
            if (!closed.add(currentKey)) {
                continue;
            }
            expanded++;

            if (isGoal(current.x, current.y, current.z, gx, gy, gz, goalRangeSq)) {
                return reconstruct(current);
            }
            if (current.h < bestHeuristic - 0.05) {
                bestHeuristic = current.h;
                bestSoFar = current;
            }

            // 1. Cardinal moves: flat traverse, 1-block ascend, 1..3-block descend
            for (final int[] dir : CARDINALS) {
                final int nx = current.x + dir[0];
                final int nz = current.z + dir[1];
                tryCardinal(world, ctx, allyOccupied, allyAdjacent, nodes, open, closed,
                        current, nx, nz, gx, gy, gz);
            }

            // 2. Diagonal moves (flat only, strict Baritone corner clearance)
            for (final int[] dir : DIAGONALS) {
                final int nx = current.x + dir[0];
                final int nz = current.z + dir[1];
                tryDiagonal(world, ctx, allyOccupied, allyAdjacent, nodes, open, closed,
                        current, dir[0], dir[1], nx, nz, gx, gy, gz);
            }

            // 3. Parkour jumps (1-block and 2-block horizontal gaps along cardinals)
            if (ctx.allowParkour()) {
                for (final int[] dir : CARDINALS) {
                    tryParkour(world, ctx, allyOccupied, allyAdjacent, nodes, open, closed,
                            current, dir[0], dir[1], gx, gy, gz);
                }
            }
        }

        // Baritone bestSoFar fallback: if exact goal was unreachable (e.g. behind a window
        // or beyond MAX_NODES), return the closest reachable prefix if it makes real progress.
        if (bestSoFar != startNode && bestHeuristic < startH - 0.75) {
            return reconstruct(bestSoFar);
        }
        return List.of();
    }

    private static void tryCardinal(final World world, final PathContext ctx,
                                    final Set<Long> allyOccupied, final Set<Long> allyAdjacent,
                                    final Map<Long, Node> nodes, final PriorityQueue<Node> open,
                                    final Set<Long> closed, final Node current,
                                    final int nx, final int nz,
                                    final int gx, final int gy, final int gz) {
        final int y = current.y;
        final Set<Long> blocked = ctx.blockedBlocks();

        // A. Flat traverse (same block Y)
        if (canStandAt(world, nx, y, nz, blocked)) {
            final double nextSurface = surfaceY(world, nx, y, nz);
            if (nextSurface - current.surfaceY <= 0.62) {
                final double overhangPenalty = isAdjacentToOverhangingLip(world, nx, y, nz) ? 14.0 : 0.0;
                relax(nodes, open, closed, current, nx, y, nz, nextSurface,
                        MoveType.TRAVERSE, WALK_ONE_BLOCK_COST + overhangPenalty,
                        allyOccupied, allyAdjacent, ctx.reservedTiles(), ctx.dangerZones(), gx, gy, gz);
                return;
            }
        }

        // B. Ascend 1 block (requires headroom at current x, y+2, z!)
        // Never attempt to jump straight up onto an overhanging half=top stair or type=top slab:
        // a player's hitbox slides into the 0.5-block undercut and bonks the underside lip!
        if (canPassThrough(world, current.x, y + 2, current.z, blocked)
                && !isOverhangingLipBlock(world, nx, y, nz)
                && canStandAt(world, nx, y + 1, nz, blocked)) {
            final double nextSurface = surfaceY(world, nx, y + 1, nz);
            if (nextSurface - current.surfaceY <= 1.25) {
                final double cost = (nextSurface - current.surfaceY <= 0.60)
                        ? WALK_ONE_BLOCK_COST * 1.15
                        : WALK_ONE_BLOCK_COST + JUMP_ONE_BLOCK_COST;
                relax(nodes, open, closed, current, nx, y + 1, nz, nextSurface,
                        MoveType.ASCEND, cost,
                        allyOccupied, allyAdjacent, ctx.reservedTiles(), ctx.dangerZones(), gx, gy, gz);
                return;
            }
        }

        // C. Descend 1..MAX_FALL_HEIGHT blocks (must clear entry at y and y+1)
        if (canPassThrough(world, nx, y, nz, blocked)
                && canPassThrough(world, nx, y + 1, nz, blocked)) {
            for (int drop = 1; drop <= MAX_FALL_HEIGHT; drop++) {
                final int ny = y - drop;
                if (!canPassThrough(world, nx, ny, nz, blocked)) {
                    break;
                }
                if (canWalkOn(world, nx, ny - 1, nz, blocked)) {
                    final double nextSurface = surfaceY(world, nx, ny, nz);
                    final double cost = WALK_OFF_BLOCK_COST + FALL_N_BLOCKS_COST[drop]
                            + CENTER_AFTER_FALL_COST;
                    relax(nodes, open, closed, current, nx, ny, nz, nextSurface,
                            MoveType.DESCEND, cost,
                            allyOccupied, allyAdjacent, ctx.reservedTiles(), ctx.dangerZones(), gx, gy, gz);
                    break;
                }
            }
        }
    }

    private static void tryDiagonal(final World world, final PathContext ctx,
                                    final Set<Long> allyOccupied, final Set<Long> allyAdjacent,
                                    final Map<Long, Node> nodes, final PriorityQueue<Node> open,
                                    final Set<Long> closed, final Node current,
                                    final int dx, final int dz, final int nx, final int nz,
                                    final int gx, final int gy, final int gz) {
        final int y = current.y;
        final Set<Long> blocked = ctx.blockedBlocks();
        if (!canStandAt(world, nx, y, nz, blocked)) {
            return;
        }
        // Strict Baritone diagonal corner clearance: both adjacent cardinal cells
        // must be passable at feet & head so the 0.6-wide player never clips a corner.
        final boolean cornerAClear = canPassThrough(world, current.x + dx, y, current.z, blocked)
                && canPassThrough(world, current.x + dx, y + 1, current.z, blocked);
        final boolean cornerBClear = canPassThrough(world, current.x, y, current.z + dz, blocked)
                && canPassThrough(world, current.x, y + 1, current.z + dz, blocked);
        if (!cornerAClear || !cornerBClear) {
            return;
        }
        // Avoid cutting across a corner drop where neither adjacent cell has floor
        final boolean cornerAFloor = canWalkOn(world, current.x + dx, y - 1, current.z, blocked);
        final boolean cornerBFloor = canWalkOn(world, current.x, y - 1, current.z + dz, blocked);
        if (!cornerAFloor && !cornerBFloor) {
            return;
        }
        final double nextSurface = surfaceY(world, nx, y, nz);
        if (Math.abs(nextSurface - current.surfaceY) > 0.55) {
            return;
        }
        final double overhangPenalty = isAdjacentToOverhangingLip(world, nx, y, nz) ? 14.0 : 0.0;
        relax(nodes, open, closed, current, nx, y, nz, nextSurface,
                MoveType.DIAGONAL, WALK_ONE_BLOCK_COST * SQRT_2 + overhangPenalty,
                allyOccupied, allyAdjacent, ctx.reservedTiles(), ctx.dangerZones(), gx, gy, gz);
    }

    private static void tryParkour(final World world, final PathContext ctx,
                                   final Set<Long> allyOccupied, final Set<Long> allyAdjacent,
                                   final Map<Long, Node> nodes, final PriorityQueue<Node> open,
                                   final Set<Long> closed, final Node current,
                                   final int dx, final int dz,
                                   final int gx, final int gy, final int gz) {
        final int y = current.y;
        final Set<Long> blocked = ctx.blockedBlocks();
        // Need jump headroom above start
        if (!canPassThrough(world, current.x, y + 2, current.z, blocked)) {
            return;
        }
        // First gap cell must NOT be walkable (otherwise normal traverse handles it)
        final int gap1X = current.x + dx;
        final int gap1Z = current.z + dz;
        if (canWalkOn(world, gap1X, y - 1, gap1Z, blocked)) {
            return;
        }
        if (!canPassThrough(world, gap1X, y, gap1Z, blocked)
                || !canPassThrough(world, gap1X, y + 1, gap1Z, blocked)
                || !canPassThrough(world, gap1X, y + 2, gap1Z, blocked)) {
            return;
        }

        // 1-block gap jump (land at distance 2)
        final int land1X = current.x + dx * 2;
        final int land1Z = current.z + dz * 2;
        if (canStandAt(world, land1X, y, land1Z, blocked)
                && canPassThrough(world, land1X, y + 2, land1Z, blocked)) {
            final double nextSurface = surfaceY(world, land1X, y, land1Z);
            if (Math.abs(nextSurface - current.surfaceY) <= 0.55) {
                relax(nodes, open, closed, current, land1X, y, land1Z, nextSurface,
                        MoveType.PARKOUR, PARKOUR_1_COST,
                        allyOccupied, allyAdjacent, ctx.reservedTiles(), ctx.dangerZones(), gx, gy, gz);
                return;
            }
        }

        // 2-block gap jump (land at distance 3)
        if (!canPassThrough(world, land1X, y, land1Z, blocked)
                || !canPassThrough(world, land1X, y + 1, land1Z, blocked)
                || !canPassThrough(world, land1X, y + 2, land1Z, blocked)) {
            return;
        }
        final int land2X = current.x + dx * 3;
        final int land2Z = current.z + dz * 3;
        if (canStandAt(world, land2X, y, land2Z, blocked)
                && canPassThrough(world, land2X, y + 2, land2Z, blocked)) {
            final double nextSurface = surfaceY(world, land2X, y, land2Z);
            if (Math.abs(nextSurface - current.surfaceY) <= 0.55) {
                relax(nodes, open, closed, current, land2X, y, land2Z, nextSurface,
                        MoveType.PARKOUR, PARKOUR_2_COST,
                        allyOccupied, allyAdjacent, ctx.reservedTiles(), ctx.dangerZones(), gx, gy, gz);
            }
        }
    }

    private static void relax(final Map<Long, Node> nodes, final PriorityQueue<Node> open,
                              final Set<Long> closed, final Node current,
                              final int nx, final int ny, final int nz, final double surfaceY,
                              final MoveType moveType, final double baseCost,
                              final Set<Long> allyOccupied, final Set<Long> allyAdjacent,
                              final Map<Long, Integer> reservedTiles,
                              final List<DangerZone> dangerZones,
                              final int gx, final int gy, final int gz) {
        final long nkey = packKey(nx, ny, nz);
        if (closed.contains(nkey)) {
            return;
        }
        double cost = baseCost;
        if (allyOccupied.contains(nkey)) {
            cost += ALLY_TILE_PENALTY;
        } else if (allyAdjacent.contains(nkey)) {
            cost += ALLY_ADJACENT_PENALTY;
        }
        if (reservedTiles != null) {
            final Integer count = reservedTiles.get(nkey);
            if (count != null && count > 0) {
                cost += RESERVED_TILE_PENALTY * Math.min(3, count);
            }
        }
        if (dangerZones != null && !dangerZones.isEmpty()) {
            final double cx = nx + 0.5;
            final double cz = nz + 0.5;
            for (final DangerZone zone : dangerZones) {
                if (Math.abs(ny - zone.y()) > 3.0) {
                    continue;
                }
                final double dist = Math.hypot(cx - zone.x(), cz - zone.z());
                if (dist < zone.avoidRadius()) {
                    final double ratio = 1.0 - (dist / Math.max(0.5, zone.avoidRadius()));
                    cost += zone.penalty() * (0.45 + ratio * ratio * 1.55);
                }
            }
        }
        final double tentativeG = current.g + cost;
        final Node known = nodes.get(nkey);
        if (known != null && tentativeG >= known.g) {
            return;
        }
        final double h = heuristic(nx, ny, nz, gx, gy, gz);
        final Node next = new Node(nx, ny, nz, surfaceY, moveType, current, tentativeG, h);
        nodes.put(nkey, next);
        open.add(next);
    }

    private static boolean isGoal(final int x, final int y, final int z,
                                  final int gx, final int gy, final int gz,
                                  final int goalRangeSq) {
        final int dx = x - gx;
        final int dy = y - gy;
        final int dz = z - gz;
        if (goalRangeSq <= 0) {
            return dx == 0 && dy == 0 && dz == 0;
        }
        return dx * dx + dz * dz <= goalRangeSq && Math.abs(dy) <= 1;
    }

    private static int[] snapStart(final World world, final Location start,
                                   final Set<Long> blocked) {
        final int sx = start.getBlockX();
        final int sy = start.getBlockY();
        final int sz = start.getBlockZ();
        if (canStandAt(world, sx, sy, sz, blocked)) {
            return new int[]{sx, sy, sz};
        }
        // Handle mid-jump or standing on a slab/stair slightly above/below block Y
        for (final int dy : new int[]{-1, 1, -2}) {
            if (canStandAt(world, sx, sy + dy, sz, blocked)) {
                return new int[]{sx, sy + dy, sz};
            }
        }
        // Fallback: adjacent cardinal cell if straddling a ledge
        for (final int[] dir : CARDINALS) {
            for (final int dy : new int[]{0, -1, 1}) {
                if (canStandAt(world, sx + dir[0], sy + dy, sz + dir[1], blocked)) {
                    return new int[]{sx + dir[0], sy + dy, sz + dir[1]};
                }
            }
        }
        return new int[]{sx, sy, sz};
    }

    public static boolean canStandAt(final World world, final int x, final int y, final int z,
                                     final Set<Long> blocked) {
        return canPassThrough(world, x, y, z, blocked)
                && canPassThrough(world, x, y + 1, z, blocked)
                && canWalkOn(world, x, y - 1, z, blocked);
    }

    public static boolean canPassThrough(final World world, final int x, final int y, final int z,
                                         final Set<Long> blocked) {
        if (blocked != null && blocked.contains(packKey(x, y, z))) {
            return false;
        }
        final Block block = world.getBlockAt(x, y, z);
        final Material type = block.getType();
        if (type.isAir()) {
            return true;
        }
        if (isHazard(type)) {
            return false;
        }
        if (block.isPassable()) {
            return true;
        }
        final BlockData data = block.getBlockData();
        if (data instanceof Openable openable && openable.isOpen()) {
            return true;
        }
        // Bottom slabs, carpets, and low snow layers leave plenty of room for feet
        if (data instanceof Slab slab && slab.getType() == Slab.Type.BOTTOM) {
            return false;
        }
        return false;
    }

    /**
     * True for blocks with a 0.5-block hollow undercut at [y, y+0.5] and a solid lip at [y+0.5, y+1.0]
     * (upside-down {@code half=top} stairs and {@code type=top} slabs). Jumping onto or rubbing against
     * these catches the player's 0.6-wide hitbox under the lip and causes persistent stalls.
     */
    public static boolean isOverhangingLipBlock(final World world, final int x, final int y, final int z) {
        final BlockData data = world.getBlockAt(x, y, z).getBlockData();
        if (data instanceof Stairs stairs && stairs.getHalf() == Stairs.Half.TOP) {
            return true;
        }
        return data instanceof Slab slab && slab.getType() == Slab.Type.TOP;
    }

    /** True if any of the 4 cardinal neighbors at feet level {@code y} is an overhanging half=top stair / top slab. */
    public static boolean isAdjacentToOverhangingLip(final World world, final int x, final int y, final int z) {
        return isOverhangingLipBlock(world, x + 1, y, z)
                || isOverhangingLipBlock(world, x - 1, y, z)
                || isOverhangingLipBlock(world, x, y, z + 1)
                || isOverhangingLipBlock(world, x, y, z - 1);
    }

    public static boolean canWalkOn(final World world, final int x, final int y, final int z,
                                    final Set<Long> blocked) {
        if (blocked != null && blocked.contains(packKey(x, y, z))) {
            return false;
        }
        final Block block = world.getBlockAt(x, y, z);
        final Material type = block.getType();
        if (type.isAir() || isHazard(type)) {
            return false;
        }
        // Fences, walls, and iron bars have 1.5-block collision height; never walk on top
        if (Tag.FENCES.isTagged(type) || Tag.WALLS.isTagged(type) || Tag.FENCE_GATES.isTagged(type)) {
            return false;
        }
        if (type == Material.IRON_BARS || type.name().endsWith("_PANE")) {
            return false;
        }
        final BlockData data = block.getBlockData();
        if (data instanceof TrapDoor trap && trap.isOpen()) {
            return false;
        }
        // Upside-down half=top stairs are decorative shop counters / window ledges (e.g. (-14,71,11))
        // whose 0.5-block undercut traps walking/jumping players — never treat them as walkable floor!
        if (data instanceof Stairs stairs && stairs.getHalf() == Stairs.Half.TOP) {
            return false;
        }
        if (data instanceof Slab || data instanceof Stairs) {
            return true;
        }
        return type.isSolid() && !block.isPassable();
    }

    public static double surfaceY(final World world, final int x, final int y, final int z) {
        final Block below = world.getBlockAt(x, y - 1, z);
        final BoundingBox box = below.getBoundingBox();
        if (box.getVolume() > 0.0) {
            return box.getMaxY();
        }
        return y;
    }

    private static boolean isHazard(final Material type) {
        return type == Material.LAVA
                || type == Material.FIRE
                || type == Material.SOUL_FIRE
                || type == Material.CAMPFIRE
                || type == Material.SOUL_CAMPFIRE
                || type == Material.MAGMA_BLOCK
                || type == Material.CACTUS
                || type == Material.SWEET_BERRY_BUSH
                || type == Material.COBWEB;
    }

    private static List<PathStep> reconstruct(final Node end) {
        final List<PathStep> result = new ArrayList<>();
        Node node = end;
        while (node != null) {
            result.add(new PathStep(node.x, node.y, node.z, node.surfaceY, node.moveType));
            node = node.parent;
        }
        Collections.reverse(result);
        return result;
    }

    /** Octile + vertical heuristic calibrated to Baritone's tick cost scale. */
    private static double heuristic(final int x, final int y, final int z,
                                    final int gx, final int gy, final int gz) {
        final double dx = Math.abs(x - gx);
        final double dz = Math.abs(z - gz);
        final double diag = Math.min(dx, dz);
        final double straight = Math.max(dx, dz) - diag;
        final double horizontal = (straight + diag * SQRT_2) * SPRINT_ONE_BLOCK_COST;
        final double dy = gy - y;
        final double vertical = dy > 0
                ? dy * JUMP_ONE_BLOCK_COST
                : Math.abs(dy) * (FALL_N_BLOCKS_COST[1] * 0.75);
        return horizontal + vertical;
    }

    private static double distanceToTicks(final double distance) {
        if (distance <= 0.0) {
            return 0.0;
        }
        double remaining = distance;
        int ticks = 0;
        while (ticks < 128) {
            final double fallPerTick = (Math.pow(0.98, ticks) - 1.0) * -3.92;
            if (remaining <= fallPerTick && fallPerTick > 0.0) {
                return ticks + remaining / fallPerTick;
            }
            remaining -= fallPerTick;
            ticks++;
        }
        return ticks;
    }

    public static long packKey(final int x, final int y, final int z) {
        return ((long) (x & 0x3FFFFFF) << 38)
                | ((long) (y & 0xFFF) << 26)
                | (z & 0x3FFFFFF);
    }

    private static final class Node {
        private final int x;
        private final int y;
        private final int z;
        private final double surfaceY;
        private final MoveType moveType;
        private final Node parent;
        private final double g;
        private final double h;
        private final double f;

        private Node(final int x, final int y, final int z, final double surfaceY,
                     final MoveType moveType, final Node parent, final double g, final double h) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.surfaceY = surfaceY;
            this.moveType = moveType;
            this.parent = parent;
            this.g = g;
            this.h = h;
            this.f = g + h;
        }
    }
}
