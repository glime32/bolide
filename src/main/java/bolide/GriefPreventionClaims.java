package bolide;

import me.ryanhamshire.GriefPrevention.GriefPrevention;
import org.bukkit.Location;

/** Only touched when GriefPrevention is on the server. */
final class GriefPreventionClaims {

    private GriefPreventionClaims() {
    }

    static boolean cover(Location at) {
        return GriefPrevention.instance.dataStore.getClaimAt(at, true, null) != null;
    }
}
