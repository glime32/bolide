package bolide;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.random.RandomGenerator;

/** Everything thrown around by the impact: rocks in the air and the blast along the ground. */
final class Blast {

    private static final int STEP = 3;
    private static final int WAVE = 5;
    private static final double GRAVITY = 0.055;

    private static final class Rock {
        BlockDisplay display;
        Vector3f speed;
        Vector3f axis;
        float spin;
        int drop;
        int age;
        int life;
    }

    private final Location centre;
    private final int radius;
    private final RandomGenerator random;
    private final List<Rock> rocks = new ArrayList<>();
    private int age;

    Blast(Plugin plugin, Location centre, int radius, List<BlockData> debris, double damage, RandomGenerator random) {
        this.centre = centre;
        this.radius = radius;
        this.random = random;
        World w = centre.getWorld();
        w.spawnParticle(Particle.FLASH, centre, 1, 0, 0, 0, 0, Color.fromRGB(0xFFD9A0), true);
        w.spawnParticle(Particle.EXPLOSION_EMITTER, centre, 10, radius * 0.4, 1.5, radius * 0.4, 0, null, true);
        w.spawnParticle(Particle.LAVA, centre, 90, radius * 0.4, 1, radius * 0.4, 0, null, true);
        w.playSound(centre, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.WEATHER, 14, 0.5f);
        w.playSound(centre, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, SoundCategory.WEATHER, 14, 0.6f);
        if (!debris.isEmpty())
            w.spawnParticle(Particle.DUST_PILLAR, centre, 140, radius * 0.35, 0.5, radius * 0.35, 1, debris.getFirst(), true);
        for (int i = 0; i < 70; i++) {
            double a = random.nextDouble(Math.TAU), r = random.nextDouble(radius * 0.7);
            w.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, centre.clone().add(Math.cos(a) * r, 0.5, Math.sin(a) * r), 0,
                    Math.cos(a) * 0.03, random.nextDouble(0.02, 0.15), Math.sin(a) * 0.03, 1, null, true);
        }
        debris.forEach(this::throwRock);
        shake(plugin, damage);
    }

    private void throwRock(BlockData data) {
        Rock r = new Rock();
        double a = random.nextDouble(Math.TAU), out = random.nextDouble(0.16, 0.5);
        r.speed = new Vector3f((float) (Math.cos(a) * out), (float) random.nextDouble(0.7, 1.35), (float) (Math.sin(a) * out));
        r.axis = new Vector3f((float) random.nextGaussian(), (float) random.nextGaussian(), (float) random.nextGaussian()).normalize();
        r.spin = (float) random.nextDouble(0.12, 0.3);
        // lands on the ground of that place, uphill or downhill, plus a little so it sinks into it
        double flat = 2 * r.speed.y / GRAVITY;
        int x = (int) Math.floor(centre.getX() + r.speed.x * flat), z = (int) Math.floor(centre.getZ() + r.speed.z * flat);
        r.drop = within(x, z) ? centre.getBlockY() - 1 - Site.top(centre.getWorld(), x, z) : 0;
        r.life = (int) Math.ceil((r.speed.y + Math.sqrt(Math.max(0, r.speed.y * r.speed.y + 2 * GRAVITY * r.drop))) / GRAVITY) + 2;
        r.display = centre.getWorld().spawn(centre, BlockDisplay.class, d -> {
            d.setPersistent(false);
            // a display never takes the grass colour of its biome, bare earth looks right everywhere
            d.setBlock(data.getMaterial() == Material.GRASS_BLOCK ? Material.DIRT.createBlockData() : data);
            d.setBrightness(new Display.Brightness(0, 15));
            d.setViewRange(6);
        });
        turn(r, 0, 0);
        rocks.add(r);
    }

    private void turn(Rock r, int t, int ticks) {
        Quaternionf q = new Quaternionf().rotateAxis(t * r.spin, r.axis);
        Vector3f p = new Vector3f(r.speed.x * t, (float) (r.speed.y * t - GRAVITY * t * t / 2), r.speed.z * t);
        r.display.setInterpolationDelay(0);
        r.display.setInterpolationDuration(ticks);
        r.display.setTransformation(new Transformation(q.transform(new Vector3f(-0.5f)).add(p), q, new Vector3f(1), new Quaternionf()));
    }

    private void shake(Plugin plugin, double damage) {
        World w = centre.getWorld();
        // on Folia, players nearby may belong to another region
        for (Player p : Bukkit.getOnlinePlayers()) p.getScheduler().run(plugin, t -> {
            if (!p.getWorld().equals(w) || p.getLocation().distance(centre) > radius + 30) return;
            p.sendHurtAnimation(p.getYaw());
            push(p, damage);
        }, null);
        int reach = Crater.reach(radius);
        for (Entity e : w.getNearbyEntities(centre, reach, reach, reach, e -> e instanceof LivingEntity && !(e instanceof Player)))
            push((LivingEntity) e, damage);
    }

    private void push(LivingEntity e, double damage) {
        Vector away = e.getLocation().toVector().subtract(centre.toVector());
        double distance = away.length();
        if (distance > radius + 5) return;
        away.setY(0);
        if (away.lengthSquared() < 0.01) away.setX(1);
        double force = 1 - distance / (radius + 6);
        e.setVelocity(away.normalize().multiply(0.8 + force).setY(0.5 + force * 0.6));
        if (damage > 0) e.damage(damage * force);
    }

    /** One tick. Returns true when nothing is moving any more. */
    boolean tick() {
        if (age < WAVE) wave(age);
        for (Iterator<Rock> it = rocks.iterator(); it.hasNext(); ) {
            Rock r = it.next();
            if (r.age % STEP == 0) turn(r, r.age + STEP, STEP);
            if (++r.age > r.life) {
                Location end = centre.clone().add(r.speed.x * r.life, 0.5 - r.drop, r.speed.z * r.life);
                end.getWorld().spawnParticle(Particle.BLOCK, end, 14, 0.4, 0.2, 0.4, 0, r.display.getBlock());
                r.display.remove();
                it.remove();
            }
        }
        age++;
        return age > WAVE && rocks.isEmpty();
    }

    /** The blast running along the ground, on a wider ring every tick. */
    private void wave(int step) {
        World w = centre.getWorld();
        double r = radius * 0.7 + 2 * step;
        int count = (int) (r * 1.8);
        for (int i = 0; i < count; i++) {
            double a = Math.TAU * (i + random.nextDouble()) / count;
            int x = centre.getBlockX() + (int) Math.round(Math.cos(a) * r), z = centre.getBlockZ() + (int) Math.round(Math.sin(a) * r);
            if (!within(x, z)) continue;
            int y = Site.top(w, x, z);
            if (Math.abs(y - centre.getBlockY()) > 6) continue;
            // the game reads the first speed as how much smaller to draw the puff. Lower, the ground would cut it in half
            double smaller = 0.5 + step * 0.13;
            w.spawnParticle(Particle.EXPLOSION, x + 0.5, y + 2.6 - smaller * 0.75, z + 0.5, 0, smaller, 0, 0, 1, null, true);
            if (i % 2 == 0) w.spawnParticle(Particle.DUST_PILLAR, x + 0.5, y + 1, z + 0.5, 8, 0.4, 0, 0.4, 0, w.getBlockData(x, y, z), true);
        }
    }

    /** True if this thread may look at that column. */
    private boolean within(int x, int z) {
        World w = centre.getWorld();
        return Bukkit.isOwnedByCurrentRegion(w, x >> 4, z >> 4) && w.isChunkLoaded(x >> 4, z >> 4);
    }

    void remove() {
        rocks.forEach(r -> r.display.remove());
        rocks.clear();
    }
}
