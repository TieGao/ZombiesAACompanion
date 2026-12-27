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
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 45-slot companion menu. All companion settings live in this plugin; the main
 * plugin only opens this menu from the game-settings GUI.
 */
public final class CompanionMenu implements CompanionMenuProvider, Listener {
    private static final int SIZE = 45;
    private static final int[] CARD_SLOTS = {11, 13, 15};
    private static final int TOGGLE_SLOT = 10;
    private static final int TIER_START = 11;
    private static final int ABILITY_START = 18;
    private static final int RESET_SLOT = 35;
    private static final int BACK_SLOT = 40;
    private static final int CLOSE_SLOT = 44;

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
        private final Inventory inventory;
        private final Holder holder;
        private int page; // 0 = list, 1..3 = detail slot
        private GameView view;

        private MenuState(final Inventory inventory, final Holder holder) {
            this.inventory = inventory;
            this.holder = holder;
        }
    }

    @Override
    public boolean isAvailable() {
        // The menu must remain openable even when the container is absent so
        // administrators can see the explicit "not detected" state.
        return manager.settings().enabled();
    }

    @Override
    public void open(final Player viewer, final GameView view) {
        if (view == null || !view.active()) {
            return;
        }
        final Holder holder = new Holder();
        final Inventory inventory = Bukkit.createInventory(holder, SIZE,
                Component.text(TextLang.pick(LocalizedText.lang(viewer),
                        "AI Companions", "AI 陪玩"), NamedTextColor.DARK_AQUA));
        holder.inventory = inventory;
        final MenuState state = new MenuState(inventory, holder);
        state.view = view;
        openMenus.put(viewer.getUniqueId(), state);
        render(viewer, view, state);
        viewer.openInventory(inventory);
        Bukkit.getLogger().info("[companion-menu] opened for " + viewer.getName()
                + " page=0 slots=" + SIZE);
    }

    private void render(final Player viewer, final GameView view, final MenuState state) {
        final String lang = LocalizedText.lang(viewer);
        final boolean zh = TextLang.isChinese(lang);
        final Inventory inventory = state.inventory;
        for (int slot = 0; slot < SIZE; slot++) {
            inventory.setItem(slot, filler());
        }
        if (state.page == 0) {
            if (!manager.container().isAvailable()) {
                inventory.setItem(31, item(Material.BARRIER,
                        zh ? "未检测到 Better StressBots" : "Better StressBots not detected",
                        List.of(line(zh ? "安装并启用 BetterStresstestbots 后才能生成陪玩。"
                                        : "Install and enable BetterStresstestbots to spawn companions.",
                                NamedTextColor.RED))));
            }
            for (int i = 0; i < CARD_SLOTS.length; i++) {
                inventory.setItem(CARD_SLOTS[i], cardItem(viewer, i + 1));
            }
            inventory.setItem(BACK_SLOT, item(Material.ARROW, zh ? "关闭" : "Close",
                    List.of(line(zh ? "回到游戏设置。" : "Return to game settings.", NamedTextColor.GRAY))));
            inventory.setItem(CLOSE_SLOT, item(Material.BARRIER, zh ? "关闭" : "Close",
                    List.of(line(zh ? "关闭菜单。" : "Close this menu.", NamedTextColor.GRAY))));
            return;
        }
        final int slotNumber = state.page;
        final CompanionSlotSettings slot = manager.settings().slot(slotNumber);
        if (slot == null) {
            return;
        }
        inventory.setItem(TOGGLE_SLOT, item(slot.enabled() ? Material.LIME_DYE : Material.GRAY_DYE,
                zh ? "启用 / 关闭" : "Enable / Disable",
                List.of(
                        line(zh ? "当前：" + (slot.enabled() ? "启用" : "关闭")
                                : "Current: " + (slot.enabled() ? "enabled" : "disabled"),
                                slot.enabled() ? NamedTextColor.GREEN : NamedTextColor.GRAY),
                        line(zh ? "左键切换；准备阶段生效。" : "Left-click to toggle; applies during preparation.",
                                NamedTextColor.DARK_GRAY))));
        for (int i = 0; i < CompanionTier.values().length; i++) {
            final CompanionTier tier = CompanionTier.values()[i];
            final boolean selected = slot.tier() == tier;
            inventory.setItem(TIER_START + i, item(selected ? Material.LIME_STAINED_GLASS_PANE
                            : Material.GRAY_STAINED_GLASS_PANE,
                    tier.displayName(zh),
                    List.of(
                            line(zh ? "瞄准误差：" + tier.aimErrorDegrees() + "°  反应：" + tier.reactionDelayMillis() + "ms"
                                    : "Aim error: " + tier.aimErrorDegrees() + "°  reaction: " + tier.reactionDelayMillis() + "ms",
                                    NamedTextColor.GRAY),
                            line(zh ? "默认能力：" + tier.defaultAbilities().size() + "/17"
                                    : "Default abilities: " + tier.defaultAbilities().size() + "/17",
                                    NamedTextColor.DARK_GRAY),
                            line(selected ? (zh ? "当前档位" : "Selected") : (zh ? "点击选择" : "Click to select"),
                                    selected ? NamedTextColor.GREEN : NamedTextColor.YELLOW))));
        }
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
            inventory.setItem(ABILITY_START + i, item(material, ability.displayName(zh),
                    List.of(
                            line(zh ? "档位默认：" + (slot.tierDefaults().contains(ability) ? "会" : "不会")
                                    : "Tier default: " + (slot.tierDefaults().contains(ability) ? "yes" : "no"),
                                    NamedTextColor.GRAY),
                            line(zh ? "当前有效：" + (effective ? "会" : "不会")
                                    : "Effective: " + (effective ? "on" : "off"),
                                    effective ? NamedTextColor.GREEN : NamedTextColor.RED),
                            line(zh ? "覆盖：" + override.displayName(true)
                                    : "Override: " + override.displayName(false), NamedTextColor.YELLOW),
                            line(zh ? "左键切换开/关，右键恢复自动。" : "Left-click toggles on/off; right-click resets to auto.",
                                    NamedTextColor.DARK_GRAY))));
        }
        inventory.setItem(RESET_SLOT, item(Material.BARRIER, zh ? "恢复档位默认" : "Reset to tier defaults",
                List.of(line(zh ? "清除这个陪玩的全部单项覆盖。" : "Clear all overrides for this companion.",
                        NamedTextColor.GRAY))));
        inventory.setItem(BACK_SLOT, item(Material.ARROW, zh ? "返回" : "Back",
                List.of(line(zh ? "返回陪玩列表。" : "Back to the companion list.", NamedTextColor.GRAY))));
        inventory.setItem(CLOSE_SLOT, item(Material.BARRIER, zh ? "关闭" : "Close",
                List.of(line(zh ? "关闭菜单。" : "Close this menu.", NamedTextColor.GRAY))));
    }

    private ItemStack cardItem(final Player viewer, final int slotNumber) {
        final boolean zh = TextLang.isChinese(LocalizedText.lang(viewer));
        final CompanionSlotSettings slot = manager.settings().slot(slotNumber);
        final Material material = slot.enabled() ? Material.PLAYER_HEAD : Material.SKELETON_SKULL;
        final List<Component> lore = new ArrayList<>();
        lore.add(line(zh ? "状态：" + (slot.enabled() ? "启用" : "关闭")
                : "Status: " + (slot.enabled() ? "enabled" : "disabled"),
                slot.enabled() ? NamedTextColor.GREEN : NamedTextColor.GRAY));
        lore.add(line(zh ? "档位：" + slot.tier().displayName(true)
                : "Tier: " + slot.tier().displayName(false), NamedTextColor.YELLOW));
        lore.add(line(zh ? "能力：" + slot.effectiveAbilities().size() + "/17"
                : "Abilities: " + slot.effectiveAbilities().size() + "/17", NamedTextColor.GRAY));
        lore.add(line(zh ? "点击查看与调整。" : "Click to configure.", NamedTextColor.DARK_GRAY));
        return item(material, "#" + slotNumber + " " + slot.name(), lore);
    }

    private static ItemStack filler() {
        return item(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
    }

    private static Component line(final String text, final NamedTextColor color) {
        return Component.text(text, color).decoration(TextDecoration.ITALIC, false);
    }

    private static ItemStack item(final Material material, final String name,
                                  final List<Component> lore) {
        final ItemStack stack = new ItemStack(material);
        final ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(Component.text(name, NamedTextColor.AQUA)
                    .decoration(TextDecoration.ITALIC, false));
            meta.lore(lore);
            stack.setItemMeta(meta);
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
            if (state != null) {
                Bukkit.getLogger().info("[companion-menu] ignored click for " + player.getName()
                        + " slot=" + event.getRawSlot() + " holderMismatch");
            }
            return;
        }
        Bukkit.getLogger().info("[companion-menu] click " + player.getName()
                + " slot=" + event.getRawSlot() + " page=" + state.page);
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
        if (state.page == 0) {
            for (int i = 0; i < CARD_SLOTS.length; i++) {
                if (slot == CARD_SLOTS[i]) {
                    state.page = i + 1;
                    render(player, view, state);
                    return;
                }
            }
            if (slot == BACK_SLOT || slot == CLOSE_SLOT) {
                player.closeInventory();
            }
            return;
        }
        if (view.phase() != GamePhase.COUNTDOWN) {
            player.sendMessage(Component.text(TextLang.pick(LocalizedText.lang(player),
                    "Companion settings are locked once the round starts.",
                    "回合开始后陪玩设置已锁定。"), NamedTextColor.RED));
            return;
        }
        final int slotNumber = state.page;
        final CompanionSlotSettings settings = manager.settings().slot(slotNumber);
        if (slot == TOGGLE_SLOT) {
            manager.setSlotEnabled(slotNumber, !settings.enabled(), player);
            render(player, view, state);
            return;
        }
        if (slot >= TIER_START && slot < TIER_START + CompanionTier.values().length) {
            settings.setTier(CompanionTier.values()[slot - TIER_START]);
            manager.syncSlot(slotNumber);
            render(player, view, state);
            return;
        }
        if (slot >= ABILITY_START && slot < ABILITY_START + CompanionAbility.values().length) {
            final CompanionAbility ability = CompanionAbility.values()[slot - ABILITY_START];
            if (event.isRightClick()) {
                settings.setOverride(ability, AbilityOverride.AUTO);
            } else {
                final boolean effective = settings.effective(ability);
                settings.setOverride(ability, effective ? AbilityOverride.OFF : AbilityOverride.ON);
            }
            manager.syncSlot(slotNumber);
            render(player, view, state);
            return;
        }
        if (slot == RESET_SLOT) {
            settings.resetOverrides();
            manager.syncSlot(slotNumber);
            render(player, view, state);
            return;
        }
        if (slot == BACK_SLOT) {
            state.page = 0;
            render(player, view, state);
            return;
        }
        if (slot == CLOSE_SLOT) {
            player.closeInventory();
        }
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
}
