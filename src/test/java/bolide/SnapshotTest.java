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

    @TempDir
    Path dir;

    @Test
    void comesBackIdentical() throws Exception {
        Map<BlockPosition, String> blocks = new LinkedHashMap<>();
        for (int i = 0; i < 900; i++)
            blocks.put(Position.block(i - 450, i % 90 - 60, -i), i % 3 == 0 ? "minecraft:grass_block[snowy=false]" : "minecraft:stone");
        Snapshot s = new Snapshot(UUID.randomUUID(), blocks);
        Path file = dir.resolve("craters/a.dat");
        s.write(file);
        assertEquals(s, Snapshot.read(file));
        assertFalse(Files.exists(dir.resolve("craters/a.dat.part")));
    }
}
