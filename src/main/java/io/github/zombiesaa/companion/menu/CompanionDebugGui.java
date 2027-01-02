package io.github.zombiesaa.companion.menu;

import io.github.zombiesaa.bootstrap.ZombiesAAPlugin;
import io.github.zombiesaa.command.QuickMenuPages;
import io.github.zombiesaa.companion.CompanionManager;
import io.github.zombiesaa.companion.brain.ServerPlayerInput;
import io.github.zombiesaa.companion.session.CompanionHandle;
import io.github.zombiesaa.components.SkillItemFactory;
import io.github.zombiesaa.core.content.ArmorTier;
import io.github.zombiesaa.core.content.PerkType;
import io.github.zombiesaa.core.content.PowerUpType;
import io.github.zombiesaa.core.content.SkillType;
import io.github.zombiesaa.core.content.UltimatePerkRules;
import io.github.zombiesaa.core.content.WeaponFamily;
import io.github.zombiesaa.core.content.WeaponType;
import io.github.zombiesaa.core.map.MapRules;
import io.github.zombiesaa.core.session.GamePhase;
import io.github.zombiesaa.core.session.GamePlayer;
import io.github.zombiesaa.core.session.GameSession;
import io.github.zombiesaa.core.session.HotbarLayout;
import io.github.zombiesaa.core.session.TextNames;
import io.github.zombiesaa.core.session.WeaponSlotRules;
import io.github.zombiesaa.core.session.WeaponState;
import io.github.zombiesaa.hud.HotbarPlaceholders;
import io.github.zombiesaa.i18n.LocalizedText;
import io.github.zombiesaa.i18n.TextLang;
import io.github.zombiesaa.runtime.GameManager;
import io.github.zombiesaa.weapon.WeaponItemFactory;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Extended 6-row (54-slot) ZombiesAA Companion Debug GUI ({@code /zc gui <target>} / {@code /zcgui <target>}).
 *
 * <ul>
 *   <li>Checks {@code zombies.admin} on the <b>viewer</b> (never on the bot) and opens the GUI for the viewer.</li>
 *   <li>Rows 1–5 mirror the ZombiesAA {@code /zgui} panel (Weapons, Perks, Power-ups, Armor, Skills, Utility).</li>
 *   <li><b>Row 6 (slots 45–53)</b> is a live mirror of the target bot's hotbar (slots 0–8):
 *       admins can drag/drop weapons or skills from the catalog (or their own inventory) directly onto
 *       any Row 6 slot to update the bot's loadout in real time, rearrange slots, or right-click to clear.</li>
 * </ul>
 */
public final class CompanionDebugGui implements Listener {
    private static final int MENU_SIZE = 54;
    private static final int TARGET_INFO_SLOT = 0;
    private static final int CATEGORY_TAB_START = 1;
    private static final int PAGE_INFO_SLOT = 8;
    private static final int CONTENT_START = 9;
    private static final int PAGE_SIZE = QuickMenuPages.PAGE_SIZE; // 27 (slots 9..35)
    private static final int PREVIOUS_PAGE_SLOT = 36;
    private static final int REFILL_SLOT = 37;
    private static final int CLEAR_PERKS_SLOT = 39;
    private static final int CLOSE_SLOT = 40;
    private static final int NEXT_PAGE_SLOT = 44;
    private static final int HOTBAR_ROW_START = 45; // slots 45..53 -> bot hotbar 0..8
    private static final String ADMIN_PERMISSION = "zombies.admin";

    private static final List<WeaponType> WEAPON_ORDER = weaponDisplayOrder();
    private static final QuickMenuPages PAGES = new QuickMenuPages(
            WEAPON_ORDER.size(),
            PerkType.values().length,
            PowerUpType.values().length,
            ArmorTier.values().length,
            SkillType.values().length,
            UtilityAction.values().length,
            3); // RNG & Luck page: personal Luck +/-/reset, RNG overview

    private final CompanionManager manager;
    private final GameManager game;
    private final WeaponItemFactory weaponItems;
    private final SkillItemFactory skillItems;
    private final Map<UUID, SessionState> openMenus = new HashMap<>();

    public CompanionDebugGui(final CompanionManager manager, final ZombiesAAPlugin zombiesAA) {
        this.manager = manager;
        this.game = zombiesAA.getGameManager();
        // Use ZombiesAAPlugin as PDC owner so created weapon/skill items match ZombiesAA's exact NamespacedKeys!
        this.weaponItems = new WeaponItemFactory(zombiesAA);
        this.skillItems = new SkillItemFactory(zombiesAA);
    }

    private static List<WeaponType> weaponDisplayOrder() {
        final List<WeaponType> ordered = new ArrayList<>();
        for (final WeaponFamily family : WeaponFamily.values()) {
            ordered.addAll(family.getForms());
        }
        return List.copyOf(ordered);
    }

    // ------------------------------------------------------------------
    // Command entry (/zc gui [target] and /zcgui [target])
    // ------------------------------------------------------------------

    public boolean open(final CommandSender sender, final String targetArg) {
        if (!(sender instanceof Player viewer)) {
            send(sender, NamedTextColor.RED,
                    "Only players can open the Companion Debug GUI.",
                    "只有玩家可以打开陪玩调试面板。");
            return true;
        }
        if (!viewer.hasPermission(ADMIN_PERMISSION)) {
            sendf(viewer, NamedTextColor.RED,
                    "Requires the {0} permission.", "需要 {0} 权限。", ADMIN_PERMISSION);
            return true;
        }
        final GameSession session = game.currentSession();
        if (session == null || session.getPhase() != GamePhase.RUNNING) {
            send(viewer, NamedTextColor.RED,
                    "There is no running game. Start one first.",
                    "当前没有进行中的对局，请先开始游戏。");
            return true;
        }
        final Player target = resolveTarget(targetArg, session);
        if (target == null) {
            send(viewer, NamedTextColor.RED,
                    "Target companion/player not found in the running game. Usage: /zcgui <1|2|3|name>",
                    "未在对局中找到目标陪玩/玩家。用法：/zcgui <1|2|3|名称>");
            return true;
        }
        final GamePlayer targetGp = session.getPlayer(target.getUniqueId());
        if (targetGp == null) {
            sendf(viewer, NamedTextColor.RED,
                    "{0} is not in the current game.", "{0} 不在当前对局中。", target.getName());
            return true;
        }
        final String lang = LocalizedText.lang(viewer);
        final Component title = Component.text(
                TextLang.pick(lang, "Companion Debug - ", "陪玩调试面板 - ") + target.getName(),
                NamedTextColor.DARK_PURPLE);
        final Inventory inv = Bukkit.createInventory(null, MENU_SIZE, title);
        final SessionState state = new SessionState(inv, target.getUniqueId(), 0);
        render(state, target, targetGp, lang);
        openMenus.put(viewer.getUniqueId(), state);
        viewer.openInventory(inv);
        return true;
    }

    public List<String> tabCompleteTargets(final String prefix) {
        final String lower = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        final List<String> out = new ArrayList<>();
        for (final CompanionHandle h : manager.activeHandles()) {
            final String slotStr = String.valueOf(h.slot());
            if (slotStr.startsWith(lower)) {
                out.add(slotStr);
            }
            final Player bot = Bukkit.getPlayer(h.uuid());
            if (bot != null && bot.getName().toLowerCase(Locale.ROOT).startsWith(lower)) {
                out.add(bot.getName());
            }
        }
        final GameSession session = game.currentSession();
        if (session != null) {
            for (final Player p : Bukkit.getOnlinePlayers()) {
                if (session.getPlayer(p.getUniqueId()) != null
                        && p.getName().toLowerCase(Locale.ROOT).startsWith(lower)
                        && !out.contains(p.getName())) {
                    out.add(p.getName());
                }
            }
        }
        return out;
    }

    private Player resolveTarget(final String arg, final GameSession session) {
        if (arg == null || arg.isBlank()) {
            for (final CompanionHandle h : manager.activeHandles()) {
                final Player bot = Bukkit.getPlayer(h.uuid());
                if (bot != null && bot.isOnline() && session.getPlayer(bot.getUniqueId()) != null) {
                    return bot;
                }
            }
            return null;
        }
        final String trimmed = arg.trim();
        // Match slot 1..3
        if (trimmed.length() == 1 && trimmed.charAt(0) >= '1' && trimmed.charAt(0) <= '3') {
            final int slot = trimmed.charAt(0) - '0';
            for (final CompanionHandle h : manager.activeHandles()) {
                if (h.slot() == slot) {
                    final Player bot = Bukkit.getPlayer(h.uuid());
                    if (bot != null && bot.isOnline()) {
                        return bot;
                    }
                }
            }
        }
        // Match exact online player/bot name
        final Player exact = Bukkit.getPlayerExact(trimmed);
        if (exact != null && exact.isOnline() && session.getPlayer(exact.getUniqueId()) != null) {
            return exact;
        }
        // Case-insensitive match against active companions and session players
        final String lower = trimmed.toLowerCase(Locale.ROOT);
        for (final CompanionHandle h : manager.activeHandles()) {
            final Player bot = Bukkit.getPlayer(h.uuid());
            if (bot != null && bot.isOnline() && bot.getName().toLowerCase(Locale.ROOT).startsWith(lower)) {
                return bot;
            }
        }
        for (final Player p : Bukkit.getOnlinePlayers()) {
            if (session.getPlayer(p.getUniqueId()) != null
                    && p.getName().toLowerCase(Locale.ROOT).startsWith(lower)) {
                return p;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------
    // Inventory interaction (click & drag into Row 6)
    // ------------------------------------------------------------------

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryClick(final InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player viewer)) {
            return;
        }
        final SessionState state = openMenus.get(viewer.getUniqueId());
        if (state == null || !state.inventory.equals(event.getView().getTopInventory())) {
            return;
        }
        final GameSession session = game.currentSession();
        final Player target = Bukkit.getPlayer(state.targetUuid);
        final GamePlayer targetGp = (session != null && session.getPhase() == GamePhase.RUNNING && target != null)
                ? session.getPlayer(target.getUniqueId()) : null;
        if (target == null || !target.isOnline() || targetGp == null || !viewer.hasPermission(ADMIN_PERMISSION)) {
            event.setCancelled(true);
            clearCatalogCursor(viewer, state);
            viewer.closeInventory();
            return;
        }

        final int rawSlot = event.getRawSlot();
        final String viewerLang = LocalizedText.lang(viewer);

        // Clicked outside the inventory: discard catalog cursor safely
        if (rawSlot < 0) {
            if (state.cursorFromCatalog) {
                event.setCancelled(true);
                clearCatalogCursor(viewer, state);
            }
            return;
        }

        // Clicked in the viewer's own bottom inventory
        if (rawSlot >= MENU_SIZE) {
            // Never let a catalog copy be dropped into the admin's own inventory!
            if (state.cursorFromCatalog) {
                event.setCancelled(true);
                clearCatalogCursor(viewer, state);
                viewer.playSound(viewer.getLocation(), Sound.UI_BUTTON_CLICK, 0.45f, 0.8f);
                return;
            }
            // Shift-click from admin's own inventory -> equip weapon/skill directly onto target bot!
            if (event.isShiftClick()) {
                event.setCancelled(true);
                final ItemStack clicked = event.getCurrentItem();
                if (clicked != null && !clicked.getType().isAir()) {
                    applyItemToTargetAuto(viewer, target, targetGp, clicked);
                    render(state, target, targetGp, viewerLang);
                    game.refreshHud();
                }
                return;
            }
            // Allow normal pickup/placement in admin's own inventory so they can drag items to Row 6!
            event.setCancelled(false);
            return;
        }

        // Clicked inside the 54-slot top menu
        event.setCancelled(true);

        // Row 6 (slots 45..53): Live mirror of target bot's hotbar (slots 0..8)!
        if (rawSlot >= HOTBAR_ROW_START && rawSlot < MENU_SIZE) {
            handleHotbarRowClick(viewer, target, targetGp, state, rawSlot - HOTBAR_ROW_START,
                    event.isLeftClick(), event.isRightClick(), event.isShiftClick());
            if (openMenus.get(viewer.getUniqueId()) == state) {
                render(state, target, targetGp, viewerLang);
            }
            game.refreshHud();
            return;
        }

        // Rows 1–5 (slots 0..44): Debug panel controls & catalog
        if (rawSlot == CLOSE_SLOT) {
            clearCatalogCursor(viewer, state);
            viewer.closeInventory();
            return;
        }
        handlePanelClick(viewer, target, targetGp, state, rawSlot,
                event.isLeftClick(), event.isRightClick(), event.isShiftClick());
        if (openMenus.get(viewer.getUniqueId()) == state) {
            render(state, target, targetGp, viewerLang);
        }
        game.refreshHud();
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryDrag(final InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player viewer)) {
            return;
        }
        final SessionState state = openMenus.get(viewer.getUniqueId());
        if (state == null || !state.inventory.equals(event.getView().getTopInventory())) {
            return;
        }
        // Check if any dragged slot hits the top inventory
        boolean touchesTop = false;
        int firstHotbarSlot = -1;
        for (final int rawSlot : event.getRawSlots()) {
            if (rawSlot < MENU_SIZE) {
                touchesTop = true;
                if (rawSlot >= HOTBAR_ROW_START && firstHotbarSlot < 0) {
                    firstHotbarSlot = rawSlot - HOTBAR_ROW_START;
                }
            }
        }
        if (!touchesTop) {
            if (state.cursorFromCatalog) {
                event.setCancelled(true);
            }
            return;
        }
        event.setCancelled(true);
        if (firstHotbarSlot < 0) {
            return;
        }
        final GameSession session = game.currentSession();
        final Player target = Bukkit.getPlayer(state.targetUuid);
        final GamePlayer targetGp = (session != null && session.getPhase() == GamePhase.RUNNING && target != null)
                ? session.getPlayer(target.getUniqueId()) : null;
        if (target == null || !target.isOnline() || targetGp == null) {
            return;
        }
        final ItemStack dragged = event.getOldCursor();
        if (dragged == null || dragged.getType().isAir()) {
            return;
        }
        // Place dragged item into the target bot's hotbar slot!
        placeItemIntoTargetHotbarSlot(viewer, target, targetGp, firstHotbarSlot, dragged);
        if (state.cursorFromCatalog) {
            // Clear cursor next tick (Bukkit overwrites cursor after cancelled drag if set synchronously)
            Bukkit.getScheduler().runTask(manager.plugin(), () -> clearCatalogCursor(viewer, state));
        }
        render(state, target, targetGp, LocalizedText.lang(viewer));
        game.refreshHud();
    }

    @EventHandler
    public void onInventoryClose(final InventoryCloseEvent event) {
        if (event.getPlayer() instanceof Player viewer) {
            final SessionState state = openMenus.get(viewer.getUniqueId());
            if (state != null && state.inventory.equals(event.getInventory())) {
                clearCatalogCursor(viewer, state);
                openMenus.remove(viewer.getUniqueId(), state);
            }
        }
    }

    @EventHandler
    public void onPlayerQuit(final PlayerQuitEvent event) {
        final SessionState state = openMenus.remove(event.getPlayer().getUniqueId());
        if (state != null) {
            clearCatalogCursor(event.getPlayer(), state);
        }
    }

    // ------------------------------------------------------------------
    // Row 6 (Target Hotbar) manipulation
    // ------------------------------------------------------------------

    private void handleHotbarRowClick(final Player viewer, final Player target, final GamePlayer targetGp,
                                      final SessionState state, final int hotbarSlot,
                                      final boolean left, final boolean right, final boolean shift) {
        // Slots 6..8 (Row 6 last 3 slots) are the target's 3 Perk slots!
        // Left-click: upgrade +1 tier | Right-click: downgrade -1 tier | Shift+Right-click: clear perk
        if (hotbarSlot >= 6 && hotbarSlot <= 8) {
            final List<PerkType> ownedPerks = new ArrayList<>(targetGp.getPerks());
            final int perkIdx = hotbarSlot - 6;
            if (perkIdx >= ownedPerks.size()) {
                return;
            }
            final PerkType perk = ownedPerks.get(perkIdx);
            if (shift && right) {
                removePerk(viewer, target, targetGp, perk);
            } else if (right) {
                downgradePerk(viewer, target, targetGp, perk);
            } else if (left) {
                grantPerk(viewer, target, targetGp, perk);
            }
            return;
        }

        final ItemStack cursor = viewer.getItemOnCursor();
        final boolean hasCursor = cursor != null && !cursor.getType().isAir();

        // 1. Holding an item on cursor -> drop into target's hotbar slot!
        if (hasCursor) {
            placeItemIntoTargetHotbarSlot(viewer, target, targetGp, hotbarSlot, cursor);
            if (state.cursorFromCatalog) {
                clearCatalogCursor(viewer, state);
            }
            return;
        }

        // 2. Empty cursor + Right-click (or Shift-click) -> clear that bot hotbar slot
        if (right || shift) {
            clearTargetHotbarSlot(viewer, target, targetGp, hotbarSlot);
            return;
        }

        // 3. Empty cursor + Left-click -> pick up bot's hotbar item onto cursor to drag/rearrange
        if (left) {
            final ItemStack existing = target.getInventory().getItem(hotbarSlot);
            final WeaponType existingWeapon = weaponItems.weaponOf(existing);
            final SkillType existingSkill = skillItems.skillOf(existing);
            if (existing == null || existing.getType().isAir()
                    || (existingWeapon == null && existingSkill == null
                    && existing.getType() == Material.GRAY_DYE)) {
                return; // Don't pick up empty placeholder dye
            }
            viewer.setItemOnCursor(existing.clone());
            state.cursorFromCatalog = true;
            clearTargetHotbarSlotSilent(target, targetGp, hotbarSlot);
            viewer.playSound(viewer.getLocation(), Sound.UI_BUTTON_CLICK, 0.55f, 1.15f);
        }
    }

    private void placeItemIntoTargetHotbarSlot(final Player viewer, final Player target,
                                               final GamePlayer targetGp, final int hotbarSlot,
                                               final ItemStack rawItem) {
        final String targetLang = LocalizedText.lang(target);
        final String viewerLang = LocalizedText.lang(viewer);
        final WeaponType weapon = weaponItems.weaponOf(rawItem);
        if (weapon != null) {
            target.getInventory().setItem(hotbarSlot, weaponItems.create(weapon, targetLang));
            final WeaponState ws = targetGp.getWeapon(weapon);
            if (ws != null && !weapon.isMelee()) {
                ws.refill();
            }
            ServerPlayerInput.syncEquipment(target);
            viewer.playSound(viewer.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.55f, 1.45f);
            toast(viewer, NamedTextColor.GREEN,
                    target.getName() + " slot " + (hotbarSlot + 1) + " -> "
                            + TextNames.weapon(weapon, TextLang.EN),
                    target.getName() + " 第 " + (hotbarSlot + 1) + " 格 → "
                            + TextNames.weapon(weapon, viewerLang));
            return;
        }
        final SkillType skill = skillItems.skillOf(rawItem);
        if (skill != null) {
            targetGp.setSkill(skill);
            target.getInventory().setItem(HotbarLayout.SKILL_SLOT, skillItems.create(skill, targetLang));
            ServerPlayerInput.syncEquipment(target);
            viewer.playSound(viewer.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.55f, 1.45f);
            toast(viewer, NamedTextColor.AQUA,
                    target.getName() + " skill -> " + TextNames.skill(skill, TextLang.EN) + " (slot 5)",
                    target.getName() + " 技能 → " + TextNames.skill(skill, viewerLang) + "（第 5 格）");
            return;
        }
        // Arbitrary item from admin inventory
        target.getInventory().setItem(hotbarSlot, rawItem.clone());
        ServerPlayerInput.syncEquipment(target);
        viewer.playSound(viewer.getLocation(), Sound.UI_BUTTON_CLICK, 0.6f, 1.25f);
        toast(viewer, NamedTextColor.GREEN,
                "Updated " + target.getName() + " hotbar slot " + (hotbarSlot + 1) + ".",
                "已更新 " + target.getName() + " 快捷栏第 " + (hotbarSlot + 1) + " 格。");
    }

    private void applyItemToTargetAuto(final Player viewer, final Player target,
                                       final GamePlayer targetGp, final ItemStack item) {
        final WeaponType weapon = weaponItems.weaponOf(item);
        if (weapon != null) {
            giveWeaponAuto(viewer, target, targetGp, weapon);
            return;
        }
        final SkillType skill = skillItems.skillOf(item);
        if (skill != null) {
            equipSkill(viewer, target, targetGp, skill);
        }
    }

    private void clearTargetHotbarSlot(final Player viewer, final Player target,
                                       final GamePlayer targetGp, final int hotbarSlot) {
        clearTargetHotbarSlotSilent(target, targetGp, hotbarSlot);
        viewer.playSound(viewer.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.55f, 0.65f);
        toast(viewer, NamedTextColor.YELLOW,
                "Cleared " + target.getName() + " hotbar slot " + (hotbarSlot + 1) + ".",
                "已清空 " + target.getName() + " 快捷栏第 " + (hotbarSlot + 1) + " 格。");
    }

    private void clearTargetHotbarSlotSilent(final Player target, final GamePlayer targetGp, final int hotbarSlot) {
        final String targetLang = LocalizedText.lang(target);
        if (hotbarSlot == HotbarLayout.SKILL_SLOT) {
            targetGp.setSkill(null);
            target.getInventory().setItem(hotbarSlot, HotbarPlaceholders.skillSlot(targetLang));
        } else if (hotbarSlot >= HotbarLayout.FIRST_GUN_SLOT && hotbarSlot < HotbarLayout.FIRST_GUN_SLOT + 3) {
            target.getInventory().setItem(hotbarSlot, HotbarPlaceholders.gunSlot(hotbarSlot, targetLang));
        } else {
            target.getInventory().setItem(hotbarSlot, null);
        }
        ServerPlayerInput.syncEquipment(target);
    }

    private void clearCatalogCursor(final Player viewer, final SessionState state) {
        if (state.cursorFromCatalog) {
            viewer.setItemOnCursor(null);
            state.cursorFromCatalog = false;
        }
    }

    // ------------------------------------------------------------------
    // Rows 1–5 panel actions
    // ------------------------------------------------------------------

    private void handlePanelClick(final Player viewer, final Player target, final GamePlayer targetGp,
                                  final SessionState state, final int slot,
                                  final boolean left, final boolean right, final boolean shift) {
        // Clicking anywhere in rows 1..5 while holding a catalog item clears the cursor cleanly
        if (state.cursorFromCatalog && slot != PREVIOUS_PAGE_SLOT && slot != NEXT_PAGE_SLOT) {
            clearCatalogCursor(viewer, state);
            if (slot >= CONTENT_START && slot < CONTENT_START + PAGE_SIZE) {
                viewer.playSound(viewer.getLocation(), Sound.UI_BUTTON_CLICK, 0.45f, 0.85f);
                return;
            }
        }
        if (slot == PREVIOUS_PAGE_SLOT && left) {
            final int prev = PAGES.previous(state.page);
            if (prev != state.page) {
                state.page = prev;
                viewer.playSound(viewer.getLocation(), Sound.UI_BUTTON_CLICK, 0.55f, 0.95f);
            }
            return;
        }
        if (slot == NEXT_PAGE_SLOT && left) {
            final int next = PAGES.next(state.page);
            if (next != state.page) {
                state.page = next;
                viewer.playSound(viewer.getLocation(), Sound.UI_BUTTON_CLICK, 0.55f, 1.2f);
            }
            return;
        }
        if (slot >= CATEGORY_TAB_START && slot < CATEGORY_TAB_START + QuickMenuPages.Category.values().length && left) {
            final QuickMenuPages.Category cat = QuickMenuPages.Category.values()[slot - CATEGORY_TAB_START];
            state.page = PAGES.firstPage(cat);
            viewer.playSound(viewer.getLocation(), Sound.UI_BUTTON_CLICK, 0.55f, 1.2f);
            return;
        }
        if (slot == REFILL_SLOT && left) {
            refillFirearms(viewer, target, targetGp);
            return;
        }
        if (slot == CLEAR_PERKS_SLOT && left) {
            clearPerks(viewer, target, targetGp);
            return;
        }
        if (slot < CONTENT_START || slot >= CONTENT_START + PAGE_SIZE) {
            return;
        }
        final QuickMenuPages.Category category = PAGES.categoryAt(state.page);
        final int index = PAGES.itemOffset(state.page) + (slot - CONTENT_START);
        if (index >= PAGES.itemCount(category)) {
            return;
        }
        switch (category) {
            case WEAPONS -> {
                final WeaponType type = WEAPON_ORDER.get(index);
                if (shift || right) {
                    giveWeaponAuto(viewer, target, targetGp, type);
                } else if (left) {
                    // Pick up onto cursor so admin can drag & drop directly into Row 6!
                    viewer.setItemOnCursor(weaponItems.create(type, LocalizedText.lang(viewer)));
                    state.cursorFromCatalog = true;
                    viewer.playSound(viewer.getLocation(), Sound.UI_BUTTON_CLICK, 0.55f, 1.3f);
                }
            }
            case SKILLS -> {
                final SkillType skill = SkillType.values()[index];
                if (shift || right) {
                    equipSkill(viewer, target, targetGp, skill);
                } else if (left) {
                    viewer.setItemOnCursor(skillItems.create(skill, LocalizedText.lang(viewer)));
                    state.cursorFromCatalog = true;
                    viewer.playSound(viewer.getLocation(), Sound.UI_BUTTON_CLICK, 0.55f, 1.3f);
                }
            }
            case PERKS -> {
                final PerkType perk = PerkType.values()[index];
                if (shift && right) {
                    removePerk(viewer, target, targetGp, perk);
                } else if (right) {
                    downgradePerk(viewer, target, targetGp, perk);
                } else if (left) {
                    grantPerk(viewer, target, targetGp, perk);
                }
            }
            case POWER_UPS -> {
                if (left) {
                    applyPowerUp(viewer, target, PowerUpType.values()[index]);
                }
            }
            case ARMOR -> {
                final ArmorTier tier = ArmorTier.values()[index];
                if (left) {
                    setArmor(viewer, target, targetGp, tier);
                } else if (right) {
                    clearArmor(viewer, target, targetGp);
                }
            }
            case UTILITY -> {
                if (left) {
                    handleUtility(viewer, target, targetGp, UtilityAction.values()[index]);
                }
            }
            case RNG -> handleRngLuck(viewer, target, targetGp, index, left, right, shift);
        }
    }

    private void giveWeaponAuto(final Player viewer, final Player target,
                                final GamePlayer targetGp, final WeaponType type) {
        final int slot = findWeaponSlot(target, targetGp, type);
        placeItemIntoTargetHotbarSlot(viewer, target, targetGp, slot,
                weaponItems.create(type, LocalizedText.lang(target)));
    }

    private int findWeaponSlot(final Player target, final GamePlayer targetGp, final WeaponType type) {
        if (type.isMelee()) {
            return HotbarLayout.MELEE_SLOT;
        }
        final MapRules mapRules = game.currentMapRules();
        final boolean hasExtraWeapon = targetGp != null && targetGp.hasPerk(PerkType.EXTRA_WEAPON);
        final int gunSlotCount = HotbarLayout.gunSlotCount(mapRules, hasExtraWeapon);
        final List<WeaponType> gunSlots = new ArrayList<>(gunSlotCount);
        for (int s = HotbarLayout.FIRST_GUN_SLOT; s < HotbarLayout.FIRST_GUN_SLOT + gunSlotCount; s++) {
            final WeaponType existing = weaponItems.weaponOf(target.getInventory().getItem(s));
            gunSlots.add(existing != null && existing.isFirearm() ? existing : null);
        }
        final int chosen = WeaponSlotRules.chooseGunSlot(gunSlots,
                target.getInventory().getHeldItemSlot(), mapRules, hasExtraWeapon);
        return chosen >= 0 ? chosen : HotbarLayout.FIRST_GUN_SLOT;
    }

    private void equipSkill(final Player viewer, final Player target,
                            final GamePlayer targetGp, final SkillType skill) {
        final String targetLang = LocalizedText.lang(target);
        final String viewerLang = LocalizedText.lang(viewer);
        targetGp.setSkill(skill);
        target.getInventory().setItem(HotbarLayout.SKILL_SLOT, skillItems.create(skill, targetLang));
        ServerPlayerInput.syncEquipment(target);
        viewer.playSound(viewer.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.55f, 1.45f);
        toast(viewer, NamedTextColor.AQUA,
                target.getName() + " skill -> " + TextNames.skill(skill, TextLang.EN),
                target.getName() + " 技能 → " + TextNames.skill(skill, viewerLang));
    }

    private void grantPerk(final Player viewer, final Player target,
                           final GamePlayer targetGp, final PerkType perk) {
        final String lang = LocalizedText.lang(viewer);
        if (targetGp.hasPerk(perk)) {
            if (perk.isTiered() && targetGp.getPerkTier(perk) < perk.maxTier()) {
                targetGp.grantPerk(perk);
                game.syncPerkEffects(target, targetGp);
                viewer.playSound(viewer.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.65f, 1.5f);
                toast(viewer, NamedTextColor.GREEN,
                        target.getName() + " " + TextNames.perk(perk, TextLang.EN) + " tier "
                                + targetGp.getPerkTier(perk) + "/" + perk.maxTier(),
                        target.getName() + " " + TextNames.perk(perk, lang) + " 第 "
                                + targetGp.getPerkTier(perk) + "/" + perk.maxTier() + " 阶");
                return;
            }
            viewer.playSound(viewer.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.55f, 1.0f);
            return;
        }
        if (!targetGp.hasPerkSlotFor(perk)) {
            viewer.playSound(viewer.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.55f, 1.0f);
            toast(viewer, NamedTextColor.YELLOW,
                    target.getName() + " already has 3 perks (right-click a perk to remove one first).",
                    target.getName() + " 已有 3 个增益（先右键移除一个再添加）。");
            return;
        }
        if (targetGp.grantPerk(perk)) {
            game.syncPerkEffects(target, targetGp);
            viewer.playSound(viewer.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.65f, 1.5f);
            toast(viewer, NamedTextColor.GREEN,
                    target.getName() + " + " + TextNames.perk(perk, TextLang.EN),
                    target.getName() + " 已获得 " + TextNames.perk(perk, lang));
        }
    }

    private void downgradePerk(final Player viewer, final Player target,
                               final GamePlayer targetGp, final PerkType perk) {
        final String lang = LocalizedText.lang(viewer);
        if (!targetGp.hasPerk(perk)) {
            return;
        }
        final int oldTier = targetGp.getPerkTier(perk);
        if (!perk.isTiered() || oldTier <= 1) {
            removePerk(viewer, target, targetGp, perk);
            return;
        }
        targetGp.removePerk(perk);
        for (int t = 0; t < oldTier - 1; t++) {
            targetGp.grantPerk(perk);
        }
        game.syncPerkEffects(target, targetGp);
        viewer.playSound(viewer.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.65f, 0.85f);
        toast(viewer, NamedTextColor.YELLOW,
                target.getName() + " " + TextNames.perk(perk, TextLang.EN) + " tier "
                        + targetGp.getPerkTier(perk) + "/" + perk.maxTier(),
                target.getName() + " " + TextNames.perk(perk, lang) + " 降至第 "
                        + targetGp.getPerkTier(perk) + "/" + perk.maxTier() + " 阶");
    }

    private void removePerk(final Player viewer, final Player target,
                            final GamePlayer targetGp, final PerkType perk) {
        final String lang = LocalizedText.lang(viewer);
        if (!targetGp.removePerk(perk)) {
            return;
        }
        game.syncPerkEffects(target, targetGp);
        viewer.playSound(viewer.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.65f, 0.65f);
        toast(viewer, NamedTextColor.YELLOW,
                target.getName() + " removed " + TextNames.perk(perk, TextLang.EN),
                target.getName() + " 已移除 " + TextNames.perk(perk, lang));
    }

    private void clearPerks(final Player viewer, final Player target, final GamePlayer targetGp) {
        if (!targetGp.clearPerks()) {
            viewer.playSound(viewer.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.55f, 1.0f);
            return;
        }
        game.syncPerkEffects(target, targetGp);
        viewer.playSound(viewer.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.65f, 0.55f);
        toast(viewer, NamedTextColor.YELLOW,
                "Cleared all perks for " + target.getName() + ".",
                "已清除 " + target.getName() + " 的全部增益。");
    }

    private void refillFirearms(final Player viewer, final Player target, final GamePlayer targetGp) {
        int refilled = 0;
        for (final WeaponState ws : targetGp.getOwnedWeaponStates()) {
            if (!ws.getType().isMelee()) {
                ws.refill();
                refilled++;
            }
        }
        viewer.playSound(viewer.getLocation(), Sound.ITEM_CROSSBOW_LOADING_END, 0.75f, 1.3f);
        toast(viewer, NamedTextColor.GREEN,
                "Refilled " + refilled + " firearms for " + target.getName() + ".",
                "已为 " + target.getName() + " 补满 " + refilled + " 把枪械弹药。");
    }

    private void setArmor(final Player viewer, final Player target,
                          final GamePlayer targetGp, final ArmorTier tier) {
        final String lang = LocalizedText.lang(viewer);
        targetGp.setArmorTier(tier);
        game.m4Runtime().applyArmor(target, targetGp);
        ServerPlayerInput.syncEquipment(target);
        viewer.playSound(viewer.getLocation(), Sound.ITEM_ARMOR_EQUIP_DIAMOND, 0.75f, 1.0f);
        toast(viewer, NamedTextColor.GREEN,
                target.getName() + " armor -> " + TextNames.armor(tier, TextLang.EN),
                target.getName() + " 护甲 → " + TextNames.armor(tier, lang));
    }

    private void clearArmor(final Player viewer, final Player target, final GamePlayer targetGp) {
        targetGp.setArmorTier(null);
        target.getInventory().setHelmet(null);
        target.getInventory().setChestplate(null);
        target.getInventory().setLeggings(null);
        target.getInventory().setBoots(null);
        ServerPlayerInput.syncEquipment(target);
        viewer.playSound(viewer.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.65f, 0.6f);
        toast(viewer, NamedTextColor.YELLOW,
                "Cleared armor for " + target.getName() + ".",
                "已清除 " + target.getName() + " 的护甲。");
    }

    private void applyPowerUp(final Player viewer, final Player target, final PowerUpType type) {
        final String lang = LocalizedText.lang(viewer);
        final boolean applied = game.m4Runtime().applyPowerUp(target, type, "companion debug panel");
        toast(viewer, applied ? NamedTextColor.GREEN : NamedTextColor.YELLOW,
                (applied ? "Applied " : "Failed ") + TextNames.powerUp(type, TextLang.EN),
                (applied ? "已施加道具：" : "无法施加道具：") + TextNames.powerUp(type, lang));
    }

    private void handleUtility(final Player viewer, final Player target,
                               final GamePlayer targetGp, final UtilityAction action) {
        final CompanionHandle handle = findHandle(target.getUniqueId());
        switch (action) {
            case REFILL -> refillFirearms(viewer, target, targetGp);
            case CLEAR_PERKS -> clearPerks(viewer, target, targetGp);
            case CLEAR_ARMOR -> clearArmor(viewer, target, targetGp);
            case CLEAR_SKILL -> clearTargetHotbarSlot(viewer, target, targetGp, HotbarLayout.SKILL_SLOT);
            case ADD_GOLD_1K -> {
                targetGp.addGold(1_000L);
                viewer.playSound(viewer.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.65f, 1.3f);
                toast(viewer, NamedTextColor.GOLD,
                        target.getName() + " +1,000 G (now " + targetGp.getGold() + ")",
                        target.getName() + " +1,000 金币（当前 " + targetGp.getGold() + "）");
            }
            case ADD_GOLD_10K -> {
                targetGp.addGold(10_000L);
                viewer.playSound(viewer.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.65f, 1.5f);
                toast(viewer, NamedTextColor.GOLD,
                        target.getName() + " +10,000 G (now " + targetGp.getGold() + ")",
                        target.getName() + " +10,000 金币（当前 " + targetGp.getGold() + "）");
            }
            case INFINITE_AMMO -> {
                final boolean on = !targetGp.isInfiniteAmmoMode();
                targetGp.setInfiniteAmmoMode(on);
                if (on) {
                    refillFirearms(viewer, target, targetGp);
                }
                viewer.playSound(viewer.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.65f, on ? 1.5f : 0.6f);
            }
            case FIREARM_NO_CD -> {
                final boolean on = !targetGp.isFirearmNoCooldownMode();
                targetGp.setFirearmNoCooldownMode(on);
                viewer.playSound(viewer.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.65f, on ? 1.5f : 0.6f);
            }
            case SKILL_NO_CD -> {
                final boolean on = !targetGp.isSkillNoCooldownMode();
                targetGp.setSkillNoCooldownMode(on);
                viewer.playSound(viewer.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.65f, on ? 1.5f : 0.6f);
            }
            case TOGGLE_HEALER -> {
                if (handle != null) {
                    final boolean next = !handle.isSupportHealer();
                    handle.setSupportHealer(next);
                    viewer.playSound(viewer.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.65f, next ? 1.4f : 0.8f);
                    toast(viewer, NamedTextColor.AQUA,
                            target.getName() + " role -> " + (next ? "Support Healer" : "DPS"),
                            target.getName() + " 定位 → " + (next ? "奶妈位" : "输出位"));
                }
            }
            case RESET_DESIRE -> {
                if (handle != null) {
                    handle.adjustChestDesire(80 - handle.chestDesire());
                    viewer.playSound(viewer.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.65f, 1.4f);
                    toast(viewer, NamedTextColor.GREEN,
                            target.getName() + " chest desire reset to 80/100.",
                            target.getName() + " 开箱意愿已重置为 80/100。");
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // Rendering (Rows 1–5 + Row 6 live target hotbar mirror)
    // ------------------------------------------------------------------

    private void render(final SessionState state, final Player target,
                        final GamePlayer targetGp, final String lang) {
        final Inventory menu = state.inventory;
        state.page = PAGES.clamp(state.page);
        final int page = state.page;
        final boolean zh = TextLang.isChinese(lang);

        // Fill Rows 1..5 with filler glass (hide_tooltip = true)
        final ItemStack fillerPane = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
        CompanionMenu.hideTooltip(fillerPane);
        for (int slot = 0; slot < HOTBAR_ROW_START; slot++) {
            menu.setItem(slot, fillerPane.clone());
        }

        // Row 1: Target info + Category tabs + Page info
        menu.setItem(TARGET_INFO_SLOT, targetInfoItem(target, targetGp, zh));
        final QuickMenuPages.Category current = PAGES.categoryAt(page);
        for (final QuickMenuPages.Category cat : QuickMenuPages.Category.values()) {
            menu.setItem(CATEGORY_TAB_START + cat.ordinal(), categoryTabItem(cat, cat == current, zh));
        }
        menu.setItem(PAGE_INFO_SLOT, pageInfoItem(page, targetGp, zh));

        // Rows 2..4: Content items
        final int start = PAGES.itemOffset(page);
        final int end = Math.min(PAGES.itemCount(current), start + PAGE_SIZE);
        for (int i = start; i < end; i++) {
            menu.setItem(CONTENT_START + (i - start), contentItem(current, i, target, targetGp, lang, zh));
        }

        // Row 5: Controls
        menu.setItem(PREVIOUS_PAGE_SLOT, pageArrowItem(false, PAGES.hasPrevious(page), zh));
        menu.setItem(REFILL_SLOT, menuItem(Material.CROSSBOW,
                Component.text(zh ? "补满目标弹药" : "Refill Target Ammo", NamedTextColor.GREEN),
                List.of(Component.text(zh ? "左键：补满目标全部枪械弹药" : "Left-click: refill all firearms", NamedTextColor.GRAY))));
        menu.setItem(CLEAR_PERKS_SLOT, menuItem(Material.MILK_BUCKET,
                Component.text(zh ? "清空目标增益" : "Clear Target Perks", NamedTextColor.YELLOW),
                List.of(Component.text(zh ? "左键：移除目标全部 Perk" : "Left-click: remove all perks", NamedTextColor.GRAY))));
        menu.setItem(CLOSE_SLOT, menuItem(Material.BARRIER,
                Component.text(zh ? "关闭面板" : "Close", NamedTextColor.RED), List.of()));
        menu.setItem(NEXT_PAGE_SLOT, pageArrowItem(true, PAGES.hasNext(page), zh));

        // Row 6 (slots 45..53): Live mirror of target's hotbar (slots 0..8)!
        // Slots 6..8 (last 3 slots) show live Perk hints (Left: +1 tier, Right: -1 tier, Shift+Right: clear).
        final List<PerkType> ownedPerks = new ArrayList<>(targetGp.getPerks());
        for (int hotbarSlot = 0; hotbarSlot < 9; hotbarSlot++) {
            final ItemStack botItem = target.getInventory().getItem(hotbarSlot);
            ItemStack display = botItem == null ? null : botItem.clone();
            if (hotbarSlot >= 6 && hotbarSlot <= 8 && (hotbarSlot - 6) < ownedPerks.size() && display != null) {
                final PerkType perk = ownedPerks.get(hotbarSlot - 6);
                final ItemMeta meta = display.getItemMeta();
                if (meta != null) {
                    final List<Component> lore = new ArrayList<>();
                    if (meta.lore() != null) {
                        lore.addAll(meta.lore());
                    }
                    if (perk.isTiered()) {
                        lore.add(Component.text((zh ? "当前阶数：" : "Tier: ")
                                + targetGp.getPerkTier(perk) + "/" + perk.maxTier(), NamedTextColor.AQUA)
                                .decoration(TextDecoration.ITALIC, false));
                    }
                    lore.add(Component.empty());
                    lore.add(Component.text(zh
                            ? "左键：升级 +1 阶 | 右键：降级 -1 阶"
                            : "Left: +1 tier | Right: -1 tier", NamedTextColor.YELLOW)
                            .decoration(TextDecoration.ITALIC, false));
                    lore.add(Component.text(zh
                            ? "Shift+右键：清空该增益"
                            : "Shift+Right: clear this perk", NamedTextColor.RED)
                            .decoration(TextDecoration.ITALIC, false));
                    meta.lore(lore);
                    display.setItemMeta(meta);
                }
            }
            menu.setItem(HOTBAR_ROW_START + hotbarSlot, display);
        }
    }

    private ItemStack targetInfoItem(final Player target, final GamePlayer gp, final boolean zh) {
        final CompanionHandle handle = findHandle(target.getUniqueId());
        final List<Component> lore = new ArrayList<>();
        lore.add(Component.text((zh ? "金币：" : "Gold: ") + gp.getGold(), NamedTextColor.GOLD));
        lore.add(Component.text((zh ? "血量：" : "HP: ") + String.format(Locale.ROOT, "%.1f", target.getHealth()),
                NamedTextColor.RED));
        final int pLuck = gp.getLuckyChestLuck();
        lore.add(Component.text((zh ? "个人 Luck：" : "Personal Luck: ")
                + (pLuck > 0 ? "+" + pLuck : Integer.toString(pLuck)),
                pLuck > 0 ? NamedTextColor.GREEN : (pLuck < 0 ? NamedTextColor.RED : NamedTextColor.GRAY)));
        if (handle != null) {
            final String role = handle.isSupportHealer() ? (zh ? "奶妈位" : "Healer")
                    : (handle.isEconomyYielding() ? (zh ? "让利中" : "Yielding") : (zh ? "输出位" : "DPS"));
            lore.add(Component.text((zh ? "定位：" : "Role: ") + role
                    + (zh ? " | 开箱意愿：" : " | Desire: ") + handle.chestDesire() + "/100", NamedTextColor.AQUA));
            lore.add(Component.text((zh ? "阶段：" : "Stage: ") + handle.stage(), NamedTextColor.YELLOW));
        }
        lore.add(Component.empty());
        lore.add(Component.text(zh
                ? "第 6 行 = 目标快捷栏（1~9 格实时同步）"
                : "Row 6 = Live Target Hotbar (slots 1-9)", NamedTextColor.GREEN));
        lore.add(Component.text(zh
                ? "左键拿起武器/技能拖入第 6 行即可替换"
                : "Left-click weapon/skill & drop onto Row 6", NamedTextColor.GRAY));
        lore.add(Component.text(zh
                ? "右键第 6 行格子可清空该格"
                : "Right-click a Row 6 slot to clear it", NamedTextColor.GRAY));
        return menuItem(Material.COMPASS,
                Component.text((zh ? "目标：" : "Target: ") + target.getName(), NamedTextColor.LIGHT_PURPLE), lore);
    }

    private ItemStack categoryTabItem(final QuickMenuPages.Category cat, final boolean selected, final boolean zh) {
        final Material mat = switch (cat) {
            case WEAPONS -> Material.IRON_SWORD;
            case PERKS -> Material.NETHER_STAR;
            case POWER_UPS -> Material.BEACON;
            case ARMOR -> Material.DIAMOND_CHESTPLATE;
            case SKILLS -> Material.BLAZE_ROD;
            case UTILITY -> Material.REPEATER;
            case RNG -> Material.RABBIT_FOOT;
        };
        final String name = switch (cat) {
            case WEAPONS -> zh ? "武器" : "Weapons";
            case PERKS -> zh ? "增益" : "Perks";
            case POWER_UPS -> zh ? "道具" : "Power-ups";
            case ARMOR -> zh ? "护甲" : "Armor";
            case SKILLS -> zh ? "技能" : "Skills";
            case UTILITY -> zh ? "工具 & AI" : "Utility & AI";
            case RNG -> zh ? "RNG 与幸运" : "RNG & Luck";
        };
        return menuItem(mat,
                Component.text(name, selected ? NamedTextColor.GOLD : NamedTextColor.WHITE),
                List.of(Component.text(selected
                        ? (zh ? "当前分页" : "Selected")
                        : (zh ? "点击切换分类" : "Click to switch"),
                        selected ? NamedTextColor.GREEN : NamedTextColor.GRAY)));
    }

    private ItemStack pageInfoItem(final int page, final GamePlayer gp, final boolean zh) {
        return menuItem(Material.BOOK,
                Component.text((zh ? "第 " : "Page ") + (page + 1) + "/" + PAGES.totalPages() + (zh ? " 页" : ""),
                        NamedTextColor.GOLD),
                List.of(Component.text((zh ? "已拥有增益：" : "Perks: ") + gp.getPerks().size() + "/3",
                        NamedTextColor.AQUA)));
    }

    private ItemStack contentItem(final QuickMenuPages.Category cat, final int index,
                                  final Player target, final GamePlayer gp,
                                  final String lang, final boolean zh) {
        return switch (cat) {
            case WEAPONS -> {
                final WeaponType type = WEAPON_ORDER.get(index);
                final ItemStack item = weaponItems.create(type, lang);
                final ItemMeta meta = item.getItemMeta();
                if (meta != null) {
                    final List<Component> lore = new ArrayList<>();
                    if (meta.lore() != null) {
                        lore.addAll(meta.lore());
                    }
                    lore.add(Component.empty());
                    lore.add(Component.text(zh
                            ? "左键：拿起并拖入第 6 行指定格"
                            : "Left-click: pick up & drop onto Row 6", NamedTextColor.GREEN));
                    lore.add(Component.text(zh
                            ? "Shift+左键 / 右键：一键自动装备"
                            : "Shift+Left / Right: quick-equip", NamedTextColor.YELLOW));
                    meta.lore(lore);
                    item.setItemMeta(meta);
                }
                yield item;
            }
            case SKILLS -> {
                final SkillType skill = SkillType.values()[index];
                final ItemStack item = skillItems.create(skill, lang);
                final ItemMeta meta = item.getItemMeta();
                if (meta != null) {
                    final List<Component> lore = new ArrayList<>();
                    if (meta.lore() != null) {
                        lore.addAll(meta.lore());
                    }
                    lore.add(Component.empty());
                    lore.add(Component.text(zh
                            ? "左键：拿起并拖入第 6 行 | 右键：一键装备"
                            : "Left: pick up for Row 6 | Right: quick-equip", NamedTextColor.AQUA));
                    meta.lore(lore);
                    item.setItemMeta(meta);
                }
                yield item;
            }
            case PERKS -> {
                final PerkType perk = PerkType.values()[index];
                final int tier = gp.getPerkTier(perk);
                final boolean owned = gp.hasPerk(perk);
                final GameSession currentSession = game.currentSession();
                final int playerCount = currentSession == null ? 1 : currentSession.getEffectivePlayerCount();
                final Material mat = switch (perk) {
                    case SPEED -> Material.SUGAR;
                    case FROZEN_BULLETS -> Material.GHAST_TEAR;
                    case QUICK_FIRE -> Material.REDSTONE;
                    case QUICK_REVIVE -> Material.COOKIE;
                    case EXTRA_HEALTH -> Material.GOLD_NUGGET;
                    case ULTIMATE -> Material.NETHER_STAR;
                    case FLAME_BULLETS -> Material.BLAZE_POWDER;
                    case EXTRA_WEAPON -> Material.ARROW;
                    case CONVERGENT_ARMS -> Material.AMETHYST_CLUSTER;
                };
                final String status = perk.isTiered()
                        ? (zh ? (owned ? "已拥有 · " + tier + "/" + perk.maxTier() + " 阶"
                                : "未拥有 · 0/" + perk.maxTier() + " 阶")
                        : (owned ? "Owned · " + tier + "/" + perk.maxTier()
                                : "Not owned · 0/" + perk.maxTier()))
                        : (zh ? (owned ? "已拥有" : "未拥有") : (owned ? "Owned" : "Not owned"));
                final List<Component> lore = new ArrayList<>();
                lore.add(Component.text(status, owned ? NamedTextColor.GREEN : NamedTextColor.GRAY));
                lore.add(Component.text(TextNames.perkDescription(perk, lang), NamedTextColor.GRAY));
                if (perk == PerkType.ULTIMATE) {
                    lore.add(Component.text(zh
                            ? "当前 " + UltimatePerkRules.playerCount(playerCount) + " 人：+"
                            + UltimatePerkRules.bonusPercent(playerCount, tier) + "% 全局伤害"
                            : UltimatePerkRules.playerCount(playerCount) + " player(s): +"
                            + UltimatePerkRules.bonusPercent(playerCount, tier) + "% global damage",
                            NamedTextColor.AQUA));
                }
                lore.add(Component.empty());
                lore.add(Component.text(zh
                        ? "左键：添加 / 升级 +1 阶 | 右键：降级 -1 阶"
                        : "Left: add / +1 tier | Right: -1 tier", NamedTextColor.YELLOW));
                lore.add(Component.text(zh
                        ? "Shift+右键：清空该增益"
                        : "Shift+Right: clear perk", NamedTextColor.RED));
                lore.add(Component.text("ID: " + perk.getId(), NamedTextColor.DARK_GRAY));
                yield menuItem(mat,
                        Component.text(TextNames.perk(perk, lang), owned ? NamedTextColor.GREEN : NamedTextColor.GOLD),
                        lore);
            }
            case POWER_UPS -> {
                final PowerUpType type = PowerUpType.values()[index];
                final GameSession session = game.currentSession();
                final long now = System.currentTimeMillis();
                final List<Component> lore = new ArrayList<>();
                if (type.isTimed()) {
                    final long remaining = session == null ? 0L : session.getPowerUpRemainingMillis(type, now);
                    final String seconds = String.format(Locale.ROOT, "%.1f", remaining / 1000.0);
                    lore.add(Component.text(remaining > 0L
                                    ? (zh ? "生效中：剩余 " + seconds + " 秒" : "Active: " + seconds + "s left")
                                    : (zh ? "未生效" : "Not active"),
                            remaining > 0L ? NamedTextColor.GREEN : NamedTextColor.GRAY));
                } else if (type == PowerUpType.BONUS_GOLD) {
                    final boolean used = session != null && session.hasUsedBonusGold();
                    lore.add(Component.text(used
                                    ? (zh ? "本局已使用" : "Already used this game")
                                    : (zh ? "本局可用" : "Available this game"),
                            used ? NamedTextColor.RED : NamedTextColor.GREEN));
                } else {
                    lore.add(Component.text(zh ? "全队立即生效" : "Instant team effect", NamedTextColor.AQUA));
                }
                lore.add(Component.text(powerUpDescription(type, zh), NamedTextColor.GRAY));
                lore.add(Component.empty());
                lore.add(Component.text(zh
                        ? "左键：对全队施加此道具效果"
                        : "Left-click: apply this power-up to the whole team", NamedTextColor.GREEN));
                lore.add(Component.text("ID: " + type.getId(), NamedTextColor.DARK_GRAY));
                yield menuItem(powerUpIcon(type),
                        Component.text(TextNames.powerUp(type, lang), powerUpColor(type)), lore);
            }
            case ARMOR -> {
                final ArmorTier tier = ArmorTier.values()[index];
                final boolean eq = gp.getArmorTier() == tier;
                final Material mat = switch (tier) {
                    case LEATHER_SET -> Material.LEATHER_CHESTPLATE;
                    case GOLD_SET -> Material.GOLDEN_CHESTPLATE;
                    case IRON_SET -> Material.IRON_CHESTPLATE;
                    case DIAMOND_BOOTS -> Material.DIAMOND_BOOTS;
                    case DIAMOND_HELMET -> Material.DIAMOND_HELMET;
                    case DIAMOND_LEGGINGS -> Material.DIAMOND_LEGGINGS;
                    case DIAMOND_CHESTPLATE -> Material.DIAMOND_CHESTPLATE;
                };
                final List<Component> lore = new ArrayList<>();
                lore.add(Component.text((zh ? "阶梯位置：" : "Ladder tier: ")
                        + tier.getOrder() + "/" + ArmorTier.values().length, NamedTextColor.GRAY));
                lore.add(Component.text(zh ? "左键设为该阶 | 右键清空护甲" : "Left: set tier | Right: clear",
                        NamedTextColor.YELLOW));
                lore.add(Component.text("ID: " + tier.getId(), NamedTextColor.DARK_GRAY));
                yield menuItem(mat,
                        Component.text(TextNames.armor(tier, lang), eq ? NamedTextColor.GREEN : NamedTextColor.GOLD),
                        lore);
            }
            case UTILITY -> utilityItem(UtilityAction.values()[index], target, gp, zh);
            case RNG -> rngLuckItem(index, target, gp, zh);
        };
    }

    private void handleRngLuck(final Player viewer, final Player target, final GamePlayer targetGp,
                               final int index, final boolean left, final boolean right, final boolean shift) {
        switch (index) {
            case 0 -> {
                final int step = shift ? 25 : 10;
                final int delta = left ? step : -step;
                targetGp.addLuckyChestLuck(delta);
                final int nowLuck = targetGp.getLuckyChestLuck();
                viewer.playSound(viewer.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.6f,
                        delta > 0 ? 1.45f : 0.7f);
                toast(viewer, nowLuck >= 0 ? NamedTextColor.GREEN : NamedTextColor.RED,
                        target.getName() + " Personal Luck: " + (nowLuck > 0 ? "+" + nowLuck : nowLuck),
                        target.getName() + " 个人 Luck：" + (nowLuck > 0 ? "+" + nowLuck : nowLuck));
            }
            case 1 -> {
                if (left) {
                    targetGp.setLuckyChestLuck(0);
                    viewer.playSound(viewer.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.6f, 1.0f);
                    toast(viewer, NamedTextColor.YELLOW,
                            target.getName() + " Personal Luck reset to 0.",
                            target.getName() + " 个人 Luck 已重置为 0。");
                }
            }
            case 2 -> {
                if (left) {
                    game.sendDebugRngInfo(viewer);
                    viewer.playSound(viewer.getLocation(), Sound.UI_BUTTON_CLICK, 0.55f, 1.2f);
                }
            }
            default -> { }
        }
    }

    private ItemStack rngLuckItem(final int index, final Player target,
                                  final GamePlayer gp, final boolean zh) {
        final GameSession session = game.currentSession();
        final int personal = gp.getLuckyChestLuck();
        final int global = session == null ? 0 : session.getGlobalLuckyChestLuck();
        final int effective = Math.max(-100, Math.min(100, personal + global));
        final String pStr = personal > 0 ? "+" + personal : Integer.toString(personal);
        final String gStr = global > 0 ? "+" + global : Integer.toString(global);
        final String eStr = effective > 0 ? "+" + effective : Integer.toString(effective);
        return switch (index) {
            case 0 -> menuItem(Material.RABBIT_FOOT,
                    Component.text((zh ? "个人 Luck 加成：" : "Personal Luck: ") + pStr,
                            personal > 0 ? NamedTextColor.GREEN
                                    : (personal < 0 ? NamedTextColor.RED : NamedTextColor.YELLOW)),
                    List.of(
                            Component.text((zh ? "目标：" : "Target: ") + target.getName(), NamedTextColor.LIGHT_PURPLE),
                            Component.text((zh ? "全局 Luck：" : "Global Luck: ") + gStr
                                    + (zh ? " | 总计生效：" : " | Effective: ") + eStr, NamedTextColor.AQUA),
                            Component.text(zh ? "高正数 Luck 显著帮助凑齐四件套、避免重复；"
                                    : "High positive Luck favors missing 4-piece kit & avoids dupes;",
                                    NamedTextColor.GRAY),
                            Component.text(zh ? "负数 Luck 会提高垃圾和重复物品概率。"
                                    : "Negative Luck increases junk & duplicate odds.", NamedTextColor.GRAY),
                            Component.empty(),
                            Component.text(zh ? "左键 +10 / Shift+左键 +25" : "Left +10 / Shift+Left +25",
                                    NamedTextColor.GREEN),
                            Component.text(zh ? "右键 -10 / Shift+右键 -25" : "Right -10 / Shift+Right -25",
                                    NamedTextColor.RED)));
            case 1 -> menuItem(Material.MILK_BUCKET,
                    Component.text(zh ? "重置个人 Luck 为 0" : "Reset Personal Luck to 0", NamedTextColor.YELLOW),
                    List.of(
                            Component.text((zh ? "当前个人 Luck：" : "Current Personal Luck: ") + pStr,
                                    NamedTextColor.GRAY),
                            Component.text(zh ? "左键：清零该玩家/陪玩的个人 Luck"
                                    : "Left-click: reset personal Luck to 0", NamedTextColor.GREEN)));
            default -> menuItem(Material.COMPASS,
                    Component.text(zh ? "RNG 与全局说明" : "RNG & Global Info", NamedTextColor.GOLD),
                    List.of(
                            Component.text((zh ? "RNG 修正开关：" : "RNG Correction: ")
                                    + (session != null && session.getGameplayOptions().luckyChestRngCorrection()
                                            ? (zh ? "开启" : "ON") : (zh ? "关闭" : "OFF")),
                                    NamedTextColor.AQUA),
                            Component.text(zh ? "全局下一抽物品与全局 Luck 请在 /zbgui 修改。"
                                    : "Modify global next roll & global Luck in /zbgui.", NamedTextColor.GRAY),
                            Component.empty(),
                            Component.text(zh ? "左键：在聊天栏打印完整 /zb debug RNG 信息"
                                    : "Left-click: print full /zb debug RNG info", NamedTextColor.YELLOW)));
        };
    }

    private ItemStack utilityItem(final UtilityAction action, final Player target,
                                  final GamePlayer gp, final boolean zh) {
        final CompanionHandle handle = findHandle(target.getUniqueId());
        return switch (action) {
            case REFILL -> menuItem(Material.CROSSBOW,
                    Component.text(zh ? "补满弹药" : "Refill Firearms", NamedTextColor.GREEN), List.of());
            case CLEAR_PERKS -> menuItem(Material.MILK_BUCKET,
                    Component.text(zh ? "清空增益" : "Clear Perks", NamedTextColor.YELLOW), List.of());
            case CLEAR_ARMOR -> menuItem(Material.LEATHER_CHESTPLATE,
                    Component.text(zh ? "清空护甲" : "Clear Armor", NamedTextColor.YELLOW), List.of());
            case CLEAR_SKILL -> menuItem(Material.GLASS_BOTTLE,
                    Component.text(zh ? "卸下技能" : "Clear Skill", NamedTextColor.YELLOW), List.of());
            case ADD_GOLD_1K -> menuItem(Material.GOLD_INGOT,
                    Component.text(zh ? "+1,000 金币" : "+1,000 Gold", NamedTextColor.GOLD),
                    List.of(Component.text((zh ? "当前：" : "Now: ") + gp.getGold(), NamedTextColor.GRAY)));
            case ADD_GOLD_10K -> menuItem(Material.GOLD_BLOCK,
                    Component.text(zh ? "+10,000 金币" : "+10,000 Gold", NamedTextColor.GOLD),
                    List.of(Component.text((zh ? "当前：" : "Now: ") + gp.getGold(), NamedTextColor.GRAY)));
            case INFINITE_AMMO -> menuItem(Material.SPECTRAL_ARROW,
                    Component.text((zh ? "无限弹药：" : "Infinite Ammo: ")
                            + (gp.isInfiniteAmmoMode() ? "ON" : "OFF"),
                            gp.isInfiniteAmmoMode() ? NamedTextColor.GREEN : NamedTextColor.GRAY), List.of());
            case FIREARM_NO_CD -> menuItem(Material.REDSTONE,
                    Component.text((zh ? "枪械无CD：" : "No Gun CD: ")
                            + (gp.isFirearmNoCooldownMode() ? "ON" : "OFF"),
                            gp.isFirearmNoCooldownMode() ? NamedTextColor.GREEN : NamedTextColor.GRAY), List.of());
            case SKILL_NO_CD -> menuItem(Material.CLOCK,
                    Component.text((zh ? "技能无CD：" : "No Skill CD: ")
                            + (gp.isSkillNoCooldownMode() ? "ON" : "OFF"),
                            gp.isSkillNoCooldownMode() ? NamedTextColor.AQUA : NamedTextColor.GRAY), List.of());
            case TOGGLE_HEALER -> menuItem(Material.GOLDEN_APPLE,
                    Component.text((zh ? "切换奶妈位：" : "Toggle Healer: ")
                            + (handle != null && handle.isSupportHealer()
                            ? (zh ? "奶妈位" : "Healer") : (zh ? "输出位" : "DPS")),
                            NamedTextColor.AQUA),
                    List.of(Component.text(zh ? "左键手动切换该陪玩定位" : "Left-click to toggle role",
                            NamedTextColor.GRAY)));
            case RESET_DESIRE -> menuItem(Material.CHEST,
                    Component.text((zh ? "重置开箱意愿：" : "Reset Desire: ")
                            + (handle != null ? handle.chestDesire() + "/100" : "-"),
                            NamedTextColor.GOLD),
                    List.of(Component.text(zh ? "左键重置为 80/100" : "Left-click to reset to 80/100",
                            NamedTextColor.GRAY)));
        };
    }

    private ItemStack pageArrowItem(final boolean next, final boolean enabled, final boolean zh) {
        return menuItem(enabled ? Material.ARROW : Material.GRAY_STAINED_GLASS_PANE,
                Component.text(next ? (zh ? "下一页" : "Next Page") : (zh ? "上一页" : "Previous Page"),
                        enabled ? NamedTextColor.GREEN : NamedTextColor.DARK_GRAY),
                List.of());
    }

    private static ItemStack menuItem(final Material mat, final Component name, final List<Component> lore) {
        final ItemStack item = new ItemStack(mat);
        final ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.displayName(name.decoration(TextDecoration.ITALIC, false));
            if (lore != null && !lore.isEmpty()) {
                final List<Component> clean = new ArrayList<>(lore.size());
                for (final Component line : lore) {
                    clean.add(line.decoration(TextDecoration.ITALIC, false));
                }
                meta.lore(clean);
            }
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ENCHANTS);
            item.setItemMeta(meta);
        }
        CompanionMenu.disableTooltipLineWrap(item);
        return item;
    }

    private static Material powerUpIcon(final PowerUpType type) {
        return switch (type.dropModel()) {
            case SUNFLOWER -> Material.SUNFLOWER;
            case ARROW -> Material.ARROW;
            case GOLD_BLOCK -> Material.GOLD_BLOCK;
            case ENDER_CHEST -> Material.ENDER_CHEST;
            case PLAYER_HEAD -> Material.PLAYER_HEAD;
        };
    }

    private static NamedTextColor powerUpColor(final PowerUpType type) {
        return switch (type.themedColorCode()) {
            case 'c' -> NamedTextColor.RED;
            case '9' -> NamedTextColor.BLUE;
            case '6' -> NamedTextColor.GOLD;
            case '5' -> NamedTextColor.DARK_PURPLE;
            default -> NamedTextColor.WHITE;
        };
    }

    private static String powerUpDescription(final PowerUpType type, final boolean zh) {
        return switch (type) {
            case INSTA_KILL -> zh
                    ? "全队 10 秒内获得瞬间击杀效果。"
                    : "Team-wide Insta Kill for 10 seconds.";
            case MAX_AMMO -> zh
                    ? "全队已拥有枪械的弹匣与备弹立即补满。"
                    : "Immediately refills magazines and reserve ammo for every owned firearm on the team.";
            case DOUBLE_GOLD -> zh
                    ? "全队 30 秒内所有金币收入翻倍。"
                    : "Team-wide double Gold income for 30 seconds.";
            case SHOPPING_SPREE -> zh
                    ? "全队 20 秒内幸运箱费用降至最多 100 金币。"
                    : "Team-wide Lucky Chest cost drops to at most 100 Gold for 20 seconds.";
            case CARPENTER -> zh
                    ? "修复全部木窗，并给全队每人 200 金币（受双倍金钱影响）。"
                    : "Repairs all windows and gives every team member 200 Gold (affected by Double Gold).";
            case BONUS_GOLD -> zh
                    ? "给全队每人 500 金币（受双倍金钱影响）；每局只能触发一次。"
                    : "Gives every team member 500 Gold (affected by Double Gold); once per game.";
        };
    }

    private CompanionHandle findHandle(final UUID uuid) {
        for (final CompanionHandle h : manager.activeHandles()) {
            if (h.uuid().equals(uuid)) {
                return h;
            }
        }
        return null;
    }

    private void toast(final Player viewer, final NamedTextColor color, final String en, final String zh) {
        final String text = TextLang.pick(LocalizedText.lang(viewer), en, zh);
        viewer.sendActionBar(Component.text(text, color));
        send(viewer, color, en, zh);
    }

    private static void send(final CommandSender recipient, final NamedTextColor color,
                             final String en, final String zh) {
        recipient.sendMessage(Component.text("[ZombiesAACompanion] ", NamedTextColor.GOLD)
                .append(Component.text(TextLang.pick(LocalizedText.lang(recipient), en, zh), color)));
    }

    private static void sendf(final CommandSender recipient, final NamedTextColor color,
                              final String en, final String zh, final Object... args) {
        recipient.sendMessage(Component.text("[ZombiesAACompanion] ", NamedTextColor.GOLD)
                .append(Component.text(TextLang.fmt(LocalizedText.lang(recipient), en, zh, args), color)));
    }

    private enum UtilityAction {
        REFILL,
        CLEAR_PERKS,
        CLEAR_ARMOR,
        CLEAR_SKILL,
        ADD_GOLD_1K,
        ADD_GOLD_10K,
        INFINITE_AMMO,
        FIREARM_NO_CD,
        SKILL_NO_CD,
        TOGGLE_HEALER,
        RESET_DESIRE
    }

    private static final class SessionState {
        final Inventory inventory;
        final UUID targetUuid;
        int page;
        boolean cursorFromCatalog;

        SessionState(final Inventory inventory, final UUID targetUuid, final int page) {
            this.inventory = inventory;
            this.targetUuid = targetUuid;
            this.page = page;
        }
    }
}
