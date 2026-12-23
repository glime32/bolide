package bolide;

import io.papermc.paper.math.BlockPosition;
import io.papermc.paper.math.Position;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntBinaryOperator;
import java.util.random.RandomGenerator;

/** The shape of a crater, worked out in full before a single block is touched. */
record Crater(BlockPosition ground, BlockPosition core, int radius, Map<BlockPosition, Part> parts) {

    /** From the middle outwards: BURNT, BAKED, WALL, then the RIM. SHELL and HEART are the bolide. */
    enum Part { AIR, BURNT, BAKED, WALL, RIM, SHELL, HEART, GLOW }

    /** Farthest column that can change, for a given radius. */
    static int reach(int radius) {
        return (int) Math.ceil(radius * 1.12) + 3;
    }

    static int depth(int radius) {
        return Math.round(radius * 0.55f);
    }

    /** @param top height of the highest solid block of a column */
    static Crater dig(BlockPosition ground, int radius, IntBinaryOperator top, RandomGenerator random) {
        Map<BlockPosition, Part> parts = new LinkedHashMap<>();
        double p1 = random.nextDouble(Math.TAU), p2 = random.nextDouble(Math.TAU);
        int reach = reach(radius);
        for (int dx = -reach; dx <= reach; dx++) {
            for (int dz = -reach; dz <= reach; dz++) {
                if (dx * dx + dz * dz > reach * reach) continue;
                int x = ground.blockX() + dx, z = ground.blockZ() + dz;
                int surface = top.applyAsInt(x, z);
                double angle = Math.atan2(dz, dx);
                double edge = radius * (1 + 0.07 * Math.sin(3 * angle + p1) + 0.05 * Math.sin(5 * angle + p2));
                double d = Math.hypot(dx, dz) / edge;
                if (d < 1) {
                    int floor = Math.min(surface, ground.blockY() - (int) Math.round(depth(radius) * (1 - d * d)));
                    // a little noise, so that the colours run into each other instead of changing on a circle
                    double heat = d + random.nextGaussian() * 0.06;
                    parts.put(Position.block(x, floor, z), heat < 0.5 ? Part.BURNT : heat < 0.75 ? Part.BAKED : Part.WALL);
                    for (int y = floor + 1; y <= surface + 2; y++) parts.put(Position.block(x, y, z), Part.AIR);
                } else if (d < 1 + 1.3 / radius) {
                    parts.put(Position.block(x, surface, z), Part.RIM);
                    boolean raised = Math.sin(4 * angle + p2) + 0.5 * Math.sin(9 * angle + p1) > -0.7;
                    parts.put(Position.block(x, surface + 1, z), raised ? Part.RIM : Part.AIR);
                    parts.put(Position.block(x, surface + 2, z), Part.AIR);
                } else if (d < 1 + 2.6 / radius && Math.sin(8 * angle + p1) > random.nextDouble(-0.4, 0.8)) {
                    parts.put(Position.block(x, surface, z), Part.RIM);
                    parts.put(Position.block(x, surface + 1, z), Part.AIR);
                    parts.put(Position.block(x, surface + 2, z), Part.AIR);
                }
            }
        }
        BlockPosition core = ground.offset(0, 1 - depth(radius), 0);
        List<BlockPosition> body = body(radius);
        for (BlockPosition o : body)
            parts.put(core.offset(o.blockX(), o.blockY(), o.blockZ()), Part.SHELL);
        parts.put(core, Part.HEART);
        int above = body.stream().mapToInt(BlockPosition::blockY).max().orElseThrow() + 1;
        parts.put(core.offset(0, above, 0), Part.GLOW);
        return new Crater(ground, core, radius, parts);
    }

    /** Blocks of the bolide itself, around its centre. */
    static List<BlockPosition> body(int radius) {
        double r = 0.9 + radius * 0.2;
        int n = (int) Math.ceil(r);
        List<BlockPosition> body = new ArrayList<>();
        for (int x = -n; x <= n; x++)
            for (int y = -n; y <= n; y++)
                for (int z = -n; z <= n; z++)
                    if (x * x + y * y + z * z < r * r) body.add(Position.block(x, y, z));
        return body;
    }

    /** True for the whole pit and the air above it, not only for the blocks that change. */
    boolean covers(int x, int y, int z) {
        int dx = x - ground.blockX(), dz = z - ground.blockZ(), reach = reach(radius);
        return dx * dx + dz * dz <= reach * reach
                && y >= ground.blockY() - Math.max(depth(radius) + 3, Site.MAX_SLOPE)
                && y <= ground.blockY() + Site.MAX_SLOPE + 3;
    }
}
