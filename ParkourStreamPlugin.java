package com.parkourstream;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.*;

public class ParkourStreamPlugin extends JavaPlugin implements TabCompleter {

    private final Map<UUID, Integer> playerLevels = new HashMap<>();
    private final Map<UUID, BukkitTask> activeJails = new HashMap<>();
    private final Map<UUID, Location> jailReturnLocations = new HashMap<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        Objects.requireNonNull(getCommand("pk")).setExecutor(this);
        Objects.requireNonNull(getCommand("pk")).setTabCompleter(this);
        getLogger().info("ParkourStream enabled!");
    }

    @Override
    public void onDisable() {
        for (BukkitTask task : activeJails.values()) {
            task.cancel();
        }
        activeJails.clear();
        saveConfig();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            sendHelp(sender);
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);

        switch (sub) {
            case "setstart" -> {
                Player p = requirePlayer(sender);
                if (p == null) return true;
                saveLocation("start-location", p.getLocation());
                p.sendMessage(prefix() + "§aТочка старта сохранена!");
                return true;
            }
            case "setjail" -> {
                Player p = requirePlayer(sender);
                if (p == null) return true;
                saveLocation("jail-location", p.getLocation());
                p.sendMessage(prefix() + "§aТочка тюрьмы сохранена!");
                return true;
            }
            case "addlevel" -> {
                Player p = requirePlayer(sender);
                if (p == null) return true;
                if (args.length < 2) {
                    p.sendMessage(prefix() + "§cИспользование: /pk addlevel <номер>");
                    return true;
                }
                int lvl = parseInt(args[1], -1);
                if (lvl <= 0) {
                    p.sendMessage(prefix() + "§cНомер уровня должен быть больше 0.");
                    return true;
                }
                saveLocation("levels." + lvl, p.getLocation());
                p.sendMessage(prefix() + "§aУровень §e" + lvl + " §aсохранён!");
                return true;
            }
            case "push" -> {
                Player target = resolveTarget(sender, args, 1);
                if (target == null) return true;
                double strength = getConfig().getDouble("push-strength", 1.35);
                double up = getConfig().getDouble("push-up-velocity", 0.48);
                Vector dir = target.getLocation().getDirection().multiply(-1).setY(0);
                if (dir.lengthSquared() < 0.001) {
                    dir = new Vector(1, 0, 0);
                } else {
                    dir.normalize();
                }
                Vector velocity = dir.multiply(strength).setY(up);
                target.setVelocity(velocity);
                target.playSound(target.getLocation(), Sound.ENTITY_WIND_CHARGE_WIND_BURST, 1.0f, 1.0f);
                Bukkit.broadcastMessage(prefix() + "§dРоза! §f" + target.getName() + " отброшен назад!");
                return true;
            }
            case "jail" -> {
                Player target = resolveTarget(sender, args, 1);
                if (target == null) return true;
                Location jailLoc = loadLocation("jail-location");
                if (jailLoc == null) {
                    sender.sendMessage(prefix() + "§cСначала задай тюрьму: /pk setjail");
                    return true;
                }
                int seconds = args.length >= 3 ? Math.max(1, parseInt(args[2], getConfig().getInt("jail-seconds", 10)))
                        : getConfig().getInt("jail-seconds", 10);

                jailReturnLocations.putIfAbsent(target.getUniqueId(), target.getLocation().clone());
                target.teleport(jailLoc);
                target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, seconds * 20, 2, false, false));
                target.sendTitle("§cТЮРЬМА", "§7На " + seconds + " сек.", 5, 20, 10);
                target.playSound(jailLoc, Sound.BLOCK_IRON_DOOR_CLOSE, 1.0f, 0.8f);
                Bukkit.broadcastMessage(prefix() + "§cПодарок (10 монет)! §f" + target.getName() + " в тюрьме на §e" + seconds + "с§f!");

                BukkitTask old = activeJails.remove(target.getUniqueId());
                if (old != null) old.cancel();

                BukkitTask task = Bukkit.getScheduler().runTaskLater(this, () -> {
                    activeJails.remove(target.getUniqueId());
                    Location returnLoc = jailReturnLocations.remove(target.getUniqueId());
                    if (target.isOnline()) {
                        int lvl = playerLevels.getOrDefault(target.getUniqueId(), 0);
                        Location lvlLoc = lvl > 0 ? loadLocation("levels." + lvl) : null;
                        Location dest = lvlLoc != null ? lvlLoc : (returnLoc != null ? returnLoc : loadLocation("start-location"));
                        if (dest != null) target.teleport(dest);
                        target.sendMessage(prefix() + "§aТы вышел из тюрьмы!");
                    }
                }, seconds * 20L);
                activeJails.put(target.getUniqueId(), task);
                return true;
            }
            case "level" -> {
                Player target = resolveTarget(sender, args, 1);
                if (target == null) return true;
                if (args.length < 3) {
                    sender.sendMessage(prefix() + "§cИспользование: /pk level <ник> <+1|-1|номер>");
                    return true;
                }
                int current = playerLevels.getOrDefault(target.getUniqueId(), 0);
                int next = applyDeltaOrSet(current, args[2]);
                List<Integer> levels = getConfiguredLevels();
                if (levels.isEmpty()) {
                    sender.sendMessage(prefix() + "§cУровни не заданы. Используй /pk addlevel <номер>");
                    return true;
                }
                int minLvl = levels.get(0);
                int maxLvl = levels.get(levels.size() - 1);
                next = Math.max(minLvl, Math.min(maxLvl, next));

                Location dest = loadLocation("levels." + next);
                if (dest == null) {
                    dest = findNearestLevel(next, levels);
                }
                if (dest != null) {
                    playerLevels.put(target.getUniqueId(), next);
                    target.teleport(dest);
                    target.playSound(dest, Sound.ENTITY_PLAYER_LEVELUP, 1.0f, next > current ? 1.2f : 0.8f);
                    String labelDir = next >= current ? "§aвперёд" : "§eназад";
                    Bukkit.broadcastMessage(prefix() + "§bУровень " + labelDir + "! §f" + target.getName() + " теперь на уровне §e" + next);
                }
                return true;
            }
            case "start" -> {
                Player target = resolveTarget(sender, args, 1);
                if (target == null) return true;
                Location startLoc = loadLocation("start-location");
                if (startLoc == null) {
                    sender.sendMessage(prefix() + "§cСначала задай старт: /pk setstart");
                    return true;
                }
                playerLevels.put(target.getUniqueId(), 0);
                target.teleport(startLoc);
                target.sendTitle("§6КОРОНА", "§7Возврат на старт", 5, 25, 10);
                target.playSound(startLoc, Sound.ENTITY_ENDERMAN_TELEPORT, 1.0f, 0.9f);
                Bukkit.broadcastMessage(prefix() + "§6Корона! §f" + target.getName() + " возвращён на старт!");
                return true;
            }
            case "wins" -> {
                Player target = resolveTarget(sender, args, 1);
                if (target == null) return true;
                if (args.length < 3) {
                    sender.sendMessage(prefix() + "§cИспользование: /pk wins <ник> <+1|-1>");
                    return true;
                }
                int current = getConfig().getInt("wins." + target.getUniqueId(), 0);
                int next = Math.max(0, applyDeltaOrSet(current, args[2]));
                getConfig().set("wins." + target.getUniqueId(), next);
                saveConfig();

                boolean gained = next >= current;
                target.sendTitle(gained ? "§a+1 ПОБЕДА" : "§c-1 ПОБЕДА", "§fВсего побед: §e" + next, 5, 25, 10);
                target.playSound(target.getLocation(), gained ? Sound.UI_TOAST_CHALLENGE_COMPLETE : Sound.ENTITY_VILLAGER_NO, 1.0f, 1.0f);
                Bukkit.broadcastMessage(prefix() + (gained ? "§a+1 победа! " : "§c-1 победа! ") + "§f" + target.getName() + " — побед: §e" + next);
                return true;
            }
            case "status" -> {
                Player target = resolveTarget(sender, args, 1);
                if (target == null) return true;
                int wins = getConfig().getInt("wins." + target.getUniqueId(), 0);
                int lvl = playerLevels.getOrDefault(target.getUniqueId(), 0);
                sender.sendMessage(prefix() + "§f" + target.getName() + " | Уровень: §e" + lvl + " §f| Побед: §a" + wins);
                return true;
            }
            case "reload" -> {
                reloadConfig();
                sender.sendMessage(prefix() + "§aКонфиг перезагружен.");
                return true;
            }
            default -> {
                sendHelp(sender);
                return true;
            }
        }
    }

    private Player requirePlayer(CommandSender sender) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage(prefix() + "§cЭту команду может выполнить только игрок.");
            return null;
        }
        return p;
    }

    private Player resolveTarget(CommandSender sender, String[] args, int idx) {
        if (args.length > idx) {
            Player p = Bukkit.getPlayerExact(args[idx]);
            if (p == null) {
                sender.sendMessage(prefix() + "§cИгрок не найден: " + args[idx]);
            }
            return p;
        }
        if (sender instanceof Player p) {
            return p;
        }
        Collection<? extends Player> online = Bukkit.getOnlinePlayers();
        if (online.isEmpty()) {
            sender.sendMessage(prefix() + "§cНа сервере нет игроков онлайн.");
            return null;
        }
        return online.iterator().next();
    }

    private int applyDeltaOrSet(int current, String token) {
        String clean = token.trim();
        if (clean.startsWith("+")) {
            return current + Math.max(1, parseInt(clean.substring(1), 1));
        }
        if (clean.startsWith("-")) {
            return current - Math.max(1, parseInt(clean.substring(1), 1));
        }
        return parseInt(clean, current);
    }

    private int parseInt(String raw, int fallback) {
        try {
            return Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private List<Integer> getConfiguredLevels() {
        ConfigurationSection sec = getConfig().getConfigurationSection("levels");
        if (sec == null) return Collections.emptyList();
        List<Integer> list = new ArrayList<>();
        for (String key : sec.getKeys(false)) {
            try {
                list.add(Integer.parseInt(key));
            } catch (NumberFormatException ignored) {
            }
        }
        Collections.sort(list);
        return list;
    }

    private Location findNearestLevel(int target, List<Integer> levels) {
        int best = levels.get(0);
        int bestDist = Math.abs(best - target);
        for (int lvl : levels) {
            int d = Math.abs(lvl - target);
            if (d < bestDist) {
                bestDist = d;
                best = lvl;
            }
        }
        return loadLocation("levels." + best);
    }

    private void saveLocation(String path, Location loc) {
        if (loc.getWorld() == null) return;
        getConfig().set(path + ".world", loc.getWorld().getName());
        getConfig().set(path + ".x", loc.getX());
        getConfig().set(path + ".y", loc.getY());
        getConfig().set(path + ".z", loc.getZ());
        getConfig().set(path + ".yaw", loc.getYaw());
        getConfig().set(path + ".pitch", loc.getPitch());
        saveConfig();
    }

    private Location loadLocation(String path) {
        String worldName = getConfig().getString(path + ".world");
        if (worldName == null) return null;
        if (Bukkit.getWorld(worldName) == null) return null;
        return new Location(
                Bukkit.getWorld(worldName),
                getConfig().getDouble(path + ".x"),
                getConfig().getDouble(path + ".y"),
                getConfig().getDouble(path + ".z"),
                (float) getConfig().getDouble(path + ".yaw"),
                (float) getConfig().getDouble(path + ".pitch")
        );
    }

    private String prefix() {
        return ChatColor.translateAlternateColorCodes('&', "&d[ParkourStream] &r");
    }

    private void sendHelp(CommandSender sender) {
        sender.sendMessage(prefix() + "§fКоманды:");
        sender.sendMessage("§7/pk setstart | setjail | addlevel <n>");
        sender.sendMessage("§7/pk push [ник] | jail [ник] [сек] | level [ник] <+1|-1> | start [ник] | wins [ник] <+1|-1>");
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return Arrays.asList("setstart", "setjail", "addlevel", "push", "jail", "level", "start", "wins", "status", "reload");
        }
        if (args.length == 2 && Arrays.asList("push", "jail", "level", "start", "wins", "status").contains(args[0].toLowerCase(Locale.ROOT))) {
            List<String> names = new ArrayList<>();
            for (Player p : Bukkit.getOnlinePlayers()) names.add(p.getName());
            return names;
        }
        return Collections.emptyList();
    }
}
