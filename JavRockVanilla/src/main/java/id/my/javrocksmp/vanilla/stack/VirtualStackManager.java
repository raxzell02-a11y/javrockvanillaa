package id.my.javrocksmp.vanilla.stack;

import id.my.javrocksmp.vanilla.JavRockVanillaPlugin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.List;

public final class VirtualStackManager implements Listener {

    private final JavRockVanillaPlugin plugin;

    public VirtualStackManager(JavRockVanillaPlugin plugin) {
        this.plugin = plugin;
    }

    public int getMaxStack() {
        return Math.max(64, plugin.getConfig().getInt("stack.max-stack-size", 1000));
    }

    public boolean isStackableEligible(ItemStack item) {
        if (!plugin.getConfig().getBoolean("stack.enabled", true)) return false;
        if (item == null || item.getType().isAir()) return false;
        Material type = item.getType();
        if (type.getMaxStackSize() <= 1) return false;
        if (plugin.getConfig().getBoolean("stack.exclude-shulker-boxes", true) && type.name().endsWith("SHULKER_BOX")) {
            return false;
        }
        List<String> excluded = plugin.getConfig().getStringList("stack.excluded-materials");
        if (excluded.contains(type.name())) return false;

        ItemMeta meta = item.hasItemMeta() ? item.getItemMeta() : null;
        if (meta != null) {
            if (meta.getPersistentDataContainer().has(plugin.getBackpackIdKey(), PersistentDataType.STRING)) return false;
            if (meta.getPersistentDataContainer().has(plugin.getWaystoneKey(), PersistentDataType.BYTE)) return false;
            if (meta.getPersistentDataContainer().has(plugin.getBlastBookKey(), PersistentDataType.BYTE)) return false;
            if (plugin.getConfig().getBoolean("stack.exclude-damaged-items", true) && meta instanceof Damageable dmg && dmg.hasDamage()) {
                return false;
            }
        }
        return true;
    }

    public int getVirtualCount(ItemStack item) {
        if (item == null || item.getType().isAir()) return 0;
        if (!item.hasItemMeta()) return item.getAmount();
        Integer stored = item.getItemMeta().getPersistentDataContainer().get(plugin.getVirtualCountKey(), PersistentDataType.INTEGER);
        return stored != null ? Math.max(1, stored) : item.getAmount();
    }

    public void setVirtualCount(ItemStack item, int totalCount) {
        if (item == null || item.getType().isAir()) return;
        int clamped = Math.max(1, Math.min(getMaxStack(), totalCount));
        ItemMeta meta = item.hasItemMeta() ? item.getItemMeta() : Bukkit.getItemFactory().getItemMeta(item.getType());
        if (meta != null) {
            meta.getPersistentDataContainer().set(plugin.getVirtualCountKey(), PersistentDataType.INTEGER, clamped);

            List<Component> lore = meta.hasLore() ? new ArrayList<>(meta.lore()) : new ArrayList<>();
            lore.removeIf(line -> PlainTextComponentSerializer.plainText().serialize(line).startsWith("Stack: "));
            if (clamped > 1) {
                lore.add(Component.text("Stack: " + clamped + " / " + getMaxStack(), NamedTextColor.AQUA)
                        .decoration(TextDecoration.ITALIC, false));
            }
            meta.lore(lore);
            item.setItemMeta(meta);
        }

        // Jaga amount <= 64 agar aman untuk Bedrock/Geyser
        item.setAmount(Math.min(64, clamped));
    }

    public boolean isSameVirtualType(ItemStack a, ItemStack b) {
        if (a == null || b == null || a.getType() != b.getType()) return false;
        ItemMeta ma = a.hasItemMeta() ? a.getItemMeta() : null;
        ItemMeta mb = b.hasItemMeta() ? b.getItemMeta() : null;
        if (ma == null && mb == null) return true;

        NamespacedKey vk = plugin.getVirtualCountKey();
        ItemMeta ca = ma != null ? ma.clone() : Bukkit.getItemFactory().getItemMeta(a.getType());
        ItemMeta cb = mb != null ? mb.clone() : Bukkit.getItemFactory().getItemMeta(b.getType());
        if (ca == null || cb == null) return false;

        ca.getPersistentDataContainer().remove(vk);
        cb.getPersistentDataContainer().remove(vk);

        List<Component> loreA = ca.hasLore() ? new ArrayList<>(ca.lore()) : new ArrayList<>();
        List<Component> loreB = cb.hasLore() ? new ArrayList<>(cb.lore()) : new ArrayList<>();
        loreA.removeIf(line -> PlainTextComponentSerializer.plainText().serialize(line).startsWith("Stack: "));
        loreB.removeIf(line -> PlainTextComponentSerializer.plainText().serialize(line).startsWith("Stack: "));
        ca.lore(loreA.isEmpty() ? null : loreA);
        cb.lore(loreB.isEmpty() ? null : loreB);

        return ca.equals(cb);
    }

    private int mergeIntoInventory(Inventory inv, ItemStack incoming, int amountToAdd) {
        int max = getMaxStack();
        int remaining = amountToAdd;

        // Pass 1: gabungkan ke stack yang sama
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack slot = inv.getItem(i);
            if (slot == null || slot.getType().isAir()) continue;
            if (!isStackableEligible(slot) || !isSameVirtualType(slot, incoming)) continue;

            int current = getVirtualCount(slot);
            if (current < max) {
                int move = Math.min(max - current, remaining);
                setVirtualCount(slot, current + move);
                inv.setItem(i, slot);
                remaining -= move;
                if (remaining <= 0) return 0;
            }
        }

        // Pass 2: isi slot kosong
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack slot = inv.getItem(i);
            if (slot != null && !slot.getType().isAir()) continue;

            int move = Math.min(max, remaining);
            ItemStack placed = incoming.clone();
            setVirtualCount(placed, move);
            inv.setItem(i, placed);
            remaining -= move;
            if (remaining <= 0) return 0;
        }

        return remaining;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        Item itemEntity = event.getItem();
        ItemStack incoming = itemEntity.getItemStack();
        if (!isStackableEligible(incoming)) return;

        int incomingAmount = getVirtualCount(incoming);
        Inventory inv = player.getInventory();
        int remaining = mergeIntoInventory(inv, incoming, incomingAmount);

        event.setCancelled(true);
        if (remaining <= 0) {
            itemEntity.remove();
        } else {
            ItemStack left = incoming.clone();
            setVirtualCount(left, remaining);
            itemEntity.setItemStack(left);
        }
        Bukkit.getScheduler().runTask(plugin, player::updateInventory);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        Player player = event.getPlayer();
        EquipmentSlot handSlot = event.getHand();
        ItemStack item = player.getInventory().getItem(handSlot);
        if (!isStackableEligible(item)) return;

        int total = getVirtualCount(item);
        if (total <= 1) return;

        int nextTotal = total - 1;
        Bukkit.getScheduler().runTask(plugin, () -> {
            ItemStack current = player.getInventory().getItem(handSlot);
            if (current == null || current.getType().isAir()) return;
            if (nextTotal <= 0) {
                player.getInventory().setItem(handSlot, null);
            } else {
                setVirtualCount(current, nextTotal);
                player.getInventory().setItem(handSlot, current);
            }
            player.updateInventory();
        });
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (event.getClick() == ClickType.DOUBLE_CLICK || event.getAction() == InventoryAction.COLLECT_TO_CURSOR) {
            event.setCancelled(true);
            return;
        }

        ItemStack cursor = event.getCursor();
        ItemStack current = event.getCurrentItem();

        if (event.isShiftClick() && current != null && !current.getType().isAir() && isStackableEligible(current)) {
            Inventory top = event.getView().getTopInventory();
            Inventory bottom = event.getView().getBottomInventory();
            Inventory target = (event.getClickedInventory() != null && event.getClickedInventory().equals(top)) ? bottom : top;

            if (target != null && target != event.getClickedInventory()) {
                int amount = getVirtualCount(current);
                int left = mergeIntoInventory(target, current, amount);
                if (left < amount) {
                    event.setCancelled(true);
                    if (left <= 0) {
                        event.setCurrentItem(null);
                    } else {
                        ItemStack rem = current.clone();
                        setVirtualCount(rem, left);
                        event.setCurrentItem(rem);
                    }
                    Bukkit.getScheduler().runTask(plugin, player::updateInventory);
                    return;
                }
            }
        }

        if (cursor == null || current == null || cursor.getType().isAir() || current.getType().isAir()) return;
        if (!isStackableEligible(cursor) || !isStackableEligible(current)) return;
        if (!isSameVirtualType(cursor, current)) return;

        int max = getMaxStack();
        int curCount = getVirtualCount(current);
        int addCount = getVirtualCount(cursor);
        if (curCount >= max) return;

        event.setCancelled(true);
        int move = Math.min(max - curCount, addCount);
        setVirtualCount(current, curCount + move);
        int rem = addCount - move;
        if (rem <= 0) {
            event.getView().setCursor(null);
        } else {
            ItemStack left = cursor.clone();
            setVirtualCount(left, rem);
            event.getView().setCursor(left);
        }
        Bukkit.getScheduler().runTask(plugin, player::updateInventory);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInventoryDrag(InventoryDragEvent event) {
        ItemStack oldCursor = event.getOldCursor();
        if (isStackableEligible(oldCursor) && getVirtualCount(oldCursor) > 64) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        Item itemEntity = event.getItemDrop();
        ItemStack dropped = itemEntity.getItemStack();
        if (!isStackableEligible(dropped)) return;

        int total = getVirtualCount(dropped);
        if (total <= 1) return;

        ItemStack single = dropped.clone();
        setVirtualCount(single, 1);
        itemEntity.setItemStack(single);

        Player player = event.getPlayer();
        int slot = player.getInventory().getHeldItemSlot();
        ItemStack hand = player.getInventory().getItem(slot);
        if (isStackableEligible(hand) && isSameVirtualType(hand, dropped)) {
            int cur = getVirtualCount(hand);
            if (cur > 1) {
                setVirtualCount(hand, cur - 1);
                player.getInventory().setItem(slot, hand);
            } else {
                player.getInventory().setItem(slot, null);
            }
            Bukkit.getScheduler().runTask(plugin, player::updateInventory);
        }
    }
}
