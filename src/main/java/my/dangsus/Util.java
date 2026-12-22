package my.dangsus;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;

import java.util.Deque;
import java.util.Locale;

public final class Util {

    private Util() {
    }

    // Returns true when "need" hits happen inside "window" milliseconds
    public static class Strike {
        private long start;
        private int n;

        public boolean hit(long now, long window, int need) {
            if (now - start > window) {
                start = now;
                n = 0;
            }
            if (++n >= need) {
                n = 0;
                start = now;
                return true;
            }
            return false;
        }
    }

    // Adds an event and returns how many happened inside the window
    public static int rate(Deque<Long> q, long now, long window) {
        q.addLast(now);
        while (!q.isEmpty() && now - q.peekFirst() > window) q.pollFirst();
        return q.size();
    }

    public static boolean exempt(Player p) {
        GameMode g = p.getGameMode();
        return g == GameMode.CREATIVE || g == GameMode.SPECTATOR || p.hasPermission("dangsus.bypass");
    }

    // Skip movement checks while the server is lagging
    public static boolean laggy() {
        try {
            return Bukkit.getTPS()[0] < 17.0;
        } catch (Throwable t) {
            return false;
        }
    }

    public static Block at(Location l, double dx, double dy, double dz) {
        return l.getWorld().getBlockAt(
                (int) Math.floor(l.getX() + dx),
                (int) Math.floor(l.getY() + dy),
                (int) Math.floor(l.getZ() + dz));
    }

    // True when something solid is under or around the player's feet
    public static boolean supported(Location l) {
        double[] o = {-0.31, 0.0, 0.31};
        double[] ys = {0.0, -0.1, -0.5};
        for (double x : o) {
            for (double z : o) {
                for (double y : ys) {
                    if (!at(l, x, y, z).isPassable()) return true;
                }
            }
        }
        return false;
    }

    // Water, lava, ladders, vines, cobweb and other places where normal movement rules differ
    public static boolean special(Location l) {
        for (double y : new double[]{0.0, 1.0}) {
            Block b = at(l, 0, y, 0);
            Material m = b.getType();
            if (b.isLiquid() || m == Material.BUBBLE_COLUMN || m == Material.COBWEB
                    || m == Material.POWDER_SNOW || Tag.CLIMBABLE.isTagged(m)) {
                return true;
            }
        }
        Material under = at(l, 0, -0.5, 0).getType();
        return under == Material.SLIME_BLOCK || under == Material.HONEY_BLOCK;
    }

    // Amplifier of a potion effect (matched by name), or -1 if the player doesn't have it
    public static int effectAmp(Player p, String key) {
        for (PotionEffect pe : p.getActivePotionEffects()) {
            String n;
            try {
                n = String.valueOf(pe.getType().getName());
            } catch (Throwable t) {
                n = String.valueOf(pe.getType());
            }
            if (n.toLowerCase(Locale.ROOT).contains(key)) return pe.getAmplifier();
        }
        return -1;
    }
  }
