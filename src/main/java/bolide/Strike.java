package bolide;

import io.papermc.paper.math.BlockPosition;
import io.papermc.paper.math.Position;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.ComponentLike;
import org.bukkit.Bukkit;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Light;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Vehicle;
import org.bukkit.util.BoundingBox;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.LongSummaryStatistics;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/** One bolide, from the first warning to the last block put back. Ticks on the region of the impact. */
final class Strike {

    enum Phase { WARNING, FALLING, HOT, OPEN, HEALING, OVER }

    private static final int READING = 10;
    private static final int CARVE_TICKS = 6;
    private static final int HEAL_TICKS = 160;
    private static final Map<Material, Integer> BURNT = Map.of(Material.BLACKSTONE, 60, Material.MAGMA_BLOCK, 25, Material.SMOOTH_BASALT, 15);
    private static final Map<Material, Integer> BAKED = Map.of(Material.SMOOTH_BASALT, 45, Material.COBBLED_DEEPSLATE, 35, Material.BLACKSTONE, 20);
    private static final Map<Material, Integer> CRUST = Map.of(Material.BLACKSTONE, 40, Material.MAGMA_BLOCK, 38, Material.SMOOTH_BASALT, 22);

    private final BolidePlugin plugin;
    private final Settings settings;
    private final World world;
    private final BlockPosition ground;
    private final Location centre;
    private final Path file;
    private final Random random = new Random();

    private volatile Phase phase = Phase.WARNING;
    private volatile int left;
    private volatile int clock;
    private volatile Crater crater;
    private final Set<BlockPosition> core = ConcurrentHashMap.newKeySet();
    private final Set<BlockPosition> ores = ConcurrentHashMap.newKeySet();
    private volatile int oresAtFirst;

    private final Map<BlockPosition, BlockData> before = new LinkedHashMap<>();
    private final Map<BlockPosition, BlockData> after = new LinkedHashMap<>();
    /** The bolide in the sky, around its centre. */
    private final Map<BlockPosition, BlockData> body = new LinkedHashMap<>();
    private ArrayDeque<BlockPosition> unread;
    private final List<BlockPosition> magma = new ArrayList<>();
    private int magmaAtFirst;
    private CompletableFuture<Void> saved;
    private List<Map.Entry<BlockPosition, BlockData>> queue = List.of();
    private int done;
    private ScheduledTask task;
    private Fall fall;
    private Blast blast;

    /** For the journal: why it ended, and the time spent per tick in microseconds. */
    private String why = "temps";
    private final Map<Phase, LongSummaryStatistics> cost = new EnumMap<>(Phase.class);

    Strike(BolidePlugin plugin, World world, BlockPosition ground, int warning) {
        this.plugin = plugin;
        this.settings = plugin.settings();
        this.world = world;
        this.ground = ground;
        this.centre = new Location(world, ground.blockX() + 0.5, ground.blockY() + 1, ground.blockZ() + 0.5);
        this.file = plugin.craters().resolve("%s_%d_%d_%d.dat".formatted(world.getName().replaceAll("\\W", "_"),
                ground.blockX(), ground.blockZ(), System.currentTimeMillis() / 1000));
        this.left = Math.max(warning * 20, Fall.TICKS + 20);
        this.clock = left;
    }

    void start() {
        tickets(true);
        plugin.getLogger().info("A bolide will hit " + place() + " in " + left / 20 + " s");
        plugin.journal().note("partie_debut", "monde", world.getName(), "x", ground.blockX(), "y", ground.blockY(), "z", ground.blockZ(),
                "alerte_s", left / 20, "joueurs", Bukkit.getOnlinePlayers().size());
        broadcast("announce", Messages.time(left / 20), Messages.arg("x", ground.blockX()), Messages.arg("z", ground.blockZ()));
        task = Bukkit.getRegionScheduler().runAtFixedRate(plugin, centre, t -> {
            long began = System.nanoTime();
            Phase during = phase;
            try {
                tick();
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.SEVERE, "Bolide stopped, the ground goes back to how it was", e);
                plugin.journal().error("partie", e);
                why = "erreur";
                restoreNow();
            }
            long took = (System.nanoTime() - began) / 1000;
            cost.computeIfAbsent(during, p -> new LongSummaryStatistics()).accept(took);
            if (took > 10_000) plugin.journal().note("etape_longue", "phase", during.name(), "reste_ticks", left, "ms", took / 1000);
            if (phase == Phase.OVER) report();
        }, 1, 1);
    }

    private void report() {
        Map<String, String> ms = new LinkedHashMap<>();
        cost.forEach((p, c) -> ms.put(p.name().toLowerCase(), "%.2f en moyenne, %.2f au plus".formatted(c.getAverage() / 1000, c.getMax() / 1000.0)));
        plugin.journal().note("partie_fin", "cause", why, "minerais_au_depart", oresAtFirst, "minerais_restants", ores.size(),
                "joueurs", Bukkit.getOnlinePlayers().size(), "ms_par_tick", ms);
    }

    private void tick() {
        if (blast != null && blast.tick()) blast = null;
        left--;
        switch (phase) {
            case WARNING -> {
                // small steps, so that no tick is long
                int wait = left - Fall.TICKS;
                if (wait == READING + 3) askAgain();
                else if (wait == READING + 2) survey();
                else if (wait == READING + 1) dig();
                else if (wait <= READING && wait > 0) readGround(wait);
                else if (wait == 0) launch();
            }
            case FALLING -> {
                if (fall.tick()) hit();
            }
            case HOT -> {
                carve();
                cool();
                if (left <= 0) open();
            }
            case OPEN -> {
                if (left % 4 == 0) smoke(1);
                if (left <= 0) heal();
            }
            case HEALING -> healSome();
            case OVER -> {
            }
        }
    }

    private void askAgain() {
        if (!Claims.allow(world, ground, settings.radius())) burnUp("the land was claimed since the warning");
    }

    private void survey() {
        Site.Result site = Site.check(world, ground.blockX(), ground.blockZ(), settings.radius());
        if (!ground.equals(site.ground())) burnUp("something was built there since the warning");
    }

    /** From here on, nobody can touch the ground of the crater. */
    private void dig() {
        crater = Crater.dig(ground, settings.radius(), (x, z) -> Site.top(world, x, z), random);
        unread = new ArrayDeque<>(crater.parts().keySet());
    }

    /** Notes what the crater will replace, and with what: a share of it per tick, then all of it goes to disk. */
    private void readGround(int ticks) {
        for (int n = Math.ceilDiv(unread.size(), ticks); n > 0; n--) read(unread.pop());
        if (!unread.isEmpty()) return;
        Collections.shuffle(magma, random);
        magmaAtFirst = magma.size();
        Set<BlockPosition> changing = new HashSet<>(core);
        changing.addAll(magma);
        save(changing);
    }

    private void read(BlockPosition pos) {
        Crater.Part part = crater.parts().get(pos);
        BlockData old = world.getBlockData(pos.blockX(), pos.blockY(), pos.blockZ());
        BlockData now = dress(pos, part);
        if (part == Crater.Part.SHELL || part == Crater.Part.HEART) {
            core.add(pos);
            body.put(Position.block(pos.blockX() - crater.core().blockX(), pos.blockY() - crater.core().blockY(),
                    pos.blockZ() - crater.core().blockZ()), now);
        } else if (old.equals(now)) return;
        if (now.getMaterial() == Material.MAGMA_BLOCK) magma.add(pos);
        before.put(pos, old);
        after.put(pos, now);
    }

    private void launch() {
        fall = new Fall(new Location(world, ground.blockX() + 0.5, crater.core().blockY() + 0.5, ground.blockZ() + 0.5), body, random);
        left = Fall.TICKS;
        phase = Phase.FALLING;
    }

    /** @param changing blocks that will not stay as the crater first made them */
    private void save(Set<BlockPosition> changing) {
        saved = new CompletableFuture<>();
        Bukkit.getAsyncScheduler().runNow(plugin, t -> {
            try {
                // neither map changes any more, and writing states as text is slow enough to do it here
                Map<BlockPosition, Snapshot.Change> changes = new LinkedHashMap<>();
                before.forEach((pos, old) -> changes.put(pos, new Snapshot.Change(old.getAsString(),
                        changing.contains(pos) ? "" : after.get(pos).getAsString())));
                new Snapshot(world.getUID(), changes).write(file);
                saved.complete(null);
            } catch (IOException | RuntimeException e) {
                plugin.getLogger().log(Level.SEVERE, "Could not write " + file, e);
                plugin.journal().error("sauvegarde", e);
                saved.completeExceptionally(e);
            }
        });
    }

    private BlockData dress(BlockPosition p, Crater.Part part) {
        return switch (part) {
            case AIR -> Material.AIR.createBlockData();
            case BURNT -> Settings.pick(BURNT, random).createBlockData();
            case BAKED -> Settings.pick(BAKED, random).createBlockData();
            case WALL -> (random.nextInt(4) == 0 ? Material.TUFF : Site.dugUp(world, p.blockX(), p.blockY(), p.blockZ())).createBlockData();
            case RIM -> Site.dugUp(world, p.blockX(), p.blockY(), p.blockZ()).createBlockData();
            case SHELL, HEART -> Settings.pick(CRUST, random).createBlockData();
            case GLOW -> Material.LIGHT.createBlockData(d -> ((Light) d).setLevel(12));
        };
    }

    private void hit() {
        fall.remove();
        if (!saved.isDone() || saved.isCompletedExceptionally()) {
            burnUp("the ground could not be saved to " + file);
            return;
        }
        List<BlockData> debris = new ArrayList<>(before.values().stream().filter(d -> d.getMaterial().isOccluding()).toList());
        Collections.shuffle(debris, random);
        blast = new Blast(plugin, centre, settings.radius(), debris.subList(0, Math.min(34, debris.size())), settings.damage(), random);
        queue = new ArrayList<>(after.entrySet());
        queue.sort(Comparator.comparingDouble(e -> flatDistance(e.getKey())));
        done = 0;
        left = settings.coolsIn() * 20;
        clock = left;
        phase = Phase.HOT;
        plugin.getLogger().info("Impact on " + place() + ", " + before.size() + " blocks replaced");
        plugin.journal().note("impact", "blocs", before.size(), "debris", Math.min(34, debris.size()));
        broadcast("impact", Messages.time(left / 20));
    }

    private double flatDistance(BlockPosition p) {
        return Math.hypot(p.blockX() - ground.blockX(), p.blockZ() - ground.blockZ());
    }

    private void carve() {
        int until = Math.min(queue.size(), Math.ceilDiv(queue.size() * (clock - left), CARVE_TICKS));
        for (; done < until; done++) put(queue.get(done).getKey(), queue.get(done).getValue());
    }

    private void put(BlockPosition p, BlockData data) {
        world.getBlockAt(p.blockX(), p.blockY(), p.blockZ()).setBlockData(data, false);
    }

    /** Over the last two thirds of the wait, the magma turns to stone a few blocks at a time. */
    private void cool() {
        if (left % 2 == 0) smoke(left > clock / 2 ? 2 : 1);
        int stillHot = (int) Math.ceil(magmaAtFirst * left / (clock * 0.67));
        while (magma.size() > stillHot) {
            BlockPosition p = magma.removeLast();
            put(p, Material.BLACKSTONE.createBlockData());
            Location at = new Location(world, p.blockX() + 0.5, p.blockY() + 1, p.blockZ() + 0.5);
            world.spawnParticle(Particle.CLOUD, at, 4, 0.3, 0.2, 0.3, 0.02);
            world.playSound(at, Sound.BLOCK_FIRE_EXTINGUISH, SoundCategory.BLOCKS, 0.4f, 0.8f);
        }
    }

    private void open() {
        for (BlockPosition p : core) {
            boolean heart = p.equals(crater.core());
            if (!heart && random.nextInt(100) < 40) continue;
            put(p, (heart ? settings.heart() : Settings.pick(settings.core(), random)).createBlockData());
            ores.add(p);
            world.spawnParticle(Particle.BLOCK, p.blockX() + 0.5, p.blockY() + 0.5, p.blockZ() + 0.5, 8, 0.4, 0.4, 0.4, 0,
                    Material.BLACKSTONE.createBlockData());
        }
        oresAtFirst = ores.size();
        world.playSound(centre, Sound.BLOCK_DEEPSLATE_BREAK, SoundCategory.BLOCKS, 3, 0.5f);
        world.playSound(centre, Sound.BLOCK_BEACON_ACTIVATE, SoundCategory.BLOCKS, 3, 0.7f);
        left = settings.healsAfter() * 20;
        clock = left;
        phase = Phase.OPEN;
        plugin.journal().note("noyau_ouvert", "minerais", oresAtFirst, "reste_s", left / 20);
        broadcast("open");
    }

    private void smoke(int amount) {
        for (int i = 0; i < amount; i++)
            world.spawnParticle(Particle.CAMPFIRE_SIGNAL_SMOKE, crater.core().blockX() + 0.5 + random.nextGaussian(),
                    crater.core().blockY() + 2.2, crater.core().blockZ() + 0.5 + random.nextGaussian(), 0, 0, 0.09, 0, 1, null, true);
    }

    boolean minable(Block block) {
        return phase == Phase.OPEN && core.contains(position(block));
    }

    boolean isOre(Block block) {
        return ores.contains(position(block));
    }

    void mined(Player player, Block block) {
        BlockPosition p = position(block);
        if (!core.remove(p)) return;
        ores.remove(p);
        if (p.equals(crater.core())) {
            plugin.getLogger().info(player.getName() + " took the heart of the bolide");
            plugin.journal().note("coeur", "apres_s", (clock - left) / 20, "minerais_restants", ores.size());
            broadcast("heart", Messages.arg("player", player.getName()));
            world.playSound(centre, Sound.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.PLAYERS, 1.5f, 1);
            Bukkit.getGlobalRegionScheduler().execute(plugin, () -> {
                for (String command : settings.heartCommands())
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command.replace("<player>", player.getName()));
            });
        }
        if (!ores.isEmpty()) return;
        left = Math.min(left, 200);
        why = "noyau vide";
    }

    private static BlockPosition position(Block b) {
        return Position.block(b.getX(), b.getY(), b.getZ());
    }

    /** Closes the crater ahead of time, or calls the bolide off if it has not appeared yet. */
    void close() {
        if (phase == Phase.WARNING || phase == Phase.FALLING) {
            if (fall != null) fall.remove();
            burnUp("called off");
        } else if (phase == Phase.HOT || phase == Phase.OPEN) {
            why = "commande";
            heal();
        }
    }

    private void heal() {
        phase = Phase.HEALING;
        queue = new ArrayList<>(before.entrySet());
        // from the bottom up, and from the edge to the middle on each layer
        queue.sort(Comparator.<Map.Entry<BlockPosition, BlockData>>comparingInt(e -> e.getKey().blockY())
                .thenComparingDouble(e -> -flatDistance(e.getKey())));
        done = 0;
    }

    private void healSome() {
        int until = Math.min(queue.size(), done + Math.max(1, queue.size() / HEAL_TICKS));
        for (; done < until; done++) {
            BlockPosition p = queue.get(done).getKey();
            BlockData data = queue.get(done).getValue();
            put(p, data);
            if (data.getMaterial().isAir()) continue;
            Location at = new Location(world, p.blockX() + 0.5, p.blockY() + 0.5, p.blockZ() + 0.5);
            world.spawnParticle(Particle.BLOCK, at.clone().add(0, 0.6, 0), 3, 0.3, 0.1, 0.3, 0, data);
            if (done % 5 == 0) world.playSound(at, data.getSoundGroup().getPlaceSound(), SoundCategory.BLOCKS, 0.7f, 0.9f);
        }
        if (left % 4 == 0 || done == queue.size()) liftOut();
        if (done < queue.size()) return;
        plugin.getLogger().info("Crater closed, " + place() + " is back to how it was");
        plugin.forgetLater(file);
        finish();
    }

    /** Puts whatever is caught in the returning ground back on top of it: players, animals, boats, items, experience. */
    private void liftOut() {
        int r = Crater.reach(settings.radius());
        for (Entity e : world.getNearbyEntities(BoundingBox.of(centre, r, r, r),
                e -> e instanceof LivingEntity || e instanceof Item || e instanceof ExperienceOrb || e instanceof Vehicle)) {
            liftOut(e);
        }
    }

    static void liftOut(Entity e) {
        Location at = e.getLocation();
        boolean headIn = e instanceof LivingEntity l && l.getEyeLocation().getBlock().isSolid();
        if (!headIn && !at.getBlock().isSolid()) return;
        at.setY(at.getWorld().getHighestBlockYAt(at, HeightMap.MOTION_BLOCKING) + 1);
        e.teleportAsync(at);
    }

    private void burnUp(String why) {
        this.why = why;
        plugin.getLogger().info("The bolide for " + place() + " burned up: " + why);
        broadcast("burned-up");
        if (crater != null) plugin.forgetLater(file);
        finish();
    }

    /** Something went wrong: everything back in one go. */
    private void restoreNow() {
        putBack();
        plugin.forgetLater(file);
        finish();
    }

    private boolean putBack() {
        if (fall != null) fall.remove();
        if (blast != null) blast.remove();
        boolean open = phase == Phase.HOT || phase == Phase.OPEN || phase == Phase.HEALING;
        if (open) before.forEach(this::put);
        return open;
    }

    /**
     * Its world is about to be closed, perhaps without being saved.
     *
     * @return the file to check the ground with when the world comes back, null if the ground had not been touched
     */
    Path worldCloses() {
        why = "monde fermé";
        boolean open = putBack();
        if (!open) plugin.forgetLater(file);
        finish();
        return open ? file : null;
    }

    private void finish() {
        phase = Phase.OVER;
        task.cancel();
        tickets(false);
        plugin.over(this);
    }

    /** The server is stopping. The crater stays, its file will close it at the next start. */
    void abandon() {
        phase = Phase.OVER;
        // the pieces in the air are never saved, and Folia refuses to take entities away while it stops
        if (Bukkit.isStopping() || !Bukkit.isOwnedByCurrentRegion(centre)) return;
        if (fall != null) fall.remove();
        if (blast != null) blast.remove();
    }

    private void tickets(boolean add) {
        int r = Crater.reach(settings.radius());
        for (int cx = ground.blockX() - r >> 4; cx <= ground.blockX() + r >> 4; cx++)
            for (int cz = ground.blockZ() - r >> 4; cz <= ground.blockZ() + r >> 4; cz++) {
                if (add) world.addPluginChunkTicket(cx, cz, plugin);
                else world.removePluginChunkTicket(cx, cz, plugin);
            }
    }

    private void broadcast(String key, ComponentLike... arguments) {
        var text = Messages.of(key, arguments);
        for (Player p : Bukkit.getOnlinePlayers()) if (p.getWorld().equals(world)) p.sendMessage(text);
    }

    private String place() {
        return world.getName() + " " + ground.blockX() + " " + ground.blockY() + " " + ground.blockZ();
    }

    Phase phase() {
        return phase;
    }

    World world() {
        return world;
    }

    Location centre() {
        return centre;
    }

    int secondsLeft() {
        return Math.max(0, left + 19) / 20;
    }

    /** How full the boss bar is: the time left, then the ores left. */
    float progress() {
        return switch (phase) {
            case WARNING -> Math.clamp((left - Fall.TICKS) / (float) (clock - Fall.TICKS), 0, 1);
            case HOT -> Math.clamp(left / (float) clock, 0, 1);
            case OPEN -> Math.clamp(ores.size() / (float) Math.max(1, oresAtFirst), 0, 1);
            default -> 0;
        };
    }

    int oresLeft() {
        return ores.size();
    }

    /** True for blocks nobody may touch. */
    boolean guards(Block b) {
        Crater c = crater;
        return c != null && phase != Phase.OVER && b.getWorld().equals(world) && c.covers(b.getX(), b.getY(), b.getZ());
    }
}
