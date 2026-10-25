package work.osmosis.cart.domain;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * The colours a list can take, in the order new lists get them. This is the only place they are
 * written down: the page draws them from {@code /palette.css} and offers them from {@code /api/cart}.
 * Nothing close to Cart's own blue or sea green is one of them, so no list looks like the app itself.
 */
public enum ListColour {
    LIME("#A8E02A", "#A8E02A", "#4C7A06"),
    ROSE("#FF6FA8", "#FF6FA8", "#B8306A"),
    AMBER("#FFB43A", "#FFB43A", "#9A5F00"),
    VIOLET("#A07CFF", "#A07CFF", "#5B3BC4"),
    SUN("#F5D547", "#F5D547", "#806400"),
    RED("#FF5C5C", "#FF5C5C", "#B42323"),
    TAN("#B5835A", "#C99A6B", "#7F5530"),
    SLATE("#A3A3A3", "#A3A3A3", "#555555");

    /** The colour itself; as text on the night; as text on the light morning. */
    public final String colour, ink, lightInk;

    ListColour(String colour, String ink, String lightInk) {
        this.colour = colour;
        this.ink = ink;
        this.lightInk = lightInk;
    }

    /** The name the database and the page use: "lime", "rose"… */
    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static final List<String> KEYS = Arrays.stream(values()).map(ListColour::key).toList();

    /** One class per colour, {@code .c-lime} and so on, giving --c and --c-ink. */
    public static String css() {
        StringBuilder dark = new StringBuilder(), light = new StringBuilder();
        for (ListColour c : values()) {
            dark.append(".c-").append(c.key()).append(" { --c: ").append(c.colour).append("; --c-ink: ").append(c.ink).append("; }\n");
            light.append("    .c-").append(c.key()).append(" { --c-ink: ").append(c.lightInk).append("; }\n");
        }
        return "/* Each list has a colour of its own: its tab, its cards' glow and its ticks. */\n"
                + dark + "@media (prefers-color-scheme: light) {\n" + light + "}\n";
    }
}
