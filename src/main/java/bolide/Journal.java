package bolide;

import com.google.gson.Gson;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.logging.Logger;

/**
 * What the plugin decided and why, for bug reports: one JSON object per line in journaux/2026-12-23.jsonl.
 * Off unless config.yml says otherwise. Never a player name, an address or a message.
 */
final class Journal {

    private static final long FULL = 5_000_000;

    private final Path folder;
    private final String version;
    private final Logger log;
    private final String session = Long.toString(System.currentTimeMillis() / 1000 % 2_176_782_336L, 36);
    private final Queue<String> waiting = new ConcurrentLinkedQueue<>();
    private volatile boolean on;

    Journal(Path folder, String version, Logger log) {
        this.folder = folder;
        this.version = version;
        this.log = log;
    }

    void on(boolean on) {
        this.on = on;
    }

    /** @param details names and values, one after the other */
    void note(String event, Object... details) {
        if (on) waiting.add(line(null, event, details));
    }

    void error(String event, Throwable e) {
        if (on) waiting.add(line("erreur", event, "type", e.getClass().getSimpleName(), "message", String.valueOf(e.getMessage())));
    }

    private String line(String level, String event, Object... details) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("t", OffsetDateTime.now().truncatedTo(ChronoUnit.MILLIS).toString());
        line.put("a", "bolide");
        line.put("v", version);
        line.put("s", session);
        if (level != null) line.put("n", level);
        line.put("e", event);
        Map<String, Object> d = new LinkedHashMap<>();
        for (int i = 0; i + 1 < details.length; i += 2) d.put((String) details[i], details[i + 1]);
        if (!d.isEmpty()) line.put("d", d);
        return new Gson().toJson(line);
    }

    /** Every five seconds, away from the game threads. */
    synchronized void write() {
        List<String> lines = new ArrayList<>();
        for (String l = waiting.poll(); l != null; l = waiting.poll()) lines.add(l);
        if (lines.isEmpty()) return;
        Path file = folder.resolve(OffsetDateTime.now().toLocalDate() + ".jsonl");
        try {
            Files.createDirectories(folder);
            long size = Files.exists(file) ? Files.size(file) : 0;
            if (size > FULL) return;
            Files.write(file, lines, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            if (Files.size(file) > FULL) Files.write(file, List.of(line("alerte", "journal_plein")), StandardOpenOption.APPEND);
        } catch (IOException e) {
            on = false;
            log.warning("The journal cannot be written, it is now off: " + e.getMessage());
        }
    }
}
