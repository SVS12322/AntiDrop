package com.liemvn.antidrop;

import io.lumine.mythic.lib.api.item.NBTItem;
import net.Indyuce.mmoitems.MMOItems;
import net.Indyuce.mmoitems.api.ReforgeOptions;
import net.Indyuce.mmoitems.api.Type;
import net.Indyuce.mmoitems.api.util.MMOItemReforger;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Item;
import org.bukkit.util.Vector;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@SuppressWarnings("deprecation")
public final class AntiDrop extends JavaPlugin implements CommandExecutor, TabCompleter {

    private static final List<String> DEFAULT_FIRST_DROP = List.of(
            "&c[ʟɪᴇᴍᴠɴ] &cBạn sắp vứt &f{item} &cra khỏi túi đồ!",
            "&eNếu chắc chắn, hãy nhấn &cQ &elại trong &c{seconds} giây &eđể xác nhận."
    );
    private static final List<String> DEFAULT_CONFIRMED = List.of(
            "&a[ʟɪᴇᴍᴠɴ] &aĐã vứt &f{item}&a."
    );

    private static final String MMOITEMS_DISABLE_DROP_TAG = "MMOITEMS_DISABLE_DROPING";
    private static final String OLD_DROP_LORE = "Kh\u00f4ng th\u1ec3 r\u01a1i";
    private static final String NEW_DROP_LORE = "Q 2 l\u1ea7n \u0111\u1ec3 v\u1ee9t";

    private static final long BEDROCK_CONFIRM_COOLDOWN_MS = 750L;

    private final Map<UUID, PendingDrop> pendingDrops = new ConcurrentHashMap<>();
    private final Map<UUID, ConfirmGui> bedrockConfirmations = new ConcurrentHashMap<>();
    private final Map<UUID, Long> bedrockCooldowns = new ConcurrentHashMap<>();
    private final Set<String> protectedTypes = new HashSet<>();
    private final Set<String> disabledWorlds = new HashSet<>();

    private Object floodgateApi;
    private Method floodgateIsPlayer;
    private BedrockFormSender bedrockFormSender;

    private boolean includeSubtypes;
    private boolean preventContainerDrop;
    private boolean soundEnabled;
    private String bedrockConfirmMode = "FORM";
    private int dropPickupDelayTicks = 40;
    private double dropForwardVelocity = 0.45;
    private double dropUpwardVelocity = 0.25;
    private boolean autoUpdateOnJoin = true;
    private boolean notifyJoinUpdate = true;
    private long joinUpdateDelayTicks = 40L;
    private String itemUpdateMode = "REFORGE";
    private boolean bypassWhenInventoryFull = true;
    private boolean saveCursorOnQuit = true;
    private String bypassPermission;
    private long confirmWindowSeconds;
    private long confirmWindowMillis;
    private List<String> firstDropMessages;
    private List<String> confirmedMessages;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        setupFloodgate();
        reloadSettings();

        getServer().getPluginManager().registerEvents(new DropListener(this), this);

        if (getCommand("antidrop") != null) {
            getCommand("antidrop").setExecutor(this);
            getCommand("antidrop").setTabCompleter(this);
        }

        if (protectedTypes.isEmpty()) {
            getLogger().warning("protected-types dang trong - se khong co item MMOItems nao bi chan vut.");
        } else {
            getLogger().info("AntiDrop enabled, protecting MMOItems types: "
                    + String.join(", ", new TreeSet<>(protectedTypes)));
        }

        if ("Q2".equals(bedrockConfirmMode)) {
            getLogger().info("Bedrock mode: Q2 (same as PC).");
        } else if ("FORM".equals(bedrockConfirmMode)) {
            getLogger().info(bedrockFormSender != null
                    ? "Bedrock mode: native form."
                    : "Bedrock mode: FORM requested but form unavailable; Q2 fallback.");
        } else {
            getLogger().info("Bedrock mode: chest GUI.");
        }

        for (String id : protectedTypes) {
            if (!MMOItems.plugin.getTypes().has(id)) {
                getLogger().warning("Khong tim thay MMOItems type '" + id + "' trong protected-types.");
            }
        }
    }

    @Override
    public void onDisable() {
        pendingDrops.clear();
        bedrockCooldowns.clear();
        closeAllConfirmGuis();
        getLogger().info("AntiDrop disabled.");
    }

    /**
     * Reloads all settings from config.yml and clears all pending confirmations.
     */
    public void reloadSettings() {
        reloadConfig();
        FileConfiguration config = getConfig();

        protectedTypes.clear();
        for (String raw : config.getStringList("protected-types")) {
            String normalized = normalizeTypeId(raw);
            if (!normalized.isEmpty()) {
                protectedTypes.add(normalized);
            }
        }

        disabledWorlds.clear();
        for (String raw : config.getStringList("disabled-worlds")) {
            if (raw != null && !raw.isBlank()) {
                disabledWorlds.add(raw.trim().toLowerCase(Locale.ROOT));
            }
        }

        includeSubtypes = config.getBoolean("include-subtypes", true);
        preventContainerDrop = config.getBoolean("prevent-container-drop", true);
        soundEnabled = config.getBoolean("sound-enabled", true);
        bedrockConfirmMode = config.getString("bedrock-confirm-mode", "FORM")
                .trim()
                .toUpperCase(Locale.ROOT);
        if (!"Q2".equals(bedrockConfirmMode)
                && !"FORM".equals(bedrockConfirmMode)
                && !"GUI".equals(bedrockConfirmMode)) {
            bedrockConfirmMode = "FORM";
        }
        confirmWindowSeconds = Math.max(1L, config.getLong("confirm-window-seconds", 3L));
        confirmWindowMillis = confirmWindowSeconds * 1000L;

        dropPickupDelayTicks = Math.max(0, config.getInt("drop-pickup-delay-ticks", 40));
        dropForwardVelocity = Math.max(0.0, config.getDouble("drop-forward-velocity", 0.45));
        dropUpwardVelocity = Math.max(0.0, config.getDouble("drop-upward-velocity", 0.25));

        autoUpdateOnJoin = config.getBoolean("auto-update-on-join",
                config.getBoolean("auto-clean-on-join", true));
        notifyJoinUpdate = config.getBoolean("notify-on-join-update",
                config.getBoolean("notify-on-join-clean", true));
        joinUpdateDelayTicks = Math.max(1L, config.getLong("update-on-join-delay-ticks",
                config.getLong("clean-on-join-delay-ticks", 40L)));

        itemUpdateMode = config.getString("item-update-mode", "REFORGE")
                .trim()
                .toUpperCase(Locale.ROOT);
        if (!"REFORGE".equals(itemUpdateMode) && !"CLEAN".equals(itemUpdateMode)) {
            itemUpdateMode = "REFORGE";
        }

        bypassWhenInventoryFull = config.getBoolean("bypass-when-inventory-full", true);
        saveCursorOnQuit = config.getBoolean("save-cursor-on-quit", true);

        bypassPermission = config.getString("bypass-permission", "antidrop.bypass");
        if (bypassPermission != null && bypassPermission.isBlank()) {
            bypassPermission = null;
        }

        firstDropMessages = readMessages("messages.first-drop", DEFAULT_FIRST_DROP);
        confirmedMessages = readMessages("messages.confirmed", DEFAULT_CONFIRMED);

        pendingDrops.clear();
        bedrockCooldowns.clear();
        closeAllConfirmGuis();
    }

    private void setupFloodgate() {
        try {
            Class<?> apiClass = Class.forName("org.geysermc.floodgate.api.FloodgateApi");
            floodgateApi = apiClass.getMethod("getInstance").invoke(null);
            floodgateIsPlayer = apiClass.getMethod("isFloodgatePlayer", UUID.class);
        } catch (Throwable ignored) {
            floodgateApi = null;
            floodgateIsPlayer = null;
        }

        bedrockFormSender = null;
        if (getServer().getPluginManager().getPlugin("floodgate") != null) {
            try {
                // Loaded reflectively so AntiDrop still starts if Floodgate is absent.
                Class<?> senderClass = Class.forName("com.liemvn.antidrop.FloodgateFormSender");
                bedrockFormSender = (BedrockFormSender) senderClass.getDeclaredConstructor().newInstance();
            } catch (Throwable ignored) {
                bedrockFormSender = null;
            }
        }
    }

    private void closeAllConfirmGuis() {
        List<ConfirmGui> guis = new ArrayList<>(bedrockConfirmations.values());
        bedrockConfirmations.clear();
        for (ConfirmGui gui : guis) {
            if (gui.getSource() == DropSource.CURSOR && !gui.isCompleted()) {
                undoCursorConfirmation(gui);
            }
            gui.closeSilently();
        }
    }

    public boolean isBedrockPlayer(Player player) {
        if (player == null) {
            return false;
        }

        if (floodgateApi != null && floodgateIsPlayer != null) {
            try {
                Object result = floodgateIsPlayer.invoke(floodgateApi, player.getUniqueId());
                if (Boolean.TRUE.equals(result)) {
                    return true;
                }
            } catch (Throwable ignored) {
                // Fall through to the UUID check.
            }
        }

        // Floodgate UUIDs for Bedrock players always start with this prefix.
        return player.getUniqueId().toString().startsWith("00000000-0000-0000-0009-");
    }

    public boolean shouldUseBedrockConfirm() {
        return !"Q2".equals(bedrockConfirmMode);
    }

    public boolean hasPendingBedrockConfirmation(Player player) {
        return bedrockConfirmations.containsKey(player.getUniqueId());
    }

    private boolean isBedrockCoolingDown(Player player) {
        Long last = bedrockCooldowns.get(player.getUniqueId());
        return last != null && System.currentTimeMillis() - last < BEDROCK_CONFIRM_COOLDOWN_MS;
    }

    private void markBedrockAction(Player player) {
        bedrockCooldowns.put(player.getUniqueId(), System.currentTimeMillis());
    }

    /**
     * Used for Bedrock Q/drop-key events when FORM or GUI mode is selected.
     *
     * @return true if the event was consumed (form sent or GUI queued).
     */
    public boolean openBedrockConfirmation(Player player, ItemStack item, DropSource source,
                                           int slot, Inventory sourceInventory, int amount) {
        if ("Q2".equals(bedrockConfirmMode) || item == null || item.getType().isAir()) {
            return false;
        }

        UUID uuid = player.getUniqueId();
        if (bedrockConfirmations.containsKey(uuid) || isBedrockCoolingDown(player)) {
            return true;
        }

        ConfirmGui gui = new ConfirmGui(this, player, item.clone(), source, slot, sourceInventory,
                Math.max(1, amount));

        if ("FORM".equals(bedrockConfirmMode)) {
            if (bedrockFormSender == null) {
                return false;
            }
            bedrockConfirmations.put(uuid, gui);
            if (sendBedrockForm(player, gui)) {
                return true;
            }
            bedrockConfirmations.remove(uuid, gui);
            return false;
        }

        bedrockConfirmations.put(uuid, gui);
        openChestGui(player, gui);
        return true;
    }

    /**
     * Bedrock/PE players drop items by dragging them outside the inventory.
     * The item is on the cursor, so take it off the cursor, ask for
     * confirmation, then drop or return it.
     *
     * @return true if the item was taken and a confirmation was opened.
     */
    public boolean openCursorConfirmation(Player player, ItemStack item,
                                          Inventory sourceInventory, int sourceSlot) {
        if (item == null || item.getType().isAir()) {
            return false;
        }

        UUID uuid = player.getUniqueId();
        if (bedrockConfirmations.containsKey(uuid) || isBedrockCoolingDown(player)) {
            return false;
        }

        // A drag-out may also fire a PlayerDropItemEvent; clear any Q2 state.
        pendingDrops.remove(uuid);

        Inventory source = sourceSlot >= 0 ? sourceInventory : null;
        int slot = source != null ? sourceSlot : -1;

        ConfirmGui gui = new ConfirmGui(this, player, item.clone(), DropSource.CURSOR, slot, source,
                Math.max(1, item.getAmount()));
        bedrockConfirmations.put(uuid, gui);

        if (bedrockFormSender != null && sendBedrockForm(player, gui)) {
            return true;
        }

        openChestGui(player, gui);
        return true;
    }

    private boolean sendBedrockForm(Player player, ConfirmGui gui) {
        String content = "Bạn có chắc muốn vứt:\n"
                + getDisplayNamePlain(gui.getItem())
                + "\nSố lượng: " + gui.getAmount()
                + "\n\nItem sẽ rơi ra ngoài. Bấm HỦY để giữ lại.";

        return bedrockFormSender.send(player, "Xác nhận vứt đồ", content,
                "XÁC NHẬN VỨT", "HỦY",
                () -> Bukkit.getScheduler().runTask(this, () -> confirmGui(player, gui)),
                () -> Bukkit.getScheduler().runTask(this, () -> cancelGui(player, gui)));
    }

    private void openChestGui(Player player, ConfirmGui gui) {
        UUID uuid = player.getUniqueId();
        Bukkit.getScheduler().runTask(this, () -> {
            if (!player.isOnline()) {
                bedrockConfirmations.remove(uuid, gui);
                if (gui.getSource() == DropSource.CURSOR) {
                    returnCursorItem(player, gui.getItem());
                }
                return;
            }
            if (bedrockConfirmations.get(uuid) != gui) {
                return;
            }
            gui.open();
        });
    }

    public void confirmGui(Player player, ConfirmGui gui) {
        if (!bedrockConfirmations.remove(player.getUniqueId(), gui)) {
            if (player.isOnline()) {
                player.closeInventory();
            }
            return;
        }

        markBedrockAction(player);
        gui.markCompleted();
        if (player.isOnline()) {
            player.closeInventory();
        }
        Bukkit.getScheduler().runTask(this, () -> performConfirmedDrop(player, gui));
    }

    public void cancelGui(Player player, ConfirmGui gui) {
        if (bedrockConfirmations.remove(player.getUniqueId(), gui)) {
            markBedrockAction(player);
            gui.markCompleted();
            if (gui.getSource() == DropSource.CURSOR) {
                undoCursorConfirmation(gui);
            }
        }
        if (player.isOnline()) {
            player.closeInventory();
        }
    }

    public void handleGuiClose(Player player, ConfirmGui gui) {
        if (bedrockConfirmations.remove(player.getUniqueId(), gui)) {
            markBedrockAction(player);
            gui.markCompleted();
            if (gui.getSource() == DropSource.CURSOR) {
                undoCursorConfirmation(gui);
            }
        }
    }

    public void handleQuit(Player player) {
        saveCursorItem(player);
        clearPending(player.getUniqueId());
        bedrockCooldowns.remove(player.getUniqueId());
        ConfirmGui gui = bedrockConfirmations.remove(player.getUniqueId());
        if (gui != null) {
            gui.markCompleted();
            if (gui.getSource() == DropSource.CURSOR) {
                undoCursorConfirmation(gui);
            }
        }
    }

    private void saveCursorItem(Player player) {
        if (!saveCursorOnQuit) {
            return;
        }

        ItemStack cursor = player.getItemOnCursor();
        if (cursor == null || cursor.getType().isAir()) {
            return;
        }

        player.setItemOnCursor(null);

        Map<Integer, ItemStack> leftovers = player.getInventory().addItem(cursor);
        for (ItemStack leftover : leftovers.values()) {
            Map<Integer, ItemStack> enderLeftovers = player.getEnderChest().addItem(leftover);
            for (ItemStack enderLeftover : enderLeftovers.values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), enderLeftover);
            }
        }
    }

    private void undoCursorConfirmation(ConfirmGui gui) {
        Inventory sourceInventory = gui.getSourceInventory();
        int sourceSlot = gui.getSlot();
        if (sourceInventory != null
                && sourceSlot >= 0
                && isSameItem(sourceInventory.getItem(sourceSlot), gui.getItem())) {
            // The original item is still in the inventory; just discard the
            // copy that was taken from the cursor.
            return;
        }
        returnCursorItem(gui.getPlayer(), gui.getItem());
    }

    public void returnCursorItem(Player player, ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return;
        }

        if (!player.isOnline()) {
            player.getWorld().dropItemNaturally(player.getLocation(), item);
            return;
        }

        Map<Integer, ItemStack> leftovers = player.getInventory().addItem(item);
        if (leftovers.isEmpty()) {
            return;
        }

        ItemStack leftover = leftovers.values().iterator().next();
        ItemStack cursor = player.getItemOnCursor();
        if (cursor == null || cursor.getType().isAir()) {
            player.setItemOnCursor(leftover);
        } else {
            player.getWorld().dropItemNaturally(player.getLocation(), leftover);
        }
    }

    private void performConfirmedDrop(Player player, ConfirmGui gui) {
        if (!player.isOnline()) {
            return;
        }

        // Dragged outside the inventory: the item was already removed from the
        // cursor and is held by this confirmation object.
        if (gui.getSource() == DropSource.CURSOR) {
            ItemStack cursor = player.getItemOnCursor();
            if (isSameItem(cursor, gui.getItem())) {
                player.setItemOnCursor(null);
            }

            Inventory sourceInventory = gui.getSourceInventory();
            int sourceSlot = gui.getSlot();
            ItemStack sourceItem = sourceInventory != null && sourceSlot >= 0
                    ? sourceInventory.getItem(sourceSlot)
                    : null;

            ItemStack dropped;
            if (isSameItem(sourceItem, gui.getItem())) {
                // On Bedrock the original can still be in the hotbar/chest
                // while a copy was on the cursor. Remove the original so the
                // notification and the actual inventory stay in sync.
                int amount = Math.min(gui.getAmount(), sourceItem.getAmount());
                dropped = sourceItem.clone();
                dropped.setAmount(amount);

                if (sourceItem.getAmount() > amount) {
                    sourceItem.setAmount(sourceItem.getAmount() - amount);
                    sourceInventory.setItem(sourceSlot, sourceItem);
                } else {
                    sourceInventory.setItem(sourceSlot, null);
                }
            } else {
                dropped = gui.getItem().clone();
            }

            dropConfirmedItem(player, dropped);
            sendConfirmedMessage(player, dropped);
            playSound(player, true);
            return;
        }

        Inventory inventory = gui.getSource() == DropSource.PLAYER_DROP
                ? player.getInventory()
                : gui.getSourceInventory();
        if (inventory == null) {
            player.sendMessage(color("&c[ʟɪᴇᴍᴠɴ] &cKhông tìm thấy vật phẩm để vứt."));
            return;
        }

        int slot = gui.getSlot();
        ItemStack current = inventory.getItem(slot);
        if (!isSameItem(current, gui.getItem())) {
            int found = findSameItem(inventory, gui.getItem());
            if (found == -1 && gui.getSource() == DropSource.PLAYER_DROP) {
                found = findSameItem(player.getInventory(), gui.getItem());
            }
            if (found == -1) {
                player.sendMessage(color("&c[ʟɪᴇᴍᴠɴ] &cVật phẩm đã thay đổi hoặc không còn trong túi."));
                return;
            }
            slot = found;
            current = inventory.getItem(slot);
        }

        if (current == null || current.getType().isAir()) {
            player.sendMessage(color("&c[ʟɪᴇᴍᴠɴ] &cKhông tìm thấy vật phẩm để vứt."));
            return;
        }

        int amount = Math.min(gui.getAmount(), current.getAmount());
        if (amount <= 0) {
            return;
        }

        ItemStack dropped = current.clone();
        dropped.setAmount(amount);

        if (current.getAmount() > amount) {
            current.setAmount(current.getAmount() - amount);
            inventory.setItem(slot, current);
        } else {
            inventory.setItem(slot, null);
        }

        dropConfirmedItem(player, dropped);
        sendConfirmedMessage(player, dropped);
        playSound(player, true);
    }

    public void boostDroppedItem(Player player, Item itemEntity) {
        if (itemEntity == null || itemEntity.isDead()) {
            return;
        }

        Vector horizontal = player.getLocation().getDirection();
        horizontal.setY(0);
        if (horizontal.lengthSquared() < 0.01) {
            horizontal = new Vector(0, 0, 1);
        }
        horizontal.normalize();

        Vector velocity = horizontal.multiply(dropForwardVelocity);
        velocity.setY(dropUpwardVelocity);
        itemEntity.setVelocity(velocity);
        itemEntity.setPickupDelay(dropPickupDelayTicks);
    }

    private void dropConfirmedItem(Player player, ItemStack item) {
        ItemStack dropped = stripMmoItemsAntiDrop(item).getItem();

        Vector horizontal = player.getLocation().getDirection();
        horizontal.setY(0);
        if (horizontal.lengthSquared() < 0.01) {
            horizontal = new Vector(0, 0, 1);
        }
        horizontal.normalize();

        Location base = player.getLocation().add(0, 1.2, 0);
        Location dropLocation = base.add(horizontal.clone().multiply(0.8));

        Vector velocity = horizontal.multiply(dropForwardVelocity);
        velocity.setY(dropUpwardVelocity);

        Item itemEntity = player.getWorld().dropItem(dropLocation, dropped);
        itemEntity.setVelocity(velocity);
        itemEntity.setPickupDelay(dropPickupDelayTicks);
    }

    public int findSameItem(Inventory inventory, ItemStack target) {
        ItemStack[] contents = inventory.getContents();
        for (int i = 0; i < contents.length; i++) {
            if (isSameItem(contents[i], target)) {
                return i;
            }
        }
        return -1;
    }

    public boolean isSameItem(ItemStack first, ItemStack second) {
        if (first == null || second == null || first.getType().isAir() || second.getType().isAir()) {
            return false;
        }
        if (first.getType() != second.getType()) {
            return false;
        }

        try {
            Type firstType = MMOItems.getType(first);
            Type secondType = MMOItems.getType(second);
            return firstType != null
                    && secondType != null
                    && firstType.getId().equals(secondType.getId())
                    && Objects.equals(MMOItems.getID(first), MMOItems.getID(second));
        } catch (RuntimeException exception) {
            return false;
        }
    }

    private void sendConfirmedMessage(Player player, ItemStack stack) {
        try {
            Type type = MMOItems.getType(stack);
            if (type != null) {
                sendMessages(player, confirmedMessages, stack, type, MMOItems.getID(stack));
            }
        } catch (RuntimeException ignored) {
            // The item was already dropped; failing to send a message is harmless.
        }
    }

    private String color(String text) {
        return ChatColor.translateAlternateColorCodes('&', text);
    }

    /**
     * Called by the listener whenever the player tries to throw an item away.
     *
     * @return true if the drop must be cancelled, false if it may continue.
     */
    public boolean shouldCancelDrop(Player player, ItemStack stack, DropSource source, int slot) {
        UUID uuid = player.getUniqueId();

        if (stack == null || stack.getType().isAir()) {
            pendingDrops.remove(uuid);
            return false;
        }

        Type type;
        try {
            type = MMOItems.getType(stack);
        } catch (RuntimeException exception) {
            getLogger().warning("Khong doc duoc MMOItems type cua item "
                    + stack.getType() + ": " + exception.getMessage());
            pendingDrops.remove(uuid);
            return false;
        }

        // Khong phai MMOItems item hoac type khong nam trong danh sach bao ve.
        if (type == null || !isProtectedType(type)) {
            pendingDrops.remove(uuid);
            return false;
        }

        if (isDisabledWorld(player.getWorld()) || canBypass(player)) {
            pendingDrops.remove(uuid);
            return false;
        }

        boolean bedrock = isBedrockPlayer(player);
        if (bedrock && isBedrockCoolingDown(player)) {
            pendingDrops.remove(uuid);
            return true;
        }

        String itemId = MMOItems.getID(stack);
        long now = System.currentTimeMillis();
        PendingDrop pending = pendingDrops.get(uuid);
        boolean relaxed = bedrock;

        // Q lan 2: dung item, dung slot, dung thoi gian -> cho phep vut.
        if (pending != null && !pending.isExpired(now)
                && pending.matches(stack, type.getId(), itemId, source, slot, relaxed)) {
            pendingDrops.remove(uuid);
            if (bedrock) {
                markBedrockAction(player);
            }
            sendMessages(player, confirmedMessages, stack, type, itemId);
            playSound(player, true);
            return false;
        }

        // Q lan 1 (hoac item/slot/thoi gian khong khop): huy va yeu cau xac nhan.
        pendingDrops.put(uuid, new PendingDrop(
                type.getId(),
                itemId,
                stack.getType(),
                stack.getAmount(),
                source,
                slot,
                now + confirmWindowMillis
        ));
        sendMessages(player, firstDropMessages, stack, type, itemId);
        playSound(player, false);
        return true;
    }

    public void clearPending(UUID uuid) {
        pendingDrops.remove(uuid);
    }

    public boolean isPreventContainerDrop() {
        return preventContainerDrop;
    }

    /**
     * If storage is full, allow the drop without confirmation. When a player
     * drops from a hotbar slot, that slot is already empty when the event is
     * fired, so includeDroppedSlot treats "only the freed slot is empty" as
     * full.
     */
    public boolean shouldBypassWhenFull(Player player, boolean includeDroppedSlot) {
        if (!bypassWhenInventoryFull) {
            return false;
        }

        int empty = 0;
        for (ItemStack item : player.getInventory().getStorageContents()) {
            if (item == null || item.getType().isAir()) {
                empty++;
                if (empty > 1) {
                    return false;
                }
            }
        }

        return empty == 0 || (includeDroppedSlot && empty == 1);
    }

    public boolean isProtectedItem(ItemStack stack) {
        if (stack == null || stack.getType().isAir()) {
            return false;
        }

        try {
            Type type = MMOItems.getType(stack);
            return type != null && isProtectedType(type);
        } catch (RuntimeException exception) {
            return false;
        }
    }

    /**
     * @return true if the item still carries MMOItems' own DISABLE_DROP stat.
     */
    public boolean hasMmoItemsAntiDrop(ItemStack stack) {
        if (stack == null || stack.getType().isAir()) {
            return false;
        }

        try {
            return NBTItem.get(stack).hasTag(MMOITEMS_DISABLE_DROP_TAG);
        } catch (RuntimeException exception) {
            return false;
        }
    }

    /**
     * Removes MMOItems' old anti-drop stat from an item and updates the old
     * "(Không thể rơi)" lore line to the new double-Q behaviour.
     * <p>
     * This is used both for items generated before the config was cleaned and
     * for the /antidrop clean command.
     */
    public StripResult stripMmoItemsAntiDrop(ItemStack stack) {
        if (stack == null || stack.getType().isAir()) {
            return new StripResult(stack, false);
        }

        ItemStack result = stack;
        boolean changed = false;

        try {
            NBTItem nbt = NBTItem.get(result);
            if (nbt.hasTag(MMOITEMS_DISABLE_DROP_TAG)) {
                nbt = nbt.removeTag(MMOITEMS_DISABLE_DROP_TAG);
                result = nbt.getItem();
                changed = true;
            }
        } catch (RuntimeException exception) {
            getLogger().warning("Khong the xoa MMOItems DISABLE_DROP: " + exception.getMessage());
            return new StripResult(stack, false);
        }

        ItemMeta meta = result.getItemMeta();
        if (meta != null && meta.hasLore()) {
            List<String> lore = meta.getLore();
            if (lore != null) {
                List<String> updated = new ArrayList<>(lore.size());
                boolean loreChanged = false;
                for (String line : lore) {
                    if (line != null && line.contains(OLD_DROP_LORE)) {
                        updated.add(line.replace(OLD_DROP_LORE, NEW_DROP_LORE));
                        loreChanged = true;
                    } else {
                        updated.add(line);
                    }
                }

                if (loreChanged) {
                    meta.setLore(updated);
                    result.setItemMeta(meta);
                    changed = true;
                }
            }
        }

        return new StripResult(result, changed);
    }

    public void scheduleJoinUpdate(Player player) {
        if (!autoUpdateOnJoin) {
            return;
        }

        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (!player.isOnline()) {
                return;
            }

            int updated = "CLEAN".equals(itemUpdateMode)
                    ? cleanPlayer(player)
                    : updatePlayerItems(player);

            if (updated > 0 && notifyJoinUpdate) {
                player.sendMessage(color("&a[ʟɪᴇᴍᴠɴ] &aĐã cập nhật &e"
                        + updated + " &avật phẩm."));
            }
        }, joinUpdateDelayTicks);
    }

    private int cleanPlayer(Player player) {
        int cleaned = 0;

        PlayerInventory inventory = player.getInventory();
        ItemStack[] contents = inventory.getContents();
        for (int i = 0; i < contents.length; i++) {
            StripResult result = stripMmoItemsAntiDrop(contents[i]);
            if (result.isChanged()) {
                inventory.setItem(i, result.getItem());
                cleaned++;
            }
        }

        ItemStack[] enderChest = player.getEnderChest().getContents();
        for (int i = 0; i < enderChest.length; i++) {
            StripResult result = stripMmoItemsAntiDrop(enderChest[i]);
            if (result.isChanged()) {
                player.getEnderChest().setItem(i, result.getItem());
                cleaned++;
            }
        }

        StripResult cursor = stripMmoItemsAntiDrop(player.getItemOnCursor());
        if (cursor.isChanged()) {
            player.setItemOnCursor(cursor.getItem());
            cleaned++;
        }

        return cleaned;
    }

    /**
     * Fully reforges every MMOItems item in the player's inventory, ender
     * chest and cursor using MMOItems' own revision settings.
     *
     * @return number of items that changed.
     */
    public int updatePlayerItems(Player player) {
        int updated = 0;

        PlayerInventory inventory = player.getInventory();
        updated += updateInventory(player, inventory);
        updated += updateInventory(player, player.getEnderChest());

        UpdateResult cursor = updateItem(player, player.getItemOnCursor());
        if (cursor.isChanged()) {
            player.setItemOnCursor(cursor.getItem());
            updated++;
        }

        return updated;
    }

    private int updateInventory(Player player, Inventory inventory) {
        int updated = 0;
        ItemStack[] contents = inventory.getContents();

        for (int i = 0; i < contents.length; i++) {
            UpdateResult result = updateItem(player, contents[i]);
            if (result.isChanged()) {
                inventory.setItem(i, result.getItem());
                updated++;
            }
        }

        return updated;
    }

    private UpdateResult updateItem(Player player, ItemStack stack) {
        if (stack == null || stack.getType().isAir()) {
            return UpdateResult.unchanged(stack);
        }

        try {
            Type type = MMOItems.getType(stack);
            if (type == null) {
                StripResult clean = stripMmoItemsAntiDrop(stack);
                return clean.isChanged()
                        ? new UpdateResult(clean.getItem(), true)
                        : UpdateResult.unchanged(stack);
            }

            MMOItemReforger reforger = new MMOItemReforger(stack);
            if (!reforger.hasTemplate()) {
                StripResult clean = stripMmoItemsAntiDrop(stack);
                return clean.isChanged()
                        ? new UpdateResult(clean.getItem(), true)
                        : UpdateResult.unchanged(stack);
            }

            ReforgeOptions options = MMOItems.plugin.getLanguage().revisionOptions;
            if (options == null) {
                options = new ReforgeOptions();
            }

            int originalAmount = stack.getAmount();
            if (!reforger.reforge(options, player)) {
                StripResult clean = stripMmoItemsAntiDrop(stack);
                return clean.isChanged()
                        ? new UpdateResult(clean.getItem(), true)
                        : UpdateResult.unchanged(stack);
            }

            ItemStack result = reforger.getResult();
            if (result == null || result.getType().isAir()) {
                return UpdateResult.unchanged(stack);
            }

            if (result.getAmount() != originalAmount) {
                result.setAmount(Math.min(originalAmount, result.getMaxStackSize()));
            }

            // MMOItems may return removed gems/items; give them back.
            for (ItemStack extra : new ArrayList<>(reforger.getReforgingOutput())) {
                giveExtraItem(player, extra);
            }
            reforger.clearReforgingOutput();

            result = stripMmoItemsAntiDrop(result).getItem();
            return new UpdateResult(result, true);
        } catch (Throwable exception) {
            getLogger().warning("Khong the cap nhat item " + stack.getType()
                    + ": " + exception.getMessage());
            return UpdateResult.unchanged(stack);
        }
    }

    private void giveExtraItem(Player player, ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return;
        }

        Map<Integer, ItemStack> leftovers = player.getInventory().addItem(item);
        for (ItemStack leftover : leftovers.values()) {
            player.getWorld().dropItemNaturally(player.getLocation(), leftover);
        }
    }

    private static final class UpdateResult {
        private final ItemStack item;
        private final boolean changed;

        private UpdateResult(ItemStack item, boolean changed) {
            this.item = item;
            this.changed = changed;
        }

        private static UpdateResult unchanged(ItemStack item) {
            return new UpdateResult(item, false);
        }

        private ItemStack getItem() {
            return item;
        }

        private boolean isChanged() {
            return changed;
        }
    }

    private boolean isProtectedType(Type type) {
        String id = type.getId();
        if (protectedTypes.contains(id)) {
            return true;
        }

        if (!includeSubtypes) {
            return false;
        }

        Type supertype = type.getSupertype();
        return supertype != null && protectedTypes.contains(supertype.getId());
    }

    private boolean isDisabledWorld(World world) {
        return world != null && disabledWorlds.contains(world.getName().toLowerCase(Locale.ROOT));
    }

    private boolean canBypass(Player player) {
        return bypassPermission != null && player.hasPermission(bypassPermission);
    }

    private void sendMessages(Player player, List<String> messages, ItemStack stack, Type type, String itemId) {
        // Bedrock does not render Java hex colours, so keep the plain name there.
        String itemName = isBedrockPlayer(player)
                ? getDisplayNamePlain(stack)
                : getDisplayNameColored(stack);
        for (String line : messages) {
            if (line == null) {
                continue;
            }
            String formatted = line
                    .replace("{player}", player.getName())
                    .replace("{item}", itemName)
                    .replace("{type}", type.getId())
                    .replace("{id}", itemId == null ? "?" : itemId)
                    .replace("{seconds}", Long.toString(confirmWindowSeconds));
            player.sendMessage(ChatColor.translateAlternateColorCodes('&', formatted));
        }
    }

    private String getDisplayNameColored(ItemStack stack) {
        ItemMeta meta = stack.getItemMeta();
        if (meta != null && meta.hasDisplayName()) {
            String displayName = meta.getDisplayName();
            if (displayName != null && !ChatColor.stripColor(displayName).isBlank()) {
                return displayName;
            }
        }
        return stack.getType().name();
    }

    private String getDisplayNamePlain(ItemStack stack) {
        String displayName = getDisplayNameColored(stack);
        String plain = ChatColor.stripColor(displayName);
        return plain == null || plain.isBlank() ? stack.getType().name() : plain;
    }

    private void playSound(Player player, boolean confirmed) {
        if (!soundEnabled) {
            return;
        }

        try {
            Sound sound = confirmed ? Sound.ENTITY_ITEM_PICKUP : Sound.BLOCK_NOTE_BLOCK_PLING;
            player.playSound(player.getLocation(), sound, 0.8f, confirmed ? 1.4f : 1.0f);
        } catch (Throwable ignored) {
            // Sound names can differ between server versions; never break dropping because of it.
        }
    }

    private List<String> readMessages(String path, List<String> fallback) {
        List<String> messages = getConfig().getStringList(path);
        if (messages.isEmpty()) {
            return fallback;
        }
        return Collections.unmodifiableList(new ArrayList<>(messages));
    }

    private String normalizeTypeId(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.trim()
                .toUpperCase(Locale.ROOT)
                .replace('-', '_')
                .replace(' ', '_');
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("antidrop.admin")) {
            sender.sendMessage(ChatColor.translateAlternateColorCodes('&',
                    "&c[ʟɪᴇᴍᴠɴ] &cBạn không có quyền sử dụng lệnh này."));
            return true;
        }

        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            reloadSettings();
            sender.sendMessage(ChatColor.translateAlternateColorCodes('&',
                    "&a[ʟɪᴇᴍᴠɴ] &aĐã reload config. Đang bảo vệ &e"
                            + protectedTypes.size() + " &atype."));
            return true;
        }

        if (args.length >= 1
                && (args[0].equalsIgnoreCase("clean") || args[0].equalsIgnoreCase("update"))) {
            boolean reforge = args[0].equalsIgnoreCase("update");

            if (args.length >= 2 && args[1].equalsIgnoreCase("all")) {
                int total = 0;
                for (Player online : Bukkit.getOnlinePlayers()) {
                    total += reforge ? updatePlayerItems(online) : cleanPlayer(online);
                }
                sender.sendMessage(ChatColor.translateAlternateColorCodes('&',
                        "&a[ʟɪᴇᴍᴠɴ] &aĐã " + (reforge ? "cập nhật" : "làm sạch")
                                + " &e" + total + " &avật phẩm của tất cả player online."));
                return true;
            }

            Player target;
            if (args.length >= 2) {
                target = Bukkit.getPlayerExact(args[1]);
            } else if (sender instanceof Player player) {
                target = player;
            } else {
                target = null;
            }

            if (target == null) {
                sender.sendMessage(ChatColor.translateAlternateColorCodes('&',
                        "&c[ʟɪᴇᴍᴠɴ] &cKhông tìm thấy player."));
                return true;
            }

            int changed = reforge ? updatePlayerItems(target) : cleanPlayer(target);
            sender.sendMessage(ChatColor.translateAlternateColorCodes('&',
                    "&a[ʟɪᴇᴍᴠɴ] &aĐã " + (reforge ? "cập nhật" : "làm sạch")
                            + " &e" + changed + " &avật phẩm của &e" + target.getName() + "&a."));
            return true;
        }

        sender.sendMessage(ChatColor.translateAlternateColorCodes('&',
                "&e[ʟɪᴇᴍᴠɴ] &fSử dụng: &c/" + label + " reload &f| &c/" + label
                        + " update [player|all] &f| &c/" + label + " clean [player|all]"));
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("antidrop.admin")) {
            return Collections.emptyList();
        }
        if (args.length == 1) {
            String input = args[0].toLowerCase(Locale.ROOT);
            List<String> options = new ArrayList<>(2);
            if ("reload".startsWith(input)) {
                options.add("reload");
            }
            if ("clean".startsWith(input)) {
                options.add("clean");
            }
            if ("update".startsWith(input)) {
                options.add("update");
            }
            return options;
        }

        if (args.length == 2
                && (args[0].equalsIgnoreCase("clean") || args[0].equalsIgnoreCase("update"))) {
            String input = args[1].toLowerCase(Locale.ROOT);
            List<String> options = new ArrayList<>();
            if ("all".startsWith(input)) {
                options.add("all");
            }
            for (Player online : Bukkit.getOnlinePlayers()) {
                if (online.getName().toLowerCase(Locale.ROOT).startsWith(input)) {
                    options.add(online.getName());
                }
            }
            return options;
        }

        return Collections.emptyList();
    }

    public static final class StripResult {
        private final ItemStack item;
        private final boolean changed;

        private StripResult(ItemStack item, boolean changed) {
            this.item = item;
            this.changed = changed;
        }

        public ItemStack getItem() {
            return item;
        }

        public boolean isChanged() {
            return changed;
        }
    }

    public enum DropSource {
        PLAYER_DROP,
        INVENTORY_CLICK,
        CURSOR
    }

    private static final class PendingDrop {
        private final String typeId;
        private final String itemId;
        private final Material material;
        private final int amount;
        private final DropSource source;
        private final int slot;
        private final long expiresAt;

        private PendingDrop(String typeId, String itemId, Material material, int amount,
                            DropSource source, int slot, long expiresAt) {
            this.typeId = typeId;
            this.itemId = itemId;
            this.material = material;
            this.amount = amount;
            this.source = source;
            this.slot = slot;
            this.expiresAt = expiresAt;
        }

        private boolean isExpired(long now) {
            return now >= expiresAt;
        }

        private boolean matches(ItemStack stack, String typeId, String itemId,
                                DropSource source, int slot, boolean relaxed) {
            if (material != stack.getType()
                    || !Objects.equals(this.typeId, typeId)
                    || !Objects.equals(this.itemId, itemId)) {
                return false;
            }

            // Bedrock can report a different slot/source between the two drop
            // actions, so only compare the item identity there.
            if (relaxed) {
                return true;
            }

            return amount == stack.getAmount()
                    && this.source == source
                    && this.slot == slot;
        }
    }
}