package my.dangsus;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerVelocityEvent;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public class MoveChecks implements Listener {

    private static class PD {
        long lastDamage;
        long lastVel;
        long lastTeleport = System.currentTimeMillis();
        long timerWindow;
        int moves;
        int timerStrikes;
        int hover;
        int rise;
        int jesus;
        final Util.Strike speed = new Util.Strike();
        final Util.Strike noslow = new Util.Strike();
        final Util.Strike spoof = new Util.Strike();
    }

    private final DangSus plugin;
    private final Map<UUID, PD> data = new HashMap<>();

    public MoveChecks(DangSus plugin) {
        this.plugin = plugin;
    }

    private PD pd(Player p) {
        return data.computeIfAbsent(p.getUniqueId(), k -> new PD());
    }

    // ---------- Things that make movement look odd, so we ignore it for a while ----------
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p) pd(p).lastDamage = System.currentTimeMillis();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onVelocity(PlayerVelocityEvent e) {
        pd(e.getPlayer()).lastVel = System.currentTimeMillis();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onTeleport(PlayerTeleportEvent e) {
        pd(e.getPlayer()).lastTeleport = System.currentTimeMillis();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent e) {
        pd(e.getPlayer()).lastTeleport = System.currentTimeMillis();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLaunch(ProjectileLaunchEvent e) {
        // Wind charges launch the player into the air
        if (!(e.getEntity().getShooter() instanceof Player p)) return;
        if (e.getEntity().getType().name().contains("WIND_CHARGE")) {
            pd(p).lastVel = System.currentTimeMillis();
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        data.remove(e.getPlayer().getUniqueId());
    }

    // ---------- Movement checks ----------
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Location from = e.getFrom();
        Location to = e.getTo();
        if (to == null || from.getWorld() != to.getWorld()) return;

        Player p = e.getPlayer();
        if (Util.exempt(p)) return;

        long now = System.currentTimeMillis();
        PD d = pd(p);
        boolean laggy = Util.laggy();

        // TIMER: too many movement packets per second
        if (now - d.timerWindow >= 1000) {
            int max = plugin.getConfig().getInt("timer-moves-per-second", 28);
            if (d.moves > max && !laggy) {
                if (++d.timerStrikes >= 3) {
                    plugin.flag(p, "TIMER", d.moves + " move packets/s");
                    d.timerStrikes = 0;
                }
            } else {
                d.timerStrikes = 0;
            }
            d.timerWindow = now;
            d.moves = 0;
        }
        d.moves++;

        double dx = to.getX() - from.getX();
        double dz = to.getZ() - from.getZ();
        double dy = to.getY() - from.getY();
        double h = Math.sqrt(dx * dx + dz * dz);

        boolean skip = p.getAllowFlight() || p.isFlying() || p.isGliding() || p.isInsideVehicle()
                || p.isRiptiding() || laggy || h > 6.0
                || now - d.lastDamage < 2000 || now - d.lastTeleport < 2500 || now - d.lastVel < 3000;
        if (skip) {
            d.hover = 0;
            d.rise = 0;
            d.jesus = 0;
            return;
        }

        boolean ground = Util.supported(to);
        boolean env = Util.special(to);

        // SPEED
        if (!env) {
            double allowed = plugin.getConfig().getDouble("speed-max-per-tick", 0.46);
            int amp = Util.effectAmp(p, "speed");
            if (amp >= 0) allowed *= 1.0 + 0.2 * (amp + 1);
            allowed *= Math.max(0.1, p.getWalkSpeed() / 0.2);
            Material under = Util.at(to, 0, -0.3, 0).getType();
            if (under == Material.ICE || under == Material.PACKED_ICE
                    || under == Material.BLUE_ICE || under == Material.FROSTED_ICE) {
                allowed *= 1.9;
            }
            if (h > allowed && d.speed.hit(now, 3000, 6)) {
                plugin.flag(p, "SPEED", String.format(Locale.US, "%.2f blocks/tick (max %.2f)", h, allowed));
            }
        }

        // NOSLOW: full speed while eating or drawing a bow
        if (p.isHandRaised() && ground && !p.isSwimming()) {
            double lim = 0.17;
            int amp = Util.effectAmp(p, "speed");
            if (amp >= 0) lim *= 1.0 + 0.2 * (amp + 1);
            if (h > lim && d.noslow.hit(now, 3000, 8)) {
                plugin.flag(p, "NOSLOW", String.format(Locale.US, "%.2f blocks/tick while using an item", h));
            }
        }

        // FLY: hovering or rising in the air
        boolean air = !ground && !env
                && Util.effectAmp(p, "levitation") < 0 && Util.effectAmp(p, "slow_falling") < 0;
        if (air) {
            if (Math.abs(dy) < 0.03) d.hover++;
            else d.hover = 0;

            if (dy > 0.1 && Util.effectAmp(p, "jump") < 0) d.rise++;
            else if (dy <= 0.1) d.rise = 0;

            if (d.hover >= 12 || d.rise >= 10) {
                boolean hovering = d.hover >= 12;
                d.hover = 0;
                d.rise = 0;
                // Standing on a boat, minecart or similar is fine
                if (p.getNearbyEntities(1.0, 2.0, 1.0).isEmpty()) {
                    plugin.flag(p, "FLY", hovering ? "hovering in the air" : "rising without jumping");
                }
            }
        } else {
            d.hover = 0;
            d.rise = 0;
        }

        // JESUS: walking on top of water
        Block below = Util.at(to, 0, -0.2, 0);
        Block feet = Util.at(to, 0, 0, 0);
        if (below.getType() == Material.WATER && feet.getType().isAir()
                && h > 0.05 && Math.abs(dy) < 0.04 && !p.isSwimming()) {
            if (++d.jesus >= 8) {
                plugin.flag(p, "JESUS", "walking on water");
                d.jesus = 0;
            }
        } else {
            d.jesus = 0;
        }

        // NOFALL: client says "on ground" while falling through air
        if (p.isOnGround() && dy < -0.35 && !ground && !env) {
            if (d.spoof.hit(now, 5000, 4)) {
                plugin.flag(p, "NOFALL", "claims to be on the ground while falling");
            }
        }
    }
}
