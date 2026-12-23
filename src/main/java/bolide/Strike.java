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
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/** One bolide, from the first warning to the last block put back. Ticks on the region of the impact. */
final class Strike {

    enum Phase { WARNING, FALLING, HOT, OPEN, HEALING, OVER }

    private static final int CARVE_TICKS = 6;
    private static final int HEAL_TICKS = 160;
    private static final Map<Material, Integer> FLOOR = Map.of(Material.BLACKSTONE, 45, Material.SMOOTH_BASALT, 20,
            Material.COBBLED_DEEPSLATE, 20, Material.MAGMA_BLOCK, 15);
    private static final Map<Material, Integer> WALL = Map.of(Material.TUFF, 35, Material.COBBLED_DEEPSLATE, 30,
            Material.COARSE_DIRT, 25, Material.BLACKSTONE, 10);
    private static final Map<Material, Integer> RIM = Map.of(Material.COARSE_DIRT, 50, Material.TUFF, 30, Material.PACKED_MUD, 20);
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
    private volatile Crater crater;
    private final Set<BlockPosition> core = ConcurrentHashMap.newKeySet();
    private final Set<BlockPosition> ores = ConcurrentHashMap.newKeySet();

    private Map<BlockPosition, BlockData> before = Map.of();
    private final Map<BlockPosition, BlockData> after = new LinkedHashMap<>();
    private CompletableFuture<Void> saved;
    private List<Map.Entry<BlockPosition, BlockData>> queue = List.of();
    private int done, clock;
    private ScheduledTask task;
    private Fall fall;
    private Blast blast;

    Strike(BolidePlugin plugin, World world, BlockPosition ground, int warning) {
        this.plugin = plugin;
        this.settings = plugin.settings();
        this.world = world;
        this.ground = ground;
        this.centre = new Location(world, ground.blockX() + 0.5, ground.blockY() + 1, ground.blockZ() + 0.5);
        this.file = plugin.craters().resolve(world.getName().replaceAll("\\W", "_") + "_" + ground.blockX() + "_" + ground.blockZ() + ".dat");
        this.left = Math.max(warning * 20, Fall.TICKS + 20);
    }

    void start() {
        tickets(true);
        broadcast("announce", Messages.time(left / 20), Messages.arg("x", ground.blockX()), Messages.arg("z", ground.blockZ()));
        task = Bukkit.getRegionScheduler().runAtFixedRate(plugin, centre, t -> {
            try {
                tick();
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.SEVERE, "Bolide stopped, the ground goes back to how it was", e);
                restoreNow();
            }
        }, 1, 1);
    }

    private void tick() {
        if (blast != null && blast.tick()) blast = null;
        left--;
        switch (phase) {
            case WARNING -> {
                if (left <= Fall.TICKS) launch();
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

    /** Draws the crater, saves what it will replace and lets the bolide appear. */
    private void launch() {
        Site.Result site = Site.check(world, ground.blockX(), ground.blockZ(), settings.radius());
        if (site.refusal() != null) {
            broadcast("burned-up");
            finish();
            return;
        }
        crater = Crater.dig(site.ground(), settings.radius(), (x, z) -> Site.top(world, x, z), random);
        before = new LinkedHashMap<>();
        Map<BlockPosition, BlockData> body = new LinkedHashMap<>();
        crater.parts().forEach((pos, part) -> {
            BlockData old = world.getBlockData(pos.blockX(), pos.blockY(), pos.blockZ());
            BlockData now = dress(part);
            if (part == Crater.Part.SHELL || part == Crater.Part.HEART) {
                core.add(pos);
                body.put(Position.block(pos.blockX() - crater.core().blockX(), pos.blockY() - crater.core().blockY(),
                        pos.blockZ() - crater.core().blockZ()), now);
            } else if (old.equals(now)) return;
            before.put(pos, old);
            after.put(pos, now);
        });
        Map<BlockPosition, String> states = new LinkedHashMap<>();
        before.forEach((pos, data) -> states.put(pos, data.getAsString()));
        Snapshot snapshot = new Snapshot(world.getUID(), states);
        saved = new CompletableFuture<>();
        Bukkit.getAsyncScheduler().runNow(plugin, t -> {
            try {
                snapshot.write(file);
                saved.complete(null);
            } catch (IOException e) {
                saved.completeExceptionally(e);
            }
        });
        fall = new Fall(new Location(world, ground.blockX() + 0.5, crater.core().blockY() + 0.5, ground.blockZ() + 0.5), body, random);
        left = Fall.TICKS;
        phase = Phase.FALLING;
    }

    private BlockData dress(Crater.Part part) {
        return switch (part) {
            case AIR -> Material.AIR.createBlockData();
            case FLOOR -> Settings.pick(FLOOR, random).createBlockData();
            case WALL -> Settings.pick(WALL, random).createBlockData();
            case RIM -> Settings.pick(RIM, random).createBlockData();
            case SHELL, HEART -> Settings.pick(CRUST, random).createBlockData();
            case GLOW -> Material.LIGHT.createBlockData(d -> ((Light) d).setLevel(12));
        };
    }

    private void hit() {
        if (!saved.isDone() || saved.isCompletedExceptionally()) {
            plugin.getLogger().severe("Could not save the ground to " + file + ", no crater was dug");
            fall.remove();
            broadcast("burned-up");
            finish();
            return;
        }
        List<BlockData> debris = new ArrayList<>(before.values().stream().filter(d -> d.getMaterial().isOccluding()).toList());
        Collections.shuffle(debris, random);
        blast = new Blast(centre, settings.radius(), debris.subList(0, Math.min(34, debris.size())), settings.damage(), random);
        queue = new ArrayList<>(after.entrySet());
        queue.sort(Comparator.comparingDouble(e -> flatDistance(e.getKey())));
        done = 0;
        left = Math.max(settings.coolsIn() * 20, CARVE_TICKS + 1);
        clock = left;
        phase = Phase.HOT;
        carve();
        fall.remove();
        broadcast("impact", Messages.time(left / 20));
    }

    private double flatDistance(BlockPosition p) {
        return Math.hypot(p.blockX() - ground.blockX(), p.blockZ() - ground.blockZ());
    }

    private void carve() {
        int until = Math.min(queue.size(), (int) Math.ceil(queue.size() * (clock - left + 1.0) / CARVE_TICKS));
        for (; done < until; done++) put(queue.get(done).getKey(), queue.get(done).getValue());
    }

    private void put(BlockPosition p, BlockData data) {
        world.getBlockAt(p.blockX(), p.blockY(), p.blockZ()).setBlockData(data, false);
    }

    /** Magma turns to stone a few blocks at a time, then the ores show through. */
    private void cool() {
        if (left % 2 == 0) smoke(left > clock / 2 ? 2 : 1);
        if (left % 10 == 0 && left < clock * 0.7) {
            for (BlockPosition p : core) {
                if (random.nextInt(8) > 0) continue;
                Block b = world.getBlockAt(p.blockX(), p.blockY(), p.blockZ());
                if (b.getType() != Material.MAGMA_BLOCK) continue;
                b.setType(Material.BLACKSTONE, false);
                Location at = b.getLocation().add(0.5, 1, 0.5);
                world.spawnParticle(Particle.CLOUD, at, 4, 0.3, 0.2, 0.3, 0.02);
                world.playSound(at, Sound.BLOCK_FIRE_EXTINGUISH, SoundCategory.BLOCKS, 0.4f, 0.8f);
            }
        }
    }

    private void open() {
        for (BlockPosition p : core) {
            boolean heart = p.equals(crater.core());
            if (!heart && random.nextInt(100) < 40) {
                put(p, Material.BLACKSTONE.createBlockData());
                continue;
            }
            put(p, (heart ? settings.heart() : Settings.pick(settings.core(), random)).createBlockData());
            ores.add(p);
            world.spawnParticle(Particle.BLOCK, p.blockX() + 0.5, p.blockY() + 0.5, p.blockZ() + 0.5, 8, 0.4, 0.4, 0.4, 0,
                    Material.BLACKSTONE.createBlockData());
        }
        world.playSound(centre, Sound.BLOCK_DEEPSLATE_BREAK, SoundCategory.BLOCKS, 3, 0.5f);
        world.playSound(centre, Sound.BLOCK_BEACON_ACTIVATE, SoundCategory.BLOCKS, 3, 0.7f);
        left = settings.healsAfter() * 20;
        clock = left;
        phase = Phase.OPEN;
        broadcast("open");
    }

    private void smoke(int amount) {
        for (int i = 0; i < amount; i++)
            world.spawnParticle(Particle.CAMPFIRE_SIGNAL_SMOKE, crater.core().blockX() + 0.5 + random.nextGaussian(),
                    crater.core().blockY() + 2.2, crater.core().blockZ() + 0.5 + random.nextGaussian(), 0, 0, 0.09, 0, 1, null, true);
    }

    /** Called when a player breaks a block of the core. Returns false if the block must stay. */
    boolean mined(Player player, Block block) {
        BlockPosition p = Position.block(block.getX(), block.getY(), block.getZ());
        if (phase != Phase.OPEN || !core.remove(p)) return false;
        ores.remove(p);
        if (p.equals(crater.core())) {
            broadcast("heart", Messages.arg("player", player.getName()));
            world.playSound(centre, Sound.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.PLAYERS, 1.5f, 1);
            Bukkit.getGlobalRegionScheduler().execute(plugin, () -> {
                for (String command : settings.heartCommands())
                    Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command.replace("<player>", player.getName()));
            });
        }
        if (ores.isEmpty()) left = Math.min(left, 200);
        return true;
    }

    boolean isOre(Block block) {
        return ores.contains(Position.block(block.getX(), block.getY(), block.getZ()));
    }

    void heal() {
        if (phase == Phase.WARNING) {
            broadcast("burned-up");
            finish();
        }
        if (phase != Phase.OPEN && phase != Phase.HOT) return;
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
        if (done % 4 == 0 || done == queue.size()) liftOut();
        if (done < queue.size()) return;
        delete();
        broadcast("healed");
        finish();
    }

    /** Puts anyone caught in the returning ground back on top of it. */
    private void liftOut() {
        int r = Crater.reach(settings.radius());
        BoundingBox pit = BoundingBox.of(centre, r, r, r);
        for (var e : world.getNearbyEntities(pit, e -> e instanceof LivingEntity)) {
            Location at = e.getLocation();
            if (!at.getBlock().isSolid() && !((LivingEntity) e).getEyeLocation().getBlock().isSolid()) continue;
            at.setY(world.getHighestBlockYAt(at, HeightMap.MOTION_BLOCKING) + 1);
            e.teleportAsync(at);
        }
    }

    /** Something went wrong: everything back in one go. */
    private void restoreNow() {
        if (fall != null) fall.remove();
        if (blast != null) blast.remove();
        before.forEach(this::put);
        if (!before.isEmpty()) delete();
        finish();
    }

    private void delete() {
        Bukkit.getAsyncScheduler().runNow(plugin, t -> {
            try {
                Files.deleteIfExists(file);
            } catch (IOException e) {
                plugin.getLogger().warning("Could not delete " + file + ": " + e.getMessage());
            }
        });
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
        if (Bukkit.isOwnedByCurrentRegion(centre)) {
            if (fall != null) fall.remove();
            if (blast != null) blast.remove();
        }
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
        return Math.max(0, (phase == Phase.WARNING || phase == Phase.HOT ? left + 19 : left) / 20);
    }

    /** From 1 to 0 over the current phase. */
    float progress() {
        return switch (phase) {
            case WARNING -> Math.clamp(left / (settings.warning() * 20f), 0, 1);
            case HOT -> Math.clamp((float) left / clock, 0, 1);
            default -> 1;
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
