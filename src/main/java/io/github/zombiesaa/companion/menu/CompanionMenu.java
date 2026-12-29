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
    private static final int[] CARD_SLOTS = {11, 13, 15};
    private static final int PRESET_ALL_ON_SLOT = 21;
    private static final int PRESET_SOLO_GRANDMASTER_SLOT = 22;
    private static final int PRESET_ALL_OFF_SLOT = 23;

    // Detail slots (45)
    private static final int DETAIL_BACK_SLOT = 0;
    private static final int DETAIL_TOGGLE_SLOT = 2;
    private static final int DETAIL_TIER_START = 4; // 4, 5, 6, 7
    private static final int DETAIL_RESET_SLOT = 8;
    private static final int DETAIL_ABILITY_START = 18; // 18..34 (17 abilities)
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
        infoLore.add(line(zh ? "左键卡片：详细配置 | 右键：快捷开关 | Shift+左键：切档位"
                : "Left-click: details | Right-click: toggle | Shift+Left: cycle tier", NamedTextColor.YELLOW));
        infoLore.add(line(zh ? "按 ESC 随时关闭菜单。" : "Press ESC anytime to close.", NamedTextColor.DARK_GRAY));
        inv.setItem(OVERVIEW_INFO_SLOT, item(available ? Material.NETHER_STAR : Material.BARRIER,
                zh ? "AI 陪玩总览" : "AI Companion Overview",
                available ? NamedTextColor.GOLD : NamedTextColor.RED, infoLore));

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
                    selected ? NamedTextColor.GREEN : NamedTextColor.AQUA,
                    List.of(
                            line(zh ? "瞄准误差：" + tier.aimErrorDegrees() + "° | 反应：" + tier.reactionDelayMillis() + "ms"
                                    : "Aim: " + tier.aimErrorDegrees() + "° | Reaction: " + tier.reactionDelayMillis() + "ms",
                                    NamedTextColor.GRAY),
                            line(zh ? "默认能力：" + tier.defaultAbilities().size() + "/" + CompanionAbility.values().length
                                    : "Default abilities: " + tier.defaultAbilities().size() + "/" + CompanionAbility.values().length,
                                    NamedTextColor.DARK_GRAY),
                            line(selected ? (zh ? "当前档位" : "Selected") : (zh ? "点击选择" : "Click to select"),
                                    selected ? NamedTextColor.GREEN : NamedTextColor.YELLOW)));
            if (selected) {
                addGlint(tierStack);
            }
            inv.setItem(DETAIL_TIER_START + i, tierStack);
        }

        inv.setItem(DETAIL_RESET_SLOT, item(Material.MILK_BUCKET,
                zh ? "恢复档位默认" : "Reset Overrides", NamedTextColor.GOLD,
                List.of(line(zh ? "清除该陪玩的全部单项能力覆盖。" : "Clear all per-ability overrides.", NamedTextColor.GRAY))));

        final CompanionAbility[] abilities = CompanionAbility.values();
        for (int i = 0; i < abilities.length; i++) {
            final CompanionAbility ability = abilities[i];
            final AbilityOverride override = slot.override(ability);
            final boolean effective = slot.effective(ability);
            final Material material = switch (override) {
                case ON -> Material.LIME_DYE;
                case OFF -> Material.RED_DYE;
                case AUTO -> effective ? Material.LIGHT_BLUE_DYE : Material.GRAY_DYE;
            };
            inv.setItem(DETAIL_ABILITY_START + i, item(material, ability.displayName(zh),
                    effective ? NamedTextColor.GREEN : NamedTextColor.GRAY,
                    List.of(
                            line(zh ? "档位默认：" + (slot.tierDefaults().contains(ability) ? "开启" : "关闭")
                                    : "Tier default: " + (slot.tierDefaults().contains(ability) ? "ON" : "OFF"),
                                    NamedTextColor.GRAY),
                            line(zh ? "当前生效：" + (effective ? "开启" : "关闭") + " (" + override.displayName(true) + ")"
                                    : "Effective: " + (effective ? "ON" : "OFF") + " (" + override.displayName(false) + ")",
                                    effective ? NamedTextColor.GREEN : NamedTextColor.RED),
                            line(zh ? "左键切换开/关 | 右键恢复自动" : "Left-click: on/off | Right-click: auto",
                                    NamedTextColor.YELLOW))));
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
                line(zh ? "左键：详细设置 | 右键：开关 | Shift+左键：切档位"
                        : "Left: details | Right: toggle | Shift+Left: cycle tier", NamedTextColor.YELLOW));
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
                if (event.isShiftClick()) {
                    if (!ensureEditable(player, editable)) {
                        return;
                    }
                    final CompanionSlotSettings s = manager.settings().slot(slotNumber);
                    final CompanionTier[] tiers = CompanionTier.values();
                    s.setTier(tiers[(s.tier().ordinal() + 1) % tiers.length]);
                    manager.syncSlot(slotNumber);
                    player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.55f, 1.35f);
                    render(player, state);
                    return;
                }
                state.page = slotNumber;
                player.playSound(player.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.2f);
                openPage(player, state);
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
        if (slot >= DETAIL_ABILITY_START && slot < DETAIL_ABILITY_START + CompanionAbility.values().length) {
            final CompanionAbility ability = CompanionAbility.values()[slot - DETAIL_ABILITY_START];
            if (event.isRightClick()) {
                settings.setOverride(ability, AbilityOverride.AUTO);
            } else {
                final boolean effective = settings.effective(ability);
                settings.setOverride(ability, effective ? AbilityOverride.OFF : AbilityOverride.ON);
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

    private static ItemStack filler(final Material material) {
        return item(material, " ", NamedTextColor.GRAY, List.of());
    }

    private static Component line(final String text, final NamedTextColor color) {
        return Component.text(text, color).decoration(TextDecoration.ITALIC, false);
    }

    private static void addGlint(final ItemStack stack) {
        final ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.setEnchantmentGlintOverride(Boolean.TRUE);
            stack.setItemMeta(meta);
        }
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
        return stack;
    }
}
