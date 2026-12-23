package bolide;

import io.papermc.paper.math.BlockPosition;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;

/**
 * The bolide on its way down. The block displays never leave the impact point, only their
 * translation moves: the client does the smoothing and no entity ever changes region on Folia.
 */
final class Fall {

    static final int TICKS = 80;
    private static final int STEP = 4;
    private static final double HEIGHT = 105, SIDE = 95;

    private record Piece(BlockDisplay display, Vector3f offset) {
    }

    private final Location centre;
    private final double dirX, dirZ;
    private final Vector3f axis;
    private final List<Piece> pieces = new ArrayList<>();
    private int age;

    /** @param body blocks around the centre of the core, as they will look on the ground */
    Fall(Location centre, Map<BlockPosition, BlockData> body, RandomGenerator random) {
        this.centre = centre;
        double angle = random.nextDouble(Math.TAU);
        dirX = Math.cos(angle);
        dirZ = Math.sin(angle);
        axis = new Vector3f((float) dirZ, 0.35f, (float) -dirX).normalize();
        body.forEach((o, data) -> {
            if (hidden(o, body)) return;
            pieces.add(new Piece(centre.getWorld().spawn(centre, BlockDisplay.class, d -> {
                d.setPersistent(false);
                d.setBlock(data);
                d.setBrightness(new Display.Brightness(15, 15));
                d.setViewRange(16);
            }), new Vector3f(o.blockX() - 0.5f, o.blockY() - 0.5f, o.blockZ() - 0.5f)));
        });
        place(0, 0);
    }

    /**
     * The first block state and the first display of a server load a lot of code, a tenth of a second in all.
     * Done at startup, on an entity that never joins the world, it does not fall on the players.
     */
    static void warmUp(Location at) {
        BlockDisplay d = at.getWorld().createEntity(at, BlockDisplay.class);
        d.setBlock(Material.BLACKSTONE.createBlockData());
        d.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(1), new Quaternionf()));
    }

    /** Blocks closed in on all six sides cannot be seen, whichever way the bolide turns. */
    private static boolean hidden(BlockPosition o, Map<BlockPosition, BlockData> body) {
        for (int side = -1; side <= 1; side += 2)
            if (!body.containsKey(o.offset(side, 0, 0)) || !body.containsKey(o.offset(0, side, 0)) || !body.containsKey(o.offset(0, 0, side)))
                return false;
        return true;
    }

    /** Where the bolide is at a given age, from the impact point. */
    private Vector3f position(double t) {
        double left = 1 - Math.pow(Math.clamp(t / TICKS, 0, 1), 1.3);
        return new Vector3f((float) (dirX * SIDE * left), (float) (HEIGHT * left), (float) (dirZ * SIDE * left));
    }

    private void place(int t, int ticks) {
        Vector3f at = position(t);
        Quaternionf turn = new Quaternionf().rotateAxis((TICKS - Math.min(t, TICKS)) * 0.11f, axis);
        for (Piece p : pieces) {
            if (!p.display.isValid()) continue;
            p.display.setInterpolationDelay(0);
            p.display.setInterpolationDuration(ticks);
            p.display.setTransformation(new Transformation(turn.transform(new Vector3f(p.offset)).add(at), turn,
                    new Vector3f(1), new Quaternionf()));
        }
    }

    /** One tick. Returns true once the bolide has touched the ground. */
    boolean tick() {
        if (age % STEP == 0 && age < TICKS) place(age + STEP, STEP);
        // the client starts moving a piece one tick after the server does
        trail(age - 1);
        if (age % 16 == 0 && age < TICKS - 8) {
            Vector3f p = position(age);
            centre.getWorld().playSound(centre.clone().add(p.x, p.y, p.z), Sound.ENTITY_BLAZE_SHOOT, SoundCategory.WEATHER, 12, 0.5f);
        }
        return ++age > TICKS;
    }

    private void trail(double t) {
        World w = centre.getWorld();
        // it covers more than two blocks a tick: three puffs on the way make one trail
        for (int i = 0; i < 3; i++) {
            Vector3f p = position(t - i / 3.0);
            Location at = centre.clone().add(p.x, p.y, p.z);
            w.spawnParticle(Particle.FLAME, at, 16, 0.9, 0.9, 0.9, 0.02, null, true);
            w.spawnParticle(Particle.LARGE_SMOKE, at, 9, 0.8, 0.8, 0.8, 0.01, null, true);
            w.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, at, 4, 0.6, 0.6, 0.6, 0.01, null, true);
            if (i == 0) w.spawnParticle(Particle.LAVA, at, 3, 1, 1, 1, 0, null, true);
        }
    }

    void remove() {
        pieces.forEach(p -> p.display.remove());
        pieces.clear();
    }
}
