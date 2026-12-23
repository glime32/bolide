package bolide;

import net.kyori.adventure.bossbar.BossBar;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** One boss bar per player, with their own distance and direction. */
final class Bars implements Listener {

    private static final double NEAR = 200;
    private static final String[] ARROWS = {"▲", "▶", "▼", "◀"};

    private final BolidePlugin plugin;
    private final Map<UUID, BossBar> bars = new ConcurrentHashMap<>();

    Bars(BolidePlugin plugin) {
        this.plugin = plugin;
    }

    /** Twice a second, from the global scheduler. Each player is read on their own thread. */
    void update() {
        Strike strike = plugin.strike();
        if (strike == null && bars.isEmpty()) return;
        for (Player p : Bukkit.getOnlinePlayers()) p.getScheduler().run(plugin, t -> update(p, strike), null);
    }

    private void update(Player p, Strike strike) {
        Location at = p.getLocation();
        if (strike == null || !at.getWorld().equals(strike.world())) {
            hide(p);
            return;
        }
        double dx = strike.centre().getX() - at.getX(), dz = strike.centre().getZ() - at.getZ(), distance = Math.hypot(dx, dz);
        Strike.Phase phase = strike.phase();
        String key = switch (phase) {
            case WARNING -> "bar-warning";
            case FALLING -> "bar-falling";
            case HOT -> "bar-hot";
            case OPEN -> distance < NEAR && strike.oresLeft() > 0 ? "bar-open" : null;
            case HEALING, OVER -> null;
        };
        if (key == null) {
            hide(p);
            return;
        }
        var text = Messages.of(key, Messages.time(strike.secondsLeft()), Messages.arg("left", strike.oresLeft()),
                Messages.arg("arrow", arrow(dx, dz, at.getYaw())), Messages.arg("distance", Math.round(distance)));
        BossBar bar = bars.get(p.getUniqueId());
        if (bar == null) {
            bar = BossBar.bossBar(text, 1, BossBar.Color.YELLOW, BossBar.Overlay.PROGRESS);
            bars.put(p.getUniqueId(), bar);
            p.showBossBar(bar);
        }
        bar.name(text).progress(strike.progress()).color(phase == Strike.Phase.OPEN ? BossBar.Color.WHITE : BossBar.Color.YELLOW);
    }

    /** Which way to turn: ahead, right, behind or left. Yaw 0 looks towards +z, 90 towards -x. */
    static String arrow(double dx, double dz, float yaw) {
        double towards = Math.toDegrees(Math.atan2(-dx, dz));
        return ARROWS[(int) Math.floorMod(Math.round((towards - yaw) / 90), 4)];
    }

    private void hide(Player p) {
        BossBar bar = bars.remove(p.getUniqueId());
        if (bar != null) p.hideBossBar(bar);
    }

    void clear() {
        for (Player p : Bukkit.getOnlinePlayers()) hide(p);
    }

    @EventHandler
    public void quit(PlayerQuitEvent e) {
        bars.remove(e.getPlayer().getUniqueId());
    }
}
