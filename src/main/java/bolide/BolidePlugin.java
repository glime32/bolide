package bolide;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;

public final class BolidePlugin extends JavaPlugin {

    private static final int RETRY = 60;

    private volatile Settings settings;
    private volatile Strike strike;
    private final AtomicBoolean searching = new AtomicBoolean();
    private final AtomicInteger next = new AtomicInteger();
    private final Set<Path> closed = ConcurrentHashMap.newKeySet();
    private Journal journal;
    private Bars bars;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        journal = new Journal(getDataPath().resolve("journaux"), getPluginMeta().getVersion(), getLogger());
        load();
        journal.note("demarrage", "serveur", Bukkit.getName() + " " + Bukkit.getMinecraftVersion(), "rayon", settings.radius(),
                "toutes_les_s", settings.every(), "joueurs_min", settings.minPlayers(), "autour", settings.aroundPlayers() ? "joueurs" : "spawn");
        bars = new Bars(this);
        Leftovers leftovers = new Leftovers(this);
        getServer().getPluginManager().registerEvents(bars, this);
        getServer().getPluginManager().registerEvents(leftovers, this);
        getServer().getPluginManager().registerEvents(new Guard(this), this);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS,
                e -> e.registrar().register(command(), "Bolide events"));
        Bukkit.getGlobalRegionScheduler().runAtFixedRate(this, t -> bars.update(), 10, 10);
        Bukkit.getGlobalRegionScheduler().runAtFixedRate(this, t -> countdown(), 20, 20);
        Bukkit.getGlobalRegionScheduler().runAtFixedRate(this, t -> noteSlowTicks(), 100, 100);
        Bukkit.getAsyncScheduler().runNow(this, t -> leftovers.read());
        Location spawn = Bukkit.getWorlds().getFirst().getSpawnLocation();
        Bukkit.getRegionScheduler().execute(this, spawn, () -> Fall.warmUp(spawn));
        Bukkit.getAsyncScheduler().runAtFixedRate(this, t -> journal.write(), 5, 5, TimeUnit.SECONDS);
    }

    @Override
    public void onDisable() {
        journal.note("arret", "phase", strike == null ? "aucune" : strike.phase().name());
        journal.write();
        if (strike != null) strike.abandon();
        // the server saves its worlds right after this
        closed.forEach(this::forget);
        bars.clear();
        Messages.close();
    }

    private void load() {
        reloadConfig();
        settings = Settings.read(getConfig(), getLogger());
        journal.on(settings.journal());
        next.set(settings.every());
        Messages.load(this);
    }

    /** Once a second. */
    private void countdown() {
        if (settings.every() == 0 || strike != null || next.get() > 0 && next.decrementAndGet() > 0) return;
        List<World> worlds = settings.worlds().stream().map(Bukkit::getWorld).filter(Objects::nonNull).toList();
        if (worlds.isEmpty() || Bukkit.getOnlinePlayers().size() < settings.minPlayers()) return;
        if (settings.aroundPlayers()) {
            List<Player> players = new ArrayList<>(Bukkit.getOnlinePlayers());
            players.removeIf(p -> !worlds.contains(p.getWorld()));
            if (players.isEmpty()) return;
            Player p = players.get(ThreadLocalRandom.current().nextInt(players.size()));
            p.getScheduler().run(this, t -> search(p.getLocation(), settings.warning(), null), null);
        } else {
            search(worlds.get(ThreadLocalRandom.current().nextInt(worlds.size())).getSpawnLocation(), settings.warning(), null);
        }
        next.set(RETRY);
    }

    /** The server keeps the length of its last hundred ticks. One line at most every five seconds. */
    private void noteSlowTicks() {
        if (!settings.journal()) return;
        long[] slow = Arrays.stream(Bukkit.getServer().getTickTimes()).map(ns -> ns / 1_000_000).filter(ms -> ms > 50).toArray();
        if (slow.length > 0) journal.note("tick_lent", "nombre", slow.length, "ms", Arrays.stream(slow).max().getAsLong(),
                "phase", strike == null ? "aucune" : strike.phase().name());
    }

    private void search(Location around, int warning, Audience asker) {
        if (strike != null || !searching.compareAndSet(false, true)) return;
        land(Site.near(this, around, settings.minDistance(), settings.maxDistance(), settings.radius()), around.getWorld(), warning, asker);
    }

    private void land(CompletableFuture<Site.Result> site, World world, int warning, Audience asker) {
        long asked = System.nanoTime();
        site.thenAccept(r -> {
            journal.note(r.refusal() == null ? "terrain" : "refus", "regle", "terrain naturel et dégagé",
                    "cause", r.refusal() == null ? "aucune" : r.refusal().name().toLowerCase(), "essais_rates", r.refused(),
                    "par", asker == null ? "horaire" : "commande", "ms", (System.nanoTime() - asked) / 1_000_000);
            if (r.refusal() == null) {
                strike = new Strike(this, world, r.ground(), warning);
                strike.start();
            } else if (asker != null) {
                asker.sendMessage(Messages.of("command-no-site", Messages.piece("reason", "reason-" + r.refusal().name().toLowerCase())));
            } else {
                getLogger().info("No open ground for a bolide (" + r.refusal().name().toLowerCase() + "), next try in " + RETRY + " s");
            }
        }).whenComplete((v, error) -> {
            if (error != null) {
                getLogger().log(Level.SEVERE, "Could not launch a bolide", error);
                journal.error("lancement", error);
                strike = null;
            }
            searching.set(false);
        });
    }

    void over(Strike s) {
        if (strike != s) return;
        strike = null;
        next.set(settings.every());
    }

    /** Waits for the server's own autosave: a crash before it would bring the open crater back. */
    void forgetLater(Path file) {
        closed.add(file);
        Bukkit.getAsyncScheduler().runDelayed(this, t -> forget(file), 15, TimeUnit.MINUTES);
    }

    void forget(Path file) {
        closed.remove(file);
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            getLogger().warning("Could not delete " + file + ": " + e.getMessage());
        }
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
                    if (s != null) Bukkit.getRegionScheduler().execute(this, s.centre(), s::close);
                    c.getSource().getSender().sendMessage(Messages.of(s == null ? "command-nothing" : "command-closing"));
                    return Command.SINGLE_SUCCESS;
                }))
                .then(Commands.literal("reload").executes(c -> {
                    try {
                        new YamlConfiguration().load(getDataPath().resolve("config.yml").toFile());
                    } catch (IOException | InvalidConfigurationException e) {
                        // reading it anyway would put the default settings in place of theirs
                        c.getSource().getSender().sendMessage(Component.text("config.yml: " + e.getMessage(), NamedTextColor.RED));
                        return 0;
                    }
                    load();
                    c.getSource().getSender().sendMessage(Messages.of("command-reloaded"));
                    return Command.SINGLE_SUCCESS;
                }))
                .build();
    }

    private RequiredArgumentBuilder<CommandSourceStack, String> warning(boolean here) {
        return Commands.argument("warning", StringArgumentType.word())
                .suggests((c, b) -> b.suggest("10s").suggest("60s").buildFuture())
                .executes(c -> {
                    int seconds = Settings.seconds(StringArgumentType.getString(c, "warning"));
                    if (seconds < 0) throw CommandSyntaxException.BUILT_IN_EXCEPTIONS.dispatcherUnknownArgument().create();
                    return launch(c.getSource(), here, seconds);
                });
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

    Journal journal() {
        return journal;
    }

    Path craters() {
        return getDataPath().resolve("craters");
    }
}
