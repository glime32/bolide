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
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** What a crater replaced. Stays on disk until the world itself has been saved with the ground put back. */
record Snapshot(UUID world, Map<BlockPosition, Change> blocks) {

    /** @param after what the crater put there, empty for blocks that change while it is open */
    record Change(String before, String after) {

        /** Tells a block left by the crater from one a player has placed since it closed. */
        boolean stillThere(String current, boolean container) {
            return after.isEmpty() ? !container && !current.equals(before) : current.equals(after);
        }
    }

    void write(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        Path part = file.resolveSibling(file.getFileName() + ".part");
        List<String> palette = blocks.values().stream().flatMap(c -> Stream.of(c.before, c.after)).distinct().toList();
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
                out.writeInt(palette.indexOf(e.getValue().before));
                out.writeInt(palette.indexOf(e.getValue().after));
            }
        }
        Files.move(part, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    static Snapshot read(Path file) throws IOException {
        try (var in = new DataInputStream(new GZIPInputStream(Files.newInputStream(file)))) {
            UUID world = new UUID(in.readLong(), in.readLong());
            List<String> palette = new ArrayList<>();
            for (int n = in.readInt(); n > 0; n--) palette.add(in.readUTF());
            Map<BlockPosition, Change> blocks = new LinkedHashMap<>();
            for (int n = in.readInt(); n > 0; n--)
                blocks.put(Position.block(in.readInt(), in.readInt(), in.readInt()),
                        new Change(palette.get(in.readInt()), palette.get(in.readInt())));
            return new Snapshot(world, blocks);
        }
    }
}
