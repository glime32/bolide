package bolide;

import io.papermc.paper.math.BlockPosition;
import io.papermc.paper.math.Position;
import org.bukkit.Bukkit;
import org.bukkit.ExplosionResult;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;

/** Looks for open, natural, unprotected ground. */
final class Site {

    enum Refusal { WATER, BUILD, SLOPE, SHALLOW, PROTECTED, UNLOADED }

    /** @param refused how often each reason came up before this result, for near() */
    record Result(BlockPosition ground, Refusal refusal, Map<Refusal, Integer> refused) {
        Result(BlockPosition ground, Refusal refusal) {
            this(ground, refusal, Map.of());
        }
    }

    /** Blocks between the middle of the crater and the highest or lowest ground around it. */
    static final int MAX_SLOPE = 5;
    private static final int TRIES = 40;

    /** Ground that can be thrown out and left around the crater as it is. */
    private static final Set<Material> EARTH = EnumSet.of(Material.GRAVEL, Material.CLAY, Material.SANDSTONE,
            Material.RED_SANDSTONE, Material.SNOW_BLOCK, Material.CALCITE, Material.END_STONE, Material.SOUL_SAND,
            Material.SOUL_SOIL, Material.DRIPSTONE_BLOCK, Material.PACKED_ICE);
    private static final Set<Material> NATURAL = EnumSet.of(Material.POWDER_SNOW, Material.MAGMA_BLOCK, Material.ICE,
            Material.CRIMSON_NYLIUM, Material.WARPED_NYLIUM, Material.RAW_IRON_BLOCK, Material.RAW_COPPER_BLOCK, Material.CAVE_AIR);
    /** Grass, flowers, snow layers: things a bolide can go through. */
    private static final Set<Material> CLEAR = EnumSet.noneOf(Material.class);

    static {
        for (Tag<Material> tag : List.of(Tag.SAND, Tag.TERRACOTTA, Tag.BASE_STONE_OVERWORLD, Tag.BASE_STONE_NETHER, Tag.MUD))
            EARTH.addAll(tag.getValues());
        // what is hidden inside could not be put back
        EARTH.removeAll(Set.of(Material.SUSPICIOUS_SAND, Material.SUSPICIOUS_GRAVEL));
        NATURAL.addAll(EARTH);
        for (Tag<Material> tag : List.of(Tag.DIRT, Tag.GRASS_BLOCKS, Tag.COAL_ORES, Tag.COPPER_ORES, Tag.IRON_ORES, Tag.GOLD_ORES,
                Tag.REDSTONE_ORES, Tag.LAPIS_ORES, Tag.EMERALD_ORES, Tag.DIAMOND_ORES)) NATURAL.addAll(tag.getValues());
        CLEAR.addAll(Tag.REPLACEABLE.getValues());
        CLEAR.addAll(Tag.FLOWERS.getValues());
        CLEAR.removeAll(Set.of(Material.WATER, Material.LAVA));
    }

    /** Tries random spots between min and max blocks away. Never generates new chunks. */
    static CompletableFuture<Result> near(Plugin plugin, Location from, int min, int max, int radius) {
        CompletableFuture<Result> found = new CompletableFuture<>();
        attempt(plugin, from, min, max, radius, TRIES, new EnumMap<>(Refusal.class), found);
        return found;
    }

    private static void attempt(Plugin plugin, Location from, int min, int max, int radius, int left, Map<Refusal, Integer> refused,
                                CompletableFuture<Result> found) {
        if (left == 0) {
            Refusal usual = Collections.max(refused.entrySet(), Map.Entry.comparingByValue()).getKey();
            found.complete(new Result(null, usual, refused));
            return;
        }
        var random = ThreadLocalRandom.current();
        double angle = random.nextDouble(Math.TAU), distance = random.nextDouble(min, max);
        int x = from.getBlockX() + (int) (Math.cos(angle) * distance), z = from.getBlockZ() + (int) (Math.sin(angle) * distance);
        at(plugin, from.getWorld(), x, z, radius).whenComplete((r, e) -> {
            if (e != null) found.completeExceptionally(e);
            else if (r.refusal() == null) found.complete(new Result(r.ground(), null, refused));
            else {
                refused.merge(r.refusal(), 1, Integer::sum);
                attempt(plugin, from, min, max, radius, left - 1, refused, found);
            }
        });
    }

    static CompletableFuture<Result> at(Plugin plugin, World world, int x, int z, int radius) {
        CompletableFuture<Result> checked = new CompletableFuture<>();
        if (!world.getWorldBorder().isInside(new Location(world, x, 0, z))) {
            checked.complete(new Result(null, Refusal.UNLOADED));
            return checked;
        }
        int reach = Crater.reach(radius);
        List<CompletableFuture<?>> chunks = new ArrayList<>();
        for (int cx = x - reach >> 4; cx <= x + reach >> 4; cx++)
            for (int cz = z - reach >> 4; cz <= z + reach >> 4; cz++)
                chunks.add(world.getChunkAtAsync(cx, cz, false).thenApply(c -> {
                    if (c == null) throw new IllegalStateException("not generated");
                    return c;
                }));
        CompletableFuture.allOf(chunks.toArray(CompletableFuture[]::new)).whenComplete((v, missing) -> {
            if (missing != null) checked.complete(new Result(null, Refusal.UNLOADED));
            else Bukkit.getRegionScheduler().execute(plugin, world, x >> 4, z >> 4, () -> {
                try {
                    Result r = check(world, x, z, radius);
                    checked.complete(r.refusal() != null || allowed(world, r.ground(), radius) ? r : new Result(null, Refusal.PROTECTED));
                } catch (RuntimeException e) {
                    checked.completeExceptionally(e);
                }
            });
        });
        return checked;
    }

    /** Runs on the thread that owns the chunk. */
    static Result check(World world, int x, int z, int radius) {
        int reach = Crater.reach(radius), depth = Crater.depth(radius);
        if (!Bukkit.isOwnedByCurrentRegion(world, x - reach >> 4, z - reach >> 4, x + reach >> 4, z + reach >> 4))
            return new Result(null, Refusal.UNLOADED);
        int centre = top(world, x, z);
        if (centre - depth - MAX_SLOPE <= world.getMinHeight() || centre + MAX_SLOPE + radius >= world.getMaxHeight())
            return new Result(null, Refusal.SHALLOW);
        for (int dx = -reach; dx <= reach; dx++) {
            for (int dz = -reach; dz <= reach; dz++) {
                if (dx * dx + dz * dz > reach * reach) continue;
                int top = top(world, x + dx, z + dz);
                if (world.getBlockAt(x + dx, top + 1, z + dz).isLiquid()) return new Result(null, Refusal.WATER);
                if (Math.abs(top - centre) > MAX_SLOPE) return new Result(null, Refusal.SLOPE);
                for (int y = Math.min(top, centre - depth) - 2; y <= Math.max(top, centre) + radius; y++) {
                    Block b = world.getBlockAt(x + dx, y, z + dz);
                    if (b.isLiquid()) return new Result(null, Refusal.WATER);
                    if (y > top ? !clear(b.getType()) : !natural(b.getType())) return new Result(null, Refusal.BUILD);
                }
            }
        }
        return new Result(Position.block(x, centre, z), null);
    }

    /** Asks the claim plugins: they protect their land by editing or cancelling this event. */
    private static boolean allowed(World world, BlockPosition ground, int radius) {
        int reach = Crater.reach(radius);
        List<Block> surface = new ArrayList<>();
        for (int dx = -reach; dx <= reach; dx++)
            for (int dz = -reach; dz <= reach; dz++)
                if (dx * dx + dz * dz <= reach * reach)
                    surface.add(world.getBlockAt(ground.blockX() + dx, top(world, ground.blockX() + dx, ground.blockZ() + dz), ground.blockZ() + dz));
        int blocks = surface.size();
        Block middle = world.getBlockAt(ground.blockX(), ground.blockY(), ground.blockZ());
        var event = new BlockExplodeEvent(middle, middle.getState(), surface, 0, ExplosionResult.DESTROY);
        return event.callEvent() && event.blockList().size() == blocks;
    }

    /** Highest block of the column that is not grass, a flower or a snow layer. */
    static int top(World world, int x, int z) {
        int y = world.getHighestBlockYAt(x, z, HeightMap.WORLD_SURFACE);
        while (y > world.getMinHeight() && clear(world.getType(x, y, z))) y--;
        return y;
    }

    /** What comes out of the ground in this column: earth under grass, sandstone in a desert, stone on a mountain. */
    static Material dugUp(World world, int x, int y, int z) {
        Material under = world.getType(x, Math.min(y, top(world, x, z)) - 2, z);
        return EARTH.contains(under) ? under : Material.COARSE_DIRT;
    }

    private static boolean clear(Material m) {
        return m.isAir() || CLEAR.contains(m);
    }

    private static boolean natural(Material m) {
        return m.isAir() || NATURAL.contains(m);
    }
}
