package io.github.zombiesaa.companion.brain;

import io.github.zombiesaa.core.content.WeaponFamily;
import io.github.zombiesaa.core.content.WeaponType;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.Collection;

/**
 * Server-side port of Meteor {@code ShotSimulator} + ZombiesAA {@code WeaponFxService.traceOccludingBlock}.
 *
 * <p>Pre-simulates every shot against the plugin's exact bullet-occlusion rules
 * (barriers, planks, slabs, iron bars, trapdoors, stairs, and non-occluding blocks
 * are shot straight through; occluding blocks closer than 0.3m do not clip) and
 * expanded entity hitboxes ({@code 0.35} normal / {@code 0.40} shotgun) so booth
 * shots never waste rounds into walls or awnings while accurately shooting through
 * iron bars and trapdoors.</p>
 */
final class CompanionShotSimulator {
    private static final double BLOCK_MIN_DISTANCE = 0.30;
    private static final double IGNORED_STEP = 0.02;
    private static final double NORMAL_HITBOX = 0.35;
    private static final double SHOTGUN_HITBOX = 0.40;

    record ShotResult(boolean hitsAny, int targetsHit, double score) {
    }

    private CompanionShotSimulator() {
    }

    /** Exact mirror of {@code WeaponFxService.ignoresBullet(Material)}. */
    static boolean ignoresBullet(final Material type) {
        if (type == null || type.isAir() || type == Material.BARRIER) {
            return true;
        }
        final String name = type.name();
        return name.endsWith("_PLANKS") || name.endsWith("_SLAB") || !type.isOccluding();
    }

    /**
     * Exact mirror of {@code WeaponFxService.traceOccludingBlock}: returns the distance
     * to the first truly occluding block along {@code unitDir}, or {@code Double.POSITIVE_INFINITY}
     * if clear up to {@code maxRange}.
     */
    static double firstOccludingBlockDistance(final World world, final Location eye,
                                              final Vector unitDir, final double maxRange) {
        if (world == null || eye == null || unitDir == null || maxRange <= 0.05) {
            return Double.POSITIVE_INFINITY;
        }
        Location from = eye.clone();
        double travelled = 0.0;
        int guard = 0;
        while (guard++ < 64) {
            final double remaining = maxRange - travelled;
            if (remaining <= 0.05) {
                return Double.POSITIVE_INFINITY;
            }
            final RayTraceResult hit = world.rayTraceBlocks(
                    from, unitDir, remaining, FluidCollisionMode.NEVER, true);
            if (hit == null || hit.getHitPosition() == null || hit.getHitBlock() == null) {
                return Double.POSITIVE_INFINITY;
            }
            final Block block = hit.getHitBlock();
            final Vector hitPos = hit.getHitPosition();
            final double dist = hitPos.distance(eye.toVector());
            if (!ignoresBullet(block.getType()) && dist > BLOCK_MIN_DISTANCE) {
                return dist;
            }
            // Jump cleanly to the far exit face of the ignored voxel (stairs/slabs/planks/iron bars)
            // so we NEVER burn loop iterations stepping 0.02 inside a single non-occluding block and
            // miss the solid occluding block sitting directly behind it!
            final double exitStep = voxelExitStep(hitPos, unitDir, block.getX(), block.getY(), block.getZ());
            final Vector nextPos = hitPos.clone().add(unitDir.clone().multiply(exitStep));
            final double nextTravelled = nextPos.distance(eye.toVector());
            if (nextTravelled <= travelled + 1.0e-4) {
                from = from.clone().add(unitDir.clone().multiply(IGNORED_STEP));
                travelled = from.toVector().distance(eye.toVector());
            } else {
                from = nextPos.toLocation(world);
                travelled = nextTravelled;
            }
        }
        // Conservative fallback if a degenerate grazing ray ever exhausts iterations: treat as blocked
        return travelled;
    }

    /** Exact distance along {@code unitDir} from {@code pos} to exit voxel {@code (bx, by, bz)} + 0.005 margin. */
    private static double voxelExitStep(final Vector pos, final Vector unitDir,
                                        final int bx, final int by, final int bz) {
        double tExit = Double.POSITIVE_INFINITY;
        final double dx = unitDir.getX();
        if (dx > 1.0e-9) {
            tExit = Math.min(tExit, (bx + 1.0 - pos.getX()) / dx);
        } else if (dx < -1.0e-9) {
            tExit = Math.min(tExit, (bx - pos.getX()) / dx);
        }
        final double dy = unitDir.getY();
        if (dy > 1.0e-9) {
            tExit = Math.min(tExit, (by + 1.0 - pos.getY()) / dy);
        } else if (dy < -1.0e-9) {
            tExit = Math.min(tExit, (by - pos.getY()) / dy);
        }
        final double dz = unitDir.getZ();
        if (dz > 1.0e-9) {
            tExit = Math.min(tExit, (bz + 1.0 - pos.getZ()) / dz);
        } else if (dz < -1.0e-9) {
            tExit = Math.min(tExit, (bz - pos.getZ()) / dz);
        }
        if (!Double.isFinite(tExit) || tExit < 0.0) {
            return IGNORED_STEP;
        }
        return Math.max(IGNORED_STEP, Math.min(1.75, tExit + 0.005));
    }

    /**
     * Finds the best guaranteed-unobstructed aim point on {@code target} using
     * {@code WeaponFxService}'s exact occlusion rules and expanded hitbox.
     * Returns {@code null} if every candidate ray is blocked by a solid occluding wall.
     */
    static Location findBestAimPoint(final Player bot, final LivingEntity target,
                                     final double range, final double hitboxExpand,
                                     final boolean preferHeadshot) {
        if (bot == null || target == null || !target.isValid() || target.isDead()
                || !bot.getWorld().equals(target.getWorld())) {
            return null;
        }
        final Location eye = bot.getEyeLocation();
        final Location base = target.getLocation();
        final double height = Math.max(0.6, target.getHeight());
        final BoundingBox box = target.getBoundingBox();
        final BoundingBox expanded = box.clone().expand(hitboxExpand);

        // Ceiling / overhang upward-crit solver (ported directly from Meteor AutoGunAim.findVisibleUpwardCritPoint!):
        // Crucial for 12m-tall Giants from under the Park Entrance booth awning: any visible point
        // on the Giant's bounding box with outgoing dir.y >= 0.04 (pitch <= -2.3 deg) passes cleanly
        // under the roof & through iron bars/trapdoors AND triggers CombatRules' 100% upward-shot crit!
        if (target.getType() == EntityType.GIANT && box.getMaxY() > eye.getY() + 0.1) {
            final Location upwardCrit = findVisibleUpwardCritPoint(bot, eye, box, expanded, range);
            if (upwardCrit != null) {
                return upwardCrit;
            }
        }

        final double[] ratios;
        final double[] laterals;
        final boolean isSquid = target.getType() == EntityType.SQUID;
        if (target.getType() == EntityType.GIANT) {
            // Fallback multi-height scan if no upward-crit angle is clear
            ratios = new double[]{0.30, 0.24, 0.38, 0.18, 0.46, 0.56, 0.66, 0.76, 0.12};
            laterals = new double[]{0.0, 0.55, -0.55, 1.10, -1.10};
        } else if (isSquid) {
            // Chagluglu squid rides a baby zombie carrier: probe directly against its live
            // BoundingBox (center-first) so aim always matches its exact passenger height!
            ratios = new double[]{0.52, 0.68, 0.36, 0.82, 0.20};
            laterals = new double[]{0.0};
        } else if (preferHeadshot) {
            ratios = new double[]{0.84, 0.70, 0.55, 0.38, 0.22};
            laterals = new double[]{0.0};
        } else {
            ratios = new double[]{0.55, 0.72, 0.84, 0.38, 0.22};
            laterals = new double[]{0.0};
        }

        final Vector toMob = base.toVector().subtract(eye.toVector()).setY(0.0);
        final Vector side = toMob.lengthSquared() > 1e-4
                ? new Vector(-toMob.getZ(), 0.0, toMob.getX()).normalize()
                : new Vector(1.0, 0.0, 0.0);

        final double anchorX = isSquid ? box.getCenterX() : base.getX();
        final double anchorMinY = isSquid ? box.getMinY() : base.getY();
        final double anchorHeight = isSquid ? Math.max(0.4, box.getHeight()) : height;
        final double anchorZ = isSquid ? box.getCenterZ() : base.getZ();

        for (final double ratio : ratios) {
            final double aimY = anchorMinY + anchorHeight * ratio;
            for (final double lat : laterals) {
                final Location aim = new Location(base.getWorld(),
                        anchorX + side.getX() * lat, aimY, anchorZ + side.getZ() * lat);
                final Vector diff = aim.toVector().subtract(eye.toVector());
                final double dist = diff.length();
                if (dist > range) {
                    continue;
                }
                if (dist < 0.25) {
                    return aim;
                }
                final Vector dir = diff.multiply(1.0 / dist);
                final double blockDist = firstOccludingBlockDistance(bot.getWorld(), eye, dir, dist + 0.25);
                final RayTraceResult boxHit = expanded.rayTrace(eye.toVector(), dir, Math.min(range, blockDist));
                if (boxHit != null) {
                    return aim;
                }
            }
        }

        // Wall-wedged Slime / MagmaCube (or wide mob) multi-face / corner probe:
        // When a large Blob is half-stuck inside a wall, its center axis is occluded, so probe
        // all 4 horizontal corners + 4 face midpoints of its bounding box across multiple heights
        // to lock onto whichever protruding part is exposed!
        if (target instanceof org.bukkit.entity.Slime
                || target instanceof org.bukkit.entity.MagmaCube
                || target.getWidth() >= 1.1) {
            final double inset = Math.min(0.18, Math.min(box.getWidthX(), box.getWidthZ()) * 0.15);
            final double minX = box.getMinX() + inset;
            final double maxX = box.getMaxX() - inset;
            final double midX = box.getCenterX();
            final double minZ = box.getMinZ() + inset;
            final double maxZ = box.getMaxZ() - inset;
            final double midZ = box.getCenterZ();
            final double[][] xzProbes = {
                    {Math.max(minX, Math.min(maxX, eye.getX())), Math.max(minZ, Math.min(maxZ, eye.getZ()))},
                    {minX, midZ}, {maxX, midZ}, {midX, minZ}, {midX, maxZ},
                    {minX, minZ}, {minX, maxZ}, {maxX, minZ}, {maxX, maxZ}
            };
            final double[] yRatios = {0.50, 0.72, 0.28, 0.86, 0.15};
            for (final double yr : yRatios) {
                final double py = box.getMinY() + (box.getMaxY() - box.getMinY()) * yr;
                for (final double[] xz : xzProbes) {
                    final Location aim = new Location(base.getWorld(), xz[0], py, xz[1]);
                    final Vector diff = aim.toVector().subtract(eye.toVector());
                    final double dist = diff.length();
                    if (dist > range) {
                        continue;
                    }
                    if (dist < 0.25) {
                        return aim;
                    }
                    final Vector dir = diff.multiply(1.0 / dist);
                    final double blockDist = firstOccludingBlockDistance(bot.getWorld(), eye, dir, dist + 0.25);
                    final RayTraceResult boxHit = expanded.rayTrace(eye.toVector(), dir, Math.min(range, blockDist));
                    if (boxHit != null) {
                        return aim;
                    }
                }
            }
        }
        return null;
    }

    /**
     * Exact port of {@code AutoGunAim.findVisibleUpwardCritPoint}: samples center, nearest face,
     * and 4 inset corners of {@code box} across eye-relative heights {@code eye.y + {0.55, 0.95, 0.30, 1.50, 2.30, 3.50}},
     * returning the best unobstructed point whose ray satisfies {@code dir.y >= 0.04} (100% upward crit!).
     */
    private static Location findVisibleUpwardCritPoint(final Player bot, final Location eye,
                                                       final BoundingBox box, final BoundingBox expanded,
                                                       final double range) {
        final double minY = Math.max(box.getMinY() + 0.25, eye.getY() + 0.15);
        final double maxY = box.getMaxY() - 0.25;
        if (minY > maxY) {
            return null;
        }
        final double marginX = Math.min(0.35, (box.getMaxX() - box.getMinX()) * 0.2);
        final double marginZ = Math.min(0.35, (box.getMaxZ() - box.getMinZ()) * 0.2);
        final double centerX = box.getCenterX();
        final double centerZ = box.getCenterZ();
        final double clampedX = Math.max(box.getMinX() + marginX, Math.min(box.getMaxX() - marginX, centerX));
        final double clampedZ = Math.max(box.getMinZ() + marginZ, Math.min(box.getMaxZ() - marginZ, centerZ));
        final double nearX = Math.max(box.getMinX() + marginX, Math.min(box.getMaxX() - marginX, eye.getX()));
        final double nearZ = Math.max(box.getMinZ() + marginZ, Math.min(box.getMaxZ() - marginZ, eye.getZ()));

        final double[][] xzSamples = {
                {clampedX, clampedZ},
                {nearX, nearZ},
                {box.getMinX() + marginX, clampedZ},
                {box.getMaxX() - marginX, clampedZ},
                {clampedX, box.getMinZ() + marginZ},
                {clampedX, box.getMaxZ() - marginZ}
        };
        final double[] yOffsets = {0.55, 0.95, 0.30, 1.50, 2.30, 3.50};

        Location best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (int xi = 0; xi < xzSamples.length; xi++) {
            final double px = xzSamples[xi][0];
            final double pz = xzSamples[xi][1];
            for (final double dy : yOffsets) {
                final double py = eye.getY() + dy;
                if (py < minY || py > maxY) {
                    continue;
                }
                final Location candidate = new Location(bot.getWorld(), px, py, pz);
                final Vector diff = candidate.toVector().subtract(eye.toVector());
                final double dist = diff.length();
                if (dist > range || dist < 0.25) {
                    continue;
                }
                final Vector dir = diff.multiply(1.0 / dist);
                if (dir.getY() < 0.04) {
                    continue; // CombatRules upward-shot crit requires dir.y >= 0.03
                }
                final double blockDist = firstOccludingBlockDistance(bot.getWorld(), eye, dir, dist + 0.25);
                if (expanded.rayTrace(eye.toVector(), dir, Math.min(range, blockDist)) == null) {
                    continue;
                }
                final double anglePenalty = Math.abs(dir.getY() - 0.25) * 4.0;
                final double horizPenalty = xi == 0 ? 0.0 : (xi == 1 ? 0.15 : 0.45);
                final double score = 10.0 - anglePenalty - horizPenalty;
                if (score > bestScore) {
                    bestScore = score;
                    best = candidate;
                }
            }
            if (best != null && xi <= 1) {
                return best;
            }
        }
        return best;
    }

    /**
     * Pre-simulates firing {@code weapon} from {@code bot}'s eye along {@code unitDir}
     * to verify that at least one hostile will actually be hit before any occluding block.
     */
    static ShotResult simulateShot(final Player bot, final WeaponType weapon,
                                   final Vector unitDir, final Collection<LivingEntity> hostiles) {
        if (bot == null || weapon == null || unitDir == null || unitDir.lengthSquared() < 1e-6) {
            return new ShotResult(false, 0, 0.0);
        }
        final Location eye = bot.getEyeLocation();
        final double range = weaponRange(weapon);
        final double hitbox = isShotgun(weapon) ? SHOTGUN_HITBOX : NORMAL_HITBOX;
        final double blockDist = firstOccludingBlockDistance(bot.getWorld(), eye, unitDir, range);
        final double limit = blockDist > BLOCK_MIN_DISTANCE ? Math.min(range, blockDist) : range;

        LivingEntity primary = null;
        double primaryDist = Double.POSITIVE_INFINITY;
        int rayHits = 0;

        for (final LivingEntity mob : hostiles) {
            if (mob == null || !mob.isValid() || mob.isDead()
                    || !mob.getWorld().equals(bot.getWorld())) {
                continue;
            }
            // Never count far invulnerable ignited Charged Creepers as valid shot hits
            if (CompanionThreatRules.isIgnitedChargedCreeper(mob)
                    && CompanionThreatRules.edgeDistance(bot, mob) > 4.5) {
                continue;
            }
            final double roughDistSq = mob.getLocation().distanceSquared(eye);
            if (roughDistSq > (limit + 6.0) * (limit + 6.0)) {
                continue;
            }
            final RayTraceResult hit = mob.getBoundingBox().clone().expand(hitbox)
                    .rayTrace(eye.toVector(), unitDir, limit);
            if (hit != null) {
                rayHits++;
                final double d = hit.getHitPosition().distance(eye.toVector());
                if (d < primaryDist) {
                    primaryDist = d;
                    primary = mob;
                }
            }
        }

        if (primary == null && isShotgun(weapon)) {
            // Check 4 spread-cone rays for shotguns so close spread hits still fire
            final double spreadRad = Math.toRadians(Math.max(4.0, weapon.getSpreadDegrees() * 0.5));
            final Vector up = Math.abs(unitDir.getY()) > 0.9 ? new Vector(1, 0, 0) : new Vector(0, 1, 0);
            final Vector right = unitDir.clone().crossProduct(up).normalize();
            final Vector orthoUp = right.clone().crossProduct(unitDir).normalize();
            final double sin = Math.sin(spreadRad);
            final double cos = Math.cos(spreadRad);
            final Vector[] offsets = {
                    right.clone().multiply(sin),
                    right.clone().multiply(-sin),
                    orthoUp.clone().multiply(sin),
                    orthoUp.clone().multiply(-sin)
            };
            int spreadHits = 0;
            for (final Vector off : offsets) {
                final Vector sDir = unitDir.clone().multiply(cos).add(off).normalize();
                final double sBlock = firstOccludingBlockDistance(bot.getWorld(), eye, sDir, range);
                final double sLimit = sBlock > BLOCK_MIN_DISTANCE ? Math.min(range, sBlock) : range;
                for (final LivingEntity mob : hostiles) {
                    if (mob == null || !mob.isValid() || mob.isDead()
                            || !mob.getWorld().equals(bot.getWorld())) {
                        continue;
                    }
                    if (CompanionThreatRules.isIgnitedChargedCreeper(mob)
                            && CompanionThreatRules.edgeDistance(bot, mob) > 4.5) {
                        continue;
                    }
                    if (mob.getBoundingBox().clone().expand(hitbox)
                            .rayTrace(eye.toVector(), sDir, sLimit) != null) {
                        spreadHits++;
                        rayHits++;
                        if (primary == null) {
                            primary = mob;
                        }
                        break;
                    }
                }
            }
            // Require >= 2 spread hits when center ray missed (don't waste shotgun ammo on 1 stray pellet!)
            if (spreadHits < 2) {
                return new ShotResult(false, 0, 0.0);
            }
        }

        if (primary == null) {
            return new ShotResult(false, 0, 0.0);
        }

        int totalTargets = weapon.getFamily() == WeaponFamily.RAINBOW_RIFLE ? Math.max(1, rayHits) : 1;
        if (weapon.getFamily() == WeaponFamily.ZAPPER) {
            int chained = 0;
            final Location pLoc = primary.getLocation();
            for (final LivingEntity other : hostiles) {
                if (other == null || other == primary || !other.isValid() || other.isDead()
                        || !other.getWorld().equals(bot.getWorld())) {
                    continue;
                }
                if (other.getLocation().distanceSquared(pLoc) <= 6.0 * 6.0) {
                    chained++;
                    if (chained >= 3) {
                        break;
                    }
                }
            }
            totalTargets = 1 + chained;
        }
        return new ShotResult(true, totalTargets, 1.0 + 0.2 * (totalTargets - 1));
    }

    /** Exact server RuntimeSupport.WEAPON_RANGE = 32.0 (Flamethrower 8.0, Shotgun effective 24.0). */
    static double weaponRange(final WeaponType weapon) {
        if (weapon == null) {
            return 32.0;
        }
        return switch (weapon.getFamily()) {
            case SHOTGUN, DOUBLE_BARREL_SHOTGUN -> 24.0;
            case FLAMETHROWER -> 8.0;
            default -> 32.0;
        };
    }

    private static boolean isShotgun(final WeaponType weapon) {
        return weapon.getFamily() == WeaponFamily.SHOTGUN
                || weapon.getFamily() == WeaponFamily.DOUBLE_BARREL_SHOTGUN;
    }
}
