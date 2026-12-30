package io.github.zombiesaa.companion.menu;

import io.github.zombiesaa.api.CompanionMenuProvider;
import io.github.zombiesaa.api.GameView;
import io.github.zombiesaa.companion.CompanionManager;
import io.github.zombiesaa.companion.model.AbilityOverride;
import io.github.zombiesaa.companion.model.CompanionAbility;
import io.github.zombiesaa.companion.model.CompanionSlotSettings;
import io.github.zombiesaa.companion.model.CompanionTier;
import io.github.zombiesaa.core.session.GamePhase;
import io.github.zombiesaa.i18n.LocalizedText;
import io.github.zombiesaa.i18n.TextLang;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Streamlined AI Companion submenu (no redundant close button; press ESC anytime).
 *
 * <ul>
 *   <li>Page 0 (Overview, 27 slots): 3 companion cards with right-click quick toggle,
 *       Shift+left-click quick tier cycle, left-click detail view, plus 1-click squad presets.</li>
 *   <li>Pages 1..3 (Detail, 45 slots): enable toggle, 4 tier selectors, 17 ability toggles,
 *       reset-to-defaults, and direct bottom-row slot switcher (#1/#2/#3).</li>
 * </ul>
 */
public final class CompanionMenu implements CompanionMenuProvider, Listener {
    private static final int OVERVIEW_SIZE = 27;
    private static final int DETAIL_SIZE = 45;

    // Overview slots (27)
    private static final int OVERVIEW_INFO_SLOT = 4;
    private static final int SPEEDRUN_TOGGLE_SLOT = 7;
    private static final int PREFIX_TOGGLE_SLOT = 8;
    private static final int[] CARD_SLOTS = {11, 13, 15};
    private static final int PRESET_ALL_ON_SLOT = 21;
    private static final int PRESET_SOLO_GRANDMASTER_SLOT = 22;
    private static final int PRESET_ALL_OFF_SLOT = 23;

    // Detail slots (45):
    // Row 0: Back(0), Toggle(2), 4 Tiers(4..7), Reset(8)
    // Row 2 (Combat & Survival, 8 slots): 18..25
    // Row 3 (Economy & Team, 9 slots): 27..35
    // Row 4: Slot Switchers(39..41)
    private static final int DETAIL_BACK_SLOT = 0;
    private static final int DETAIL_TOGGLE_SLOT = 2;
    private static final int DETAIL_TIER_START = 4; // 4, 5, 6, 7
    private static final int DETAIL_RESET_SLOT = 8;
    private static final CompanionAbility[] COMBAT_ABILITIES = {
            CompanionAbility.SHOOT,
            CompanionAbility.HEADSHOT,
            CompanionAbility.AUTO_RELOAD,
            CompanionAbility.WEAPON_SWITCH,
            CompanionAbility.COMBAT_SKILLS,
            CompanionAbility.DODGE,
            CompanionAbility.KNIFE_BLOCK,
            CompanionAbility.LATE_GAME
    };
    private static final CompanionAbility[] TEAM_ECON_ABILITIES = {
            CompanionAbility.REVIVE,
            CompanionAbility.REPAIR_WINDOWS,
            CompanionAbility.OPEN_DOORS,
            CompanionAbility.AUTO_REFILL,
            CompanionAbility.PICKUP_POWERUPS,
            CompanionAbility.ECONOMY,
            CompanionAbility.LUCKY_CHEST,
            CompanionAbility.FOLLOW_OWNER,
            CompanionAbility.FOLLOW_ORDERS
    };
    private static final int COMBAT_ROW_START = 18;
    private static final int TEAM_ECON_ROW_START = 27;
    private static final int[] DETAIL_SWITCH_SLOTS = {39, 40, 41};

    private final CompanionManager manager;
    private final Map<UUID, MenuState> openMenus = new HashMap<>();

    public CompanionMenu(final CompanionManager manager) {
        this.manager = manager;
    }

    private static final class Holder implements InventoryHolder {
        private Inventory inventory;

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    private static final class MenuState {
        private Inventory inventory;
        private Holder holder;
        private int page; // 0 = overview, 1..3 = detail slot
        private GameView view;
    }

    /** Closes any currently open AI Companion GUI menus (e.g. when the game starts). */
    public void closeAllMenus() {
        if (openMenus.isEmpty()) {
            return;
        }
        final List<UUID> viewers = new ArrayList<>(openMenus.keySet());
        openMenus.clear();
        for (final UUID id : viewers) {
            final Player p = Bukkit.getPlayer(id);
            if (p != null && p.isOnline()
                    && p.getOpenInventory().getTopInventory().getHolder() instanceof Holder) {
                p.closeInventory();
            }
        }
    }

    @Override
    public boolean isAvailable() {
        return manager.settings().enabled();
    }

    @Override
    public void open(final Player viewer, final GameView view) {
        if (view == null || !view.active()) {
            return;
        }
        final MenuState state = new MenuState();
        state.view = view;
        state.page = 0;
        openPage(viewer, state);
    }

    private void openPage(final Player viewer, final MenuState state) {
        final boolean zh = TextLang.isChinese(LocalizedText.lang(viewer));
        final int size = state.page == 0 ? OVERVIEW_SIZE : DETAIL_SIZE;
        final String title = state.page == 0
                ? (zh ? "AI 陪玩 · 队伍配置" : "AI Companions · Squad")
                : (zh ? "AI 陪玩 · #" + state.page + " 详细配置" : "AI Companion · #" + state.page);
        final Holder holder = new Holder();
        final Inventory inventory = Bukkit.createInventory(holder, size,
                Component.text(title, NamedTextColor.DARK_AQUA));
        holder.inventory = inventory;
        state.holder = holder;
        state.inventory = inventory;
        openMenus.put(viewer.getUniqueId(), state);
        render(viewer, state);
        viewer.openInventory(inventory);
    }

    private void render(final Player viewer, final MenuState state) {
        final boolean zh = TextLang.isChinese(LocalizedText.lang(viewer));
        if (state.page == 0) {
            renderOverview(viewer, state, zh);
        } else {
            renderDetail(viewer, state, zh);
        }
    }

    private void renderOverview(final Player viewer, final MenuState state, final boolean zh) {
        final Inventory inv = state.inventory;
        final ItemStack bg = filler(Material.GRAY_STAINED_GLASS_PANE);
        final ItemStack border = filler(Material.BLACK_STAINED_GLASS_PANE);
        for (int i = 0; i < OVERVIEW_SIZE; i++) {
            inv.setItem(i, (i < 9 || i >= 18) ? border : bg);
        }

        final boolean available = manager.container().isAvailable();
        final List<Component> infoLore = new ArrayList<>();
        infoLore.add(line(zh ? "已启用陪玩：" + manager.settings().enabledCount() + " / 3"
                : "Enabled companions: " + manager.settings().enabledCount() + " / 3", NamedTextColor.AQUA));
        if (!available) {
            infoLore.add(line(zh ? "未检测到 BetterStresstestbots，无法生成陪玩。"
                    : "BetterStresstestbots not detected; spawning unavailable.", NamedTextColor.RED));
        }
        infoLore.add(line(zh ? "左键卡片：详细设置 | 右键：快捷开关"
                : "Left-click: details | Right-click: toggle", NamedTextColor.YELLOW));
        infoLore.add(line(zh ? "Shift+左键：升级档位 | Shift+右键：降级档位"
                : "Shift+Left: upgrade tier | Shift+Right: downgrade tier", NamedTextColor.GOLD));
        infoLore.add(line(zh ? "按 ESC 随时关闭菜单。" : "Press ESC anytime to close.", NamedTextColor.DARK_GRAY));
        inv.setItem(OVERVIEW_INFO_SLOT, item(available ? Material.NETHER_STAR : Material.BARRIER,
                zh ? "AI 陪玩总览" : "AI Companion Overview",
                available ? NamedTextColor.GOLD : NamedTextColor.RED, infoLore));

        final boolean speedrun = manager.settings().speedrunMode();
        final ItemStack speedrunBtn = item(speedrun ? Material.LIME_DYE : Material.CLOCK,
                zh ? "速通模式 (Speedrun) · " + (speedrun ? "✔ 开启" : "✘ 关闭")
                        : "Speedrun Mode · " + (speedrun ? "✔ ON" : "✘ OFF"),
                speedrun ? NamedTextColor.GREEN : NamedTextColor.GOLD,
                List.of(
                        line(zh ? "开启后宗师不让利、不推选奶妈位、开局不放水。"
                                : "Grandmasters never yield, never elect Healer, full DPS from R1.", NamedTextColor.GRAY),
                        line(zh ? "最后一波 5s 找不到残怪时直接获得全图视野清怪。"
                                : "Grants full-map straggler vision after 5s unseen on the last wave.", NamedTextColor.GRAY),
                        line(zh ? "左键切换开/关（即时生效）" : "Click to toggle (instant)", NamedTextColor.YELLOW)));
        if (speedrun) {
            addGlint(speedrunBtn);
        }
        inv.setItem(SPEEDRUN_TOGGLE_SLOT, speedrunBtn);

        final boolean showPrefix = manager.settings().showTierPrefix();
        final ItemStack prefixBtn = item(showPrefix ? Material.LIME_DYE : Material.NAME_TAG,
                zh ? "陪玩档位前缀 · " + (showPrefix ? "✔ 开启" : "✘ 关闭")
                        : "Tier Prefix · " + (showPrefix ? "✔ ON" : "✘ OFF"),
                showPrefix ? NamedTextColor.GREEN : NamedTextColor.GRAY,
                List.of(
                        line(zh ? "控制 Tab 列表与头顶名牌是否显示 [宗师]/[精英]/[熟练]/[见习] 前缀。"
                                : "Show [GM]/[Elite]/[Skilled]/[Trainee] prefix in Tab & nametags.", NamedTextColor.GRAY),
                        line(zh ? "左键切换开/关（即时生效）" : "Click to toggle (instant)", NamedTextColor.YELLOW)));
        if (showPrefix) {
            addGlint(prefixBtn);
        }
        inv.setItem(PREFIX_TOGGLE_SLOT, prefixBtn);

        for (int i = 0; i < CARD_SLOTS.length; i++) {
            inv.setItem(CARD_SLOTS[i], cardItem(i + 1, zh));
        }

        inv.setItem(PRESET_ALL_ON_SLOT, item(Material.LIME_DYE,
                zh ? "一键全开（1宗师+1熟练+1见习）" : "Enable All (1 GM + 1 Skilled + 1 Trainee)", NamedTextColor.GREEN,
                List.of(line(zh ? "启用 3 名陪玩：#1 宗师 + #2 熟练 + #3 见习。"
                        : "Enable 3 bots: #1 Grandmaster + #2 Skilled + #3 Trainee.", NamedTextColor.GRAY))));
        inv.setItem(PRESET_SOLO_GRANDMASTER_SLOT, item(Material.DIAMOND,
                zh ? "推荐：1 名宗师陪玩" : "Preset: 1 Grandmaster", NamedTextColor.AQUA,
                List.of(line(zh ? "仅启用 #1 宗师陪玩，关闭 #2/#3。"
                        : "Enable #1 as Grandmaster and disable #2/#3.", NamedTextColor.GRAY))));
        inv.setItem(PRESET_ALL_OFF_SLOT, item(Material.GRAY_DYE,
                zh ? "一键全关（纯单人/真人）" : "Disable All (No Bots)", NamedTextColor.RED,
                List.of(line(zh ? "关闭全部 AI 陪玩。" : "Disable all AI companions.", NamedTextColor.GRAY))));
    }

    private void renderDetail(final Player viewer, final MenuState state, final boolean zh) {
        final Inventory inv = state.inventory;
        final ItemStack bg = filler(Material.GRAY_STAINED_GLASS_PANE);
        final ItemStack sep = filler(Material.BLACK_STAINED_GLASS_PANE);
        for (int i = 0; i < DETAIL_SIZE; i++) {
            inv.setItem(i, (i >= 9 && i <= 17) || i >= 36 ? sep : bg);
        }

        final int slotNumber = state.page;
        final CompanionSlotSettings slot = manager.settings().slot(slotNumber);
        if (slot == null) {
            return;
        }

        inv.setItem(DETAIL_BACK_SLOT, item(Material.ARROW,
                zh ? "返回陪玩总览" : "Back to Overview", NamedTextColor.YELLOW,
                List.of(line(zh ? "返回 3 名陪玩总览页。" : "Return to companion list.", NamedTextColor.GRAY))));

        final ItemStack toggle = item(slot.enabled() ? Material.LIME_DYE : Material.GRAY_DYE,
                zh ? "状态：" + (slot.enabled() ? "已启用" : "已关闭")
                        : "Status: " + (slot.enabled() ? "Enabled" : "Disabled"),
                slot.enabled() ? NamedTextColor.GREEN : NamedTextColor.RED,
                List.of(line(zh ? "点击启用或关闭 #" + slotNumber + " 陪玩。"
                        : "Click to toggle companion #" + slotNumber + ".", NamedTextColor.GRAY)));
        if (slot.enabled()) {
            addGlint(toggle);
        }
        inv.setItem(DETAIL_TOGGLE_SLOT, toggle);

        final CompanionTier[] tiers = CompanionTier.values();
        for (int i = 0; i < tiers.length; i++) {
            final CompanionTier tier = tiers[i];
            final boolean selected = slot.tier() == tier;
            final Material mat = switch (tier) {
                case LOW -> Material.WOODEN_SWORD;
                case MID -> Material.IRON_SWORD;
                case HIGH -> Material.DIAMOND_SWORD;
                case EXTREME -> Material.NETHERITE_SWORD;
            };
            final ItemStack tierStack = item(mat,
                    (selected ? "▶ " : "") + tier.displayName(zh),
                    selected ? NamedTextColor.GREEN : tier.tagColor(),
                    List.of(
                            line(zh ? "瞄准误差：" + tier.aimErrorDegrees() + "° | 爆头率："
                                    + (int) Math.round(tier.headshotBias() * 100) + "%"
                                    : "Aim: " + tier.aimErrorDegrees() + "° | Headshot: "
                                    + (int) Math.round(tier.headshotBias() * 100) + "%",
                                    NamedTextColor.GRAY),
                            line(zh ? "反应延迟：" + tier.reactionDelayMillis() + "ms | 决策："
                                    + tier.decisionIntervalTicks() + "t"
                                    : "Reaction: " + tier.reactionDelayMillis() + "ms | Tick: "
                                    + tier.decisionIntervalTicks() + "t",
                                    NamedTextColor.GRAY),
                            line(tierSummary(tier, zh), NamedTextColor.AQUA),
                            line(selected ? (zh ? "✔ 当前档位" : "✔ Selected")
                                    : (zh ? "点击切换为此档位" : "Click to select"),
                                    selected ? NamedTextColor.GREEN : NamedTextColor.YELLOW)));
            if (selected) {
                addGlint(tierStack);
            }
            inv.setItem(DETAIL_TIER_START + i, tierStack);
        }

        inv.setItem(DETAIL_RESET_SLOT, item(Material.MILK_BUCKET,
                zh ? "恢复档位默认" : "Reset Overrides", NamedTextColor.GOLD,
                List.of(line(zh ? "清除该陪玩的全部单项能力覆盖。" : "Clear all per-ability overrides.", NamedTextColor.GRAY))));

        for (int i = 0; i < COMBAT_ABILITIES.length; i++) {
            inv.setItem(COMBAT_ROW_START + i, abilityItem(slot, COMBAT_ABILITIES[i], zh));
        }
        inv.setItem(COMBAT_ROW_START + 8, item(Material.BOOK,
                zh ? "能力分区说明" : "Ability Groups", NamedTextColor.GOLD,
                List.of(
                        line(zh ? "第 3 行：战斗、身法与后期战术" : "Row 3: Combat, movement & endgame", NamedTextColor.AQUA),
                        line(zh ? "第 4 行：救援、经济、开箱与指令" : "Row 4: Revive, economy, chest & orders", NamedTextColor.GREEN),
                        line(zh ? "发光绿染料 = 已开启 | 专属图标 = 已关闭"
                                : "Glowing lime dye = ON | Icon = OFF", NamedTextColor.GRAY))));
        for (int i = 0; i < TEAM_ECON_ABILITIES.length; i++) {
            inv.setItem(TEAM_ECON_ROW_START + i, abilityItem(slot, TEAM_ECON_ABILITIES[i], zh));
        }

        // Bottom direct slot switcher (#1, #2, #3)
        for (int i = 0; i < DETAIL_SWITCH_SLOTS.length; i++) {
            final int target = i + 1;
            final boolean current = target == slotNumber;
            final CompanionSlotSettings targetSettings = manager.settings().slot(target);
            final ItemStack sw = item(current ? Material.PLAYER_HEAD : Material.PAPER,
                    (current ? "▶ " : "") + "#" + target + " " + targetSettings.name(),
                    current ? NamedTextColor.GREEN : NamedTextColor.AQUA,
                    List.of(
                            line(zh ? "状态：" + (targetSettings.enabled() ? "启用" : "关闭")
                                    + " | 档位：" + targetSettings.tier().displayName(true)
                                    : "Status: " + (targetSettings.enabled() ? "ON" : "OFF")
                                    + " | Tier: " + targetSettings.tier().displayName(false), NamedTextColor.GRAY),
                            line(current ? (zh ? "正在编辑" : "Editing") : (zh ? "点击切换编辑" : "Click to switch"),
                                    current ? NamedTextColor.GREEN : NamedTextColor.YELLOW)));
            if (current) {
                addGlint(sw);
            }
            inv.setItem(DETAIL_SWITCH_SLOTS[i], sw);
        }
    }

    private ItemStack cardItem(final int slotNumber, final boolean zh) {
        final CompanionSlotSettings slot = manager.settings().slot(slotNumber);
        final Material material = slot.enabled() ? Material.PLAYER_HEAD : Material.GRAY_CONCRETE;
        final List<Component> lore = List.of(
                line(zh ? "状态：" + (slot.enabled() ? "启用" : "关闭")
                        : "Status: " + (slot.enabled() ? "Enabled" : "Disabled"),
                        slot.enabled() ? NamedTextColor.GREEN : NamedTextColor.RED),
                line(zh ? "档位：" + slot.tier().displayName(true)
                        : "Tier: " + slot.tier().displayName(false), NamedTextColor.GOLD),
                line(zh ? "生效能力：" + slot.effectiveAbilities().size() + "/" + CompanionAbility.values().length
                        : "Active abilities: " + slot.effectiveAbilities().size() + "/" + CompanionAbility.values().length,
                        NamedTextColor.GRAY),
                Component.empty(),
                line(zh ? "左键：详细设置 | 右键：开关"
                        : "Left: details | Right: toggle", NamedTextColor.YELLOW),
                line(zh ? "Shift+左键：升级档位 | Shift+右键：降级档位"
                        : "Shift+Left: upgrade tier | Shift+Right: downgrade tier", NamedTextColor.AQUA));
        final ItemStack stack = item(material, "#" + slotNumber + " " + slot.name(),
                slot.enabled() ? NamedTextColor.GREEN : NamedTextColor.GRAY, lore);
        if (slot.enabled()) {
            addGlint(stack);
        }
        return stack;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onClick(final InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        final MenuState state = openMenus.get(player.getUniqueId());
        final Inventory top = event.getView().getTopInventory();
        final boolean holderMatches = state != null
                && top.getHolder() instanceof Holder topHolder
                && topHolder == state.holder;
        if (state == null || !holderMatches) {
            return;
        }
        event.setCancelled(true);
        if (event.getClickedInventory() == null
                || !state.inventory.equals(event.getClickedInventory())) {
            return;
        }
        final GameView view = state.view;
        if (view == null || !view.active()) {
            player.closeInventory();
            return;
        }
        final int slot = event.getRawSlot();
        final boolean editable = view.phase() == GamePhase.COUNTDOWN;

        if (state.page == 0) {
            for (int i = 0; i < CARD_SLOTS.length; i++) {
                if (slot != CARD_SLOTS[i]) {
                    continue;
                }
                final int slotNumber = i + 1;
                if (event.isShiftClick()) {
                    if (!ensureEditable(player, editable)) {
                        return;
                    }
                    final CompanionSlotSettings s = manager.settings().slot(slotNumber);
                    final CompanionTier[] tiers = CompanionTier.values();
                    final int delta = event.isRightClick() ? (tiers.length - 1) : 1;
                    s.setTier(tiers[(s.tier().ordinal() + delta) % tiers.length]);
                    manager.syncSlot(slotNumber);
                    player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.55f,
                            event.isRightClick() ? 1.1f : 1.35f);
                    render(player, state);
                    return;
                }
                if (event.isRightClick()) {
                    if (!ensureEditable(player, editable)) {
                        return;
                    }
                    final CompanionSlotSettings s = manager.settings().slot(slotNumber);
                    manager.setSlotEnabled(slotNumber, !s.enabled(), player);
                    player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.55f, 1.3f);
                    render(player, state);
                    return;
                }
                state.page = slotNumber;
                player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.2f);
                openPage(player, state);
                return;
            }
            if (slot == SPEEDRUN_TOGGLE_SLOT) {
                manager.settings().setSpeedrunMode(!manager.settings().speedrunMode());
                manager.syncSpeedrunMode();
                player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.55f, 1.35f);
                render(player, state);
                return;
            }
            if (slot == PREFIX_TOGGLE_SLOT) {
                manager.settings().setShowTierPrefix(!manager.settings().showTierPrefix());
                manager.syncAllCompanionPrefixes();
                player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.55f, 1.3f);
                render(player, state);
                return;
            }
            if (slot == PRESET_ALL_ON_SLOT || slot == PRESET_SOLO_GRANDMASTER_SLOT || slot == PRESET_ALL_OFF_SLOT) {
                if (!ensureEditable(player, editable)) {
                    return;
                }
                if (slot == PRESET_ALL_ON_SLOT) {
                    final CompanionTier[] trioPreset = {
                            CompanionTier.EXTREME, CompanionTier.MID, CompanionTier.LOW
                    };
                    for (int s = 1; s <= 3; s++) {
                        manager.settings().slot(s).setTier(trioPreset[s - 1]);
                        manager.settings().slot(s).resetOverrides();
                        manager.setSlotEnabled(s, true, player);
                    }
                } else if (slot == PRESET_SOLO_GRANDMASTER_SLOT) {
                    manager.settings().slot(1).setTier(CompanionTier.EXTREME);
                    manager.settings().slot(1).resetOverrides();
                    manager.setSlotEnabled(1, true, player);
                    manager.setSlotEnabled(2, false, player);
                    manager.setSlotEnabled(3, false, player);
                } else {
                    for (int s = 1; s <= 3; s++) {
                        manager.setSlotEnabled(s, false, player);
                    }
                }
                player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.6f, 1.35f);
                render(player, state);
            }
            return;
        }

        // Detail page navigation (always allowed even if read-only)
        if (slot == DETAIL_BACK_SLOT) {
            state.page = 0;
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.15f);
            openPage(player, state);
            return;
        }
        for (int i = 0; i < DETAIL_SWITCH_SLOTS.length; i++) {
            if (slot == DETAIL_SWITCH_SLOTS[i] && state.page != i + 1) {
                state.page = i + 1;
                player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.2f);
                openPage(player, state);
                return;
            }
        }

        if (!ensureEditable(player, editable)) {
            return;
        }
        final int slotNumber = state.page;
        final CompanionSlotSettings settings = manager.settings().slot(slotNumber);
        if (slot == DETAIL_TOGGLE_SLOT) {
            manager.setSlotEnabled(slotNumber, !settings.enabled(), player);
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.55f, 1.3f);
            render(player, state);
            return;
        }
        if (slot >= DETAIL_TIER_START && slot < DETAIL_TIER_START + CompanionTier.values().length) {
            settings.setTier(CompanionTier.values()[slot - DETAIL_TIER_START]);
            manager.syncSlot(slotNumber);
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.55f, 1.35f);
            render(player, state);
            return;
        }
        final CompanionAbility clickedAbility = abilityAtDetailSlot(slot);
        if (clickedAbility != null) {
            if (event.isRightClick()) {
                settings.setOverride(clickedAbility, AbilityOverride.AUTO);
            } else {
                final boolean effective = settings.effective(clickedAbility);
                settings.setOverride(clickedAbility, effective ? AbilityOverride.OFF : AbilityOverride.ON);
            }
            manager.syncSlot(slotNumber);
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.3f);
            render(player, state);
            return;
        }
        if (slot == DETAIL_RESET_SLOT) {
            settings.resetOverrides();
            manager.syncSlot(slotNumber);
            player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.55f, 1.2f);
            render(player, state);
        }
    }

    private static boolean ensureEditable(final Player player, final boolean editable) {
        if (editable) {
            return true;
        }
        player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.55f, 1.0f);
        player.sendMessage(Component.text(TextLang.pick(LocalizedText.lang(player),
                "Companion settings are locked once the round starts.",
                "回合开始后陪玩设置已锁定。"), NamedTextColor.RED));
        return false;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDrag(final InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player player
                && openMenus.containsKey(player.getUniqueId())
                && openMenus.get(player.getUniqueId()).holder
                == event.getView().getTopInventory().getHolder()) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onClose(final InventoryCloseEvent event) {
        if (event.getPlayer() instanceof Player player) {
            final MenuState state = openMenus.get(player.getUniqueId());
            if (state != null && event.getInventory().getHolder() == state.holder) {
                openMenus.remove(player.getUniqueId());
            }
        }
    }

    private static CompanionAbility abilityAtDetailSlot(final int slot) {
        if (slot >= COMBAT_ROW_START && slot < COMBAT_ROW_START + COMBAT_ABILITIES.length) {
            return COMBAT_ABILITIES[slot - COMBAT_ROW_START];
        }
        if (slot >= TEAM_ECON_ROW_START && slot < TEAM_ECON_ROW_START + TEAM_ECON_ABILITIES.length) {
            return TEAM_ECON_ABILITIES[slot - TEAM_ECON_ROW_START];
        }
        return null;
    }

    private static ItemStack abilityItem(final CompanionSlotSettings slot,
                                         final CompanionAbility ability, final boolean zh) {
        final AbilityOverride override = slot.override(ability);
        final boolean effective = slot.effective(ability);
        final boolean tierDefault = slot.tierDefaults().contains(ability);
        final String statusTag = effective
                ? (zh ? "✔ 开启" : "✔ ON")
                : (zh ? "✘ 关闭" : "✘ OFF");
        final String modeTag = switch (override) {
            case AUTO -> zh ? "跟随档位" : "Tier default";
            case ON -> zh ? "手动强制开启" : "Forced ON";
            case OFF -> zh ? "手动强制关闭" : "Forced OFF";
        };
        final ItemStack stack = item(effective ? Material.LIME_DYE : abilityIcon(ability),
                ability.displayName(zh) + " · " + statusTag,
                effective ? NamedTextColor.GREEN : NamedTextColor.DARK_GRAY,
                List.of(
                        line(abilityDesc(ability, zh), NamedTextColor.GRAY),
                        line(zh ? "当前状态：" + statusTag + " (" + modeTag + ")"
                                : "Status: " + statusTag + " (" + modeTag + ")",
                                effective ? NamedTextColor.GREEN : NamedTextColor.RED),
                        line(zh ? "档位默认：" + (tierDefault ? "开启" : "关闭")
                                : "Tier default: " + (tierDefault ? "ON" : "OFF"),
                                NamedTextColor.DARK_GRAY),
                        line(zh ? "左键切换开/关 | 右键恢复档位默认"
                                : "Left: toggle | Right: reset to tier",
                                NamedTextColor.YELLOW)));
        if (effective) {
            addGlint(stack);
        }
        return stack;
    }

    private static Material abilityIcon(final CompanionAbility ability) {
        return switch (ability) {
            case SHOOT -> Material.BOW;
            case HEADSHOT -> Material.TARGET;
            case AUTO_RELOAD -> Material.ARROW;
            case WEAPON_SWITCH -> Material.CROSSBOW;
            case COMBAT_SKILLS -> Material.BLAZE_ROD;
            case DODGE -> Material.FEATHER;
            case KNIFE_BLOCK -> Material.IRON_SWORD;
            case LATE_GAME -> Material.NETHER_STAR;
            case REVIVE -> Material.GOLDEN_APPLE;
            case REPAIR_WINDOWS -> Material.OAK_SLAB;
            case OPEN_DOORS -> Material.IRON_DOOR;
            case AUTO_REFILL -> Material.GUNPOWDER;
            case PICKUP_POWERUPS -> Material.SUNFLOWER;
            case ECONOMY -> Material.GOLD_INGOT;
            case LUCKY_CHEST -> Material.CHEST;
            case FOLLOW_OWNER -> Material.LEAD;
            case FOLLOW_ORDERS -> Material.WRITABLE_BOOK;
        };
    }

    private static String abilityDesc(final CompanionAbility ability, final boolean zh) {
        return switch (ability) {
            case SHOOT -> zh ? "感知视野内怪物并自动开火。" : "Acquire targets in FOV and fire.";
            case HEADSHOT -> zh ? "优先瞄准头部以触发爆头加成。" : "Aim for headshots when possible.";
            case AUTO_RELOAD -> zh ? "弹匣打空时自动后台换弹。" : "Reload empty guns automatically.";
            case WEAPON_SWITCH -> zh ? "多枪冷却无缝切换输出。" : "Swap between ready firearms.";
            case COMBAT_SKILLS -> zh ? "智能释放治疗术或电击棒。" : "Cast Heal or Lightning Rod smartly.";
            case DODGE -> zh ? "侧闪弹道、避怪走位与突围。" : "Dodge projectiles and kite mobs.";
            case KNIFE_BLOCK -> zh ? "举铁剑格挡近战与远程攻击。" : "Guard incoming hits with knife.";
            case LATE_GAME -> zh ? "R40+ 亭子防守与灭世者三点位。" : "R40+ booth defense & World Ender spots.";
            case REVIVE -> zh ? "救援倒地队友（宗师支持脱手救）。" : "Revive downed teammates.";
            case REPAIR_WINDOWS -> zh ? "安全空闲时潜行修补破损窗户。" : "Sneak-repair broken windows safely.";
            case OPEN_DOORS -> zh ? "金币充足时自动开启区域大门。" : "Open area doors when affordable.";
            case AUTO_REFILL -> zh ? "主力枪低弹药时自动去补弹机。" : "Refill low-ammo main guns.";
            case PICKUP_POWERUPS -> zh ? "记忆并拾取场上掉落的道具。" : "Remember and pick up power-ups.";
            case ECONOMY -> zh ? "按阶段买护甲、Perk 与升级武器。" : "Buy armor, perks, and upgrades.";
            case LUCKY_CHEST -> zh ? "抽幸运箱与购物狂潮连抽。" : "Roll Lucky Chest & Shopping Spree.";
            case FOLLOW_OWNER -> zh ? "距离过远或 @follow 时跟随队长。" : "Follow leader when toggled or far.";
            case FOLLOW_ORDERS -> zh ? "响应 @here / @camp / @s1 / @stop。" : "Obey @here/@camp/@s1/@stop orders.";
        };
    }

    private static String tierSummary(final CompanionTier tier, final boolean zh) {
        return switch (tier) {
            case LOW -> zh ? "萌新跟风：爱喷火枪、讨厌电击枪、不会突围"
                    : "Trainee: loves Flamethrower, hates Zapper, no breakout";
            case MID -> zh ? "休闲玩家：基础避怪、听宗师喊 eco、休闲买装"
                    : "Skilled: basic kite, obeys GM eco callouts, casual shop";
            case HIGH -> zh ? "老玩家：高爆头、懂 Eco/巨人点、亭子铁栅栏居中守点"
                    : "Elite: high HS, knows eco/giants, center-bars booth hold";
            case EXTREME -> zh ? "WR 宗师：亭子/灭世者3点/狂潮分工/报点/脱手救"
                    : "Grandmaster: full WR booth/WE/Spree/callouts/revive";
        };
    }

    private static ItemStack filler(final Material material) {
        final ItemStack stack = new ItemStack(material);
        hideTooltip(stack);
        return stack;
    }

    /** Sets {@code minecraft:tooltip_display{hide_tooltip:true}} so empty filler slots show no hover box. */
    static void hideTooltip(final ItemStack stack) {
        if (stack == null) {
            return;
        }
        try {
            stack.setData(io.papermc.paper.datacomponent.DataComponentTypes.TOOLTIP_DISPLAY,
                    io.papermc.paper.datacomponent.item.TooltipDisplay.tooltipDisplay()
                            .hideTooltip(true)
                            .build());
        } catch (final Throwable ignored) {
        }
    }

    private static Component line(final String text, final NamedTextColor color) {
        return Component.text(text, color).decoration(TextDecoration.ITALIC, false);
    }

    private static final java.lang.reflect.Method TOOLTIP_SPLIT_LINES = findTooltipSplitLinesMethod();

    private static java.lang.reflect.Method findTooltipSplitLinesMethod() {
        try {
            return io.papermc.paper.datacomponent.item.TooltipDisplay.Builder.class
                    .getMethod("splitLines", boolean.class);
        } catch (final Throwable ignored) {
            return null;
        }
    }

    /** Sets {@code minecraft:tooltip_display{split_lines:false}} on Paper 26.4.1+ to prevent ugly mid-line tooltip wrapping. */
    static void disableTooltipLineWrap(final ItemStack stack) {
        if (stack == null || TOOLTIP_SPLIT_LINES == null) {
            return;
        }
        try {
            final io.papermc.paper.datacomponent.item.TooltipDisplay existing =
                    stack.getData(io.papermc.paper.datacomponent.DataComponentTypes.TOOLTIP_DISPLAY);
            final io.papermc.paper.datacomponent.item.TooltipDisplay.Builder builder =
                    io.papermc.paper.datacomponent.item.TooltipDisplay.tooltipDisplay();
            if (existing != null) {
                builder.hideTooltip(existing.hideTooltip());
                builder.hiddenComponents(existing.hiddenComponents());
            }
            TOOLTIP_SPLIT_LINES.invoke(builder, Boolean.FALSE);
            stack.setData(io.papermc.paper.datacomponent.DataComponentTypes.TOOLTIP_DISPLAY, builder.build());
        } catch (final Throwable ignored) {
        }
    }

    private static void addGlint(final ItemStack stack) {
        final ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.setEnchantmentGlintOverride(Boolean.TRUE);
            stack.setItemMeta(meta);
        }
        disableTooltipLineWrap(stack);
    }

    private static ItemStack item(final Material material, final String name,
                                  final NamedTextColor color, final List<Component> lore) {
        final ItemStack stack = new ItemStack(material);
        final ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(Component.text(name, color).decoration(TextDecoration.ITALIC, false));
            if (lore != null && !lore.isEmpty()) {
                meta.lore(lore);
            }
            meta.addItemFlags(ItemFlag.values());
            stack.setItemMeta(meta);
        }
        disableTooltipLineWrap(stack);
        return stack;
    }
}
