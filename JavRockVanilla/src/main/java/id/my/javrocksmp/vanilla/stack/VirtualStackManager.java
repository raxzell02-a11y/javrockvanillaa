package id.my.javrocksmp.vanilla.stack;

import id.my.javrocksmp.vanilla.JavRockVanillaPlugin;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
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

        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            NamespacedKey k = plugin.getVirtualCountKey();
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
        if (item == null || !item.hasItemMeta()) return 0;
        Integer stored = item.getItemMeta().getPersistentDataContainer().get(plugin.getVirtualCountKey(), PersistentDataType.INTEGER);
        return stored != null ? stored : item.getAmount();
    }

    public void setVirtualCount(ItemStack item, int totalCount) {
        if (item == null || item.getType().isAir()) return;
        int clamped = Math.max(1, Math.min(getMaxStack(), totalCount));
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return;
        meta.getPersistentDataContainer().set(plugin.getVirtualCountKey(), PersistentDataType.INTEGER, clamped);

        List<Component> lore = meta.hasLore() ? new ArrayList<>(meta.lore()) : new ArrayList<>();
        lore.removeIf(line -> PlainTextComponentSerializer.plainText().serialize(line).startsWith("Stack: "));
        lore.add(Component.text("Stack: " + clamped + " / " + getMaxStack(), NamedTextColor.AQUA)
                .decoration(TextDecoration.ITALIC, false));
        meta.lore(lore);
        item.setItemMeta(meta);

        // Keep vanilla amount <= 64 for Bedrock/Geyser packet safety
        item.setAmount(Math.min(64, clamped));
    }

    public boolean isSameVirtualType(ItemStack a, ItemStack b) {
        if (a == null || b == null || a.getType() != b.getType()) return false;
        ItemMeta ma = a.getItemMeta();
        ItemMeta mb = b.getItemMeta();
        if (ma == null || mb == null) return true;
        NamespacedKey vk = plugin.getVirtualCountKey();
        ItemMeta ca = ma.clone();
        ItemMeta cb = mb.clone();
        ca.getPersistentDataContainer().remove(vk);
        cb.getPersistentDataContainer().remove(vk);
        ca.lore(null);
        cb.lore(null);
        return ca.equals(cb);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        Item itemEntity = event.getItem();
        ItemStack incoming = itemEntity.getItemStack();
        if (!isStackableEligible(incoming)) return;

        int incomingAmount = getVirtualCount(incoming);
        Inventory inv = player.getInventory();
        int max = getMaxStack();

        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack slot = inv.getItem(i);
            if (slot == null || slot.getType().isAir()) continue;
            if (!isStackableEligible(slot) || !isSameVirtualType(slot, incoming)) continue;

            int current = getVirtualCount(slot);
            if (current < max) {
                int space = max - current;
                int move = Math.min(space, incomingAmount);
                setVirtualCount(slot, current + move);
                incomingAmount -= move;
                if (incomingAmount <= 0) {
                    event.setCancelled(true);
                    itemEntity.remove();
                    return;
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player)) return;
        ItemStack cursor = event.getCursor();
        ItemStack current = event.getCurrentItem();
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
    }
}
