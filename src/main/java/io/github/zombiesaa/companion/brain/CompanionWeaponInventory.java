package io.github.zombiesaa.companion.brain;

import io.github.zombiesaa.api.CompanionActions;
import io.github.zombiesaa.api.GameView;
import io.github.zombiesaa.companion.model.CompanionAbility;
import io.github.zombiesaa.companion.session.CompanionHandle;
import io.github.zombiesaa.core.content.SkillType;
import io.github.zombiesaa.core.content.WeaponFamily;
import io.github.zombiesaa.core.content.WeaponType;
import io.github.zombiesaa.core.session.GamePlayer;
import io.github.zombiesaa.core.session.WeaponState;
import org.bukkit.Location;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * Weapon priority ranking, gun-swap selection, ammo refill checks, Lucky Chest
 * reward evaluation, and progression slot helpers for {@link CompanionBrain}.
 */
final class CompanionWeaponInventory {
    record ReadyGun(int slot, WeaponType weapon, int sortScore) {
    }

    private CompanionWeaponInventory() {
    }

    static boolean isRefillWorthyWeapon(final WeaponType weapon) {
        if (weapon == null || !weapon.isFirearm()) {
            return false;
        }
        return switch (weapon.getFamily()) {
            case ZAPPER -> true;
            case RAINBOW_RIFLE, GOLD_DIGGER, DOUBLE_BARREL_SHOTGUN -> weapon.getUpgradeLevel() > 0;
            default -> false;
        };
    }

    static double totalAmmoRatio(final WeaponType weapon, final WeaponState state) {
        final int maxTotal = Math.max(1, weapon.getMagazineSize() + weapon.getReserveAmmo());
        final int curTotal = Math.max(0, state.getAmmoInMagazine() + state.getReserveAmmo());
        return Math.min(1.0, (double) curTotal / maxTotal);
    }

    static boolean needsAnyLateRefill(final CompanionActions actions, final Player bot, final GamePlayer gp) {
        for (int slot = 0; slot < 9; slot++) {
            final WeaponType weapon = actions.weaponOf(bot.getInventory().getItem(slot));
            if (!isRefillWorthyWeapon(weapon)) {
                continue;
            }
            final WeaponState state = gp.getWeapon(weapon);
            if (state != null && totalAmmoRatio(weapon, state) < 0.90) {
                return true;
            }
        }
        return false;
    }

    static long ammoRefillCost(final int round) {
        if (round <= 20) {
            return 400L;
        }
        if (round <= 40) {
            return 500L;
        }
        return 600L;
    }

    static long extraHealthNextCost(final int currentTier) {
        return switch (currentTier) {
            case 0 -> 500L;
            case 1 -> 1_000L;
            case 2 -> 2_000L;
            case 3 -> 5_000L;
            case 4 -> 10_000L;
            default -> 20_000L;
        };
    }

    static int findUrgentRefillSlot(final CompanionActions actions, final Player bot, final GamePlayer gp) {
        final int zapperSlot = findLowAmmoSlotForFamily(actions, bot, gp, WeaponFamily.ZAPPER, false, 0.40);
        if (zapperSlot >= 0) {
            return zapperSlot;
        }
        final int rainbowSlot = findLowAmmoSlotForFamily(actions, bot, gp, WeaponFamily.RAINBOW_RIFLE, true, 0.20);
        if (rainbowSlot >= 0) {
            return rainbowSlot;
        }
        final int gdSlot = findLowAmmoSlotForFamily(actions, bot, gp, WeaponFamily.GOLD_DIGGER, true, 0.40);
        if (gdSlot >= 0) {
            return gdSlot;
        }
        return findLowAmmoSlotForFamily(actions, bot, gp, WeaponFamily.DOUBLE_BARREL_SHOTGUN, true, 0.35);
    }

    static int findLowAmmoSlotForFamily(final CompanionActions actions, final Player bot, final GamePlayer gp,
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

    /**
     * Secondary upgrade priority at Ferris Ultimate Machine:
     * Rainbow Rifle III -> Gold Digger V -> DBSG III.
     * Support healers also upgrade their remaining best unmaxed firearm (e.g. Shotgun/Rifle)
     * so they stay effective with Frozen Bullets even without Lucky Chest guns.
     */
    static int findNextSecondaryUltimateSlot(final CompanionActions actions, final Player bot,
                                             final boolean supportHealer, final int round) {
        final int rainbowSlot = findUnmaxedFamilySlot(actions, bot, WeaponFamily.RAINBOW_RIFLE);
        if (rainbowSlot >= 0) {
            return rainbowSlot;
        }
        final int gdSlot = findUnmaxedFamilySlot(actions, bot, WeaponFamily.GOLD_DIGGER);
        if (gdSlot >= 0) {
            return gdSlot;
        }
        // Double Barrel Shotgun can substitute for Gold Digger if Gold Digger wasn't rolled
        if (!ownsFamily(actions, bot, WeaponFamily.GOLD_DIGGER)) {
            final int dbsSlot = findUnmaxedFamilySlot(actions, bot, WeaponFamily.DOUBLE_BARREL_SHOTGUN);
            if (dbsSlot >= 0) {
                return dbsSlot;
            }
        }
        // Support healers AND any R25+ DPS bot that never rolled a 2nd chest gun still upgrade
        // their best remaining firearm (e.g. Shotgun/Rifle) so nobody reaches endgame with base guns!
        if ((supportHealer || round >= 25) && bot != null) {
            int bestSlot = -1;
            int bestRank = Integer.MIN_VALUE;
            for (int slot = 1; slot <= 3; slot++) {
                final WeaponType type = actions.weaponOf(bot.getInventory().getItem(slot));
                if (type == null || !type.isFirearm() || type.isMaxUpgrade()) {
                    continue;
                }
                if (type.getFamily() == WeaponFamily.FLAMETHROWER
                        || type.getFamily() == WeaponFamily.PUNCHER) {
                    continue;
                }
                final int rank = weaponPriorityRank(type);
                if (rank > bestRank) {
                    bestRank = rank;
                    bestSlot = slot;
                }
            }
            return bestSlot;
        }
        return -1;
    }

    static int findUnmaxedFamilySlot(final CompanionActions actions, final Player bot, final WeaponFamily family) {
        for (int slot = 0; slot < 9; slot++) {
            final WeaponType type = actions.weaponOf(bot.getInventory().getItem(slot));
            if (type != null && type.getFamily() == family && !type.isMaxUpgrade()) {
                return slot;
            }
        }
        return -1;
    }

    /**
     * Core graduation requirement: Zapper + Lightning Rod.
     * Rainbow Rifle is ideal and Double Barrel Shotgun can substitute for Gold Digger,
     * so bots stop wasting endless gold on Lucky Chest once Zapper + Lightning Rod are secured!
     */
    static boolean hasGraduatedLoadout(final CompanionActions actions, final Player bot, final GamePlayer gp) {
        return ownsFamily(actions, bot, WeaponFamily.ZAPPER)
                && gp != null && gp.getSkill() == SkillType.LIGHTNING_ROD;
    }

    /**
     * Full 4-piece Vanilla graduation loadout: Zapper + Rainbow Rifle + Gold Digger + Lightning Rod.
     */
    static boolean hasFullFourPieceGraduation(final CompanionActions actions, final Player bot, final GamePlayer gp) {
        return ownsFamily(actions, bot, WeaponFamily.ZAPPER)
                && ownsFamily(actions, bot, WeaponFamily.RAINBOW_RIFLE)
                && ownsFamily(actions, bot, WeaponFamily.GOLD_DIGGER)
                && gp != null && gp.getSkill() == SkillType.LIGHTNING_ROD;
    }

    /**
     * Weapon-only graduation (excluding Skills): holds Zapper plus at least one strong chest secondary
     * (Rainbow Rifle, Gold Digger, or Double Barrel Shotgun). Used for squad economy yielding so
     * weapon-graduated bots funnel kills/gold to teammates whose weapons are not yet graduated.
     */
    static boolean hasGraduatedWeapons(final CompanionActions actions, final Player bot) {
        return ownsFamily(actions, bot, WeaponFamily.ZAPPER)
                && (ownsFamily(actions, bot, WeaponFamily.RAINBOW_RIFLE)
                || ownsFamily(actions, bot, WeaponFamily.GOLD_DIGGER)
                || ownsFamily(actions, bot, WeaponFamily.DOUBLE_BARREL_SHOTGUN));
    }

    /** Weapon-only power score (independent of kills) for fair Healer selection. */
    static double weaponOnlyPowerScore(final CompanionActions actions, final Player bot, final GamePlayer gp) {
        double score = 0.0;
        if (bot != null) {
            for (int slot = 1; slot <= 3; slot++) {
                final WeaponType type = actions.weaponOf(bot.getInventory().getItem(slot));
                if (type != null && type.isFirearm()) {
                    score += weaponPriorityRank(type);
                }
            }
        }
        if (gp != null) {
            if (gp.getSkill() == SkillType.LIGHTNING_ROD) {
                score += 60.0;
            } else if (gp.getSkill() == SkillType.HEAL) {
                score += 25.0;
            }
        }
        return score;
    }

    /** Combined combat + economy power score used for pre-R25 yielding and R25 healer demotion. */
    static double loadoutPowerScore(final CompanionActions actions, final Player bot, final GamePlayer gp) {
        double score = 0.0;
        if (bot != null) {
            for (int slot = 1; slot <= 3; slot++) {
                final WeaponType type = actions.weaponOf(bot.getInventory().getItem(slot));
                if (type != null && type.isFirearm()) {
                    score += weaponPriorityRank(type);
                }
            }
        }
        if (gp != null) {
            if (gp.getSkill() == SkillType.LIGHTNING_ROD) {
                score += 60.0;
            } else if (gp.getSkill() == SkillType.HEAL) {
                score += 25.0;
            }
            score += gp.getKills() * 2.0;
        }
        return score;
    }

    static boolean ownsAnyChestWeapon(final CompanionActions actions, final Player bot) {
        return ownsFamily(actions, bot, WeaponFamily.ZAPPER)
                || ownsFamily(actions, bot, WeaponFamily.RAINBOW_RIFLE)
                || ownsFamily(actions, bot, WeaponFamily.GOLD_DIGGER)
                || ownsFamily(actions, bot, WeaponFamily.DOUBLE_BARREL_SHOTGUN);
    }

    static boolean ownsFamily(final CompanionActions actions, final Player bot, final WeaponFamily family) {
        for (int slot = 0; slot < 9; slot++) {
            final WeaponType type = actions.weaponOf(bot.getInventory().getItem(slot));
            if (type != null && type.getFamily() == family) {
                return true;
            }
        }
        return false;
    }

    /** Returns -1 for strictly rejected garbage (Flamethrower / The Puncher). */
    static int rewardRankFromLabel(final String lower) {
        if (lower.contains("火焰喷射") || lower.contains("喷火") || lower.contains("flamethrower")
                || lower.contains("重拳") || lower.contains("puncher")) {
            return -1;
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

    static WeaponFamily rewardFamilyFromLabel(final String lower) {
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
        return null;
    }

    /** Selects the lowest-priority firearm slot before rolling/claiming Lucky Chest. */
    static void selectWorstReplaceableSlot(final CompanionActions actions, final Player bot) {
        int worstSlot = -1;
        int worstRank = Integer.MAX_VALUE;
        for (int slot = 1; slot <= 3; slot++) {
            final WeaponType type = actions.weaponOf(bot.getInventory().getItem(slot));
            if (type == null || !type.isFirearm()) {
                selectHotbarSync(actions, bot, slot);
                return;
            }
            final int rank = weaponPriorityRank(type);
            if (rank < worstRank) {
                worstRank = rank;
                worstSlot = slot;
            }
        }
        if (worstSlot >= 0) {
            selectHotbarSync(actions, bot, worstSlot);
        }
    }

    /** AiPlan weapon priority: Zapper > Rainbow Rifle > Gold Digger > DBS > Shotgun > Rifle > Pistol. */
    static int weaponPriorityRank(final WeaponType type) {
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

    /** Cooldown-aware GunSwap selecting the highest-priority ready firearm that won't clip a protected Blob. */
    static WeaponType bestWeapon(final CompanionActions actions, final CompanionHandle handle,
                                 final Player bot, final GamePlayer gp, final GameView view,
                                 final LivingEntity target, final Location aimPoint,
                                 final long now, final boolean instaKill,
                                 final boolean avoidZapperSplash) {
        if (!handle.has(CompanionAbility.WEAPON_SWITCH)) {
            // Trainee (LOW) bots LOVE Flamethrower: if they own one with ammo, pull it out!
            if (handle.tier() == io.github.zombiesaa.companion.model.CompanionTier.LOW) {
                for (int slot = 1; slot <= 3; slot++) {
                    final WeaponType flamethrower = actions.weaponOf(bot.getInventory().getItem(slot));
                    if (flamethrower != null && flamethrower.getFamily() == WeaponFamily.FLAMETHROWER) {
                        final WeaponState st = gp.getWeapon(flamethrower);
                        if (st != null && (st.getAmmoInMagazine() + st.getReserveAmmo()) > 0) {
                            selectHotbarSync(actions, bot, slot);
                            return flamethrower;
                        }
                    }
                }
            }
            final WeaponType held = actions.weaponOf(bot.getInventory().getItem(
                    bot.getInventory().getHeldItemSlot()));
            if (held != null && held.isFirearm()) {
                final WeaponState heldState = gp.getWeapon(held);
                if (heldState != null && (heldState.getAmmoInMagazine() + heldState.getReserveAmmo()) > 0) {
                    ServerPlayerInput.syncHeldItem(bot, bot.getInventory().getHeldItemSlot());
                    return held;
                }
            }
            for (int slot = 1; slot <= 3; slot++) {
                final WeaponType gun = actions.weaponOf(bot.getInventory().getItem(slot));
                if (gun != null && gun.isFirearm()) {
                    final WeaponState st = gp.getWeapon(gun);
                    if (st != null && (st.getAmmoInMagazine() + st.getReserveAmmo()) > 0) {
                        selectHotbarSync(actions, bot, slot);
                        return gun;
                    }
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
                continue;
            }
            if (CompanionThreatRules.isShotBlockedByProtectedBlob(bot, aimPoint, target, view, instaKill,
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
            final int rank = (handle.tier() == io.github.zombiesaa.companion.model.CompanionTier.LOW
                    && type.getFamily() == WeaponFamily.FLAMETHROWER)
                    ? 95
                    : weaponPriorityRank(type);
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
            selectHotbarSync(actions, bot, bestReadySlot);
            return bestReady;
        }
        if (bestFallback != null && bestFallbackSlot >= 0) {
            selectHotbarSync(actions, bot, bestFallbackSlot);
            return bestFallback;
        }
        return null;
    }

    /**
     * Collects ALL currently ready firearms (off cooldown, not reloading, magazine > 0)
     * ordered for same-tick {@code Atomic1Tick} multi-gun counter-bursts:
     * fastest-firing first during an emergency ignited Charged Creeper push,
     * otherwise descending {@link #weaponPriorityRank} (Zapper > Rainbow > Gold Digger > DBSG).
     */
    static List<ReadyGun> readyFirearmsForAtomicBurst(final CompanionActions actions,
                                                      final CompanionHandle handle,
                                                      final Player bot, final GamePlayer gp,
                                                      final boolean emergencyCreeper,
                                                      final long now) {
        final List<ReadyGun> ready = new ArrayList<>(3);
        if (!handle.has(CompanionAbility.WEAPON_SWITCH)) {
            final int heldSlot = bot.getInventory().getHeldItemSlot();
            final WeaponType held = actions.weaponOf(bot.getInventory().getItem(heldSlot));
            if (held != null && held.isFirearm()) {
                final WeaponState st = gp.getWeapon(held);
                if (st != null && !st.isReloading(now) && st.getAmmoInMagazine() > 0
                        && now >= st.getNextFireAtMillis()) {
                    ready.add(new ReadyGun(heldSlot, held, weaponPriorityRank(held)));
                }
            }
            return ready;
        }
        for (int slot = 0; slot < 9; slot++) {
            final WeaponType type = actions.weaponOf(bot.getInventory().getItem(slot));
            if (type == null || !type.isFirearm()) {
                continue;
            }
            final WeaponState state = gp.getWeapon(type);
            if (state == null || state.isReloading(now) || state.getAmmoInMagazine() <= 0
                    || now < state.getNextFireAtMillis()) {
                continue;
            }
            final int score = emergencyCreeper ? fastFireRank(type) : weaponPriorityRank(type);
            ready.add(new ReadyGun(slot, type, score));
        }
        ready.sort((a, b) -> Integer.compare(b.sortScore(), a.sortScore()));
        return ready;
    }

    private static int fastFireRank(final WeaponType type) {
        return switch (type.getFamily()) {
            case RAINBOW_RIFLE -> 120 + type.getUpgradeLevel();
            case RIFLE -> 100 + type.getUpgradeLevel();
            case GOLD_DIGGER -> 90 + type.getUpgradeLevel();
            case ZAPPER -> 80 + type.getUpgradeLevel();
            case DOUBLE_BARREL_SHOTGUN -> 60 + type.getUpgradeLevel();
            case SHOTGUN -> 50 + type.getUpgradeLevel();
            default -> 30 + type.getUpgradeLevel();
        };
    }

    static int findWeaponSlot(final CompanionActions actions, final Player bot, final WeaponType wanted) {
        for (int slot = 0; slot < 9; slot++) {
            if (actions.weaponOf(bot.getInventory().getItem(slot)) == wanted) {
                return slot;
            }
        }
        return -1;
    }

    static void selectHotbarSync(final CompanionActions actions, final Player bot, final int slot) {
        actions.selectHotbar(bot, slot);
        ServerPlayerInput.syncHeldItem(bot, slot);
    }
}
