package bolide;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

class TextsTest {

    private static final Pattern TAG = Pattern.compile("<(time|x|z|player|arrow|distance|left|reason)>");

    private static YamlConfiguration read(String name) {
        var in = TextsTest.class.getResourceAsStream("/" + name);
        return YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
    }

    private static List<String> tags(String text) {
        return TAG.matcher(text).results().map(r -> r.group(1)).sorted().toList();
    }

    @Test
    void bothLanguagesSayTheSameThings() {
        var en = read("lang/en.yml");
        var fr = read("lang/fr.yml");
        assertEquals(en.getKeys(false), fr.getKeys(false));
        for (String key : en.getKeys(false)) assertEquals(tags(en.getString(key)), tags(fr.getString(key)), key);
        for (Site.Refusal r : Site.Refusal.values()) assertTrue(en.contains("reason-" + r.name().toLowerCase()));
    }

    @Test
    void durations() {
        assertEquals(5400, Settings.seconds("90m"));
        assertEquals(45, Settings.seconds("45s"));
        assertEquals(45, Settings.seconds("45"));
        assertEquals(7200, Settings.seconds(" 2H "));
        assertEquals(0, Settings.seconds("false"));
        assertEquals(-1, Settings.seconds("soon"));
        assertEquals("1:05", Messages.clock(65));
        assertEquals("1:30:00", Messages.clock(5400));
    }

    @Test
    void arrowsFollowTheEyes() {
        assertEquals("▲", Bars.arrow(0, 10, 0));
        assertEquals("◀", Bars.arrow(10, 0, 0));
        assertEquals("▶", Bars.arrow(-10, 0, 0));
        assertEquals("▼", Bars.arrow(0, 10, 180));
        assertEquals("▲", Bars.arrow(10, 0, -90));
        assertEquals("▲", Bars.arrow(10, 0, 270));
    }
}
