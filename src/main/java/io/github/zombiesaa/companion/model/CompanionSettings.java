package io.github.zombiesaa.companion.model;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Mutable in-memory settings mirrored from config.yml plus menu changes. */
public final class CompanionSettings {
    public static final int MAX_SLOTS = 3;

    private boolean enabled = true;
    private String container = "auto";
    private String ownerPolicy = "party-leader";
    private boolean autoJoin = true;
    private String spawnAt = "GAME_START";
    private String despawnAt = "SESSION_END";
    private int maxCompanions = 3;
    private final Set<String> allowedMaps = new LinkedHashSet<>(List.of("aa"));
    private boolean chatCommands = true;
    private boolean countTowardDifficulty = true;
    private boolean allowSoloNormal = false;
    private final List<CompanionSlotSettings> slots = new ArrayList<>(MAX_SLOTS);

    public CompanionSettings() {
        slots.add(new CompanionSlotSettings(1, true, "AICompanion", CompanionTier.EXTREME));
        slots.add(new CompanionSlotSettings(2, false, "AICompanion2", CompanionTier.MID));
        slots.add(new CompanionSlotSettings(3, false, "AICompanion3", CompanionTier.LOW));
    }

    public static CompanionSettings fromConfig(final FileConfiguration config) {
        final CompanionSettings settings = new CompanionSettings();
        if (config == null) {
            return settings;
        }
        final ConfigurationSection root = config.getConfigurationSection("companion");
        final ConfigurationSection section = root == null ? config : root;
        settings.enabled = section.getBoolean("enabled", settings.enabled);
        settings.container = section.getString("container", settings.container);
        settings.ownerPolicy = section.getString("owner-policy", settings.ownerPolicy);
        settings.autoJoin = section.getBoolean("auto-join", settings.autoJoin);
        settings.spawnAt = section.getString("spawn-at", settings.spawnAt);
        settings.despawnAt = section.getString("despawn-at", settings.despawnAt);
        settings.maxCompanions = Math.max(0, Math.min(MAX_SLOTS,
                section.getInt("max-companions", settings.maxCompanions)));
        settings.chatCommands = section.getBoolean("chat-commands", settings.chatCommands);
        settings.countTowardDifficulty = section.getBoolean("count-toward-difficulty",
                settings.countTowardDifficulty);
        settings.allowSoloNormal = section.getBoolean("allow-solo-normal", settings.allowSoloNormal);
        final List<String> maps = section.getStringList("allowed-maps");
        if (!maps.isEmpty()) {
            settings.allowedMaps.clear();
            for (final String map : maps) {
                if (map != null && !map.isBlank()) {
                    settings.allowedMaps.add(map.trim().toLowerCase(Locale.ROOT));
                }
            }
        }
        final List<?> rawSlots = section.getList("slots");
        if (rawSlots != null) {
            for (int i = 0; i < rawSlots.size() && i < MAX_SLOTS; i++) {
                final Object raw = rawSlots.get(i);
                final CompanionSlotSettings slot = settings.slots.get(i);
                if (raw instanceof ConfigurationSection slotSection) {
                    slot.setEnabled(slotSection.getBoolean("enabled", slot.enabled()));
                    slot.setName(slotSection.getString("name", slot.name()));
                    final CompanionTier tier = CompanionTier.byId(slotSection.getString("tier"));
                    if (tier != null) {
                        slot.setTier(tier);
                    }
                    final ConfigurationSection abilities = slotSection.getConfigurationSection("abilities");
                    if (abilities != null) {
                        for (final String key : abilities.getKeys(false)) {
                            applyOverride(slot, key, abilities.getString(key));
                        }
                    }
                } else if (raw instanceof Map<?, ?> map) {
                    slot.setEnabled(asBoolean(map.get("enabled"), slot.enabled()));
                    final Object name = map.get("name");
                    if (name != null) {
                        slot.setName(String.valueOf(name));
                    }
                    final CompanionTier tier = CompanionTier.byId(stringValue(map.get("tier")));
                    if (tier != null) {
                        slot.setTier(tier);
                    }
                    final Object abilities = map.get("abilities");
                    if (abilities instanceof Map<?, ?> abilityMap) {
                        for (final Map.Entry<?, ?> entry : abilityMap.entrySet()) {
                            applyOverride(slot, String.valueOf(entry.getKey()),
                                    String.valueOf(entry.getValue()));
                        }
                    }
                }
            }
        }
        return settings;
    }

    private static void applyOverride(final CompanionSlotSettings slot, final String key,
                                      final String value) {
        final CompanionAbility ability = CompanionAbility.byId(key);
        final AbilityOverride override = AbilityOverride.byId(value);
        if (ability != null && override != null) {
            slot.setOverride(ability, override);
        }
    }

    private static boolean asBoolean(final Object raw, final boolean fallback) {
        if (raw instanceof Boolean value) {
            return value;
        }
        if (raw != null) {
            return Boolean.parseBoolean(String.valueOf(raw));
        }
        return fallback;
    }

    private static String stringValue(final Object raw) {
        return raw == null ? null : String.valueOf(raw);
    }

    public boolean enabled() {
        return enabled;
    }

    public void setEnabled(final boolean enabled) {
        this.enabled = enabled;
    }

    public String container() {
        return container;
    }

    public String ownerPolicy() {
        return ownerPolicy;
    }

    public boolean autoJoin() {
        return autoJoin;
    }

    public String spawnAt() {
        return spawnAt;
    }

    public String despawnAt() {
        return despawnAt;
    }

    public int maxCompanions() {
        return maxCompanions;
    }

    public Set<String> allowedMaps() {
        return Set.copyOf(allowedMaps);
    }

    public boolean isMapAllowed(final String mapId) {
        return mapId != null && allowedMaps.contains(mapId.trim().toLowerCase(Locale.ROOT));
    }

    public boolean chatCommands() {
        return chatCommands;
    }

    public boolean countTowardDifficulty() {
        return countTowardDifficulty;
    }

    public boolean allowSoloNormal() {
        return allowSoloNormal;
    }

    public CompanionSlotSettings slot(final int oneBased) {
        return oneBased >= 1 && oneBased <= MAX_SLOTS ? slots.get(oneBased - 1) : null;
    }

    public List<CompanionSlotSettings> slots() {
        return List.copyOf(slots);
    }

    public List<CompanionSlotSettings> enabledSlots() {
        return slots.stream().filter(CompanionSlotSettings::enabled).toList();
    }

    public void resetSlot(final int slot) {
        final CompanionSlotSettings value = slot(slot);
        if (value != null) {
            value.resetOverrides();
        }
    }

    public int enabledCount() {
        return (int) slots.stream().filter(CompanionSlotSettings::enabled).count();
    }
}
