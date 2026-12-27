package io.github.zombiesaa.companion.brain;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * Small server-side A* walker for flat/step terrain.
 *
 * <p>This is intentionally a compact port of the useful part of Baritone's
 * pathing model (walkable nodes, one-block step-up/drop, diagonal corner
 * checks), not a copy of its NMS movement engine. It is bounded by node count
 * and distance so a companion can never stall the server main thread.</p>
 */
public final class CompanionPathfinder {
    private static final int MAX_NODES = 4_000;
    private static final int MAX_DISTANCE = 64;
    private static final double STEP_UP_COST = 1.6;
    private static final double DROP_COST = 1.2;

    private CompanionPathfinder() {
    }

    public static List<Location> findPath(final World world, final Location start,
                                          final Location goal) {
        if (world == null || start == null || goal == null || goal.getWorld() == null
                || !world.equals(goal.getWorld())) {
            return List.of();
        }
        final int sx = start.getBlockX();
        final int sy = start.getBlockY();
        final int sz = start.getBlockZ();
        final int gx = goal.getBlockX();
        final int gy = goal.getBlockY();
        final int gz = goal.getBlockZ();
        if (Math.abs(gx - sx) > MAX_DISTANCE || Math.abs(gz - sz) > MAX_DISTANCE
                || Math.abs(gy - sy) > 5) {
            return List.of();
        }

        final Map<Long, Node> nodes = new HashMap<>();
        final PriorityQueue<Node> open = new PriorityQueue<>(
                (a, b) -> Double.compare(a.g + a.h, b.g + b.h));
        final Set<Long> closed = new HashSet<>();
        final Node startNode = new Node(sx, sy, sz, null, 0.0,
                heuristic(sx, sy, sz, gx, gy, gz));
        nodes.put(key(sx, sy, sz), startNode);
        open.add(startNode);
        int expanded = 0;

        while (!open.isEmpty() && expanded < MAX_NODES) {
            final Node current = open.poll();
            final long currentKey = key(current.x, current.y, current.z);
            if (!closed.add(currentKey)) {
                continue;
            }
            expanded++;
            if (current.x == gx && current.y == gy && current.z == gz) {
                return reconstruct(current, world);
            }
            for (final int[] step : steps()) {
                final int nx = current.x + step[0];
                final int nz = current.z + step[2];
                if (step[0] != 0 && step[2] != 0
                        && (!canStand(world, current.x + step[0], current.y, current.z)
                        || !canStand(world, current.x, current.y, current.z + step[2]))) {
                    continue;
                }
                int ny = current.y;
                double moveCost = 1.0;
                if (canStand(world, nx, ny, nz) && hasSupport(world, nx, ny, nz)) {
                    // Normal walk.
                } else if (canStand(world, nx, ny + 1, nz) && hasSupport(world, nx, ny + 1, nz)) {
                    ny++;
                    moveCost = STEP_UP_COST;
                } else if (canStand(world, nx, ny - 1, nz) && hasSupport(world, nx, ny - 1, nz)) {
                    ny--;
                    moveCost = DROP_COST;
                } else {
                    continue;
                }
                final long nkey = key(nx, ny, nz);
                if (closed.contains(nkey)) {
                    continue;
                }
                final double tentative = current.g + moveCost;
                final Node known = nodes.get(nkey);
                if (known != null && tentative >= known.g) {
                    continue;
                }
                final Node next = new Node(nx, ny, nz, current, tentative,
                        heuristic(nx, ny, nz, gx, gy, gz));
                nodes.put(nkey, next);
                open.add(next);
            }
        }
        return List.of();
    }

    private static List<Location> reconstruct(final Node end, final World world) {
        final List<Location> result = new ArrayList<>();
        Node node = end;
        while (node != null) {
            result.add(new Location(world, node.x + 0.5, node.y, node.z + 0.5));
            node = node.parent;
        }
        Collections.reverse(result);
        return result;
    }

    private static boolean canStand(final World world, final int x, final int y, final int z) {
        final Block feet = world.getBlockAt(x, y, z);
        final Block head = world.getBlockAt(x, y + 1, z);
        return feet.isPassable() && head.isPassable();
    }

    private static boolean hasSupport(final World world, final int x, final int y, final int z) {
        final Block below = world.getBlockAt(x, y - 1, z);
        return below.getType().isSolid();
    }

    private static double heuristic(final int x, final int y, final int z,
                                    final int gx, final int gy, final int gz) {
        final double dx = x - gx;
        final double dy = y - gy;
        final double dz = z - gz;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static long key(final int x, final int y, final int z) {
        return ((long) (x & 0x3FFFFFF) << 38)
                | ((long) (y & 0xFFF) << 26)
                | (z & 0x3FFFFFF);
    }

    private static int[][] steps() {
        return new int[][]{
                {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1},
                {1, 0, 1}, {1, 0, -1}, {-1, 0, 1}, {-1, 0, -1}
        };
    }

    private static final class Node {
        private final int x;
        private final int y;
        private final int z;
        private final Node parent;
        private final double g;
        private final double h;

        private Node(final int x, final int y, final int z, final Node parent,
                     final double g, final double h) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.parent = parent;
            this.g = g;
            this.h = h;
        }
    }
}
