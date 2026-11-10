package work.osmosis.cart.web;

import eu.osmosis.auth.core.RequiresPrivilege;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import work.osmosis.cart.domain.Category;
import work.osmosis.cart.domain.CategoryRepository;
import work.osmosis.cart.domain.Item;
import work.osmosis.cart.domain.ItemRepository;
import work.osmosis.cart.domain.ListColour;

/**
 * What the page reads and changes. Every change answers with everything, so the page simply
 * redraws from what the server now holds and two open tabs cannot drift apart for long.
 * Changing anything needs cart:edit; reading the lists needs cart:view.
 */
@RestController
@Transactional
@RequiresPrivilege("cart:edit")
public class ApiController {

    static final int MAX_TITLE = 200, MAX_NOTE = 500, MAX_NAME = 60;

    /** The colours a list can take, in the order new lists get them (see {@link ListColour}). */
    public static final List<String> PALETTE = ListColour.KEYS;
    static final Set<String> COLOURS = Set.copyOf(PALETTE);

    /** Unticked this soon after being ticked, a tick was a slip: it does not count as bought. */
    static final Duration SLIP = Duration.ofMinutes(10);

    private final CategoryRepository categories;
    private final ItemRepository items;
    private final Photos photos;

    public ApiController(CategoryRepository categories, ItemRepository items, Photos photos) {
        this.categories = categories;
        this.items = items;
        this.photos = photos;
    }

    @GetMapping("/api/cart")
    @Transactional(readOnly = true)
    @RequiresPrivilege("cart:view")
    public Map<String, Object> list() {
        items.flush();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("palette", PALETTE);
        out.put("categories", categories.findAllByOrderByPositionAscIdAsc().stream().map(ApiController::view).toList());
        out.put("items", items.findAll().stream()
                .sorted(Comparator.comparingInt(Item::getPosition).thenComparing(Item::getId))
                .map(ApiController::view).toList());
        return out;
    }

    // ── Items ──

    /**
     * Adds {title, categoryId, note?} at the end of its list. If the same thing (ignoring case) is
     * still to buy on another list, that one item goes on this list too. Otherwise the same thing
     * written anywhere before (ticked off) is removed, so buying bread again never leaves two
     * "Bread"s about; how often it was bought, and its note, carry over.
     */
    @PostMapping("/api/items")
    public Map<String, Object> add(@RequestBody Map<String, Object> body) {
        String title = text(body.get("title"), MAX_TITLE, "A name is needed.");
        Category list = category(number(body.get("categoryId")));
        String note = note(body.get("note"));
        Item open = items.findAll().stream().filter(x -> x.getCheckedAt() == null && same(x.getTitle(), title))
                .findFirst().orElse(null);
        if (open != null) {
            if (!open.isOn(list)) {
                open.getAlsoOn().add(list);
            }
            if (note != null) {
                open.setNote(note);
            }
            return list();
        }
        String photo = null;
        int times = 0;
        for (Item older : items.findAll()) {
            if (same(older.getTitle(), title)) {
                times = Math.max(times, older.getTimesBought());
                if (note == null) {
                    note = older.getNote();
                }
                if (photo == null) {
                    photo = older.getPhoto();
                    older.setPhoto(null);
                }
                remove(older);
            }
        }
        items.flush();
        Item item = new Item(list, title, nextPosition(list));
        item.setNote(note);
        item.setPhoto(photo);
        item.setTimesBought(times);
        items.save(item);
        return list();
    }

    /** Changes only the fields sent: title, note, categoryIds (every list it is on), checked (true/false). */
    @PatchMapping("/api/items/{id}")
    public Map<String, Object> change(@PathVariable long id, @RequestBody Map<String, Object> body) {
        Item item = item(id);
        if (body.containsKey("title")) {
            String title = text(body.get("title"), MAX_TITLE, "A name is needed.");
            // Renaming one into another's name is the same as adding it again: the older goes.
            items.findAll().stream().filter(x -> !x.getId().equals(item.getId()) && same(x.getTitle(), title))
                    .forEach(older -> {
                        item.setTimesBought(Math.max(item.getTimesBought(), older.getTimesBought()));
                        if (item.getPhoto() == null) {
                            item.setPhoto(older.getPhoto());
                            older.setPhoto(null);
                        }
                        if (item.getNote() == null) {
                            item.setNote(older.getNote());
                        }
                        remove(older);
                    });
            item.setTitle(title);
        }
        if (body.containsKey("note")) {
            item.setNote(note(body.get("note")));
        }
        if (body.containsKey("categoryIds")) {
            List<Long> ids = ids(Map.of("ids", body.get("categoryIds") == null ? List.of() : body.get("categoryIds")));
            if (ids.isEmpty()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Keep it on at least one list.");
            }
            item.setLists(ids.stream().distinct().map(this::category).toList());
        }
        if (body.containsKey("checked")) {
            check(item, Boolean.TRUE.equals(body.get("checked")));
        }
        return list();
    }

    @DeleteMapping("/api/items/{id}")
    public Map<String, Object> delete(@PathVariable long id) {
        remove(item(id));
        return list();
    }

    /**
     * Puts the items still to buy in the order given ({"ids": [...]}), as left by dragging one on
     * the page. Any not named keep their order after the named ones.
     */
    @PostMapping("/api/items/order")
    public Map<String, Object> order(@RequestBody Map<String, Object> body) {
        List<Long> ids = ids(body);
        List<Item> open = new ArrayList<>(items.findAll().stream().filter(x -> x.getCheckedAt() == null)
                .sorted(Comparator.comparingInt(Item::getPosition).thenComparing(Item::getId)).toList());
        open.sort(Comparator.comparingInt(x -> {
            int at = ids.indexOf(x.getId());
            return at < 0 ? Integer.MAX_VALUE : at;
        }));
        for (int i = 0; i < open.size(); i++) {
            open.get(i).setPosition(i);
        }
        return list();
    }

    // ── Lists ──

    @PostMapping("/api/categories")
    public Map<String, Object> addCategory(@RequestBody Map<String, Object> body) {
        String name = text(body.get("name"), MAX_NAME, "A name is needed.");
        List<Category> all = categories.findAll();
        if (all.stream().anyMatch(c -> same(c.getName(), name))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "There is already a list called " + name + ".");
        }
        String colour = freeColour(all);
        int next = all.stream().mapToInt(Category::getPosition).max().orElse(-1) + 1;
        categories.save(new Category(name, colour, next));
        return list();
    }

    /** The first colour no list has yet, so each new list looks different from the others. */
    public static String freeColour(List<Category> all) {
        return PALETTE.stream().filter(c -> all.stream().noneMatch(x -> c.equals(x.getColour())))
                .findFirst().orElse(PALETTE.get(all.size() % PALETTE.size()));
    }

    /** Changes only the fields sent: name, colour. */
    @PatchMapping("/api/categories/{id}")
    public Map<String, Object> changeCategory(@PathVariable long id, @RequestBody Map<String, Object> body) {
        Category c = category(id);
        if (body.containsKey("name")) {
            String name = text(body.get("name"), MAX_NAME, "A name is needed.");
            if (categories.findAll().stream().anyMatch(x -> !x.getId().equals(c.getId()) && same(x.getName(), name))) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "There is already a list called " + name + ".");
            }
            c.setName(name);
        }
        if (body.containsKey("colour")) {
            if (!(body.get("colour") instanceof String colour) || !COLOURS.contains(colour)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Pick one of the colours shown.");
            }
            c.setColour(colour);
        }
        return list();
    }

    /**
     * Removes a list and everything only on it; what is on other lists too stays on those. The last
     * list cannot go: there must be one to add to.
     */
    @DeleteMapping("/api/categories/{id}")
    public Map<String, Object> deleteCategory(@PathVariable long id) {
        Category c = category(id);
        if (categories.count() <= 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Keep at least one list.");
        }
        for (Item i : items.findAll()) {
            if (!i.isOn(c)) {
                continue;
            }
            List<Category> rest = i.lists().stream().filter(x -> !x.getId().equals(c.getId())).toList();
            if (rest.isEmpty()) {
                remove(i);
            } else {
                i.setLists(rest);
            }
        }
        items.flush();
        categories.delete(c);
        return list();
    }

    @PostMapping("/api/categories/order")
    public Map<String, Object> orderCategories(@RequestBody Map<String, Object> body) {
        List<Long> ids = ids(body);
        List<Category> all = new ArrayList<>(categories.findAllByOrderByPositionAscIdAsc());
        all.sort(Comparator.comparingInt(x -> {
            int at = ids.indexOf(x.getId());
            return at < 0 ? Integer.MAX_VALUE : at;
        }));
        for (int i = 0; i < all.size(); i++) {
            all.get(i).setPosition(i);
        }
        return list();
    }

    /** The token the page needs before it may change anything, as on the fleet's other pages. */
    @GetMapping("/api/csrf")
    @RequiresPrivilege("cart:*")
    public Map<String, String> csrf(CsrfToken token) {
        return Map.of("headerName", token.getHeaderName(), "token", token.getToken());
    }

    // ── Helpers ──

    private void check(Item item, boolean checked) {
        if (checked == (item.getCheckedAt() != null)) {
            return;
        }
        if (checked) {
            item.setCheckedAt(Instant.now());
            item.setTimesBought(item.getTimesBought() + 1);
        } else {
            if (Duration.between(item.getCheckedAt(), Instant.now()).compareTo(SLIP) < 0) {
                item.setTimesBought(Math.max(0, item.getTimesBought() - 1));
            }
            item.setCheckedAt(null);
            item.setPosition(item.lists().stream().mapToInt(this::nextPosition).max().orElse(0));
        }
    }

    private void remove(Item item) {
        photos.delete(item.getPhoto());
        items.delete(item);
    }

    private int nextPosition(Category list) {
        return items.findAll().stream().filter(x -> x.getCheckedAt() == null && x.isOn(list))
                .mapToInt(Item::getPosition).max().orElse(-1) + 1;
    }

    private Item item(long id) {
        return items.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private Category category(long id) {
        return categories.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "That list is gone. Reload the page."));
    }

    static boolean same(String a, String b) {
        return a.strip().toLowerCase(Locale.ROOT).equals(b.strip().toLowerCase(Locale.ROOT));
    }

    private static long number(Object raw) {
        if (raw instanceof Number n) {
            return n.longValue();
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Pick a list.");
    }

    private static List<Long> ids(Map<String, Object> body) {
        return body.get("ids") instanceof List<?> raw
                ? raw.stream().filter(Number.class::isInstance).map(n -> ((Number) n).longValue()).toList()
                : List.of();
    }

    static String text(Object raw, int max, String missing) {
        String t = raw instanceof String s ? s.strip().replaceAll("\\s+", " ") : "";
        if (t.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, missing);
        }
        if (t.length() > max) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Keep it under " + max + " characters.");
        }
        return t;
    }

    static String note(Object raw) {
        String t = raw instanceof String s ? s.strip() : "";
        if (t.length() > MAX_NOTE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Keep the note under " + MAX_NOTE + " characters.");
        }
        return t.isEmpty() ? null : t;
    }

    private static Map<String, Object> view(Category c) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", c.getId());
        out.put("name", c.getName());
        out.put("colour", c.getColour());
        return out;
    }

    private static Map<String, Object> view(Item i) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", i.getId());
        out.put("categoryIds", i.lists().stream().map(Category::getId).toList());
        out.put("title", i.getTitle());
        out.put("note", i.getNote());
        // Changes whenever the photo does, so the page can use it to fetch the new one.
        out.put("photo", i.getPhoto());
        out.put("checkedAt", i.getCheckedAt() == null ? null : i.getCheckedAt().toString());
        out.put("timesBought", i.getTimesBought());
        return out;
    }
}
