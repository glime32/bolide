package bolide;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.domains.Association;
import com.sk89q.worldguard.protection.association.Associables;
import com.sk89q.worldguard.protection.flags.Flags;
import com.sk89q.worldguard.protection.regions.RegionQuery;
import org.bukkit.Location;

/** Only touched when WorldGuard is on the server. */
final class WorldGuardRegions {

    private final RegionQuery query = WorldGuard.getInstance().getPlatform().getRegionContainer().createQuery();

    /** False as soon as somebody who is not a member could not build there. */
    boolean anyoneMayBuild(Location at) {
        return query.testState(BukkitAdapter.adapt(at), Associables.constant(Association.NON_MEMBER), Flags.BUILD);
    }
}
