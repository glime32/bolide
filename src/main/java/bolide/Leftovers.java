package bolide;

import io.papermc.paper.math.BlockPosition;
import io.papermc.paper.math.Position;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.event.world.WorldUnloadEvent;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import java.util.stream.Stream;

/** Craters found on disk at startup, after a crash or a stop. Each one is closed once its world is loaded. */
final class Leftovers implements Listener {

    private final BolidePlugin plugin;
    private final Map<Path, Snapshot> waiting = new ConcurrentSkipListMap<>();

    Leftovers(BolidePlugin plugin) {
        this.plugin = plugin;
    }

    void read() {
        if (!Files.isDirectory(plugin.craters())) return;
        try (Stream<Path> files = Files.list(plugin.craters())) {
            for (Path file : files.filter(f -> f.toString().endsWith(".dat")).toList()) {
                try {
                    waiting.put(file, Snapshot.read(file));
                } catch (IOException e) {
                    plugin.getLogger().log(Level.SEVERE, "Could not read " + file + ", its crater stays open", e);
                }
            }
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not read " + plugin.craters(), e);
        }
        for (World w : Bukkit.getWorlds()) closeIn(w);
        for (Path file : waiting.keySet())
            plugin.getLogger().warning(file.getFileName() + ": its world is not loaded yet, the crater will be closed when it is");
    }

    @EventHandler
    public void loaded(WorldLoadEvent e) {
        closeIn(e.getWorld());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void unloaded(WorldUnloadEvent e) {
        Strike s = plugin.strike();
        if (s == null || !s.world().equals(e.getWorld())) return;
        Path file = s.worldCloses();
        if (file == null) return;
        try {
            waiting.put(file, Snapshot.read(file));
        } catch (IOException error) {
            plugin.getLogger().log(Level.SEVERE, "Could not read " + file, error);
        }
    }

    private void closeIn(World world) {
        waiting.forEach((file, snapshot) -> {
            if (snapshot.world().equals(world.getUID()) && waiting.remove(file, snapshot)) close(file, snapshot, world);
        });
    }

    private void close(Path file, Snapshot snapshot, World world) {
        Map<BlockPosition, Map<BlockPosition, Snapshot.Change>> chunks = new HashMap<>();
        snapshot.blocks().forEach((p, change) -> chunks.computeIfAbsent(Position.block(p.blockX() >> 4, 0, p.blockZ() >> 4),
                c -> new LinkedHashMap<>()).put(p, change));
        AtomicInteger putBack = new AtomicInteger();
        List<CompletableFuture<?>> parts = new ArrayList<>();
        chunks.forEach((c, blocks) -> {
            CompletableFuture<Void> part = new CompletableFuture<>();
            parts.add(part);
            world.getChunkAtAsync(c.blockX(), c.blockZ()).thenRun(() -> Bukkit.getRegionScheduler().execute(plugin, world, c.blockX(), c.blockZ(), () -> {
                try {
                    blocks.forEach((p, change) -> {
                        Block b = world.getBlockAt(p.blockX(), p.blockY(), p.blockZ());
                        if (!change.stillThere(b.getBlockData().getAsString(), b.getState(false) instanceof TileState)) return;
                        b.setBlockData(Bukkit.createBlockData(change.before()), false);
                        putBack.incrementAndGet();
                    });
                    part.complete(null);
                } catch (RuntimeException e) {
                    part.completeExceptionally(e);
                }
            })).exceptionally(e -> {
                part.completeExceptionally(e);
                return null;
            });
        });
        CompletableFuture.allOf(parts.toArray(CompletableFuture[]::new)).whenComplete((v, error) -> {
            if (error != null) {
                plugin.getLogger().log(Level.SEVERE, "Could not close the crater of " + file.getFileName() + ", will try again at the next start", error);
                plugin.journal().error("reprise", error);
                return;
            }
            plugin.journal().note("reprise", "blocs_remis", putBack.get(), "blocs_suivis", snapshot.blocks().size());
            if (putBack.get() > 0)
                plugin.getLogger().info("Closed a crater left open by the last stop: " + putBack + " blocks put back (" + file.getFileName() + ")");
            plugin.forgetLater(file);
        });
    }
}
