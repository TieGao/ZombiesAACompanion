package io.github.zombiesaa.companion.model;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

/**
 * Difficulty tier for one companion. Values are remake defaults, deliberately
 * conservative and fully configurable; they never modify health, damage, speed
 * or gold multipliers.
 */
public enum CompanionTier {
    LOW("low", "Low / Trainee", "低档 / 见习",
            6.0, 650L, 14, 0.25, 900L, 1000L,
            EnumSet.of(CompanionAbility.FOLLOW_OWNER, CompanionAbility.SHOOT,
                    CompanionAbility.AUTO_RELOAD, CompanionAbility.FOLLOW_ORDERS)),
    MID("mid", "Mid / Skilled", "中档 / 熟练",
            2.4, 340L, 6, 0.68, 650L, 750L,
            EnumSet.of(CompanionAbility.FOLLOW_OWNER, CompanionAbility.SHOOT,
                    CompanionAbility.AUTO_RELOAD, CompanionAbility.FOLLOW_ORDERS,
                    CompanionAbility.HEADSHOT, CompanionAbility.WEAPON_SWITCH,
                    CompanionAbility.COMBAT_SKILLS, CompanionAbility.REVIVE,
                    CompanionAbility.REPAIR_WINDOWS, CompanionAbility.OPEN_DOORS,
                    CompanionAbility.AUTO_REFILL, CompanionAbility.PICKUP_POWERUPS)),
    HIGH("high", "High / Elite", "高档 / 精英",
            1.4, 260L, 4, 0.88, 420L, 480L,
            EnumSet.of(CompanionAbility.FOLLOW_OWNER, CompanionAbility.SHOOT,
                    CompanionAbility.AUTO_RELOAD, CompanionAbility.FOLLOW_ORDERS,
                    CompanionAbility.HEADSHOT, CompanionAbility.WEAPON_SWITCH,
                    CompanionAbility.COMBAT_SKILLS, CompanionAbility.REVIVE,
                    CompanionAbility.REPAIR_WINDOWS, CompanionAbility.OPEN_DOORS,
                    CompanionAbility.AUTO_REFILL, CompanionAbility.DODGE,
                    CompanionAbility.KNIFE_BLOCK, CompanionAbility.PICKUP_POWERUPS,
                    CompanionAbility.ECONOMY, CompanionAbility.LUCKY_CHEST,
                    CompanionAbility.LATE_GAME)),
    EXTREME("extreme", "Extreme / Grandmaster", "极限档 / 宗师",
            0.8, 90L, 1, 0.95, 150L, 180L,
            EnumSet.allOf(CompanionAbility.class));

    private final String id;
    private final String english;
    private final String chinese;
    private final double aimErrorDegrees;
    private final long reactionDelayMillis;
    private final int decisionIntervalTicks;
    private final double headshotBias;
    private final long dodgeReactionMillis;
    private final long blockReactionMillis;
    private final Set<CompanionAbility> defaultAbilities;

    CompanionTier(final String id, final String english, final String chinese,
                  final double aimErrorDegrees, final long reactionDelayMillis,
                  final int decisionIntervalTicks, final double headshotBias,
                  final long dodgeReactionMillis, final long blockReactionMillis,
                  final Set<CompanionAbility> defaultAbilities) {
        this.id = id;
        this.english = english;
        this.chinese = chinese;
        this.aimErrorDegrees = aimErrorDegrees;
        this.reactionDelayMillis = reactionDelayMillis;
        this.decisionIntervalTicks = decisionIntervalTicks;
        this.headshotBias = headshotBias;
        this.dodgeReactionMillis = dodgeReactionMillis;
        this.blockReactionMillis = blockReactionMillis;
        this.defaultAbilities = Set.copyOf(defaultAbilities);
    }

    public String id() {
        return id;
    }

    public String displayName(final boolean chinese) {
        return chinese ? this.chinese : english;
    }

    public String shortTag(final boolean chinese) {
        return switch (this) {
            case LOW -> chinese ? "见习" : "Trainee";
            case MID -> chinese ? "熟练" : "Skilled";
            case HIGH -> chinese ? "精英" : "Elite";
            case EXTREME -> chinese ? "宗师" : "GM";
        };
    }

    /** 3-slot name pool for this tier (EXTREME/HIGH ordered by slot #1..#3; MID/LOW shuffled). */
    public java.util.List<String> namePool() {
        return switch (this) {
            case EXTREME -> java.util.List.of("Alpha", "Delta", "Epsilon");
            case HIGH -> java.util.List.of("Veteran", "Vanguard", "Striker");
            case MID -> java.util.List.of("Challenger", "Contender", "Hunter");
            case LOW -> java.util.List.of("Rookie", "Beginner", "Newbie");
        };
    }

    /** Whether names in {@link #namePool()} should be shuffled (MID/LOW) rather than slot-ordered (EXTREME/HIGH). */
    public boolean shuffleNames() {
        return this == MID || this == LOW;
    }

    public String defaultNameForSlot(final int slotNumber) {
        final java.util.List<String> pool = namePool();
        return pool.get(Math.floorMod(slotNumber - 1, pool.size()));
    }

    /** Returns the tier that owns {@code name} in its built-in name pool, or {@code null} if unknown. */
    public static CompanionTier tierForKnownName(final String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        final String trimmed = name.trim();
        for (final CompanionTier tier : values()) {
            for (final String candidate : tier.namePool()) {
                if (candidate.equalsIgnoreCase(trimmed)) {
                    return tier;
                }
            }
        }
        return null;
    }

    public net.kyori.adventure.text.format.NamedTextColor tagColor() {
        return switch (this) {
            case LOW -> net.kyori.adventure.text.format.NamedTextColor.GRAY;
            case MID -> net.kyori.adventure.text.format.NamedTextColor.AQUA;
            case HIGH -> net.kyori.adventure.text.format.NamedTextColor.LIGHT_PURPLE;
            case EXTREME -> net.kyori.adventure.text.format.NamedTextColor.RED;
        };
    }

    public net.kyori.adventure.text.Component prefixComponent(final boolean chinese) {
        final net.kyori.adventure.text.Component tag = net.kyori.adventure.text.Component
                .text("[" + shortTag(chinese) + "] ", tagColor());
        return net.kyori.adventure.text.Component.empty().append(
                this == EXTREME
                        ? tag.decorate(net.kyori.adventure.text.format.TextDecoration.BOLD)
                        : tag);
    }

    public double aimErrorDegrees() {
        return aimErrorDegrees;
    }

    public long reactionDelayMillis() {
        return reactionDelayMillis;
    }

    public int decisionIntervalTicks() {
        return decisionIntervalTicks;
    }

    public double headshotBias() {
        return headshotBias;
    }

    public long dodgeReactionMillis() {
        return dodgeReactionMillis;
    }

    public long blockReactionMillis() {
        return blockReactionMillis;
    }

    public Set<CompanionAbility> defaultAbilities() {
        return defaultAbilities;
    }

    public EnumSet<CompanionAbility> effectiveAbilities() {
        return EnumSet.copyOf(defaultAbilities);
    }

    public static CompanionTier byId(final String raw) {
        if (raw == null) {
            return null;
        }
        final String normalized = raw.trim().toLowerCase(Locale.ROOT);
        for (final CompanionTier tier : values()) {
            if (tier.id.equals(normalized)) {
                return tier;
            }
        }
        return null;
    }
}
