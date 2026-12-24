package bolide;

import io.papermc.paper.math.BlockPosition;
import org.bukkit.Bukkit;
import org.bukkit.ExplosionResult;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.event.EventException;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.plugin.RegisteredListener;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.logging.Level;

/** Asks the protection plugins of the server whether a crater may open here. */
final class Claims {

    private static final String WORLD_GUARD = "WorldGuard", GRIEF_PREVENTION = "GriefPrevention";

    private Claims() {
    }

    /** Runs on the thread that owns the ground. One protected block is enough to say no. */
    static boolean allow(World world, BlockPosition ground, int radius) {
        int reach = Crater.reach(radius), bottom = ground.blockY() - Crater.depth(radius) - 3;
        List<Block> surface = new ArrayList<>();
        for (int dx = -reach; dx <= reach; dx++)
            for (int dz = -reach; dz <= reach; dz++) {
                int x = ground.blockX() + dx, z = ground.blockZ() + dz;
                if (dx * dx + dz * dz <= reach * reach) surface.add(world.getBlockAt(x, Site.top(world, x, z), z));
            }
        if (isOn(WORLD_GUARD)) {
            WorldGuardRegions regions = new WorldGuardRegions();
            for (Block b : surface)
                if (!regions.anyoneMayBuild(b.getLocation()) || !regions.anyoneMayBuild(new Location(world, b.getX(), bottom, b.getZ()))) return false;
        }
        if (isOn(GRIEF_PREVENTION))
            for (Block b : surface) if (GriefPreventionClaims.cover(b.getLocation())) return false;
        return survivesExplosion(world.getBlockAt(ground.blockX(), ground.blockY(), ground.blockZ()), surface);
    }

    /**
     * The other plugins protect their land by editing or cancelling explosions. The two above have just been asked, and
     * their explosion settings mean something else: GriefPrevention spares the surface everywhere, claimed or not.
     */
    private static boolean survivesExplosion(Block middle, List<Block> surface) {
        var event = new BlockExplodeEvent(middle, middle.getState(), new ArrayList<>(surface), 0, ExplosionResult.DESTROY);
        for (RegisteredListener l : event.getHandlers().getRegisteredListeners()) {
            // at this priority a plugin only takes note, and there is no explosion to write down
            if (l.getPriority() == EventPriority.MONITOR) continue;
            if (!l.getPlugin().isEnabled() || Set.of(WORLD_GUARD, GRIEF_PREVENTION).contains(l.getPlugin().getName())) continue;
            try {
                l.callEvent(event);
            } catch (EventException e) {
                l.getPlugin().getLogger().log(Level.SEVERE, "Could not answer Bolide, no crater here", e);
                return false;
            }
        }
        return !event.isCancelled() && event.blockList().size() == surface.size();
    }

    private static boolean isOn(String plugin) {
        return Bukkit.getPluginManager().isPluginEnabled(plugin);
    }
}
