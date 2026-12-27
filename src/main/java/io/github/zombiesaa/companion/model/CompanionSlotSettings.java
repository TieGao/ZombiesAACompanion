package io.github.zombiesaa.companion.model;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/** Mutable per-slot settings; one instance per fixed 1..3 slot. */
public final class CompanionSlotSettings {
    private final int slot;
    private boolean enabled;
    private String name;
    private CompanionTier tier;
    private final EnumMap<CompanionAbility, AbilityOverride> overrides =
            new EnumMap<>(CompanionAbility.class);

    public CompanionSlotSettings(final int slot, final boolean enabled, final String name,
                                 final CompanionTier tier) {
        if (slot < 1 || slot > 3) {
            throw new IllegalArgumentException("slot must be 1..3");
        }
        this.slot = slot;
        this.enabled = enabled;
        this.name = name == null || name.isBlank() ? "AICompanion" + (slot == 1 ? "" : slot) : name;
        this.tier = tier == null ? CompanionTier.LOW : tier;
    }

    public int slot() {
        return slot;
    }

    public boolean enabled() {
        return enabled;
    }

    public void setEnabled(final boolean enabled) {
        this.enabled = enabled;
    }

    public String name() {
        return name;
    }

    public void setName(final String name) {
        if (name != null && !name.isBlank()) {
            this.name = name;
        }
    }

    public CompanionTier tier() {
        return tier;
    }

    public void setTier(final CompanionTier tier) {
        if (tier != null) {
            this.tier = tier;
        }
    }

    public AbilityOverride override(final CompanionAbility ability) {
        return overrides.getOrDefault(ability, AbilityOverride.AUTO);
    }

    public void setOverride(final CompanionAbility ability, final AbilityOverride override) {
        if (ability == null) {
            return;
        }
        if (override == null || override == AbilityOverride.AUTO) {
            overrides.remove(ability);
        } else {
            overrides.put(ability, override);
        }
    }

    public void resetOverrides() {
        overrides.clear();
    }

    /** Effective abilities = tier defaults, then ON/OFF overrides. */
    public EnumSet<CompanionAbility> effectiveAbilities() {
        final EnumSet<CompanionAbility> result = tier.effectiveAbilities();
        for (final Map.Entry<CompanionAbility, AbilityOverride> entry : overrides.entrySet()) {
            if (entry.getValue() == AbilityOverride.ON) {
                result.add(entry.getKey());
            } else if (entry.getValue() == AbilityOverride.OFF) {
                result.remove(entry.getKey());
            }
        }
        return result;
    }

    public boolean effective(final CompanionAbility ability) {
        final AbilityOverride override = overrides.get(ability);
        if (override == AbilityOverride.ON) {
            return true;
        }
        if (override == AbilityOverride.OFF) {
            return false;
        }
        return tier.defaultAbilities().contains(ability);
    }

    public Map<CompanionAbility, AbilityOverride> overridesView() {
        return Map.copyOf(overrides);
    }

    public Set<CompanionAbility> tierDefaults() {
        return tier.defaultAbilities();
    }
}
