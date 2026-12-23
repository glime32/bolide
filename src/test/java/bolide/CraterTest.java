package bolide;

import io.papermc.paper.math.BlockPosition;
import io.papermc.paper.math.Position;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class CraterTest {

    private static final BlockPosition GROUND = Position.block(-120, 64, 333);

    @ParameterizedTest
    @ValueSource(ints = {5, 6, 7, 8, 9, 10})
    void everythingStaysInsideTheProtectedZone(int radius) {
        for (int seed = 0; seed < 200; seed++) {
            Crater c = Crater.dig(GROUND, radius, (x, z) -> 64 - Site.MAX_SLOPE + Math.floorMod(x + z, 2 * Site.MAX_SLOPE + 1), new Random(seed));
            for (BlockPosition p : c.parts().keySet())
                assertTrue(c.covers(p.blockX(), p.blockY(), p.blockZ()), () -> p + " is outside, radius " + radius);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {5, 7, 10})
    void thePitHasNoHoleInItsFloor(int radius) {
        Crater c = Crater.dig(GROUND, radius, (x, z) -> 64, new Random(4));
        c.parts().forEach((p, part) -> {
            if (part != Crater.Part.AIR || p.blockY() > 64) return;
            BlockPosition below = p.offset(0, -1, 0);
            assertTrue(c.parts().containsKey(below), () -> "nothing under " + p);
        });
    }

    @Test
    void theCoreIsOnePieceAndCanBeReached() {
        for (int radius = 5; radius <= 10; radius++) {
            Crater c = Crater.dig(GROUND, radius, (x, z) -> 64, new Random(1));
            long shell = c.parts().values().stream().filter(p -> p == Crater.Part.SHELL).count();
            assertEquals(Crater.body(radius).size() - 1, shell);
            assertEquals(Crater.Part.HEART, c.parts().get(c.core()));
            Set<BlockPosition> body = new HashSet<>(Crater.body(radius));
            for (BlockPosition p : body) assertTrue(body.contains(Position.block(-p.blockX(), p.blockY(), -p.blockZ())));
            int top = body.stream().mapToInt(BlockPosition::blockY).max().orElseThrow();
            assertEquals(Crater.Part.GLOW, c.parts().get(c.core().offset(0, top + 1, 0)));
        }
    }
}
