package my.dangsus;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class SusGui implements Listener {

    private static final int SIZE = 54;
    private static final int PER = 45;
    private static final int PREV = 45;   // bottom-left
    private static final int INFO = 49;
    private static final int NEXT = 53;   // bottom-right

    private static class Holder implements InventoryHolder {
        final int page;
        final List<UUID> ids;

        Holder(int page, List<UUID> ids) {
            this.page = page;
            this.ids = ids;
        }

        @Override
        public Inventory getInventory() {
            return null;
        }
    }

    private final DangSus plugin;

    public SusGui(DangSus plugin) {
        this.plugin = plugin;
    }

    private String color(String s) {
        return ChatColor.translateAlternateColorCodes('&', s);
    }

    public void open(Player staff, int page) {
        List<Map.Entry<UUID, DangSus.Record>> list = plugin.sorted();
        int pages = Math.max(1, (int) Math.ceil(list.size() / (double) PER));
        page = Math.max(1, Math.min(page, pages));

        List<UUID> ids = new ArrayList<>();
        Inventory inv = Bukkit.createInventory(new Holder(page, ids), SIZE, color("&8[ &aDang&9Sus &8]"));

        ItemStack pane = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
        ItemMeta pm = pane.getItemMeta();
        pm.setDisplayName(" ");
        pane.setItemMeta(pm);
        for (int i = PER; i < SIZE; i++) inv.setItem(i, pane);

        int start = (page - 1) * PER;
        for (int i = 0; i < PER && start + i < list.size(); i++) {
            Map.Entry<UUID, DangSus.Record> en = list.get(start + i);
            ids.add(en.getKey());
            inv.setItem(i, head(en.getKey(), en.getValue()));
        }

        if (page > 1) {
            inv.setItem(PREV, button(Material.ARROW, "&e\u2190 Previous Page", "&7Go to page " + (page - 1)));
        }
        if (page < pages) {
            inv.setItem(NEXT, button(Material.ARROW, "&eNext Page \u2192", "&7Go to page " + (page + 1)));
        }
        inv.setItem(INFO, button(Material.NETHER_STAR, "&a&lDang&9&lSus",
                "&7Page &f" + page + "&7/&f" + pages + " &8| &7Suspects: &f" + list.size()));

        staff.openInventory(inv);
    }

    private ItemStack button(Material mat, String name, String lore) {
        ItemStack item = new ItemStack(mat);
        ItemMeta m = item.getItemMeta();
        m.setDisplayName(color(name));
        m.setLore(List.of(color(lore)));
        item.setItemMeta(m);
        return item;
    }

    private ItemStack head(UUID id, DangSus.Record r) {
        ItemStack it = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta m = (SkullMeta) it.getItemMeta();
        m.setOwningPlayer(Bukkit.getOfflinePlayer(id));
        m.setDisplayName(color("&e" + r.name));

        List<String> lore = new ArrayList<>();
        boolean online = Bukkit.getPlayer(id) != null;
        lore.add(color("&7Total flags: &c" + r.total));
        lore.add(color("&7Status: " + (online ? "&aOnline" : "&cOffline")));
        lore.add("");
        lore.add(color("&7Suspected of:"));
        int shown = 0;
        for (Map.Entry<String, Integer> c : r.counts.entrySet()) {
            if (shown++ >= 8) {
                lore.add(color("&8..."));
                break;
            }
            lore.add(color("&8- &c" + DangSus.label(c.getKey()) + " &7x" + c.getValue()));
        }
        lore.add("");
        lore.add(color("&7Last: &f" + r.lastDetail));
        lore.add(color("&7When: &f" + ago(r.last)));
        lore.add("");
        lore.add(color("&aLeft click &7- teleport"));
        lore.add(color("&bRight click &7- spectator + teleport"));
        lore.add(color("&cShift click &7- clear flags"));
        m.setLore(lore);
        m.addItemFlags(ItemFlag.values());
        it.setItemMeta(m);
        return it;
    }

    private String ago(long t) {
        long s = Math.max(0, (System.currentTimeMillis() - t) / 1000);
        if (s < 60) return s + "s ago";
        if (s < 3600) return (s / 60) + "m ago";
        if (s < 86400) return (s / 3600) + "h ago";
        return (s / 86400) + "d ago";
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        Inventory top = e.getView().getTopInventory();
        if (!(top.getHolder() instanceof Holder h)) return;
        e.setCancelled(true);
        if (e.getClickedInventory() != top) return;
        if (!(e.getWhoClicked() instanceof Player staff)) return;
        if (!staff.hasPermission("dangsus.use")) return;

        int slot = e.getSlot();
        int page = h.page;

        if (slot == PREV) {
            Bukkit.getScheduler().runTask(plugin, () -> open(staff, page - 1));
            return;
        }
        if (slot == NEXT) {
            Bukkit.getScheduler().runTask(plugin, () -> open(staff, page + 1));
            return;
        }
        if (slot < 0 || slot >= h.ids.size()) return;

        UUID id = h.ids.get(slot);

        if (e.getClick().isShiftClick()) {
            if (!staff.hasPermission("dangsus.admin")) {
                staff.sendMessage(DangSus.msg("&cYou don't have permission."));
                return;
            }
            plugin.clear(id);
            Bukkit.getScheduler().runTask(plugin, () -> open(staff, page));
            return;
        }

        Player target = Bukkit.getPlayer(id);
        if (target == null) {
            staff.sendMessage(DangSus.msg("&cThat player is offline."));
            return;
        }
        if (e.getClick().isRightClick()) staff.setGameMode(GameMode.SPECTATOR);
        staff.closeInventory();
        staff.teleport(target.getLocation());
        staff.sendMessage(DangSus.msg("&7Teleported to &e" + target.getName() + "&7."));
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Holder) e.setCancelled(true);
    }
}
