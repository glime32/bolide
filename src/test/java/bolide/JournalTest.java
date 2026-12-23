package bolide;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

class JournalTest {

    @TempDir
    Path folder;

    @Test
    void writesOneObjectPerLine() throws Exception {
        Journal j = new Journal(folder, "1.0.0", Logger.getAnonymousLogger());
        j.on(true);
        j.note("impact", "blocs", 412, "cause", "essai \"cité\"");
        j.error("partie", new IllegalStateException("raté"));
        j.write();
        try (var files = Files.list(folder)) {
            List<String> lines = Files.readAllLines(files.findFirst().orElseThrow());
            assertEquals(2, lines.size());
            JsonObject first = JsonParser.parseString(lines.get(0)).getAsJsonObject();
            OffsetDateTime.parse(first.get("t").getAsString());
            assertEquals("bolide", first.get("a").getAsString());
            assertEquals("impact", first.get("e").getAsString());
            assertEquals(412, first.getAsJsonObject("d").get("blocs").getAsInt());
            assertFalse(first.has("n"));
            assertEquals("erreur", JsonParser.parseString(lines.get(1)).getAsJsonObject().get("n").getAsString());
        }
    }

    @Test
    void writesNothingWhenOff() throws Exception {
        Journal j = new Journal(folder.resolve("journaux"), "1.0.0", Logger.getAnonymousLogger());
        j.note("impact");
        j.write();
        assertFalse(Files.exists(folder.resolve("journaux")));
    }
}
