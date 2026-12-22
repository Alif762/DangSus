package my.dangsus;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.*;

public class DangSus extends JavaPlugin implements CommandExecutor, TabCompleter {

    public static final String[][] CHECKS = {
            {"XRAY", "Finding ore veins far faster than normal"},
            {"FLY", "Hovering or rising in the air"},
            {"SPEED", "Moving faster than allowed"},
            {"NOFALL", "Faking being on the ground while falling"},
            {"JESUS", "Walking on water"},
            {"NOSLOW", "Moving at full speed while eating or drawing a bow"},
            {"TIMER", "Sending movement packets too fast (game speed)"},
            {"REACH", "Hitting, breaking or placing from too far away"},
            {"KILLAURA", "Hitting through walls, off-target or many targets at once"},
            {"AUTOCLICKER", "Clicking too fast or with robotic timing"},
            {"INV_MACRO", "Clicking inventory slots too fast"},
            {"ITEM_MACRO", "Switching hotbar or offhand items too fast"},
            {"NUKER", "Breaking too many blocks per second"},
            {"FASTPLACE", "Placing blocks too fast (scaffold)"},
            {"FASTEAT", "Eating faster than possible"}
    };

    public static class Record {
        public String name = "?";
        public final Map<String, Integer> counts = new LinkedHashMap<>();
        public int total;
        public long last;
        public String lastDetail = "";
    }

    private final Map<UUID, Record> records = new LinkedHashMap<>();
    private final Map<String, Long> cooldowns = new HashMap<>();
    private final Set<UUID> muted = new HashSet<>();
    private File dataFile;
    private SusGui gui;

    @Override
    public void onEnable() {
        for (String[] c : CHECKS) getConfig().addDefault("checks." + c[0], true);
        getConfig().addDefault("alert-cooldown-seconds", 10);
        getConfig().addDefault("alert-groups", new ArrayList<String>());
        getConfig().addDefault("expire-days", 7);
        getConfig().addDefault("max-records", 300);
        getConfig().addDefault("cps-limit", 25);
        getConfig().addDefault("reach-max", 3.8);
        getConfig().addDefault("break-reach-max", 7.0);
        getConfig().addDefault("speed-max-per-tick", 0.46);
        getConfig().addDefault("xray-min-veins", 4);
        getConfig().addDefault("xray-ratio-percent", 3.0);
        getConfig().addDefault("nuker-per-second", 45);
        getConfig().addDefault("place-per-second", 16);
        getConfig().addDefault("inventory-clicks-per-second", 16);
        getConfig().addDefault("hotbar-switches-per-second", 25);
        getConfig().addDefault("timer-moves-per-second", 28);
        getConfig().options().copyDefaults(true);
        saveConfig();

        getDataFolder().mkdirs();
        dataFile = new File(getDataFolder(), "data.yml");
        load();

        gui = new SusGui(this);
        Bukkit.getPluginManager().registerEvents(gui, this);
        Bukkit.getPluginManager().registerEvents(new MoveChecks(this), this);
        Bukkit.getPluginManager().registerEvents(new ActionChecks(this), this);

        if (getCommand("dangsus") != null) {
            getCommand("dangsus").setExecutor(this);
            getCommand("dangsus").setTabCompleter(this);
        }
        if (getCommand("tpsus") != null) {
            getCommand("tpsus").setExecutor(this);
            getCommand("tpsus").setTabCompleter(this);
        }

        // Every 5 minutes: remove old records and save
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            expire();
            save();
        }, 6000L, 6000L);
    }

    @Override
    public void onDisable() {
        save();
    }

    // ---------- Helpers ----------
    public static String msg(String s) {
        return ChatColor.translateAlternateColorCodes('&', "&8[&aDang&9Sus&8] " + s);
    }

    public static String label(String code) {
        return code.replace('_', ' ');
    }

    private Component prefix() {
        return Component.text("[", NamedTextColor.DARK_GRAY)
                .append(Component.text("Dang", NamedTextColor.GREEN))
                .append(Component.text("Sus", NamedTextColor.BLUE))
                .append(Component.text("] ", NamedTextColor.DARK_GRAY));
    }

    private Component button(String text, NamedTextColor color, String command, String hover) {
        return Component.text(text, color, TextDecoration.BOLD)
                .clickEvent(ClickEvent.runCommand(command))
                .hoverEvent(HoverEvent.showText(Component.text(hover, NamedTextColor.GRAY)));
    }

    // ---------- Flags ----------
    public void flag(Player p, String check, String detail) {
        if (!getConfig().getBoolean("checks." + check, true)) return;

        Record r = records.computeIfAbsent(p.getUniqueId(), k -> new Record());
        r.name = p.getName();
        r.counts.merge(check, 1, Integer::sum);
        r.total++;
        r.last = System.currentTimeMillis();
        r.lastDetail = label(check) + ": " + detail;

        // Limit how often the same alert is sent
        String key = p.getUniqueId() + ":" + check;
        long now = System.currentTimeMillis();
        long cd = getConfig().getInt("alert-cooldown-seconds", 10) * 1000L;
        Long prev = cooldowns.get(key);
        if (prev != null && now - prev < cd) return;
        cooldowns.put(key, now);

        alert(p, r, check, detail);
        trim();
    }

    private boolean canAlert(Player s) {
        if (muted.contains(s.getUniqueId())) return false;
        if (s.isOp() || s.hasPermission("dangsus.alert")) return true;
        for (String g : getConfig().getStringList("alert-groups")) {
            if (s.hasPermission("group." + g)) return true;
        }
        return false;
    }

    private void alert(Player p, Record r, String check, String detail) {
        Component m = prefix()
                .append(Component.text(p.getName(), NamedTextColor.YELLOW))
                .append(Component.text(" is suspected of ", NamedTextColor.GRAY))
                .append(Component.text(label(check), NamedTextColor.RED, TextDecoration.BOLD))
                .append(Component.text(" (" + detail + ")", NamedTextColor.DARK_GRAY))
                .append(Component.text(" x" + r.counts.getOrDefault(check, 1), NamedTextColor.GOLD))
                .append(Component.text("  "))
                .append(button("[GMSP]", NamedTextColor.AQUA, "/gamemode spectator",
                        "Click to switch to spectator mode"))
                .append(Component.text(" "))
                .append(button("[TPSUS]", NamedTextColor.GREEN, "/tpsus " + p.getName(),
                        "Click to teleport to " + p.getName()));

        for (Player s : Bukkit.getOnlinePlayers()) {
            if (!canAlert(s)) continue;
            s.sendMessage(m);
            s.playSound(s.getLocation(), "block.note_block.pling", 0.6f, 1.6f);
        }
        getLogger().info(p.getName() + " suspected of " + label(check) + " (" + detail + ")");
    }

    public List<Map.Entry<UUID, Record>> sorted() {
        List<Map.Entry<UUID, Record>> list = new ArrayList<>(records.entrySet());
        list.sort((a, b) -> Long.compare(b.getValue().last, a.getValue().last));
        return list;
    }

    public boolean clear(UUID id) {
        return records.remove(id) != null;
    }

    private UUID find(String name) {
        for (Map.Entry<UUID, Record> e : records.entrySet()) {
            if (e.getValue().name.equalsIgnoreCase(name)) return e.getKey();
        }
        return null;
    }

    private void expire() {
        long limit = System.currentTimeMillis() - getConfig().getInt("expire-days", 7) * 86_400_000L;
        records.values().removeIf(r -> r.last < limit);
    }

    private void trim() {
        int max = getConfig().getInt("max-records", 300);
        while (records.size() > max) {
            UUID oldest = null;
            long t = Long.MAX_VALUE;
            for (Map.Entry<UUID, Record> e : records.entrySet()) {
                if (e.getValue().last < t) {
                    t = e.getValue().last;
                    oldest = e.getKey();
                }
            }
            if (oldest == null) break;
            records.remove(oldest);
        }
    }

    // ---------- Save and load ----------
    private void load() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(dataFile);
        ConfigurationSection sec = y.getConfigurationSection("records");
        if (sec == null) return;
        for (String key : sec.getKeys(false)) {
            try {
                UUID id = UUID.fromString(key);
                Record r = new Record();
                r.name = sec.getString(key + ".name", "?");
                r.total = sec.getInt(key + ".total");
                r.last = sec.getLong(key + ".last");
                r.lastDetail = sec.getString(key + ".detail", "");
                ConfigurationSection c = sec.getConfigurationSection(key + ".counts");
                if (c != null) {
                    for (String k : c.getKeys(false)) r.counts.put(k, c.getInt(k));
                }
                records.put(id, r);
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<UUID, Record> e : records.entrySet()) {
            String base = "records." + e.getKey();
            Record r = e.getValue();
            y.set(base + ".name", r.name);
            y.set(base + ".total", r.total);
            y.set(base + ".last", r.last);
            y.set(base + ".detail", r.lastDetail);
            for (Map.Entry<String, Integer> c : r.counts.entrySet()) {
                y.set(base + ".counts." + c.getKey(), c.getValue());
            }
        }
        try {
            y.save(dataFile);
        } catch (Exception ex) {
            getLogger().warning("Could not save data.yml: " + ex.getMessage());
        }
    }

    // ---------- Commands ----------
    private boolean admin(CommandSender s) {
        if (s.hasPermission("dangsus.admin")) return true;
        s.sendMessage(msg("&cYou don't have permission."));
        return false;
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (cmd.getName().equalsIgnoreCase("tpsus")) return tpsus(s, a);

        if (!s.hasPermission("dangsus.use")) {
            s.sendMessage(msg("&cYou don't have permission."));
            return true;
        }
        if (a.length == 0) {
            if (s instanceof Player p) {
                gui.open(p, 1);
            } else {
                s.sendMessage("Only players can open the menu.");
            }
            return true;
        }

        switch (a[0].toLowerCase()) {
            case "clear" -> {
                if (!admin(s)) return true;
                if (a.length < 2) {
                    s.sendMessage(msg("&eUsage: /dangsus clear <player>"));
                    return true;
                }
                UUID id = find(a[1]);
                if (id == null) {
                    s.sendMessage(msg("&cThat player isn't on the list."));
                    return true;
                }
                clear(id);
                s.sendMessage(msg("&aCleared flags for &e" + a[1] + "&a."));
            }
            case "clearall" -> {
                if (!admin(s)) return true;
                records.clear();
                s.sendMessage(msg("&aCleared all flags."));
            }
            case "alerts" -> {
                if (!(s instanceof Player p)) return true;
                if (muted.remove(p.getUniqueId())) {
                    s.sendMessage(msg("&aAlerts turned &fON&a."));
                } else {
                    muted.add(p.getUniqueId());
                    s.sendMessage(msg("&7Alerts turned &fOFF&7."));
                }
            }
            case "checks" -> {
                s.sendMessage(msg("&7Checks:"));
                for (String[] c : CHECKS) {
                    boolean on = getConfig().getBoolean("checks." + c[0], true);
                    s.sendMessage(ChatColor.translateAlternateColorCodes('&',
                            (on ? "&a" : "&8") + c[0] + " &7- " + c[1]));
                }
            }
            case "test" -> {
                if (!admin(s)) return true;
                if (s instanceof Player p) {
                    flag(p, "TEST", "this is a test alert");
                } else {
                    s.sendMessage("Run this in game.");
                }
            }
            case "reload" -> {
                if (!admin(s)) return true;
                reloadConfig();
                s.sendMessage(msg("&aConfig reloaded."));
            }
            default -> {
                s.sendMessage(msg("&e/dangsus &7- open the menu"));
                s.sendMessage(msg("&e/dangsus clear <player> | clearall | alerts | checks | test | reload"));
            }
        }
        return true;
    }

    private boolean tpsus(CommandSender s, String[] a) {
        if (!(s instanceof Player p)) {
            s.sendMessage("Only players can use this command.");
            return true;
        }
        if (!p.hasPermission("dangsus.use")) {
            p.sendMessage(msg("&cYou don't have permission."));
            return true;
        }
        if (a.length < 1) {
            p.sendMessage(msg("&eUsage: /tpsus <player>"));
            return true;
        }
        Player t = Bukkit.getPlayerExact(a[0]);
        if (t == null) {
            p.sendMessage(msg("&cThat player is offline."));
            return true;
        }
        p.teleport(t.getLocation());
        p.sendMessage(msg("&7Teleported to &e" + t.getName()
                + "&7. Use &b/gamemode spectator &7to watch without being seen."));
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command c, String l, String[] a) {
        List<String> out = new ArrayList<>();
        if (c.getName().equalsIgnoreCase("tpsus")) {
            if (a.length == 1) {
                for (Player p : Bukkit.getOnlinePlayers()) out.add(p.getName());
            }
        } else if (a.length == 1) {
            out.addAll(List.of("clear", "clearall", "alerts", "checks", "test", "reload"));
        } else if (a.length == 2 && a[0].equalsIgnoreCase("clear")) {
            for (Record r : records.values()) out.add(r.name);
        }
        List<String> res = new ArrayList<>();
        String pre = a.length > 0 ? a[a.length - 1].toLowerCase() : "";
        for (String x : out) {
            if (x.toLowerCase().startsWith(pre)) res.add(x);
        }
        return res;
    }
}
