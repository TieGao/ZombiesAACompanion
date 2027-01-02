package io.github.zombiesaa.companion.brain;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import io.github.zombiesaa.api.GameView;
import io.github.zombiesaa.core.content.PowerUpType;
import io.github.zombiesaa.core.content.ZombieKind;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.MagmaCube;
import org.bukkit.entity.Player;
import org.bukkit.entity.Slime;
import org.bukkit.entity.Zombie;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Pure server-side threat classification, Slime/Magma Blob economy-farming
 * protection (strictly excluding Molten-summoned fixed Magma Cubes and Mega
 * 7-stage split children), and combat dodge/lightning threat weights.
 */
final class CompanionThreatRules {
    static final UUID COFFEE_TNT_PROFILE_ID = UUID.fromString("58325366-6cb6-410c-b8cc-3a09e0e267dc");
    static final String COFFEE_TNT_TEXTURE =
            "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvZDUzYzFlODdlNTM3ZjFhYjI3NzRkZGFmYjgzNDM5YjMzNmY0YTc3N2I0N2FkODJiY2IzMGQ1ZmNiZGY5YmMifX19";
    static final String PLANKTON_HELMET_TEXTURE =
            "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvODgzMTYyZWQxNTI2YjJmNjIzNDdlZmI0Mzc0OGRkNGQ4NmRlYzhiYWE2ZWZhOTg2ODc4ZTg3ZDJlMmM2In19fQ==";
    static final String BOB_OMB_TEXTURE =
            "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvZjU3Y2JmYTg2NTVhYzlhYzBlNzM4NDliYjk3ZDhhZWMwZWYzM2M0ZGRkNDMyOWMwNTg3Mzg1ZTRiNGJhMTBmOCJ9fX0=";
    static final NamespacedKey CLOWN_BALL_PDC_KEY = new NamespacedKey("zombiesaa", "aa_clown_ball");

    /** Exact rounds that spawn Giants in Alien Arcadium (synced from AiPlan / aa.yml). */
    static final Set<Integer> GIANT_ROUNDS = Set.of(
            15, 20, 22, 24, 30,
            36, 37, 38, 39, 40, 41, 42, 43, 44, 45, 47,
            50, 51, 52, 53, 54, 55, 58,
            65, 70, 75, 80, 85, 90, 95, 100
    );
    static final double[][] DEFAULT_AA_GIANT_SPAWNS = {
            {0.5, 71.0, -9.5},
            {8.5, 72.0, 12.5},
            {0.5, 72.0, 12.5}
    };
    static final double GIANT_SAFE_ANCHOR_X = -4.5;
    static final double GIANT_SAFE_ANCHOR_Y = 71.0;
    static final double GIANT_SAFE_ANCHOR_Z = 24.5;
    private static volatile boolean speedrunModeEnabled = false;
    /** Round number in which a bot started shooting an economy Blob (harvest phase). */
    private static volatile int blobHarvestStartedRound = -1;

    static void setSpeedrunModeEnabled(final boolean enabled) {
        speedrunModeEnabled = enabled;
    }

    static void markBlobHarvestStarted(final int round) {
        if (round > 0) {
            blobHarvestStartedRound = round;
        }
    }

    static void resetBlobHarvest() {
        blobHarvestStartedRound = -1;
    }

    private CompanionThreatRules() {
    }

    static boolean isGiantKind(final ZombieKind kind) {
        return kind == ZombieKind.GIANT || kind == ZombieKind.GIANT_IRON
                || kind == ZombieKind.GIANT_DIAMOND || kind == ZombieKind.RAINBOW_GIANT;
    }

    static boolean isGiant(final Entity e) {
        return e != null && e.getType() == EntityType.GIANT;
    }

    static boolean isWorldEnder(final Entity e) {
        return e != null && e.getType() == EntityType.WITHER_SKELETON;
    }

    static boolean isIgnitedChargedCreeper(final Entity e) {
        return e instanceof Creeper creeper && (creeper.isIgnited() || creeper.getFuseTicks() > 0);
    }

    static boolean isBabyZombie(final LivingEntity mob) {
        return mob instanceof Zombie z && !z.isAdult();
    }

    static boolean isOldOne(final LivingEntity mob) {
        if (!isBabyZombie(mob)) {
            return false;
        }
        final EntityEquipment eq = mob.getEquipment();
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

    static boolean isDangerousOldOne(final LivingEntity mob) {
        return isOldOne(mob) && !isPaperOldOne(mob);
    }

    static boolean isPaperOldOne(final LivingEntity mob) {
        if (!isOldOne(mob)) {
            return false;
        }
        final EntityEquipment eq = mob.getEquipment();
        final ItemStack main = eq != null ? eq.getItemInMainHand() : null;
        return main != null && main.getType() == Material.PAPER;
    }

    static boolean isMiniSpaceBlaster(final LivingEntity mob) {
        if (!isBabyZombie(mob) || isOldOne(mob)) {
            return false;
        }
        final EntityEquipment eq = mob.getEquipment();
        final ItemStack main = eq != null ? eq.getItemInMainHand() : null;
        return main != null && main.getType() == Material.IRON_HORSE_ARMOR;
    }

    static boolean isFireLord(final LivingEntity mob) {
        if (mob == null || mob.getType() != EntityType.ZOMBIE) {
            return false;
        }
        final EntityEquipment eq = mob.getEquipment();
        final ItemStack main = eq != null ? eq.getItemInMainHand() : null;
        return main != null && main.getType() == Material.BLAZE_ROD;
    }

    static boolean isMoltenZombie(final LivingEntity mob) {
        if (!(mob instanceof Zombie z) || !z.isAdult()) {
            return false;
        }
        final EntityEquipment eq = mob.getEquipment();
        final ItemStack main = eq != null ? eq.getItemInMainHand() : null;
        return main != null && main.getType() == Material.GOLDEN_SWORD;
    }

    static boolean isDaBomb(final LivingEntity mob) {
        if (!isBabyZombie(mob)) {
            return false;
        }
        final EntityEquipment eq = mob.getEquipment();
        return eq != null && hasHeadTexture(eq.getHelmet(), BOB_OMB_TEXTURE);
    }

    static boolean isHighThreatRetreatMob(final Entity e) {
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

    static boolean isCoffeeTntBomb(final Item item) {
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

    static boolean hasHeadTexture(final ItemStack stack, final String textureBase64) {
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

    // ------------------------------------------------------------ Threat Weights

    /** Matches SmartHandler.mainThreatWeight, extended with World Ender / Fire Lord / Da Bomb. */
    static double lightningThreatWeight(final Location botLoc, final LivingEntity mob) {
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

    static CompanionNavigator.ThreatClassifier threatClassifier(final GameView view, final boolean instaKill) {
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
                return CompanionThreatRules.isProtectedBlob(entity, view, instaKill);
            }
        };
    }

    static double mobDodgeWeight(final LivingEntity mob, final GameView view, final boolean instaKill) {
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

    // ------------------------------------------------------------ Slime / Magma Blob Economy Rules

    /**
     * Paper 26.2+ compatible cube size helper: {@link MagmaCube} no longer extends
     * {@link Slime} in Paper 26.2+, so check both interfaces explicitly!
     * Returns raw API size ({@code nbtSize + 1}, minimum 1), or {@code -1} if not a cube.
     */
    static int cubeApiSize(final Entity mob) {
        if (mob instanceof Slime slime) {
            return slime.getSize();
        }
        if (mob instanceof MagmaCube magma) {
            return magma.getSize();
        }
        return -1;
    }

    /**
     * True for a fixed (non-growing) Magma Cube summoned on death by a Molten Zombie
     * (AA R65+) or Magma Zombie (Dead End): NBT Size 2 (API size 3), 60 HP, defense 6,
     * fast movement speed 0.42 (growing Magma Blobs have speed 0.15..0.30 and 94.4 HP
     * at API size 3). Never protected as an economy blob!
     */
    static boolean isFixedMagmaCube(final LivingEntity mob, final int apiSize) {
        if (mob == null || (mob.getType() != EntityType.MAGMA_CUBE && !(mob instanceof MagmaCube))) {
            return false;
        }
        final double maxHp = mob.getMaxHealth();
        if ((apiSize == 3 || apiSize == 2) && Math.abs(maxHp - 60.0) <= 3.0) {
            return true;
        }
        final AttributeInstance speedAttr = mob.getAttribute(Attribute.MOVEMENT_SPEED);
        return apiSize <= 3 && speedAttr != null && speedAttr.getBaseValue() >= 0.36;
    }

    /**
     * Pure world-state check: whether {@code mob} is an ordinary economy Slime/Magma Blob
     * (excluding Mega Blob / Mega Magma bosses, Mega 7-stage split children, R25/R35/R56/R57
     * Mega split-chain rounds, and fixed Size-2/60HP Molten-summoned Magma Cubes).
     */
    static boolean isEconomyBlob(final LivingEntity mob, final GameView view) {
        final int apiSize = cubeApiSize(mob);
        if (apiSize < 0) {
            return false;
        }
        final int round = view == null ? 0 : view.round();
        // AA Eco Grow Rounds: R10-R39 (core: 18, 23, 26, 29, 31, 33, 34, 39) + late-game grow
        // rounds R43, R47, R52 (up through R55; after R52 standard grow rounds end).
        // Mega split-chain rounds (R25, R35, R56, R57) are never grown.
        if (round >= 56 || round == 25 || round == 35) {
            return false;
        }
        // In R40-R55, only protect growing Blobs on actual grow rounds (R43, R47, R52) when no
        // Giants, high-threat mobs, or heavy swarms (> 18 mobs) are active!
        if (round >= 40 && round != 43 && round != 47 && round != 52) {
            return false;
        }
        // Suspend Blob protection whenever survival threats (Giants, Old Ones, Da Bombs,
        // Mini Space Blasters, 2+ Wolves, or R40+ heavy swarms > 18 mobs) are active!
        if (view != null) {
            if (round >= 40 && view.liveZombies().size() > 18) {
                return false;
            }
            int wolfCount = 0;
            for (final LivingEntity other : view.liveZombies()) {
                if (other == null || !other.isValid() || other.isDead()) {
                    continue;
                }
                if (isGiant(other) || (round >= 40 && isHighThreatRetreatMob(other))) {
                    return false;
                }
                if (other.getType() == EntityType.WOLF && ++wolfCount >= 2) {
                    return false;
                }
            }
        }
        final double maxHp = mob.getMaxHealth();
        if (apiSize >= 12 || maxHp >= 260.0) {
            return false; // Mega Blob / Mega Magma king
        }
        if (maxHp > 0.0 && (maxHp < 20.0 || (apiSize == 8 && maxHp <= 70.0))) {
            return false; // Mega 7-stage split children
        }
        if (isFixedMagmaCube(mob, apiSize)) {
            return false;
        }
        return true;
    }

    /**
     * Pure world-state check: whether {@code mob} is a still-growing Slime/Magma Blob.
     * In Paper 26.2+, API size = NBT Size + 1:
     * Slime Blob caps at NBT Size 8 (API size 9, 150 HP);
     * Magma Blob caps at NBT Size 9 (API size 10, 250 HP).
     */
    static boolean isGrowingFarmedBlob(final LivingEntity mob, final GameView view) {
        if (!isEconomyBlob(mob, view)) {
            return false;
        }
        final int apiSize = cubeApiSize(mob);
        if (speedrunModeEnabled) {
            // Speedrun mode: shoot Blobs once they reach ~size 3 (NBT Size 3 / API size 4) to save time!
            return apiSize < 4;
        }
        final int maxApiSize = (mob.getType() == EntityType.MAGMA_CUBE || mob instanceof MagmaCube)
                ? 10 : 9;
        // Once harvesting has begun this round (a bot fired at a Blob), allow harvesting nearly
        // full-grown Blobs (max - 2..3) for smooth eco clearing, while still skipping clearly small ones!
        if (view != null && view.round() > 0 && view.round() == blobHarvestStartedRound) {
            return apiSize < (maxApiSize - 3);
        }
        return apiSize < maxApiSize;
    }

    static boolean isProtectedBlob(final LivingEntity mob, final GameView view, final boolean instaKill) {
        if (instaKill) {
            return isEconomyBlob(mob, view);
        }
        return isGrowingFarmedBlob(mob, view);
    }

    static boolean shouldHoldFireForBlob(final LivingEntity mob, final Player bot,
                                         final GameView view, final boolean instaKill) {
        if (!isProtectedBlob(mob, view, instaKill)) {
            return false;
        }
        final double hpRatio = bot.getHealth() / Math.max(1.0, bot.getMaxHealth());
        if (hpRatio <= 0.35 && edgeDistance(bot, mob) <= 2.2) {
            return false;
        }
        return true;
    }

    static boolean isShotBlockedByProtectedBlob(final Player bot, final Location aimPoint,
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

    static double edgeDistance(final Player bot, final LivingEntity mob) {
        return Math.max(0.0, bot.getLocation().distance(mob.getLocation()) - mob.getWidth() * 0.5);
    }

    static List<LivingEntity> nearbyThreatsByEdge(final Player bot, final GameView view,
                                                  final double maxEdgeDist) {
        final List<LivingEntity> result = new ArrayList<>();
        for (final LivingEntity mob : view.liveZombies()) {
            if (mob != null && mob.isValid() && !mob.isDead()
                    && mob.getWorld().equals(bot.getWorld())
                    && edgeDistance(bot, mob) <= maxEdgeDist) {
                result.add(mob);
            }
        }
        return result;
    }

    static boolean hasAnyThreatWithinEdge(final Player bot, final GameView view,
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

    static LivingEntity nearestProtectedBlobByEdge(final Player bot, final GameView view,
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

    static boolean isDestinationBlockedByBlob(final Location dest, final GameView view) {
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
}
