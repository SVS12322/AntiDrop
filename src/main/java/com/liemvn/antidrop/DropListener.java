package com.liemvn.antidrop;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

public final class DropListener implements Listener {

    private final AntiDrop plugin;

    public DropListener(AntiDrop plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerDropItem(PlayerDropItemEvent event) {
        Player player = event.getPlayer();

        if (plugin.hasPendingBedrockConfirmation(player)) {
            event.setCancelled(true);
            return;
        }

        ItemStack item = event.getItemDrop().getItemStack();
        int slot = player.getInventory().getHeldItemSlot();

        boolean protectedItem = plugin.isProtectedItem(item);
        boolean hasMmoAntiDrop = plugin.hasMmoItemsAntiDrop(item);

        // Inventory full: let the item drop instead of keeping it stuck on the
        // cursor/inventory, where a crash could lose it.
        if ((protectedItem || hasMmoAntiDrop) && plugin.shouldBypassWhenFull(player, true)) {
            plugin.clearPending(player.getUniqueId());
            event.setCancelled(false);

            AntiDrop.StripResult cleaned = plugin.stripMmoItemsAntiDrop(item);
            if (cleaned.isChanged()) {
                event.getItemDrop().setItemStack(cleaned.getItem());
            }
            if (plugin.isBedrockPlayer(player)) {
                plugin.boostDroppedItem(player, event.getItemDrop());
            }
            return;
        }

        // Another plugin cancelled the drop and MMOItems anti-drop is not involved.
        if (event.isCancelled() && !hasMmoAntiDrop) {
            return;
        }

        if (protectedItem) {
            if (plugin.isBedrockPlayer(player) && plugin.shouldUseBedrockConfirm()) {
                if (plugin.openBedrockConfirmation(player, item, AntiDrop.DropSource.PLAYER_DROP,
                        slot, null, item.getAmount())) {
                    event.setCancelled(true);
                    return;
                }
                // Form was not available: fall through to Q2 confirmation.
            }

            if (plugin.shouldCancelDrop(player, item, AntiDrop.DropSource.PLAYER_DROP, slot)) {
                event.setCancelled(true);
                return;
            }

            // Second Q: remove old MMOItems anti-drop from the dropped copy and allow it.
            AntiDrop.StripResult cleaned = plugin.stripMmoItemsAntiDrop(item);
            if (cleaned.isChanged()) {
                event.getItemDrop().setItemStack(cleaned.getItem());
            }
            if (plugin.isBedrockPlayer(player)) {
                plugin.boostDroppedItem(player, event.getItemDrop());
            }
            event.setCancelled(false);
            return;
        }

        // Type not protected by AntiDrop: remove old MMOItems anti-drop and let it drop.
        plugin.clearPending(player.getUniqueId());
        if (hasMmoAntiDrop) {
            AntiDrop.StripResult cleaned = plugin.stripMmoItemsAntiDrop(item);
            if (cleaned.isChanged()) {
                event.getItemDrop().setItemStack(cleaned.getItem());
            }
            event.setCancelled(false);
        }
    }

    /**
     * Q while a chest/inventory GUI is open is handled by InventoryClickEvent,
     * not PlayerDropItemEvent, so both paths must be covered.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInventoryDropClick(InventoryClickEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof ConfirmGui) {
            return;
        }

        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }

        // Drag-out is handled separately.
        if (isOutside(event)) {
            return;
        }

        if (!plugin.isPreventContainerDrop()) {
            return;
        }

        if (plugin.hasPendingBedrockConfirmation(player)) {
            event.setCancelled(true);
            return;
        }

        ClickType click = event.getClick();
        if (click != ClickType.DROP && click != ClickType.CONTROL_DROP) {
            return;
        }

        if (event.getClickedInventory() == null) {
            return;
        }

        ItemStack item = event.getCurrentItem();
        if (item == null || item.getType().isAir()) {
            return;
        }

        boolean protectedItem = plugin.isProtectedItem(item);
        if (protectedItem && plugin.shouldBypassWhenFull(player, false)) {
            plugin.clearPending(player.getUniqueId());
            AntiDrop.StripResult cleaned = plugin.stripMmoItemsAntiDrop(item);
            if (cleaned.isChanged()) {
                event.setCurrentItem(cleaned.getItem());
            }
            return;
        }

        if (protectedItem) {
            if (plugin.isBedrockPlayer(player) && plugin.shouldUseBedrockConfirm()) {
                int amount = click == ClickType.CONTROL_DROP ? item.getAmount() : 1;
                if (plugin.openBedrockConfirmation(player, item, AntiDrop.DropSource.INVENTORY_CLICK,
                        event.getSlot(), event.getClickedInventory(), amount)) {
                    event.setCancelled(true);
                    return;
                }
            }

            if (plugin.shouldCancelDrop(player, item, AntiDrop.DropSource.INVENTORY_CLICK, event.getRawSlot())) {
                event.setCancelled(true);
                return;
            }
        } else {
            plugin.clearPending(player.getUniqueId());
        }

        // On the allowed drop, clean the old MMOItems anti-drop from the dropped copy.
        AntiDrop.StripResult cleaned = plugin.stripMmoItemsAntiDrop(item);
        if (cleaned.isChanged()) {
            event.setCurrentItem(cleaned.getItem());
        }
    }

    /**
     * Bedrock/PE drops items by dragging them outside the inventory window.
     * This is a different event from pressing Q, and it leaves the item on the
     * cursor. Cancel it once, take the cursor item, and ask for confirmation.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInventoryDragOut(InventoryClickEvent event) {
        if (!isOutside(event)) {
            return;
        }

        if (event.getView().getTopInventory().getHolder() instanceof ConfirmGui) {
            return;
        }

        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }

        ItemStack cursor = event.getCursor();
        if (cursor == null || cursor.getType().isAir()) {
            return;
        }

        if (!plugin.isProtectedItem(cursor) || !plugin.isBedrockPlayer(player)) {
            return;
        }

        // Inventory full: let the drag-out drop normally.
        if (plugin.shouldBypassWhenFull(player, true)) {
            plugin.clearPending(player.getUniqueId());
            AntiDrop.StripResult cleaned = plugin.stripMmoItemsAntiDrop(cursor);
            if (cleaned.isChanged()) {
                event.setCursor(cleaned.getItem());
            }
            return;
        }

        event.setCancelled(true);

        if (plugin.hasPendingBedrockConfirmation(player)) {
            return;
        }

        ItemStack pending = cursor.clone();

        // Try to find the original slot. On Bedrock/Geyser the source slot can
        // still contain the item while a copy is on the cursor.
        Inventory sourceInventory = null;
        int sourceSlot = -1;
        Inventory top = event.getView().getTopInventory();
        int found = plugin.findSameItem(top, cursor);
        if (found >= 0) {
            sourceInventory = top;
            sourceSlot = found;
        } else {
            Inventory bottom = event.getView().getBottomInventory();
            int held = player.getInventory().getHeldItemSlot();
            if (plugin.isSameItem(bottom.getItem(held), cursor)) {
                sourceInventory = bottom;
                sourceSlot = held;
            } else {
                found = plugin.findSameItem(bottom, cursor);
                if (found >= 0) {
                    sourceInventory = bottom;
                    sourceSlot = found;
                }
            }
        }

        player.setItemOnCursor(null);

        if (!plugin.openCursorConfirmation(player, pending, sourceInventory, sourceSlot)) {
            plugin.returnCursorItem(player, pending);
        }
    }

    private boolean isOutside(InventoryClickEvent event) {
        return event.getSlot() == -999 || event.getClickedInventory() == null;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onConfirmGuiClick(InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder() instanceof ConfirmGui gui)) {
            return;
        }

        event.setCancelled(true);

        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }

        int rawSlot = event.getRawSlot();
        if (rawSlot == ConfirmGui.CONFIRM_SLOT) {
            plugin.confirmGui(player, gui);
        } else if (rawSlot == ConfirmGui.CANCEL_SLOT) {
            plugin.cancelGui(player, gui);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onConfirmGuiDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof ConfirmGui) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onConfirmGuiClose(InventoryCloseEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof ConfirmGui gui)) {
            return;
        }
        if (!(event.getPlayer() instanceof Player player)) {
            return;
        }
        plugin.handleGuiClose(player, gui);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        plugin.scheduleJoinUpdate(event.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        plugin.handleQuit(event.getPlayer());
    }
}