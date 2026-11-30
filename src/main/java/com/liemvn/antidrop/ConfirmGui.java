package com.liemvn.antidrop;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;

@SuppressWarnings("deprecation")
public final class ConfirmGui implements InventoryHolder {

    public static final int SIZE = 27;
    public static final int CONFIRM_SLOT = 11;
    public static final int DISPLAY_SLOT = 13;
    public static final int CANCEL_SLOT = 15;

    private final AntiDrop plugin;
    private final Player player;
    private final ItemStack item;
    private final AntiDrop.DropSource source;
    private final int slot;
    private final Inventory sourceInventory;
    private final int amount;

    private Inventory inventory;
    private boolean completed;

    public ConfirmGui(AntiDrop plugin, Player player, ItemStack item, AntiDrop.DropSource source,
                      int slot, Inventory sourceInventory, int amount) {
        this.plugin = plugin;
        this.player = player;
        this.item = item;
        this.source = source;
        this.slot = slot;
        this.sourceInventory = sourceInventory;
        this.amount = amount;
    }

    public void open() {
        inventory = Bukkit.createInventory(this, SIZE, color("&8Xác nhận vứt đồ"));

        ItemStack filler = makeItem(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < SIZE; i++) {
            inventory.setItem(i, filler);
        }

        ItemStack display = item.clone();
        display.setAmount(Math.max(1, Math.min(amount, display.getMaxStackSize())));
        ItemMeta displayMeta = display.getItemMeta();
        if (displayMeta != null) {
            List<String> lore = displayMeta.hasLore() && displayMeta.getLore() != null
                    ? new ArrayList<>(displayMeta.getLore())
                    : new ArrayList<>();
            lore.add("");
            lore.add(color("&7Số lượng sẽ vứt: &f" + amount));
            displayMeta.setLore(lore);
            display.setItemMeta(displayMeta);
        }
        inventory.setItem(DISPLAY_SLOT, display);

        inventory.setItem(CONFIRM_SLOT, makeItem(Material.LIME_WOOL,
                "&a&lXÁC NHẬN VỨT",
                List.of("&7Bấm để vứt item này.")));
        inventory.setItem(CANCEL_SLOT, makeItem(Material.RED_WOOL,
                "&c&lHỦY",
                List.of("&7Giữ lại item.")));

        player.openInventory(inventory);
    }

    private ItemStack makeItem(Material material, String name, List<String> lore) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(color(name));
            List<String> coloredLore = new ArrayList<>(lore.size());
            for (String line : lore) {
                coloredLore.add(color(line));
            }
            meta.setLore(coloredLore);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private String color(String text) {
        return ChatColor.translateAlternateColorCodes('&', text);
    }

    public void closeSilently() {
        completed = true;
        if (player.isOnline()
                && player.getOpenInventory().getTopInventory().getHolder() == this) {
            player.closeInventory();
        }
    }

    public void markCompleted() {
        completed = true;
    }

    public boolean isCompleted() {
        return completed;
    }

    public Player getPlayer() {
        return player;
    }

    public ItemStack getItem() {
        return item;
    }

    public AntiDrop.DropSource getSource() {
        return source;
    }

    public int getSlot() {
        return slot;
    }

    public Inventory getSourceInventory() {
        return sourceInventory;
    }

    public int getAmount() {
        return amount;
    }

    public AntiDrop getPlugin() {
        return plugin;
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }
}