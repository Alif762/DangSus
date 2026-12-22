package my.dangsus;

import org.bukkit.FluidCollisionMode;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.*;

public class ActionChecks implements Listener {

    private static final Set<Material> ORES = EnumSet.of(
            Material.DIAMOND_ORE, Material.DEEPSLATE_DIAMOND_ORE,
            Material.EMERALD_ORE, Material.DEEPSLATE_EMERALD_ORE,
            Material.ANCIENT_DEBRIS);

    private static final BlockFace[] FACES = {
            BlockFace.UP, BlockFace.DOWN, BlockFace.NORTH,
            BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST};

    private static class PD {
        // X-Ray
        long xrayStart;
        int mined;
        int veins;
        boolean hasOre;
        int ox, oy, oz;
        final LinkedHashSet<Long> recent = new LinkedHashSet<>();
        // clicks
        final ArrayDeque<Long> clicks = new ArrayDeque<>();
        final ArrayDeque<Long> gaps = new ArrayDeque<>();
        long lastClick;
        // rates
        final ArrayDeque<Long> inv = new ArrayDeque<>();
        final ArrayDeque<Long> held = new ArrayDeque<>();
        final ArrayDeque<Long> swaps = new ArrayDeque<>();
        final ArrayDeque<Long> breaks = new ArrayDeque<>();
        final ArrayDeque<Long> places = new ArrayDeque<>();
        long lastEat;
        final Map<UUID, Long> targets = new HashMap<>();
        // strikes
        final Util.Strike cps = new Util.Strike();
        final Util.Strike steady = new Util.Strike();
        final Util.Strike invS = new Util.Strike();
        final Util.Strike heldS = new Util.Strike();
        final Util.Strike swapS = new Util.Strike();
        final Util.Strike nuker = new Util.Strike();
        final Util.Strike breakReach = new Util.Strike();
        final Util.Strike place = new Util.Strike();
        final Util.Strike placeReach = new Util.Strike();
        final Util.Strike fastEat = new Util.Strike();
        final Util.Strike reach = new Util.Strike();
        final Util.Strike aura = new Util.Strike();
        final Util.Strike wall = new Util.Strike();
        final Util.Strike multi = new Util.Strike();
    }

    private final DangSus plugin;
    private final Map<UUID, PD> data = new HashMap<>();

    public ActionChecks(DangSus plugin) {
        this.plugin = plugin;
    }

    private PD pd(Player p) {
        return data.computeIfAbsent(p.getUniqueId(), k -> new PD());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        data.remove(e.getPlayer().getUniqueId());
    }

    // ---------- Combat: REACH and KILLAURA ----------
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (!(e.getDamager() instanceof Player p)) return;
        if (e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK) return;
        if (Util.exempt(p)) return;

        Entity t = e.getEntity();
        if (t.getWorld() != p.getWorld()) return;

        long now = System.currentTimeMillis();
        PD d = pd(p);

        org.bukkit.Location eye = p.getEyeLocation();
        Vector ev = eye.toVector();
        BoundingBox box = t.getBoundingBox();

        // REACH: distance from the eyes to the closest point of the target's hitbox
        double cx = Math.max(box.getMinX(), Math.min(ev.getX(), box.getMaxX()));
        double cy = Math.max(box.getMinY(), Math.min(ev.getY(), box.getMaxY()));
        double cz = Math.max(box.getMinZ(), Math.min(ev.getZ(), box.getMaxZ()));
        double dist = ev.distance(new Vector(cx, cy, cz));
        if (dist > plugin.getConfig().getDouble("reach-max", 3.8) && d.reach.hit(now, 10000, 3)) {
            plugin.flag(p, "REACH", String.format(Locale.US, "hit from %.2f blocks", dist));
        }

        Vector toCenter = box.getCenter().subtract(ev);
        double len = toCenter.length();
        if (len > 1.5) {
            // KILLAURA: hitting someone far from where the player is looking
            double angle = Math.toDegrees(eye.getDirection().angle(toCenter));
            if (angle > 80 && d.aura.hit(now, 10000, 4)) {
                plugin.flag(p, "KILLAURA", String.format(Locale.US, "%.0f degrees off target", angle));
            }
            // KILLAURA: hitting through blocks
            RayTraceResult r = p.getWorld().rayTraceBlocks(eye, toCenter.clone().normalize(),
                    len - 0.6, FluidCollisionMode.NEVER, true);
            if (r != null && r.getHitBlock() != null && d.wall.hit(now, 10000, 3)) {
                plugin.flag(p, "KILLAURA", "hitting through walls");
            }
        }

        // KILLAURA: three different targets within 0.6 seconds
        d.targets.values().removeIf(tm -> now - tm > 600);
        d.targets.put(t.getUniqueId(), now);
        if (d.targets.size() >= 3 && d.multi.hit(now, 10000, 2)) {
            plugin.flag(p, "KILLAURA", "hitting many targets at once");
            d.targets.clear();
        }
    }

    // ---------- AUTOCLICKER ----------
    @EventHandler(priority = EventPriority.MONITOR)
    public void onClick(PlayerInteractEvent e) {
        if (e.getAction() != Action.LEFT_CLICK_AIR) return;
        Player p = e.getPlayer();
        if (Util.exempt(p)) return;

        long now = System.currentTimeMillis();
        PD d = pd(p);

        int cps = Util.rate(d.clicks, now, 1000);
        if (cps > plugin.getConfig().getInt("cps-limit", 25) && d.cps.hit(now, 10000, 2)) {
            plugin.flag(p, "AUTOCLICKER", cps + " clicks/s");
        }

        // Robotic timing: gaps between clicks are almost identical
        if (d.lastClick > 0) {
            long gap = now - d.lastClick;
            if (gap < 250) {
                d.gaps.addLast(gap);
                if (d.gaps.size() > 40) d.gaps.pollFirst();
            } else {
                d.gaps.clear();
            }
        }
        d.lastClick = now;

        if (d.gaps.size() >= 40) {
            double mean = 0;
            for (long g : d.gaps) mean += g;
            mean /= d.gaps.size();
            double var = 0;
            for (long g : d.gaps) var += (g - mean) * (g - mean);
            double std = Math.sqrt(var / d.gaps.size());
            if (mean >= 40 && std < 6.0 && d.steady.hit(now, 30000, 2)) {
                plugin.flag(p, "AUTOCLICKER",
                        String.format(Locale.US, "robotic timing (%.1f ms variation)", std));
            }
            d.gaps.clear();
        }
    }

    // ---------- Inventory and item macros ----------
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInv(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (Util.exempt(p)) return;
        long now = System.currentTimeMillis();
        PD d = pd(p);
        int rate = Util.rate(d.inv, now, 1000);
        if (rate > plugin.getConfig().getInt("inventory-clicks-per-second", 16) && d.invS.hit(now, 10000, 2)) {
            plugin.flag(p, "INV_MACRO", rate + " inventory clicks/s");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHeld(PlayerItemHeldEvent e) {
        Player p = e.getPlayer();
        if (Util.exempt(p)) return;
        long now = System.currentTimeMillis();
        PD d = pd(p);
        int rate = Util.rate(d.held, now, 1000);
        if (rate > plugin.getConfig().getInt("hotbar-switches-per-second", 25) && d.heldS.hit(now, 10000, 2)) {
            plugin.flag(p, "ITEM_MACRO", rate + " hotbar switches/s");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSwap(PlayerSwapHandItemsEvent e) {
        Player p = e.getPlayer();
        if (Util.exempt(p)) return;
        long now = System.currentTimeMillis();
        PD d = pd(p);
        int rate = Util.rate(d.swaps, now, 1000);
        if (rate > 8 && d.swapS.hit(now, 10000, 2)) {
            plugin.flag(p, "ITEM_MACRO", rate + " offhand swaps/s");
        }
    }

    // ---------- Blocks: NUKER, REACH, XRAY ----------
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Player p = e.getPlayer();
        if (Util.exempt(p)) return;
        long now = System.currentTimeMillis();
        PD d = pd(p);
        Block b = e.getBlock();

        int rate = Util.rate(d.breaks, now, 1000);
        if (rate > plugin.getConfig().getInt("nuker-per-second", 45) && d.nuker.hit(now, 10000, 2)) {
            plugin.flag(p, "NUKER", rate + " blocks/s");
        }

        if (b.getWorld() == p.getWorld()) {
            double dist = p.getEyeLocation().distance(b.getLocation().add(0.5, 0.5, 0.5));
            if (dist > plugin.getConfig().getDouble("break-reach-max", 7.0) && d.breakReach.hit(now, 10000, 3)) {
                plugin.flag(p, "REACH", String.format(Locale.US, "broke a block from %.1f blocks", dist));
            }
        }

        xray(p, d, b, now);
    }

    private void xray(Player p, PD d, Block b, long now) {
        Material t = b.getType();
        if (now - d.xrayStart > 20 * 60_000L) {
            d.xrayStart = now;
            d.mined = 0;
            d.veins = 0;
            d.hasOre = false;
        }

        if (ORES.contains(t)) {
            if (hiddenOre(b, d)) {
                int ddx = b.getX() - d.ox;
                int ddy = b.getY() - d.oy;
                int ddz = b.getZ() - d.oz;
                boolean sameVein = d.hasOre && ddx * ddx + ddy * ddy + ddz * ddz <= 36;
                d.hasOre = true;
                d.ox = b.getX();
                d.oy = b.getY();
                d.oz = b.getZ();

                if (!sameVein) {
                    d.veins++;
                    int minVeins = plugin.getConfig().getInt("xray-min-veins", 4);
                    double pct = plugin.getConfig().getDouble("xray-ratio-percent", 3.0);
                    double ratio = d.veins * 100.0 / Math.max(1, d.mined);
                    if (d.veins >= minVeins && ratio >= pct) {
                        plugin.flag(p, "XRAY", String.format(Locale.US,
                                "%d ore veins in %d blocks (%.1f%%)", d.veins, d.mined, ratio));
                        d.veins = 0;
                        d.mined = 0;
                        d.xrayStart = now;
                        d.hasOre = false;
                    }
                }
            }
        } else if (Tag.BASE_STONE_OVERWORLD.isTagged(t) || Tag.BASE_STONE_NETHER.isTagged(t)) {
            d.mined++;
            if (d.mined > 800) {
                d.mined = 0;
                d.veins = 0;
                d.xrayStart = now;
            }
        }

        d.recent.add(pack(b));
        if (d.recent.size() > 300) {
            Iterator<Long> it = d.recent.iterator();
            it.next();
            it.remove();
        }
    }

    // An ore is "hidden" if the only open air next to it was made by the player's own digging
    private boolean hiddenOre(Block b, PD d) {
        for (BlockFace f : FACES) {
            Block n = b.getRelative(f);
            if ((n.isPassable() || n.isLiquid()) && !d.recent.contains(pack(n))) return false;
        }
        return true;
    }

    private static long pack(Block b) {
        return ((long) (b.getX() & 0x3FFFFFF) << 38)
                | ((long) (b.getZ() & 0x3FFFFFF) << 12)
                | (long) (b.getY() & 0xFFF);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        Player p = e.getPlayer();
        if (Util.exempt(p)) return;
        long now = System.currentTimeMillis();
        PD d = pd(p);

        int rate = Util.rate(d.places, now, 1000);
        if (rate > plugin.getConfig().getInt("place-per-second", 16) && d.place.hit(now, 10000, 2)) {
            plugin.flag(p, "FASTPLACE", rate + " blocks/s");
        }

        Block b = e.getBlockPlaced();
        if (b.getWorld() == p.getWorld()) {
            double dist = p.getEyeLocation().distance(b.getLocation().add(0.5, 0.5, 0.5));
            if (dist > 7.0 && d.placeReach.hit(now, 10000, 3)) {
                plugin.flag(p, "REACH", String.format(Locale.US, "placed a block from %.1f blocks", dist));
            }
        }
    }

    // ---------- FASTEAT ----------
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent e) {
        Player p = e.getPlayer();
        if (Util.exempt(p)) return;
        if (!e.getItem().getType().isEdible()) return;
        long now = System.currentTimeMillis();
        PD d = pd(p);
        long gap = now - d.lastEat;
        d.lastEat = now;
        if (gap < 700 && d.fastEat.hit(now, 20000, 2)) {
            plugin.flag(p, "FASTEAT", gap + " ms between eats");
        }
    }
}
