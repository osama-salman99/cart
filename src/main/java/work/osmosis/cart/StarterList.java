package work.osmosis.cart;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import work.osmosis.cart.domain.Category;
import work.osmosis.cart.domain.CategoryRepository;
import work.osmosis.cart.domain.Item;
import work.osmosis.cart.domain.ItemRepository;
import work.osmosis.cart.domain.Setting;
import work.osmosis.cart.domain.SettingRepository;

/**
 * Fills a brand-new database with the lists Cart started with (starter-list.txt).
 *
 * <p>Runs once in the life of the database: the fact that it ran is remembered, so emptying the
 * lists later does not bring these back.
 */
@Component
public class StarterList implements ApplicationRunner {

    static final String DONE = "starter-list-added";

    /** "Batteries ×2 | AAA": a title, how often it was bought, a note. */
    private static final Pattern LINE = Pattern.compile("^(.+?)(?:\\s+×(\\d+))?(?:\\s+\\|\\s+(.+))?$");

    private final CategoryRepository categories;
    private final ItemRepository items;
    private final SettingRepository settings;

    public StarterList(CategoryRepository categories, ItemRepository items, SettingRepository settings) {
        this.categories = categories;
        this.items = items;
        this.settings = settings;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) throws IOException {
        if (settings.existsById(DONE)) {
            return;
        }
        if (categories.count() == 0) {
            String text;
            try (InputStream in = new ClassPathResource("starter-list.txt").getInputStream()) {
                text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            add(text);
        }
        settings.save(new Setting(DONE, Instant.now().toString()));
    }

    void add(String text) {
        // Bought ones are listed most recent first; each is given a moment a minute before the last.
        Instant now = Instant.now();
        Category list = null;
        int lists = 0, open = 0, bought = 0;
        for (String raw : text.split("\n")) {
            String line = raw.strip();
            if (line.startsWith("## ")) {
                String[] parts = line.substring(3).split("\\|");
                list = categories.save(new Category(parts[0].strip(), parts.length > 1 ? parts[1].strip() : "lime", lists++));
                open = 0;
                continue;
            }
            if (list == null || !(line.startsWith("- ") || line.startsWith("+ "))) {
                continue;
            }
            Matcher m = LINE.matcher(line.substring(2).strip());
            if (!m.matches()) {
                continue;
            }
            boolean done = line.startsWith("+");
            int times = m.group(2) != null ? Integer.parseInt(m.group(2)) : done ? 1 : 0;
            Item item = new Item(list, m.group(1).strip(), done ? 0 : open++);
            item.setNote(m.group(3));
            item.setTimesBought(times);
            if (done) {
                item.setCheckedAt(now.minusSeconds(60L * ++bought));
            }
            items.save(item);
        }
    }
}
