package io.github.zombiesaa.companion.brain;

import io.github.zombiesaa.api.GameView;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.ShulkerBullet;
import org.bukkit.entity.SmallFireball;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;

/**
 * Server-side port of Meteor {@code BlockAngleSolver} + {@code AutoBlock.buildThreatReport}:
 * solves the maximum-weighted angular interval cover on a circle to compute the exact
 * optimal shield yaw (with {@code pitch = 0.0f}) covering the highest total threat weight.
 *
 * <p>Key parity rules from {@code AutoBlock.java}:</p>
 * <ul>
 *   <li><b>T0 Exclusive Pool:</b> any non-paper Old One in scan range ALWAYS owns the shield
 *       facing (multiple Old Ones are solved together by the sliding window).</li>
 *   <li><b>Distance-first weighting:</b> {@code effectiveWeight = rawWeight / (1 + priorityDistance)^2}.</li>
 *   <li><b>Projectile filtering:</b> tracks {@link AbstractArrow}, {@link SmallFireball} (Blaze),
 *       and {@link ShulkerBullet}; NEVER locks onto Ghast {@code LargeFireball}!</li>
 *   <li><b>Near-zero threats:</b> World Ender = 0 (pure guns), Iron Golem = 0.5 (never steers shield
 *       or triggers guard alone), Paper Old One = 6.0.</li>
 * </ul>
 */
final class CompanionBlockAngleSolver {
    private static final double TAU = Math.PI * 2.0;
    private static final double EPS = 1.0e-9;
    private static final double BLOCK_HALF_ANGLE_RAD = Math.toRadians(80.0); // 90 deg - 10 deg safety margin
    private static final double MIN_BLOCK_THREAT_WEIGHT = 1.0;
    private static final double SCAN_RANGE = 16.0;
    private static final double MELEE_RANGE = 10.5;
    private static final double MINI_SPACE_BLASTER_RANGE = 16.0;

    record ThreatSummary(Float blockYaw, double totalWeight, boolean blockThreatPresent,
                         boolean incomingProjectileThreat, boolean hasOldOne) {
    }

    record SolveResult(double aimAngleRad, double nearestAngleRad, double coveredWeight) {
    }

    private CompanionBlockAngleSolver() {
    }

    /**
     * Evaluates all nearby threats around {@code bot} and solves the optimal shield yaw
     * covering the highest total threat weight inside the MC 26.x 180-degree shield cone.
     */
    static ThreatSummary evaluate(final Player bot, final GameView view) {
        if (bot == null || view == null || bot.getWorld() == null) {
            return new ThreatSummary(null, 0.0, false, false, false);
        }
        final Location botLoc = bot.getLocation();
        final Location botEye = bot.getEyeLocation();
        final double px = botLoc.getX();
        final double py = botLoc.getY();
        final double pz = botLoc.getZ();

        final List<Double> angles = new ArrayList<>();
        final List<Double> weights = new ArrayList<>();
        final List<Double> oldOneAngles = new ArrayList<>();
        final List<Double> oldOneWeights = new ArrayList<>();
        double bombWeightRemaining = 150.0;
        boolean incomingProj = false;

        // 1. Projectiles & Coffee TNT bombs in nearby entities (strictly SmallFireball, NEVER Ghast LargeFireball!)
        final Location botCenter = botLoc.clone().add(0.0, 1.0, 0.0);
        for (final Entity entity : bot.getWorld().getNearbyEntities(botCenter, SCAN_RANGE, 8.0, SCAN_RANGE)) {
            if (entity == null || !entity.isValid() || entity.equals(bot)) {
                continue;
            }
            if (entity instanceof Item item && CompanionThreatRules.isCoffeeTntBomb(item)) {
                final double dist = item.getLocation().distance(botLoc);
                if (dist <= 5.5 && bombWeightRemaining > 0.0) {
                    final double dx = item.getLocation().getX() - px;
                    final double dz = item.getLocation().getZ() - pz;
                    final double alloc = Math.min(bombWeightRemaining, 95.0);
                    bombWeightRemaining -= alloc;
                    addThreat(angles, weights, Math.atan2(dz, dx), alloc, dist);
                }
                continue;
            }
            if (entity instanceof AbstractArrow arrow) {
                if (!arrow.isInBlock() && !(arrow.getShooter() instanceof Player)) {
                    final double eta = computeInterceptEta(botCenter, arrow.getLocation(), arrow.getVelocity(), 16.0);
                    if (eta > 0.0 && !isBlockedBySolidRoof(bot, arrow.getLocation(), botCenter)) {
                        final double dx = arrow.getLocation().getX() - px;
                        final double dz = arrow.getLocation().getZ() - pz;
                        addThreat(angles, weights, Math.atan2(dz, dx), 95.0, eta);
                        incomingProj = true;
                    }
                }
                continue;
            }
            if (entity instanceof SmallFireball fireball) {
                if (!(fireball.getShooter() instanceof Player)) {
                    final double eta = computeInterceptEta(botCenter, fireball.getLocation(), fireball.getVelocity(), 18.0);
                    if (eta > 0.0 && !isBlockedBySolidRoof(bot, fireball.getLocation(), botCenter)) {
                        final double dx = fireball.getLocation().getX() - px;
                        final double dz = fireball.getLocation().getZ() - pz;
                        addThreat(angles, weights, Math.atan2(dz, dx), 240.0, eta);
                        incomingProj = true;
                    }
                }
                continue;
            }
            if (entity instanceof ShulkerBullet bullet) {
                if (!(bullet.getShooter() instanceof Player)) {
                    final double eta = computeInterceptEta(botCenter, bullet.getLocation(), bullet.getVelocity(), 18.0);
                    if (eta > 0.0 && !isBlockedBySolidRoof(bot, bullet.getLocation(), botCenter)) {
                        final double dx = bullet.getLocation().getX() - px;
                        final double dz = bullet.getLocation().getZ() - pz;
                        addThreat(angles, weights, Math.atan2(dz, dx), 140.0, eta);
                        incomingProj = true;
                    }
                }
            }
        }

        // 2. Live hostile mobs (mirrors AutoBlock.buildThreatReport raw weights + distance priority)
        final boolean botOnBooth = py >= 72.75 && px >= 13.6 && px <= 16.5 && pz >= 12.0 && pz <= 17.0;
        for (final LivingEntity mob : view.liveZombies()) {
            if (mob == null || !mob.isValid() || mob.isDead()
                    || !mob.getWorld().equals(bot.getWorld())) {
                continue;
            }
            if (CompanionThreatRules.isWorldEnder(mob)) {
                continue; // R101 World Ender never melees -> 0 block weight
            }
            final Location mLoc = mob.getLocation();
            final double dx = mLoc.getX() - px;
            final double dy = mLoc.getY() - py;
            final double dz = mLoc.getZ() - pz;
            final double distSq = dx * dx + dy * dy + dz * dz;
            if (distSq > SCAN_RANGE * SCAN_RANGE) {
                continue;
            }
            final double dist = Math.sqrt(distSq);
            final double angle = Math.atan2(dz, dx);
            // No full-map ESP from inside the booth: ignore distant (>6.5m) mobs hidden behind the +X back wall!
            if (botOnBooth && dist > 6.5) {
                float mobYaw = (float) (Math.toDegrees(angle) - 90.0);
                while (mobYaw > 180.0f) mobYaw -= 360.0f;
                while (mobYaw < -180.0f) mobYaw += 360.0f;
                if (mobYaw < 24.6f || mobYaw > 171.6f) {
                    continue;
                }
            }

            // T0 Exclusive Pool: ONLY when a non-paper Old One can actually reach/melee us!
            // When the bot is perched on the y=73 booth and an Old One is stuck below on y=71
            // (or far away > 4.2m), NEVER lock the shield exclusively onto the unreachable Old One
            // — otherwise R60 Mini Space Blasters will beam us from the unguarded side!
            if (CompanionThreatRules.isOldOne(mob)) {
                if (CompanionThreatRules.isPaperOldOne(mob)) {
                    if (dist <= MELEE_RANGE) {
                        addThreat(angles, weights, angle, 6.0, dist);
                    }
                    continue;
                }
                final EntityEquipment eq = mob.getEquipment();
                final ItemStack main = eq != null ? eq.getItemInMainHand() : null;
                final boolean isAxe = main != null && main.getType() == Material.DIAMOND_AXE;
                final boolean stuckBelowBooth = py >= 72.5 && mLoc.getY() < py - 1.15;
                final boolean reachableMelee = !stuckBelowBooth && dist <= 4.2;
                if (reachableMelee) {
                    final double base = (isAxe ? 420.0 : 380.0) * 1.35;
                    addThreat(angles, weights, angle, base, dist);
                    oldOneAngles.add(angle);
                    oldOneWeights.add((isAxe ? 1100.0 : 1000.0) * distanceFactor(dist));
                } else if (dist <= MELEE_RANGE) {
                    // Unreachable (stuck below booth or far): keep modest non-exclusive weight
                    // so BlockAngleSolver prioritizes the optimal angle against R60 Mini Space Blasters!
                    final double base = stuckBelowBooth ? 35.0 : (isAxe ? 180.0 : 160.0);
                    addThreat(angles, weights, angle, base, dist);
                }
                continue;
            }

            // T1 Ranged: Mini Space Blaster (hit-scan bullet within 16m + clear LOS)
            if (CompanionThreatRules.isMiniSpaceBlaster(mob)) {
                if (dist <= MINI_SPACE_BLASTER_RANGE) {
                    final Vector toBot = botEye.toVector().subtract(mob.getEyeLocation().toVector());
                    final double len = toBot.length();
                    if (len < 0.25 || CompanionShotSimulator.firstOccludingBlockDistance(
                            bot.getWorld(), mob.getEyeLocation(), toBot.multiply(1.0 / len), len) >= len - 0.2) {
                        addThreat(angles, weights, angle, 360.0, dist);
                    }
                }
                continue;
            }

            if (dist > MELEE_RANGE) {
                continue;
            }

            // T1 Melee: Giants
            if (CompanionThreatRules.isGiant(mob)) {
                // If the bot is perched on the y=73 booth and this Giant is already trapped in the
                // south-east corner (16.78, 19.09), it cannot melee players on the ledge — do NOT
                // raise sword-block staring at it!
                final boolean giantTrappedCorner = Math.hypot(mLoc.getX() - 16.78, mLoc.getZ() - 19.09) <= 3.2;
                if (botOnBooth && giantTrappedCorner) {
                    continue;
                }
                final double horizDist = Math.hypot(dx, dz);
                if (horizDist <= 8.0) {
                    final double w = horizDist <= 4.6 ? 390.0 : (horizDist <= 6.0 ? 200.0 : 100.0);
                    addThreat(angles, weights, angle, w, dist);
                }
                continue;
            }

            // Charged Creeper
            if (mob instanceof Creeper creeper && creeper.isPowered()) {
                if (creeper.isIgnited() || creeper.getFuseTicks() > 0) {
                    if (dist <= 7.0) {
                        addThreat(angles, weights, angle, 155.0, dist);
                    }
                } else {
                    addThreat(angles, weights, angle, dist <= 3.5 ? 50.0 : 22.0, dist);
                }
                continue;
            }

            // Molten Zombie / Fire Lord / Blaze / Da Bomb
            if (CompanionThreatRules.isMoltenZombie(mob)) {
                final double w = dist <= 3.2 ? 225.0 : (dist <= 5.5 ? 130.0 : 70.0);
                addThreat(angles, weights, angle, w, dist);
                continue;
            }
            if (CompanionThreatRules.isFireLord(mob)) {
                final double w = dist <= 3.4 ? 205.0 : (dist <= 5.5 ? 115.0 : 55.0);
                addThreat(angles, weights, angle, w, dist);
                continue;
            }
            if (mob.getType() == EntityType.BLAZE) {
                addThreat(angles, weights, angle, 120.0, dist);
                continue;
            }
            if (CompanionThreatRules.isDaBomb(mob)) {
                addThreat(angles, weights, angle, dist <= 4.4 ? 115.0 : 28.0, dist);
                continue;
            }

            // Iron Golem: near-zero threat (never steers shield or triggers guard alone!)
            if (mob.getType() == EntityType.IRON_GOLEM) {
                addThreat(angles, weights, angle, 0.5, dist);
                continue;
            }

            // Sky Ghasts: never pull shield angle when tucked under booth roof
            if (mob.getType() == EntityType.GHAST) {
                continue;
            }

            // Late-game X1 Zombie Wolves: fast, high burst melee
            if (mob.getType() == EntityType.WOLF && view.round() >= 60) {
                final double w = dist <= 4.0 ? 185.0 : (dist <= 6.5 ? 95.0 : 45.0);
                addThreat(angles, weights, angle, w, dist);
                continue;
            }

            // Regular melee / ranged hostiles
            final double edgeDist = CompanionThreatRules.edgeDistance(bot, mob);
            final double w = edgeDist <= 3.4 ? 65.0 : (edgeDist <= 6.0 ? 35.0 : 18.0);
            addThreat(angles, weights, angle, w, dist);
        }

        double totalWeight = 0.0;
        for (final double w : weights) {
            totalWeight += w;
        }
        final boolean hasOldOne = !oldOneAngles.isEmpty();
        final boolean blockThreatPresent = hasOldOne || (!weights.isEmpty() && totalWeight > MIN_BLOCK_THREAT_WEIGHT);
        if (weights.isEmpty() && oldOneAngles.isEmpty()) {
            return new ThreatSummary(null, 0.0, false, incomingProj, false);
        }

        final List<Double> solveAngles = hasOldOne ? oldOneAngles : angles;
        final List<Double> solveWeights = hasOldOne ? oldOneWeights : weights;
        final double[] aArr = new double[solveAngles.size()];
        final double[] wArr = new double[solveWeights.size()];
        for (int i = 0; i < solveAngles.size(); i++) {
            aArr[i] = solveAngles.get(i);
            wArr[i] = solveWeights.get(i);
        }
        final double currentAngle = Math.toRadians(botLoc.getYaw() + 90.0);
        final SolveResult res = solve(aArr, wArr, BLOCK_HALF_ANGLE_RAD, currentAngle);
        final double aimRad;
        if (res != null && res.coveredWeight() > 0.0) {
            aimRad = res.aimAngleRad();
        } else {
            int bestIdx = 0;
            for (int i = 1; i < wArr.length; i++) {
                if (wArr[i] > wArr[bestIdx]) {
                    bestIdx = i;
                }
            }
            aimRad = aArr[bestIdx];
        }
        float yaw = (float) (Math.toDegrees(aimRad) - 90.0);
        while (yaw >= 180.0f) yaw -= 360.0f;
        while (yaw < -180.0f) yaw += 360.0f;
        return new ThreatSummary(yaw, totalWeight, blockThreatPresent, incomingProj, hasOldOne);
    }

    private static double distanceFactor(final double priorityDistance) {
        final double d = 1.0 + Math.max(0.0, priorityDistance);
        return 1.0 / (d * d);
    }

    private static void addThreat(final List<Double> angles, final List<Double> weights,
                                  final double angleRad, final double rawWeight, final double priorityDist) {
        angles.add(angleRad);
        weights.add(rawWeight * distanceFactor(priorityDist));
    }

    private static double computeInterceptEta(final Location botCenter, final Location projLoc,
                                              final Vector vel, final double maxEta) {
        final double speedSq = vel.lengthSquared();
        if (speedSq < 0.04) {
            return -1.0;
        }
        final Vector rel = botCenter.toVector().subtract(projLoc.toVector());
        final double t = rel.dot(vel) / speedSq;
        if (t <= 0.0 || t > maxEta) {
            return -1.0;
        }
        final Vector closest = projLoc.toVector().add(vel.clone().multiply(t));
        return closest.distanceSquared(botCenter.toVector()) <= 1.55 * 1.55 ? t : -1.0;
    }

    private static boolean isBlockedBySolidRoof(final Player bot, final Location from, final Location to) {
        final Vector diff = to.toVector().subtract(from.toVector());
        final double dist = diff.length();
        if (dist <= 0.6) {
            return false;
        }
        final org.bukkit.util.RayTraceResult hit = bot.getWorld().rayTraceBlocks(
                from, diff.multiply(1.0 / dist), dist - 0.35,
                org.bukkit.FluidCollisionMode.NEVER, true);
        return hit != null && hit.getHitBlock() != null && hit.getHitBlock().getType().isSolid();
    }

    /** Exact O(n log n) sliding-window solver from Meteor {@code BlockAngleSolver}. */
    static SolveResult solve(final double[] anglesRad, final double[] weights,
                             final double halfAngleRad, final double currentAngleRad) {
        if (anglesRad == null || weights == null || anglesRad.length != weights.length) {
            return null;
        }
        final int n = anglesRad.length;
        if (n == 0 || !(halfAngleRad > 0.0) || !(halfAngleRad < Math.PI)) {
            return null;
        }
        int valid = 0;
        for (int i = 0; i < n; i++) {
            if (Double.isFinite(anglesRad[i]) && Double.isFinite(weights[i]) && weights[i] > 0.0) {
                valid++;
            }
        }
        if (valid == 0) {
            return null;
        }
        final double[] a = new double[valid];
        final double[] w = new double[valid];
        int k = 0;
        for (int i = 0; i < n; i++) {
            if (Double.isFinite(anglesRad[i]) && Double.isFinite(weights[i]) && weights[i] > 0.0) {
                a[k] = normalisePositive(anglesRad[i]);
                w[k] = weights[i];
                k++;
            }
        }
        for (int i = 1; i < valid; i++) {
            final double ka = a[i];
            final double kw = w[i];
            int j = i - 1;
            while (j >= 0 && a[j] > ka) {
                a[j + 1] = a[j];
                w[j + 1] = w[j];
                j--;
            }
            a[j + 1] = ka;
            w[j + 1] = kw;
        }
        final double[] a2 = new double[valid * 2];
        final double[] w2 = new double[valid * 2];
        for (int i = 0; i < valid; i++) {
            a2[i] = a[i];
            w2[i] = w[i];
            a2[i + valid] = a[i] + TAU;
            w2[i + valid] = w[i];
        }

        final double twoPhi = halfAngleRad * 2.0;
        final double currentNorm = normalisePositive(currentAngleRad);
        double bestWeight = -1.0;
        double bestSpan = Double.POSITIVE_INFINITY;
        double bestTurn = Double.POSITIVE_INFINITY;
        double bestMid = 0.0;
        double bestNearest = 0.0;

        int r = 0;
        double windowWeight = 0.0;
        for (int l = 0; l < valid; l++) {
            if (r < l) {
                r = l;
                windowWeight = 0.0;
            }
            while (r < l + valid && a2[r] - a2[l] <= twoPhi + EPS) {
                windowWeight += w2[r];
                r++;
            }
            if (r > l) {
                final int last = r - 1;
                final double span = a2[last] - a2[l];
                final double lo = a2[last] - halfAngleRad;
                final double hi = a2[l] + halfAngleRad;
                final double mid = (lo + hi) * 0.5;
                final double nearest = clampAngleToInterval(currentNorm, lo, hi);
                final double turn = angularDistance(nearest, currentNorm);

                final boolean better;
                if (windowWeight > bestWeight + EPS) {
                    better = true;
                } else if (Math.abs(windowWeight - bestWeight) <= EPS) {
                    if (span < bestSpan - EPS) {
                        better = true;
                    } else if (Math.abs(span - bestSpan) <= EPS) {
                        better = turn < bestTurn - EPS;
                    } else {
                        better = false;
                    }
                } else {
                    better = false;
                }
                if (better) {
                    bestWeight = windowWeight;
                    bestSpan = span;
                    bestTurn = turn;
                    bestMid = mid;
                    bestNearest = nearest;
                }
            }
            if (r > l) {
                windowWeight -= w2[l];
            }
        }
        return bestWeight > 0.0 ? new SolveResult(wrapPi(bestMid), wrapPi(bestNearest), bestWeight) : null;
    }

    private static double wrapPi(final double angle) {
        double x = angle % TAU;
        if (x <= -Math.PI) x += TAU;
        else if (x > Math.PI) x -= TAU;
        return x;
    }

    private static double normalisePositive(final double angle) {
        double x = angle % TAU;
        if (x < 0.0) x += TAU;
        return x;
    }

    private static double angularDistance(final double a, final double b) {
        final double d = Math.abs(normalisePositive(a) - normalisePositive(b));
        return Math.min(d, TAU - d);
    }

    private static double clampAngleToInterval(final double angle, final double lo, final double hi) {
        final double ref = (lo + hi) * 0.5;
        final double k = Math.round((ref - angle) / TAU);
        final double shifted = angle + k * TAU;
        return Math.max(lo, Math.min(hi, shifted));
    }
}
