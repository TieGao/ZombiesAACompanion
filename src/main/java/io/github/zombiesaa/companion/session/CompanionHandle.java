package io.github.zombiesaa.companion.session;

import io.github.zombiesaa.companion.model.CompanionAbility;
import io.github.zombiesaa.companion.model.CompanionTier;
import org.bukkit.entity.Player;

import java.util.EnumSet;
import java.util.UUID;

/** Runtime state for one spawned companion. */
public final class CompanionHandle {
    private final int slot;
    private final String name;
    private final UUID uuid;
    private final Object containerHandle;
    private final UUID ownerId;
    private CompanionTier tier;
    private EnumSet<CompanionAbility> abilities;
    private long nextDecisionAtMillis;
    private long nextReloadCheckAtMillis;
    private long nextStuckCheckAtMillis;
    private long reviveBackoffUntilMillis;
    private long nextShopAtMillis;
    private long nextRefillAtMillis;
    private long nextEmergencyTeleportAtMillis;
    private long nextPowerUpAtMillis;
    private long powerUpChaseSinceMillis;
    private UUID powerUpTargetId;
    private long downedSinceMillis;
    private int lastKillCount = -1;
    private long lastKillAtMillis;
    private long lastMoveAtMillis;
    private String lastAction = "idle";

    public CompanionHandle(final int slot, final String name, final Player player,
                           final Object containerHandle, final UUID ownerId,
                           final CompanionTier tier, final EnumSet<CompanionAbility> abilities) {
        this.slot = slot;
        this.name = name;
        this.uuid = player.getUniqueId();
        this.containerHandle = containerHandle;
        this.ownerId = ownerId;
        this.tier = tier;
        this.abilities = EnumSet.copyOf(abilities);
    }

    public int slot() {
        return slot;
    }

    public String name() {
        return name;
    }

    public UUID uuid() {
        return uuid;
    }

    public Object containerHandle() {
        return containerHandle;
    }

    public UUID ownerId() {
        return ownerId;
    }

    public CompanionTier tier() {
        return tier;
    }

    public void setTier(final CompanionTier tier) {
        if (tier != null) {
            this.tier = tier;
        }
    }

    public EnumSet<CompanionAbility> abilities() {
        return EnumSet.copyOf(abilities);
    }

    public void setAbilities(final EnumSet<CompanionAbility> abilities) {
        if (abilities != null) {
            this.abilities = EnumSet.copyOf(abilities);
        }
    }

    public boolean has(final CompanionAbility ability) {
        return abilities.contains(ability);
    }

    public long nextDecisionAtMillis() {
        return nextDecisionAtMillis;
    }

    public void setNextDecisionAtMillis(final long value) {
        this.nextDecisionAtMillis = value;
    }

    public long nextReloadCheckAtMillis() {
        return nextReloadCheckAtMillis;
    }

    public void setNextReloadCheckAtMillis(final long value) {
        this.nextReloadCheckAtMillis = value;
    }

    public long nextStuckCheckAtMillis() {
        return nextStuckCheckAtMillis;
    }

    public void setNextStuckCheckAtMillis(final long value) {
        this.nextStuckCheckAtMillis = value;
    }

    public long reviveBackoffUntilMillis() {
        return reviveBackoffUntilMillis;
    }

    public void setReviveBackoffUntilMillis(final long value) {
        this.reviveBackoffUntilMillis = value;
    }

    public long nextShopAtMillis() {
        return nextShopAtMillis;
    }

    public void setNextShopAtMillis(final long value) {
        this.nextShopAtMillis = value;
    }

    public long nextRefillAtMillis() {
        return nextRefillAtMillis;
    }

    public void setNextRefillAtMillis(final long value) {
        this.nextRefillAtMillis = value;
    }

    public long nextEmergencyTeleportAtMillis() {
        return nextEmergencyTeleportAtMillis;
    }

    public void setNextEmergencyTeleportAtMillis(final long value) {
        this.nextEmergencyTeleportAtMillis = value;
    }

    public long nextPowerUpAtMillis() {
        return nextPowerUpAtMillis;
    }

    public void setNextPowerUpAtMillis(final long value) {
        this.nextPowerUpAtMillis = value;
    }

    public long powerUpChaseSinceMillis() {
        return powerUpChaseSinceMillis;
    }

    public UUID powerUpTargetId() {
        return powerUpTargetId;
    }

    public void beginPowerUpChase(final UUID targetId, final long now) {
        if (targetId == null || !targetId.equals(powerUpTargetId)) {
            powerUpTargetId = targetId;
            powerUpChaseSinceMillis = now;
        }
    }

    public void clearPowerUpChase() {
        powerUpTargetId = null;
        powerUpChaseSinceMillis = 0L;
    }

    public long downedSinceMillis() {
        return downedSinceMillis;
    }

    public void setDownedSinceMillis(final long value) {
        this.downedSinceMillis = value;
    }

    public void observeKills(final int kills, final long now) {
        if (lastKillCount != kills) {
            lastKillCount = kills;
            lastKillAtMillis = now;
        } else if (lastKillAtMillis == 0L) {
            lastKillAtMillis = now;
        }
    }

    public boolean noKillFor(final long now, final long durationMillis) {
        return lastKillAtMillis > 0L && now - lastKillAtMillis >= durationMillis;
    }

    public long lastMoveAtMillis() {
        return lastMoveAtMillis;
    }

    public void setLastMoveAtMillis(final long value) {
        this.lastMoveAtMillis = value;
    }

    public String lastAction() {
        return lastAction;
    }

    public void setLastAction(final String lastAction) {
        this.lastAction = lastAction;
    }
}
