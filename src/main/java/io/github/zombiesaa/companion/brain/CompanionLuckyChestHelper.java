package io.github.zombiesaa.companion.brain;

import io.github.zombiesaa.api.CompanionActions;
import io.github.zombiesaa.api.GameView;
import io.github.zombiesaa.core.content.PerkType;
import io.github.zombiesaa.core.content.SkillType;
import io.github.zombiesaa.core.content.WeaponFamily;
import io.github.zombiesaa.core.content.WeaponType;
import io.github.zombiesaa.core.session.GamePlayer;
import io.github.zombiesaa.map.BlockPos;
import io.github.zombiesaa.map.ComponentDefinition;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Manages Lucky Chest ownership locks, approach reservations, hologram inspection,
 * and claim-slot selection across multiple companions so bots never steal or
 * confuse another player's Lucky Chest roll.
 */
final class CompanionLuckyChestHelper {
    static final String DEFAULT_LUCKY_CHEST_ID = "real_lucky_chest_coaster";
    private static final long CHEST_APPROACH_LEASE_MILLIS = 1_200L;

    enum ChestVisualState {
        IDLE,
        ROLLING,
        READY_TO_CLAIM
    }

    record ChestState(ChestVisualState state, String label, UUID ownerUuid, String ownerName) {
        static final ChestState IDLE = new ChestState(ChestVisualState.IDLE, "", null, null);
    }

    private static final class LuckyChestLock {
        private UUID ownerUuid;
        private String ownerName;
        private final long openedAtMillis;
        private long expiresAtMillis;
        private boolean revealed;

        private LuckyChestLock(final UUID ownerUuid, final String ownerName,
                               final long openedAtMillis, final long expiresAtMillis) {
            this.ownerUuid = ownerUuid;
            this.ownerName = ownerName;
            this.openedAtMillis = openedAtMillis;
            this.expiresAtMillis = expiresAtMillis;
        }
    }

    private static final class ApproachReservation {
        private final UUID botId;
        private final double distanceSq;
        private final long untilMillis;

        private ApproachReservation(final UUID botId, final double distanceSq, final long untilMillis) {
            this.botId = botId;
            this.distanceSq = distanceSq;
            this.untilMillis = untilMillis;
        }
    }

    private final Map<String, LuckyChestLock> luckyChestLocks = new HashMap<>();
    private final Map<String, ApproachReservation> chestApproachReservations = new HashMap<>();

    void reset() {
        luckyChestLocks.clear();
        chestApproachReservations.clear();
    }

    void pruneExpired(final long now) {
        luckyChestLocks.values().removeIf(lock -> now > lock.expiresAtMillis);
        chestApproachReservations.values().removeIf(res -> now > res.untilMillis);
    }

    void recordOpenedLock(final String chestId, final Player bot, final long now, final boolean shoppingSpree) {
        final long maxDuration = shoppingSpree ? 16_000L : 22_000L;
        luckyChestLocks.put(chestId, new LuckyChestLock(
                bot.getUniqueId(), bot.getName(), now, now + maxDuration));
    }

    static Location luckyChestCenter(final World world, final ComponentDefinition chest) {
        if (chest != null && chest.allTriggers() != null && !chest.allTriggers().isEmpty()) {
            double sx = 0.0;
            double sy = 0.0;
            double sz = 0.0;
            for (final BlockPos p : chest.allTriggers()) {
                sx += p.centerX();
                sy += p.y();
                sz += p.centerZ();
            }
            final double n = chest.allTriggers().size();
            return new Location(world, sx / n, sy / n + 1.5, sz / n);
        }
        return new Location(world, -23.5, 72.5, 32.5);
    }

    static Location luckyChestStandLocation(final World world, final ComponentDefinition chest) {
        if (chest != null && DEFAULT_LUCKY_CHEST_ID.equalsIgnoreCase(chest.id())) {
            return new Location(world, -23.5, 71.0, 31.5);
        }
        if (chest != null && chest.trigger() != null) {
            return new Location(world, chest.trigger().centerX(), chest.trigger().y(), chest.trigger().centerZ() - 1.0);
        }
        return new Location(world, -23.5, 71.0, 31.5);
    }

    boolean tryReserveChestApproach(final String chestId, final Player bot,
                                    final double distSq, final long now) {
        final ApproachReservation existing = chestApproachReservations.get(chestId);
        if (existing != null && now <= existing.untilMillis
                && !existing.botId.equals(bot.getUniqueId())) {
            final Player holder = Bukkit.getPlayer(existing.botId);
            if (holder != null && holder.isOnline() && distSq + 16.0 >= existing.distanceSq) {
                return false;
            }
        }
        chestApproachReservations.put(chestId,
                new ApproachReservation(bot.getUniqueId(), distSq, now + CHEST_APPROACH_LEASE_MILLIS));
        return true;
    }

    void releaseChestApproachReservation(final String chestId, final UUID botId) {
        final ApproachReservation existing = chestApproachReservations.get(chestId);
        if (existing != null && existing.botId.equals(botId)) {
            chestApproachReservations.remove(chestId);
        }
    }

    static boolean isChestOwnedBy(final ChestState chestState, final Player bot) {
        if (chestState == null || bot == null) {
            return false;
        }
        if (chestState.ownerUuid() != null) {
            return chestState.ownerUuid().equals(bot.getUniqueId());
        }
        if (chestState.ownerName() != null && !chestState.ownerName().isBlank()) {
            return chestState.ownerName().equalsIgnoreCase(bot.getName());
        }
        return false;
    }

    static String parseRollingOpenerName(final String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        final String[] lines = text.split("\\R");
        for (final String rawLine : lines) {
            final String line = rawLine.trim();
            if (line.isEmpty()) {
                continue;
            }
            for (final String marker : new String[]{"正在抽奖", "正在抽取", "is rolling"}) {
                final int idx = line.toLowerCase(Locale.ROOT).indexOf(marker);
                if (idx > 0) {
                    final String candidate = line.substring(0, idx).trim();
                    if (!candidate.isEmpty()) {
                        return candidate;
                    }
                }
            }
        }
        return null;
    }

    static UUID resolveExactPlayerUuid(final GameView view, final String exactName) {
        if (exactName == null || exactName.isBlank()) {
            return null;
        }
        if (view != null) {
            for (final Player p : view.onlinePlayers()) {
                if (p != null && exactName.equalsIgnoreCase(p.getName())) {
                    return p.getUniqueId();
                }
            }
        }
        final Player exact = Bukkit.getPlayerExact(exactName);
        return exact != null ? exact.getUniqueId() : null;
    }

    /**
     * Inspects ArmorStand/TextDisplay holograms above the Lucky Chest and fuses
     * them with {@link #luckyChestLocks} so every AI knows both the true state
     * (IDLE / ROLLING / READY_TO_CLAIM) and the exact owner.
     */
    ChestState inspectLuckyChest(final World world, final GameView view,
                                 final ComponentDefinition chest, final long now) {
        if (world == null || chest == null) {
            return ChestState.IDLE;
        }
        final String chestId = chest.id();
        final Location center = luckyChestCenter(world, chest);
        boolean rolling = false;
        String claimLabel = null;
        String parsedOpenerName = null;

        for (final Entity entity : world.getNearbyEntities(center, 3.8, 4.5, 3.8)) {
            if (!entity.isValid()) {
                continue;
            }
            Component comp = null;
            if (entity instanceof ArmorStand stand) {
                comp = stand.customName();
            } else if (entity instanceof TextDisplay display) {
                comp = display.text();
            }
            if (comp == null) {
                continue;
            }
            final String text = PlainTextComponentSerializer.plainText().serialize(comp);
            if (text == null || text.isBlank()) {
                continue;
            }
            final String lower = text.toLowerCase(Locale.ROOT);
            if (lower.contains("领取") || lower.contains("claim")) {
                claimLabel = lower;
                continue;
            }
            final String opener = parseRollingOpenerName(text);
            if (opener != null) {
                rolling = true;
                parsedOpenerName = opener;
            } else if (lower.contains("抽奖") || lower.contains("抽取")
                    || lower.contains("rolling") || lower.contains("……") || lower.contains("...")) {
                rolling = true;
            }
        }

        LuckyChestLock lock = luckyChestLocks.get(chestId);
        if (lock != null && now > lock.expiresAtMillis) {
            luckyChestLocks.remove(chestId);
            lock = null;
        }

        if (rolling) {
            if (parsedOpenerName != null) {
                final UUID resolvedUuid = resolveExactPlayerUuid(view, parsedOpenerName);
                if (lock == null
                        || (resolvedUuid != null && !resolvedUuid.equals(lock.ownerUuid))
                        || (lock.ownerName != null && !parsedOpenerName.equalsIgnoreCase(lock.ownerName))) {
                    lock = new LuckyChestLock(resolvedUuid, parsedOpenerName, now, now + 22_000L);
                    luckyChestLocks.put(chestId, lock);
                } else {
                    if (lock.ownerUuid == null && resolvedUuid != null) {
                        lock.ownerUuid = resolvedUuid;
                    }
                    lock.ownerName = parsedOpenerName;
                }
            }
            return new ChestState(ChestVisualState.ROLLING, "",
                    lock != null ? lock.ownerUuid : null,
                    lock != null ? lock.ownerName : parsedOpenerName);
        }

        if (claimLabel != null) {
            if (lock != null) {
                lock.revealed = true;
                lock.expiresAtMillis = Math.max(lock.expiresAtMillis, now + 10_500L);
                return new ChestState(ChestVisualState.READY_TO_CLAIM, claimLabel,
                        lock.ownerUuid, lock.ownerName);
            }
            return new ChestState(ChestVisualState.READY_TO_CLAIM, claimLabel, null, null);
        }

        if (lock != null) {
            if (lock.revealed) {
                luckyChestLocks.remove(chestId);
            } else if (now - lock.openedAtMillis < 10_500L) {
                return new ChestState(ChestVisualState.ROLLING, "", lock.ownerUuid, lock.ownerName);
            } else {
                luckyChestLocks.remove(chestId);
            }
        }
        return ChestState.IDLE;
    }

    /**
     * Resolves which hotbar slot to select when claiming a Lucky Chest reward,
     * or returns {@code -1} if the reward should be skipped (garbage / downgrade /
     * Heal when already holding Lightning Rod).
     */
    static int resolveClaimTargetSlot(final CompanionActions actions, final Player bot,
                                      final GamePlayer gp, final GameView view,
                                      final String claimLabel) {
        return resolveClaimTargetSlot(actions, bot, gp, view, claimLabel, false);
    }

    static int resolveClaimTargetSlot(final CompanionActions actions, final Player bot,
                                      final GamePlayer gp, final GameView view,
                                      final String claimLabel, final boolean supportHealer) {
        final int rewardRank = CompanionWeaponInventory.rewardRankFromLabel(claimLabel);
        if (rewardRank < 0) {
            return -1;
        }
        final WeaponFamily rewardFamily = CompanionWeaponInventory.rewardFamilyFromLabel(claimLabel);
        if (rewardFamily == null) {
            final boolean isLightning = claimLabel.contains("电击棒")
                    || claimLabel.contains("闪电棒")
                    || claimLabel.contains("lightning");
            if (supportHealer) {
                // Support healer prefers HEAL; never overwrite HEAL with Lightning Rod,
                // and discard unneeded duplicate HEAL.
                if (gp.getSkill() == SkillType.HEAL) {
                    return -1;
                }
            } else {
                // DPS bots discard unneeded HEAL once holding Lightning Rod,
                // but ALWAYS claim a duplicate Lightning Rod to reset its cooldown!
                if (!isLightning && gp.getSkill() == SkillType.LIGHTNING_ROD) {
                    return -1;
                }
            }
            return bot.getInventory().getHeldItemSlot();
        }
        // Duplicate owned firearm: switch to that weapon's hotbar slot and claim to refill full ammo!
        for (int slot = 1; slot <= 3; slot++) {
            final WeaponType existing = actions.weaponOf(bot.getInventory().getItem(slot));
            if (existing != null && existing.getFamily() == rewardFamily) {
                return slot;
            }
        }
        final boolean isAa = view.mapId() == null || "aa".equalsIgnoreCase(view.mapId());
        final int maxSlot = (isAa || gp.hasPerk(PerkType.EXTRA_WEAPON)) ? 3 : 2;
        int worstSlot = -1;
        int worstRank = Integer.MAX_VALUE;
        for (int slot = 1; slot <= maxSlot; slot++) {
            final WeaponType existing = actions.weaponOf(bot.getInventory().getItem(slot));
            if (existing == null || !existing.isFirearm()) {
                return slot;
            }
            final int r = CompanionWeaponInventory.weaponPriorityRank(existing);
            if (r < worstRank) {
                worstRank = r;
                worstSlot = slot;
            }
        }
        return rewardRank > worstRank ? worstSlot : -1;
    }
}
