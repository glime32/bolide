package bolide;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;
import java.util.random.RandomGenerator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** config.yml, checked once. Durations are in seconds. */
record Settings(List<String> worlds, int every, int minPlayers, int warning,
                boolean aroundPlayers, int minDistance, int maxDistance,
                int radius, int coolsIn, int healsAfter, double damage,
                Map<Material, Integer> core, Material heart, List<String> heartCommands, boolean journal) {

    private static final Pattern DURATION = Pattern.compile("(\\d+)\\s*([smh]?)");

    static Settings read(FileConfiguration c, Logger log) {
        Map<Material, Integer> core = new LinkedHashMap<>();
        ConfigurationSection ores = c.getConfigurationSection("core");
        for (String name : ores == null ? List.<String>of() : ores.getKeys(false)) {
            Material m = Material.matchMaterial(name);
            if (m == null || !m.isBlock() || !m.isSolid()) log.warning("core: \"" + name + "\" is not a solid block, ignored");
            else if (ores.getInt(name) > 0) core.put(m, ores.getInt(name));
        }
        if (core.isEmpty()) core.put(Material.RAW_IRON_BLOCK, 1);
        Material heart = Material.matchMaterial(c.getString("heart.block", ""));
        if (heart == null || !heart.isBlock()) heart = Material.RAW_GOLD_BLOCK;

        int min = Math.max(0, c.getInt("landing.min-distance"));
        return new Settings(c.getStringList("worlds"),
                duration(c, "schedule.every", log), c.getInt("schedule.players"), Math.max(3, duration(c, "schedule.warning", log)),
                !"spawn".equalsIgnoreCase(c.getString("landing.around")), min, Math.max(min + 16, c.getInt("landing.max-distance")),
                Math.clamp(c.getInt("crater.radius"), 5, 10), Math.max(3, duration(c, "crater.cools-in", log)),
                Math.max(10, duration(c, "crater.heals-after", log)), Math.max(0, c.getDouble("damage")),
                core, heart, commands(c), c.getBoolean("journal"));
    }

    /** An emptied list is no reward at all, not the example that comes with the plugin. */
    private static List<String> commands(FileConfiguration c) {
        return c.contains("heart", true) && !c.contains("heart.commands", true) ? List.of() : c.getStringList("heart.commands");
    }

    private static int duration(FileConfiguration c, String path, Logger log) {
        // a line left out is not a mistake: it has the value of the example
        String text = c.getString(path);
        int seconds = seconds(text);
        if (seconds < 0) {
            log.warning(path + ": \"" + text + "\" is not a duration, using the default");
            seconds = seconds(c.getDefaults().getString(path));
        }
        return seconds;
    }

    /** "90m" gives 5400, "off" gives 0, anything unreadable gives -1. YAML turns a bare off into false. */
    static int seconds(String text) {
        text = text.trim().toLowerCase();
        if (text.equals("off") || text.equals("false")) return 0;
        Matcher m = DURATION.matcher(text);
        if (!m.matches() || m.group(1).length() > 6) return -1;
        return Integer.parseInt(m.group(1)) * switch (m.group(2)) {
            case "m" -> 60;
            case "h" -> 3600;
            default -> 1;
        };
    }

    static <T> T pick(Map<T, Integer> weights, RandomGenerator random) {
        int n = random.nextInt(weights.values().stream().mapToInt(Integer::intValue).sum());
        for (Map.Entry<T, Integer> e : weights.entrySet()) {
            n -= e.getValue();
            if (n < 0) return e.getKey();
        }
        throw new IllegalStateException();
    }
}
