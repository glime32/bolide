package bolide;

import io.papermc.paper.math.BlockPosition;
import io.papermc.paper.math.Position;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** The ground as it was, kept on disk until the crater is closed. */
record Snapshot(UUID world, Map<BlockPosition, String> blocks) {

    void write(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        Path part = file.resolveSibling(file.getFileName() + ".part");
        List<String> palette = blocks.values().stream().distinct().toList();
        try (var out = new DataOutputStream(new GZIPOutputStream(Files.newOutputStream(part)))) {
            out.writeLong(world.getMostSignificantBits());
            out.writeLong(world.getLeastSignificantBits());
            out.writeInt(palette.size());
            for (String state : palette) out.writeUTF(state);
            out.writeInt(blocks.size());
            for (var e : blocks.entrySet()) {
                out.writeInt(e.getKey().blockX());
                out.writeInt(e.getKey().blockY());
                out.writeInt(e.getKey().blockZ());
                out.writeInt(palette.indexOf(e.getValue()));
            }
        }
        Files.move(part, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    static Snapshot read(Path file) throws IOException {
        try (var in = new DataInputStream(new GZIPInputStream(Files.newInputStream(file)))) {
            UUID world = new UUID(in.readLong(), in.readLong());
            List<String> palette = new ArrayList<>();
            for (int n = in.readInt(); n > 0; n--) palette.add(in.readUTF());
            Map<BlockPosition, String> blocks = new LinkedHashMap<>();
            for (int n = in.readInt(); n > 0; n--)
                blocks.put(Position.block(in.readInt(), in.readInt(), in.readInt()), palette.get(in.readInt()));
            return new Snapshot(world, blocks);
        }
    }
}
