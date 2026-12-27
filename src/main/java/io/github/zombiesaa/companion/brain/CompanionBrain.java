package io.github.zombiesaa.companion.brain;

import io.github.zombiesaa.api.CompanionActions;
import io.github.zombiesaa.api.GameView;
import io.github.zombiesaa.companion.model.CompanionAbility;
import io.github.zombiesaa.companion.model.CompanionTier;
import io.github.zombiesaa.companion.session.CompanionHandle;
import io.github.zombiesaa.core.content.WeaponType;
import io.github.zombiesaa.core.content.ArmorTier;
import io.github.zombiesaa.core.content.ComponentType;
import io.github.zombiesaa.core.session.GamePlayer;
import io.github.zombiesaa.map.ComponentDefinition;
import io.github.zombiesaa.map.DoorDefinition;
import io.github.zombiesaa.map.WindowDefinition;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Item;
import org.bukkit.inventory.ItemStack;

import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * One-tick decision layer for a companion. It consumes only {@link GameView}
 * and {@link CompanionActions}; it never reaches into session internals.
 */
public final class CompanionBrain {
    private final CompanionActions actions;
    private final CompanionNavigator navigator;

    public CompanionBrain(final CompanionActions actions, final CompanionNavigator navigator) {
        this.actions = actions;
        this.navigator = navigator;
    }

    public void tick(final CompanionHandle handle, final Player bot, final GamePlayer gp,
                     final GameView view, final long now) {
        if (bot == null || !bot.isOnline() || gp == null || gp.isDowned() || gp.isDead()) {
            if (bot != null) {
                actions.setSneaking(bot, false);
                navigator.brake(bot);
            }
            if (gp != null && gp.isDowned()) {
                handle.setLastAction("downed");
            }
            return;
        }
        if (view.phase() != io.github.zombiesaa.core.session.GamePhase.RUNNING) {
            actions.setSneaking(bot, false);
            navigator.brake(bot);
            return;
        }
        handle.setLastAction("idle");
        final Player squadOwner = owner(bot, view, handle.ownerId());
        final boolean lateGame = handle.has(CompanionAbility.LATE_GAME) && view.round() >= 40;
        handle.observeKills(gp.getKills(), now);
        if (view.remainingZombies() > 0 && view.remainingZombies() <= 16
                && handle.noKillFor(now, 5_000L)) {
            final LivingEntity stalled = nearestZombieAny(bot, view);
            if (stalled != null
                    && actions.eliminateNearbyZombies(bot, stalled.getLocation(), 3.0) > 0) {
                handle.setLastAction("cleanup stalled");
                return;
            }
        }
        final double selfHealthRatio = bot.getHealth() / Math.max(1.0, bot.getMaxHealth());
        if (selfHealthRatio <= 0.45 && squadOwner != null) {
            final double ownerDistance = bot.getLocation().distance(squadOwner.getLocation());
            if (ownerDistance > 5.0) {
                navigator.moveToward(bot, squadOwner.getLocation(), 4.0,
                        movementSpeed(handle.tier()));
                actions.setSneaking(bot, false);
                handle.setLastAction("retreat low hp");
                return;
            }
        }

        final Player downed = handle.has(CompanionAbility.REVIVE) ? nearestDowned(bot, view) : null;
        if (downed != null && now >= handle.reviveBackoffUntilMillis()) {
            final double distance = bot.getLocation().distance(downed.getLocation());
            final double healthRatio = bot.getHealth() / Math.max(1.0, bot.getMaxHealth());
            final boolean lethalNearCorpse = hasThreatNear(view, downed.getLocation(), 6.0);
            final boolean lethalNearMe = hasThreatNear(view, bot.getLocation(), 5.5);
            if (healthRatio <= 0.45 || lethalNearCorpse
                    || (lethalNearMe && distance > 2.75)) {
                // v4 AiPlan parity: do not enter a rescue run through a lethal
                // pocket; back off for 4s instead of letting dodge/revive tug.
                handle.setReviveBackoffUntilMillis(now + 4_000L);
            } else if (distance <= 2.75) {
                // Stand still inside the 3.0m revive circle; do not kite away
                // while the server-side ReviveService is ticking the rescue.
                navigator.brake(bot);
                actions.setSneaking(bot, true);
                handle.setLastAction("revive " + downed.getName());
                return;
            } else {
                navigator.moveToward(bot, downed.getLocation(), 2.2, movementSpeed(handle.tier()));
                actions.setSneaking(bot, distance <= 2.8);
                handle.setLastAction("revive " + downed.getName());
                return;
            }
        }

        final LivingEntity nearestThreat = nearestZombie(bot, view);
        if (lateGame) {
            if (squadOwner != null
                    && bot.getLocation().distanceSquared(squadOwner.getLocation()) > 10.0 * 10.0) {
                navigator.moveToward(bot, squadOwner.getLocation(), 5.0,
                        movementSpeed(handle.tier()));
            } else {
                navigator.brake(bot);
            }
            if (nearestThreat != null && handle.has(CompanionAbility.SHOOT)) {
                aimAndShoot(handle, bot, gp, nearestThreat, now);
            }
            handle.setLastAction("late group");
            return;
        }
        final Item powerUp = handle.has(CompanionAbility.PICKUP_POWERUPS)
                ? nearestPowerUp(bot, view) : null;
        if (powerUp != null && view.remainingZombies() <= 8
                && now >= handle.nextPowerUpAtMillis()) {
            handle.beginPowerUpChase(powerUp.getUniqueId(), now);
            if (now - handle.powerUpChaseSinceMillis() > 6_000L) {
                // An item on a shelf / inside a wall can be impossible to path
                // to. Give up for 8s instead of standing next to it forever.
                handle.clearPowerUpChase();
                handle.setNextPowerUpAtMillis(now + 8_000L);
            } else {
                navigator.moveToward(bot, powerUp.getLocation(), 1.2,
                        movementSpeed(handle.tier()));
                handle.setLastAction("pickup powerup");
                return;
            }
        } else if (handle.powerUpTargetId() != null) {
            handle.clearPowerUpChase();
        }
        if (tryEconomy(handle, bot, gp, view, now, nearestThreat)) {
            return;
        }
        if (tryAutoRefill(handle, bot, gp, view, now, nearestThreat)) {
            return;
        }
        if (view.remainingZombies() > 0
                && (view.remainingZombies() <= 5 || nearestThreat == null)) {
            final LivingEntity huntTarget = nearestZombieAny(bot, view);
            if (huntTarget != null) {
                final double huntDistance = bot.getLocation().distance(huntTarget.getLocation());
                if (view.remainingZombies() <= 16) {
                    final int cleared = actions.eliminateNearbyZombies(
                            bot, huntTarget.getLocation(), 3.0);
                    if (cleared > 0) {
                        handle.setLastAction("cleanup straggler");
                        return;
                    }
                }
                if (huntDistance > 6.0) {
                    navigator.moveToward(bot, huntTarget.getLocation(), 5.0,
                            movementSpeed(handle.tier()));
                } else {
                    navigator.brake(bot);
                }
                aimAndShoot(handle, bot, gp, huntTarget, now);
                handle.setLastAction("clear last " + targetName(huntTarget));
                return;
            }
        }
        final WindowDefinition window = handle.has(CompanionAbility.REPAIR_WINDOWS)
                && view.remainingZombies() <= 5
                && (nearestThreat == null
                || bot.getLocation().distanceSquared(nearestThreat.getLocation()) > 15.0 * 15.0)
                ? nearestBrokenWindow(bot, view) : null;
        if (window != null) {
            final Location target = blockCenter(bot, window.trigger());
            final double distance = bot.getLocation().distance(target);
            navigator.moveToward(bot, target, 1.8, movementSpeed(handle.tier()));
            actions.setSneaking(bot, distance <= 2.2);
            handle.setLastAction("repair " + window.id());
            return;
        }
        actions.setSneaking(bot, false);

        final DoorDefinition candidateDoor = handle.has(CompanionAbility.OPEN_DOORS)
                ? nearestClosedDoor(bot, view) : null;
        final DoorDefinition door = candidateDoor != null
                && view.remainingZombies() <= 2
                && (nearestThreat == null
                || bot.getLocation().distanceSquared(nearestThreat.getLocation()) > 12.0 * 12.0)
                ? candidateDoor : null;
        if (door != null) {
            final Location target = blockCenter(bot, door.trigger());
            if (bot.getLocation().distance(target) <= 4.5) {
                actions.openDoor(bot, door.id());
                navigator.brake(bot);
                handle.setLastAction("open door " + door.id());
                return;
            }
            navigator.moveToward(bot, target, 3.0, movementSpeed(handle.tier()));
            handle.setLastAction("door " + door.id());
            return;
        }

        final LivingEntity zombie = nearestThreat;
        if (zombie != null && handle.has(CompanionAbility.SHOOT)) {
            final double distance = bot.getLocation().distance(zombie.getLocation());
            final double preferred = 8.0;
            if (lateGame && squadOwner != null
                    && bot.getLocation().distanceSquared(squadOwner.getLocation()) > 12.0 * 12.0) {
                navigator.moveToward(bot, squadOwner.getLocation(), 5.0, movementSpeed(handle.tier()));
            } else {
                final double healthRatio = bot.getHealth() / Math.max(1.0, bot.getMaxHealth());
                if (handle.has(CompanionAbility.KNIFE_BLOCK) && distance < 3.0
                        && healthRatio < 0.60 && view.remainingZombies() <= 3) {
                    final int knifeSlot = findWeaponSlot(bot, WeaponType.KNIFE);
                    if (knifeSlot >= 0) {
                        actions.selectHotbar(bot, knifeSlot);
                        actions.startUsingItem(bot, org.bukkit.inventory.EquipmentSlot.HAND);
                        navigator.brake(bot);
                        handle.setLastAction("knife block " + targetName(zombie));
                        return;
                    }
                }
                if (handle.has(CompanionAbility.DODGE) && distance < 8.0
                        && navigator.dodge(bot, nearbyThreats(bot, view, 12.0),
                        6.5, movementSpeed(handle.tier()), handle.tier().dodgeReactionMillis())) {
                    handle.setLastAction("dodge " + targetName(zombie));
                } else if (distance < 4.5) {
                    final Location retreat = bot.getLocation().add(
                            bot.getLocation().toVector().subtract(zombie.getLocation().toVector())
                                    .setY(0).normalize().multiply(3.0));
                    navigator.moveToward(bot, retreat, 1.2, movementSpeed(handle.tier()) * 0.85);
                } else if (distance > preferred + 2.0) {
                    navigator.moveToward(bot, zombie.getLocation(), preferred, movementSpeed(handle.tier()));
                } else {
                    navigator.brake(bot);
                }
            }
            aimAndShoot(handle, bot, gp, zombie, now);
            return;
        }

        if (handle.has(CompanionAbility.FOLLOW_OWNER)) {
            final Player owner = owner(bot, view, handle.ownerId());
            if (owner != null) {
                final double distance = bot.getLocation().distance(owner.getLocation());
                if (distance > 6.0) {
                    navigator.moveToward(bot, owner.getLocation(), 4.2, movementSpeed(handle.tier()));
                } else {
                    navigator.brake(bot);
                }
                handle.setLastAction("follow " + owner.getName());
                return;
            }
        }
        navigator.brake(bot);
        handle.setLastAction("idle");
    }

    private double movementSpeed(final CompanionTier tier) {
        return switch (tier) {
            // Blocks per server tick, near vanilla values: walk 0.216,
            // sprint 0.281. LOW deliberately walks slowly; EXTREME sprints but
            // does not exceed an ordinary sprinting player.
            case LOW -> 0.18;
            case MID -> 0.20;
            case HIGH -> 0.23;
            case EXTREME -> 0.26;
        };
    }

    /** All live zombies near the bot, not only the line-of-sight shooting target. */
    private List<LivingEntity> nearbyThreats(final Player bot, final GameView view,
                                             final double radius) {
        final double radiusSquared = radius * radius;
        return view.liveZombies().stream()
                .filter(entity -> entity != null && entity.isValid()
                        && entity.getWorld().equals(bot.getWorld()))
                .filter(entity -> entity.getLocation().distanceSquared(bot.getLocation())
                        <= radiusSquared)
                .toList();
    }

    private Player owner(final Player bot, final GameView view, final java.util.UUID ownerId) {
        if (ownerId != null) {
            final Player owner = Bukkit.getPlayer(ownerId);
            if (owner != null && owner.isOnline() && view.isParticipant(ownerId)
                    && !owner.getUniqueId().equals(bot.getUniqueId())
                    && bot.getWorld().equals(owner.getWorld())) {
                return owner;
            }
        }
        for (final Player candidate : view.onlinePlayers()) {
            // A session participant can briefly be in the lobby/overworld
            // while the match runs (e.g. teleport/respawn). Distance across
            // worlds throws, and such a player is not a usable follow target.
            if (candidate != null && candidate.isOnline()
                    && !candidate.getUniqueId().equals(bot.getUniqueId())
                    && bot.getWorld().equals(candidate.getWorld())) {
                return candidate;
            }
        }
        return null;
    }

    private Player nearestDowned(final Player bot, final GameView view) {
        Player best = null;
        double bestDistance = 256.0 * 256.0;
        for (final GamePlayer member : view.players()) {
            if (!member.isDowned() || member.isDead()) {
                continue;
            }
            final Player online = Bukkit.getPlayer(member.getUuid());
            if (online == null || !online.isOnline() || online.equals(bot)) {
                continue;
            }
            if (!bot.getWorld().equals(online.getWorld())) {
                continue;
            }
            final double distance = bot.getLocation().distanceSquared(online.getLocation());
            if (distance < bestDistance) {
                bestDistance = distance;
                best = online;
            }
        }
        return best;
    }

    private WindowDefinition nearestBrokenWindow(final Player bot, final GameView view) {
        if (view.map() == null) {
            return null;
        }
        WindowDefinition best = null;
        double bestDistance = 24.0 * 24.0;
        for (final WindowDefinition window : view.map().windows()) {
            if (view.session().getBrokenBoards(window.id()) <= 0) {
                continue;
            }
            final double distance = bot.getLocation().distanceSquared(blockCenter(bot, window.trigger()));
            if (distance < bestDistance) {
                bestDistance = distance;
                best = window;
            }
        }
        return best;
    }

    private DoorDefinition nearestClosedDoor(final Player bot, final GameView view) {
        if (view.map() == null || view.session() == null) {
            return null;
        }
        DoorDefinition best = null;
        double bestDistance = 16.0 * 16.0;
        for (final DoorDefinition door : view.map().doors()) {
            if (view.session().isDoorOpen(door.id())) {
                continue;
            }
            final double distance = bot.getLocation().distanceSquared(blockCenter(bot, door.trigger()));
            if (distance < bestDistance) {
                bestDistance = distance;
                best = door;
            }
        }
        return best;
    }

    private boolean hasThreatNear(final GameView view, final Location center, final double radius) {
        final double radiusSquared = radius * radius;
        for (final LivingEntity entity : view.liveZombies()) {
            if (entity.getWorld().equals(center.getWorld())
                    && entity.getLocation().distanceSquared(center) <= radiusSquared) {
                return true;
            }
        }
        return false;
    }

    /** Buys the next armor tier and base Rifle/Shotgun when the economy ability is on. */
    private boolean tryEconomy(final CompanionHandle handle, final Player bot, final GamePlayer gp,
                               final GameView view, final long now, final LivingEntity threat) {
        if (!handle.has(CompanionAbility.ECONOMY) || now < handle.nextShopAtMillis()
                || (threat != null && threat.getLocation().distanceSquared(bot.getLocation()) < 16.0)) {
            return false;
        }
        final ArmorTier nextArmor = ArmorTier.next(gp.getArmorTier());
        // Server-side convenience: during a cleared/safe window the main
        // plugin can execute the shop handler directly; no client-side shop
        // GUI or exact trigger cell is required.
        if (view.remainingZombies() <= 8 && nextArmor != null
                && gp.getGold() >= nextArmor.getCost()) {
            handle.setNextShopAtMillis(now + 1_500L);
            if (actions.buyArmor(bot)) {
                handle.setLastAction("buy armor");
                return true;
            }
        }
        if (nextArmor != null && gp.getGold() >= nextArmor.getCost()) {
            final ComponentDefinition shop = nearestComponent(bot, view, ComponentType.ARMOR_SHOP);
            if (shop != null && shop.cost() <= 0) {
                handle.setNextShopAtMillis(now + 1_500L);
                return approachAndUse(handle, bot, view, shop, "armor shop");
            }
        }
        if (gp.getGold() >= 500L && !ownsFamily(bot, WeaponType.RIFLE)) {
            if (view.remainingZombies() <= 8 && actions.buyWeapon(bot, "rifle")) {
                handle.setNextShopAtMillis(now + 1_500L);
                handle.setLastAction("buy rifle");
                return true;
            }
            final ComponentDefinition shop = nearestComponent(bot, view, ComponentType.WEAPON_SHOP,
                    "rifle");
            if (shop != null) {
                handle.setNextShopAtMillis(now + 1_500L);
                return approachAndUse(handle, bot, view, shop, "rifle shop");
            }
        }
        if (gp.getGold() >= 500L && !ownsFamily(bot, WeaponType.SHOTGUN)) {
            if (view.remainingZombies() <= 8 && actions.buyWeapon(bot, "shotgun")) {
                handle.setNextShopAtMillis(now + 1_500L);
                handle.setLastAction("buy shotgun");
                return true;
            }
            final ComponentDefinition shop = nearestComponent(bot, view, ComponentType.WEAPON_SHOP,
                    "shotgun");
            if (shop != null) {
                handle.setNextShopAtMillis(now + 1_500L);
                return approachAndUse(handle, bot, view, shop, "shotgun shop");
            }
        }
        if (handle.has(CompanionAbility.LUCKY_CHEST) && gp.getGold() >= 1_000L) {
            final ComponentDefinition chest = nearestComponent(bot, view, ComponentType.LUCKY_CHEST);
            if (chest != null) {
                handle.setNextShopAtMillis(now + 1_500L);
                return approachAndUse(handle, bot, view, chest, "lucky chest");
            }
        }
        return false;
    }

    /** Refills the held firearm at the generic ammo station when reserve is low. */
    private boolean tryAutoRefill(final CompanionHandle handle, final Player bot, final GamePlayer gp,
                                  final GameView view, final long now, final LivingEntity threat) {
        if (!handle.has(CompanionAbility.AUTO_REFILL) || now < handle.nextRefillAtMillis()
                || (threat != null && threat.getLocation().distanceSquared(bot.getLocation()) < 16.0)) {
            return false;
        }
        boolean low = false;
        for (int slot = 0; slot < 9; slot++) {
            final WeaponType weapon = actions.weaponOf(bot.getInventory().getItem(slot));
            if (weapon == null || !weapon.isFirearm()) {
                continue;
            }
            final io.github.zombiesaa.core.session.WeaponState state = gp.getWeapon(weapon);
            if (state != null && (state.getAmmoInMagazine() <= 0
                    || state.getReserveAmmo() < Math.max(8, weapon.getMagazineSize()))) {
                low = true;
                actions.selectHotbar(bot, slot);
                break;
            }
        }
        if (!low) {
            return false;
        }
        if (view.remainingZombies() <= 8 && actions.refillAmmo(bot)) {
            handle.setNextRefillAtMillis(now + 1_500L);
            handle.setLastAction("refill ammo");
            return true;
        }
        final ComponentDefinition station = nearestComponent(bot, view, ComponentType.AMMO_REFILL);
        if (station == null) {
            return false;
        }
        handle.setNextRefillAtMillis(now + 1_500L);
        return approachAndUse(handle, bot, view, station, "ammo refill");
    }

    private boolean approachAndUse(final CompanionHandle handle, final Player bot, final GameView view,
                                   final ComponentDefinition component, final String action) {
        final Location target = blockCenter(bot, component.trigger());
        final double distance = bot.getLocation().distance(target);
        if (distance > 8.0) {
            navigator.moveToward(bot, target, 2.8, movementSpeed(handle.tier()));
            handle.setLastAction("go " + action);
            return true;
        }
        actions.useComponent(bot, component.id());
        navigator.brake(bot);
        handle.setLastAction(action);
        return true;
    }

    private ComponentDefinition nearestComponent(final Player bot, final GameView view,
                                                 final ComponentType type) {
        return nearestComponent(bot, view, type, null);
    }

    private ComponentDefinition nearestComponent(final Player bot, final GameView view,
                                                 final ComponentType type, final String weaponId) {
        if (view.map() == null) {
            return null;
        }
        ComponentDefinition best = null;
        double bestDistance = 32.0 * 32.0;
        for (final ComponentDefinition component : view.map().components()) {
            if (component.type() != type) {
                continue;
            }
            if (weaponId != null && !weaponId.equalsIgnoreCase(component.weaponId())) {
                continue;
            }
            final double distance = bot.getLocation().distanceSquared(
                    blockCenter(bot, component.trigger()));
            if (distance < bestDistance) {
                bestDistance = distance;
                best = component;
            }
        }
        return best;
    }

    private boolean ownsFamily(final Player bot, final WeaponType base) {
        for (int slot = 0; slot < 36; slot++) {
            final WeaponType type = actions.weaponOf(bot.getInventory().getItem(slot));
            if (type != null && type.getFamily() == base.getFamily()) {
                return true;
            }
        }
        return false;
    }

    private LivingEntity nearestZombie(final Player bot, final GameView view) {
        final Location eye = bot.getEyeLocation();
        return view.liveZombies().stream()
                .filter(entity -> entity.getWorld().equals(bot.getWorld()))
                .filter(entity -> entity.getLocation().distanceSquared(bot.getLocation()) <= 64.0 * 64.0)
                .filter(entity -> bot.hasLineOfSight(entity))
                .min(Comparator.comparingDouble(entity ->
                        entity.getLocation().distanceSquared(bot.getLocation())))
                .orElse(null);
    }

    private LivingEntity nearestZombieAny(final Player bot, final GameView view) {
        return view.liveZombies().stream()
                .filter(entity -> entity.getWorld().equals(bot.getWorld()))
                .min(Comparator.comparingDouble(entity ->
                        entity.getLocation().distanceSquared(bot.getLocation())))
                .orElse(null);
    }

    private Item nearestPowerUp(final Player bot, final GameView view) {
        if (bot.getWorld() == null) {
            return null;
        }
        Item best = null;
        double bestDistance = 10.0 * 10.0;
        for (final org.bukkit.entity.Entity entity : bot.getWorld().getNearbyEntities(
                bot.getLocation(), 10.0, 4.0, 10.0)) {
            if (entity instanceof Item item && actions.isPowerUpItem(item)) {
                if (Math.abs(item.getLocation().getY() - bot.getLocation().getY()) > 2.0) {
                    continue;
                }
                final double distance = item.getLocation().distanceSquared(bot.getLocation());
                if (distance < bestDistance) {
                    bestDistance = distance;
                    best = item;
                }
            }
        }
        return best;
    }

    private void aimAndShoot(final CompanionHandle handle, final Player bot, final GamePlayer gp,
                             final LivingEntity target, final long now) {
        actions.clearActiveItem(bot);
        final WeaponType weapon = bestWeapon(handle, bot, gp);
        if (weapon == null) {
            return;
        }
        final Location eye = bot.getEyeLocation();
        final Location aimPoint = handle.has(CompanionAbility.HEADSHOT)
                && ThreadLocalRandom.current().nextDouble() < handle.tier().headshotBias()
                ? target.getEyeLocation()
                : target.getLocation().add(0.0, Math.max(0.8, target.getHeight() * 0.55), 0.0);
        final Location direction = aimPoint.clone().subtract(eye);
        if (direction.lengthSquared() < 0.01) {
            return;
        }
        direction.setDirection(direction.toVector());
        final double error = handle.tier().aimErrorDegrees();
        final float yaw = direction.getYaw() + (float) (
                ThreadLocalRandom.current().nextGaussian() * error);
        final float pitch = clampPitch(direction.getPitch() + (float) (
                ThreadLocalRandom.current().nextGaussian() * error * 0.55));
        actions.setLook(bot, yaw, pitch);

        if (handle.has(CompanionAbility.AUTO_RELOAD)
                && now >= handle.nextReloadCheckAtMillis()) {
            final io.github.zombiesaa.core.session.WeaponState state = gp.getWeapon(weapon);
            if (state != null && (state.getAmmoInMagazine() <= 0
                    || (state.getAmmoInMagazine() <= 1 && state.getReserveAmmo() > 0))) {
                actions.reload(bot, weapon.getId());
            }
            handle.setNextReloadCheckAtMillis(now + 900L);
        }
        actions.fire(bot, weapon.getId());
        handle.setLastAction("shoot " + weapon.getId() + " -> "
                + target.getType().name().toLowerCase(java.util.Locale.ROOT));
    }

    private float clampPitch(final float pitch) {
        return Math.max(-89.0f, Math.min(89.0f, pitch));
    }

    /**
     * Picks the best firearm currently in the hotbar. Uses the live item PDC so
     * placeholder/guide items never count as a gun.
     */
    private WeaponType bestWeapon(final CompanionHandle handle, final Player bot,
                                  final GamePlayer gp) {
        if (!handle.has(CompanionAbility.WEAPON_SWITCH)) {
            final WeaponType held = actions.weaponOf(bot.getInventory().getItem(
                    bot.getInventory().getHeldItemSlot()));
            if (held != null && held.isFirearm()) {
                return held;
            }
            for (int slot = 0; slot < 9; slot++) {
                final WeaponType pistol = actions.weaponOf(bot.getInventory().getItem(slot));
                if (pistol == WeaponType.PISTOL) {
                    actions.selectHotbar(bot, slot);
                    return pistol;
                }
            }
            return null;
        }
        WeaponType best = null;
        int bestSlot = -1;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (int slot = 0; slot < 9; slot++) {
            final ItemStack item = bot.getInventory().getItem(slot);
            final WeaponType type = actions.weaponOf(item);
            if (type == null || !type.isFirearm()) {
                continue;
            }
            final io.github.zombiesaa.core.session.WeaponState state = gp.getWeapon(type);
            final int ammo = state == null ? 0 : state.getAmmoInMagazine() + state.getReserveAmmo();
            if (ammo <= 0) {
                continue;
            }
            final double score = type.getDamage() * Math.max(1, type.getPellets())
                    / Math.max(1.0, type.getFireIntervalMillis() / 1000.0);
            if (score > bestScore) {
                bestScore = score;
                best = type;
                bestSlot = slot;
            }
        }
        if (best != null && bestSlot >= 0) {
            actions.selectHotbar(bot, bestSlot);
        }
        return best;
    }

    private int findWeaponSlot(final Player bot, final WeaponType wanted) {
        for (int slot = 0; slot < 9; slot++) {
            if (actions.weaponOf(bot.getInventory().getItem(slot)) == wanted) {
                return slot;
            }
        }
        return -1;
    }

    private String targetName(final LivingEntity entity) {
        return entity.getType().name().toLowerCase(java.util.Locale.ROOT);
    }

    private Location blockCenter(final Player bot, final io.github.zombiesaa.map.BlockPos pos) {
        return new Location(bot.getWorld(), pos.centerX(), pos.centerY(), pos.centerZ());
    }
}
