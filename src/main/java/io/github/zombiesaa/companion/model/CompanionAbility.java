package io.github.zombiesaa.companion.model;

import java.util.Locale;

/** The 17 independently switchable companion abilities. */
public enum CompanionAbility {
    FOLLOW_OWNER("follow_owner", "Follow owner", "跟随房主"),
    SHOOT("shoot", "Auto shoot", "自动射击"),
    AUTO_RELOAD("auto_reload", "Auto reload", "自动换弹"),
    FOLLOW_ORDERS("follow_orders", "Follow orders", "听从指挥"),

    HEADSHOT("headshot", "Aim for headshots", "精准爆头"),
    WEAPON_SWITCH("weapon_switch", "Weapon switching", "多枪切换"),
    COMBAT_SKILLS("combat_skills", "Combat skills", "技能释放"),
    REVIVE("revive", "Revive teammates", "救援队友"),
    REPAIR_WINDOWS("repair_windows", "Repair windows", "修复窗户"),
    OPEN_DOORS("open_doors", "Open doors", "开启大门"),
    AUTO_REFILL("auto_refill", "Auto ammo refill", "自动补弹"),

    DODGE("dodge", "Dodge attacks", "走位闪避"),
    KNIFE_BLOCK("knife_block", "Knife block", "举刀格挡"),
    PICKUP_POWERUPS("pickup_powerups", "Pick up power-ups", "拾取 Power-Up"),
    ECONOMY("economy", "Shop and upgrade", "购物与升级"),
    LUCKY_CHEST("lucky_chest", "Lucky chest", "幸运箱/购物狂潮"),

    LATE_GAME("late_game", "Late-game tactics", "后期战术");

    private final String id;
    private final String english;
    private final String chinese;

    CompanionAbility(final String id, final String english, final String chinese) {
        this.id = id;
        this.english = english;
        this.chinese = chinese;
    }

    public String id() {
        return id;
    }

    public String displayName(final boolean chinese) {
        return chinese ? this.chinese : english;
    }

    public static CompanionAbility byId(final String raw) {
        if (raw == null) {
            return null;
        }
        final String normalized = raw.trim().toLowerCase(Locale.ROOT);
        for (final CompanionAbility ability : values()) {
            if (ability.id.equals(normalized)) {
                return ability;
            }
        }
        return null;
    }
}
