package bolide;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.math.BlockPosition;
import io.papermc.paper.math.Position;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import net.kyori.adventure.audience.Audience;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import java.util.stream.Stream;

public final class BolidePlugin extends JavaPlugin {

    private volatile Settings settings;
    private volatile Strike strike;
    private final AtomicBoolean searching = new AtomicBoolean();
    private final AtomicInteger next = new AtomicInteger();
    private Bars bars;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        load();
        bars = new Bars(this);
        getServer().getPluginManager().registerEvents(bars, this);
        getServer().getPluginManager().registerEvents(new Guard(this), this);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS,
                e -> e.registrar().register(command(), "Bolide events"));
        Bukkit.getGlobalRegionScheduler().runAtFixedRate(this, t -> bars.update(), 10, 10);
        Bukkit.getGlobalRegionScheduler().runAtFixedRate(this, t -> countdown(), 20, 20);
        Bukkit.getAsyncScheduler().runNow(this, t -> closeOldCraters());
    }

    @Override
    public void onDisable() {
        if (strike != null) strike.abandon();
        bars.clear();
        Messages.close();
    }

    private void load() {
        reloadConfig();
        settings = Settings.read(getConfig(), getLogger());
        next.set(settings.every());
        Messages.load(this);
    }

    private void countdown() {
        if (settings.every() == 0 || strike != null || next.get() > 0 && next.decrementAndGet() > 0) return;
        List<World> worlds = settings.worlds().stream().map(Bukkit::getWorld).filter(w -> w != null).toList();
        if (worlds.isEmpty() || Bukkit.getOnlinePlayers().size() < settings.minPlayers()) return;
        List<Player> players = new ArrayList<>(Bukkit.getOnlinePlayers());
        players.removeIf(p -> !worlds.contains(p.getWorld()));
        if (settings.aroundPlayers()) {
            if (players.isEmpty()) return;
            Player p = players.get(ThreadLocalRandom.current().nextInt(players.size()));
            p.getScheduler().run(this, t -> search(p.getLocation(), settings.warning(), null), null);
        } else {
            search(worlds.get(ThreadLocalRandom.current().nextInt(worlds.size())).getSpawnLocation(), settings.warning(), null);
        }
        // only counts if the search fails
        next.set(60);
    }

    private void search(Location around, int warning, Audience asker) {
        if (strike != null || !searching.compareAndSet(false, true)) return;
        land(Site.near(this, around, settings.minDistance(), settings.maxDistance(), settings.radius()), around.getWorld(), warning, asker);
    }

    private void land(CompletableFuture<Site.Result> site, World world, int warning, Audience asker) {
        site.whenComplete((r, error) -> {
            if (error != null) getLogger().log(Level.SEVERE, "Search for a landing site failed", error);
            else if (r.refusal() == null) {
                strike = new Strike(this, world, r.ground(), warning);
                strike.start();
            } else if (asker != null) {
                asker.sendMessage(Messages.of("command-no-site", Messages.piece("reason", "reason-" + r.refusal().name().toLowerCase())));
            }
            searching.set(false);
        });
    }

    void over(Strike s) {
        if (strike != s) return;
        strike = null;
        next.set(settings.every());
    }

    /** Craters left open by a stop or a crash. */
    private void closeOldCraters() {
        if (!Files.isDirectory(craters())) return;
        try (Stream<Path> files = Files.list(craters())) {
            for (Path file : files.filter(f -> f.toString().endsWith(".dat")).toList()) close(file);
        } catch (IOException e) {
            getLogger().log(Level.SEVERE, "Could not read " + craters(), e);
        }
    }

    private void close(Path file) throws IOException {
        Snapshot old = Snapshot.read(file);
        World world = Bukkit.getWorld(old.world());
        if (world == null) {
            getLogger().warning(file.getFileName() + ": its world is not loaded, crater kept for later");
            return;
        }
        Set<BlockPosition> chunks = new HashSet<>();
        old.blocks().keySet().forEach(p -> chunks.add(Position.block(p.blockX() >> 4, 0, p.blockZ() >> 4)));
        List<CompletableFuture<Void>> closed = new ArrayList<>();
        for (BlockPosition c : chunks) {
            closed.add(world.getChunkAtAsync(c.blockX(), c.blockZ()).thenCompose(chunk -> {
                CompletableFuture<Void> done = new CompletableFuture<>();
                Bukkit.getRegionScheduler().execute(this, world, c.blockX(), c.blockZ(), () -> {
                    old.blocks().forEach((p, state) -> {
                        if (p.blockX() >> 4 == c.blockX() && p.blockZ() >> 4 == c.blockZ())
                            world.getBlockAt(p.blockX(), p.blockY(), p.blockZ()).setBlockData(Bukkit.createBlockData(state), false);
                    });
                    done.complete(null);
                });
                return done;
            }));
        }
        CompletableFuture.allOf(closed.toArray(CompletableFuture[]::new)).whenComplete((v, error) -> {
            if (error != null) {
                getLogger().log(Level.SEVERE, "Could not close the crater of " + file.getFileName(), error);
                return;
            }
            getLogger().info("Closed a crater left open by the last stop (" + file.getFileName() + ")");
            Bukkit.getAsyncScheduler().runNow(this, t -> {
                try {
                    Files.deleteIfExists(file);
                } catch (IOException e) {
                    getLogger().warning("Could not delete " + file);
                }
            });
        });
    }

    private LiteralCommandNode<CommandSourceStack> command() {
        return Commands.literal("bolide")
                .requires(s -> s.getSender().hasPermission("bolide.admin"))
                .executes(c -> status(c.getSource()))
                .then(Commands.literal("launch")
                        .executes(c -> launch(c.getSource(), false, settings.warning()))
                        .then(Commands.literal("here")
                                .executes(c -> launch(c.getSource(), true, settings.warning()))
                                .then(warning(true)))
                        .then(warning(false)))
                .then(Commands.literal("close").executes(c -> {
                    Strike s = strike;
                    if (s != null) Bukkit.getRegionScheduler().execute(this, s.centre(), s::heal);
                    c.getSource().getSender().sendMessage(Messages.of(s == null ? "command-nothing" : "command-skipped"));
                    return Command.SINGLE_SUCCESS;
                }))
                .then(Commands.literal("reload").executes(c -> {
                    load();
                    c.getSource().getSender().sendMessage(Messages.of("command-reloaded"));
                    return Command.SINGLE_SUCCESS;
                }))
                .build();
    }

    private RequiredArgumentBuilder<CommandSourceStack, String> warning(boolean here) {
        return Commands.argument("warning", StringArgumentType.word())
                .suggests((c, b) -> b.suggest("10s").suggest("60s").buildFuture())
                .executes(c -> launch(c.getSource(), here, Math.max(0, Settings.seconds(StringArgumentType.getString(c, "warning")))));
    }

    private int launch(CommandSourceStack source, boolean here, int warning) {
        Audience sender = source.getSender();
        Location at = source.getLocation();
        if (strike != null) {
            sender.sendMessage(Messages.of("command-busy"));
            return 0;
        }
        if (!settings.worlds().contains(at.getWorld().getName())) {
            sender.sendMessage(Messages.of("command-world"));
            return 0;
        }
        sender.sendMessage(Messages.of("command-searching"));
        if (!here) search(at, warning, sender);
        else if (searching.compareAndSet(false, true))
            land(Site.at(this, at.getWorld(), at.getBlockX(), at.getBlockZ(), settings.radius()), at.getWorld(), warning, sender);
        return Command.SINGLE_SUCCESS;
    }

    private int status(CommandSourceStack source) {
        Audience sender = source.getSender();
        if (strike != null) sender.sendMessage(Messages.of("command-busy"));
        else if (settings.every() == 0) sender.sendMessage(Messages.of("command-off"));
        else sender.sendMessage(Messages.of("command-next", Messages.time(next.get())));
        return Command.SINGLE_SUCCESS;
    }

    Settings settings() {
        return settings;
    }

    Strike strike() {
        return strike;
    }

    Path craters() {
        return getDataPath().resolve("craters");
    }
}
