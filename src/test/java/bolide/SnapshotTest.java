package bolide;

import io.papermc.paper.math.BlockPosition;
import io.papermc.paper.math.Position;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class SnapshotTest {

    private static final String GRASS = "minecraft:grass_block[snowy=false]";

    @TempDir
    Path dir;

    @Test
    void comesBackIdentical() throws Exception {
        Map<BlockPosition, Snapshot.Change> blocks = new LinkedHashMap<>();
        for (int i = 0; i < 900; i++)
            blocks.put(Position.block(i - 450, i % 90 - 60, -i),
                    new Snapshot.Change(i % 3 == 0 ? GRASS : "minecraft:stone", i % 7 == 0 ? "" : "minecraft:air"));
        Snapshot s = new Snapshot(UUID.randomUUID(), blocks);
        Path file = dir.resolve("craters/a.dat");
        s.write(file);
        assertEquals(s, Snapshot.read(file));
        assertFalse(Files.exists(dir.resolve("craters/a.dat.part")));
    }

    @Test
    void putsBackOnlyWhatTheCraterLeft() {
        var dug = new Snapshot.Change(GRASS, "minecraft:air");
        assertTrue(dug.stillThere("minecraft:air", false));
        assertFalse(dug.stillThere(GRASS, false), "already closed");
        assertFalse(dug.stillThere("minecraft:oak_planks", false), "built by a player since");

        var core = new Snapshot.Change("minecraft:stone", "");
        assertTrue(core.stillThere("minecraft:air", false), "mined");
        assertTrue(core.stillThere("minecraft:diamond_ore", false));
        assertFalse(core.stillThere("minecraft:stone", false), "already closed");
        assertFalse(core.stillThere("minecraft:chest[facing=north,type=single,waterlogged=false]", true));
    }
}
