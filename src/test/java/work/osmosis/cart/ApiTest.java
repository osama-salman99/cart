package work.osmosis.cart;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import eu.osmosis.auth.core.SsoCookie;
import jakarta.servlet.http.Cookie;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.core.annotation.AnnotationAwareOrderComparator;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import work.osmosis.cart.domain.CategoryRepository;
import work.osmosis.cart.domain.ItemRepository;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:${random.uuid};DB_CLOSE_DELAY=-1",
        "management.server.port=0",
        "cart.photos-dir=build/test-photos"
})
@AutoConfigureMockMvc
class ApiTest {

    static final FakeAuthServer AUTH = FakeAuthServer.start("test-signing-key");

    @DynamicPropertySource
    static void lookup(DynamicPropertyRegistry registry) {
        registry.add("osmosis.auth.lookup-url", AUTH::url);
    }

    @AfterAll
    static void stop() {
        AUTH.close();
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ApplicationContext context;

    /**
     * Every test starts on a brand-new database, exactly as the app finds one on its first start:
     * every table emptied, then the same start-up steps run again (the made-up starter list and the like).
     * This used to restart the whole app after each test instead, which cost ~1.5 s a test.
     */
    @BeforeEach
    void freshDatabase() throws Exception {
        jdbc.execute("SET REFERENTIAL_INTEGRITY FALSE");
        for (String table : jdbc.queryForList("SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES"
                + " WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_TYPE = 'BASE TABLE'", String.class)) {
            jdbc.execute("TRUNCATE TABLE \"" + table + "\" RESTART IDENTITY");
        }
        jdbc.execute("SET REFERENTIAL_INTEGRITY TRUE");
        var startup = new ArrayList<>(context.getBeansOfType(ApplicationRunner.class).values());
        AnnotationAwareOrderComparator.sort(startup);
        for (ApplicationRunner step : startup) {
            step.run(new DefaultApplicationArguments());
        }
    }

    @Autowired
    StarterList starterList;

    @Autowired
    CategoryRepository categories;

    @Autowired
    ItemRepository items;

    private static final Cookie SIGNED_IN = new Cookie(SsoCookie.NAME,
            SsoCookie.mint("test-signing-key", "owner", System.currentTimeMillis() / 1000 + 3600));

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder b, String body) {
        return b.cookie(SIGNED_IN).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private String state() throws Exception {
        return mvc.perform(get("/api/cart").cookie(SIGNED_IN)).andReturn().getResponse().getContentAsString();
    }

    /** The id of the one item with this title (any case); fails if there is not exactly one. */
    private long item(String state, String title) {
        List<Number> ids = JsonPath.read(state, "$.items[?(@.title =~ /(?i)" + title + "/)].id");
        if (ids.size() != 1) {
            throw new AssertionError(ids.size() + " items called " + title);
        }
        return ids.get(0).longValue();
    }

    private long list(String state, String name) {
        List<Number> ids = JsonPath.read(state, "$.categories[?(@.name == '" + name + "')].id");
        return ids.get(0).longValue();
    }

    @Test
    void theListsAreBehindTheLogin() throws Exception {
        mvc.perform(get("/api/cart"))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", startsWith("https://auth.example.test/")));
    }

    @Test
    void aNewDatabaseStartsWithTheStarterLists() throws Exception {
        String s = state();
        org.hamcrest.MatcherAssert.assertThat(JsonPath.read(s, "$.categories[*].name"), contains("Groceries", "Apartment", "Gifts"));
        long groceries = list(s, "Groceries");
        List<String> open = JsonPath.read(s, "$.items[?(@.categoryIds[0] == " + groceries + " && @.checkedAt == null)].title");
        org.hamcrest.MatcherAssert.assertThat(open, contains("Pasta", "Milk", "Rice", "Apples"));
        mvc.perform(get("/api/cart").cookie(SIGNED_IN))
                .andExpect(jsonPath("$.items", hasSize(21)))
                .andExpect(jsonPath("$.items[?(@.title == 'Soap')].timesBought").value(contains(5)))
                .andExpect(jsonPath("$.items[?(@.title == 'Batteries')].note").value(contains("AAA")))
                .andExpect(jsonPath("$.items[?(@.title == 'Apples')].timesBought").value(contains(1)));
    }

    @Test
    void theStarterListsAreNeverAddedTwice() throws Exception {
        items.deleteAll();
        categories.deleteAll();
        starterList.run(null);
        mvc.perform(get("/api/cart").cookie(SIGNED_IN)).andExpect(jsonPath("$.categories", hasSize(0)));
    }

    @Test
    void addingSomethingAgainReplacesTheOlderOneAndKeepsItsHistory() throws Exception {
        String s = state();
        long soap = item(s, "Soap");
        long apartment = list(s, "Apartment");
        mvc.perform(json(patch("/api/items/" + soap), "{\"note\":\"the green one\"}")).andExpect(status().isOk());
        s = mvc.perform(json(post("/api/items"), "{\"title\":\"  soap \",\"categoryId\":" + apartment + "}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        long again = item(s, "soap");
        mvc.perform(get("/api/cart").cookie(SIGNED_IN))
                .andExpect(jsonPath("$.items[?(@.id == " + again + ")].title").value(contains("soap")))
                .andExpect(jsonPath("$.items[?(@.id == " + again + ")].categoryIds").value(contains(List.of((int) apartment))))
                .andExpect(jsonPath("$.items[?(@.id == " + again + ")].checkedAt").value(contains((Object) null)))
                .andExpect(jsonPath("$.items[?(@.id == " + again + ")].timesBought").value(contains(5)))
                .andExpect(jsonPath("$.items[?(@.id == " + again + ")].note").value(contains("the green one")))
                .andExpect(jsonPath("$.items[?(@.id == " + soap + ")]", hasSize(0)));
    }

    @Test
    void tickingCountsAPurchaseAndUntickingSoonAfterTakesItBack() throws Exception {
        String s = state();
        long pasta = item(s, "Pasta");
        mvc.perform(json(patch("/api/items/" + pasta), "{\"checked\":true}"))
                .andExpect(jsonPath("$.items[?(@.id == " + pasta + ")].timesBought").value(contains(1)));
        mvc.perform(json(patch("/api/items/" + pasta), "{\"checked\":false}"))
                .andExpect(jsonPath("$.items[?(@.id == " + pasta + ")].checkedAt").value(contains((Object) null)))
                .andExpect(jsonPath("$.items[?(@.id == " + pasta + ")].timesBought").value(contains(0)));
        // Something bought long ago and put back stays counted, and goes to the end of its list.
        long eggs = item(s, "Eggs");
        mvc.perform(json(patch("/api/items/" + eggs), "{\"checked\":false}"))
                .andExpect(jsonPath("$.items[?(@.id == " + eggs + ")].timesBought").value(contains(3)));
        long groceries = list(s, "Groceries");
        List<String> open = JsonPath.read(state(), "$.items[?(@.categoryIds[0] == " + groceries + " && @.checkedAt == null)].title");
        org.hamcrest.MatcherAssert.assertThat(open.get(open.size() - 1), org.hamcrest.Matchers.is("Eggs"));
    }

    @Test
    void draggingPutsTheListInTheOrderGiven() throws Exception {
        String s = state();
        long a = item(s, "Pasta"), b = item(s, "Milk"), c = item(s, "Rice"), d = item(s, "Apples");
        String after = mvc.perform(json(post("/api/items/order"), "{\"ids\":[" + d + "," + a + "," + c + "," + b + "]}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        long groceries = list(s, "Groceries");
        List<String> open = JsonPath.read(after, "$.items[?(@.categoryIds[0] == " + groceries + " && @.checkedAt == null)].title");
        org.hamcrest.MatcherAssert.assertThat(open, contains("Apples", "Pasta", "Rice", "Milk"));
    }

    @Test
    void aPhotoIsKeptReadBackAndRemoved() throws Exception {
        long pasta = item(state(), "Pasta");
        byte[] jpeg = TestImages.jpeg();
        String s = mvc.perform(post("/api/items/" + pasta + "/photo").cookie(SIGNED_IN).with(csrf())
                        .contentType("image/jpeg").content(jpeg))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<String> names = JsonPath.read(s, "$.items[?(@.id == " + pasta + ")].photo");
        mvc.perform(get("/photos/" + names.get(0)).cookie(SIGNED_IN))
                .andExpect(status().isOk())
                .andExpect(content().contentType("image/jpeg"))
                .andExpect(content().bytes(jpeg));
        mvc.perform(get("/photos/" + names.get(0))).andExpect(status().is3xxRedirection());
        mvc.perform(delete("/api/items/" + pasta + "/photo").cookie(SIGNED_IN).with(csrf()))
                .andExpect(jsonPath("$.items[?(@.id == " + pasta + ")].photo").value(contains((Object) null)));
        mvc.perform(get("/photos/" + names.get(0)).cookie(SIGNED_IN)).andExpect(status().isNotFound());
    }

    @Test
    void theListColoursAreWrittenDownOnlyInListColour() throws Exception {
        String css = mvc.perform(get("/palette.css").cookie(SIGNED_IN)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        for (var c : work.osmosis.cart.domain.ListColour.values()) {
            org.junit.jupiter.api.Assertions.assertTrue(css.contains(".c-" + c.key() + " { --c: " + c.colour), c.key());
            org.junit.jupiter.api.Assertions.assertTrue(css.contains(c.lightInk), c.key());
        }
        mvc.perform(get("/api/cart").cookie(SIGNED_IN))
                .andExpect(jsonPath("$.palette").value(org.hamcrest.Matchers.contains(
                        work.osmosis.cart.domain.ListColour.KEYS.toArray())));
        String pageCss = new String(getClass().getResourceAsStream("/static/app.css").readAllBytes());
        String page = new String(getClass().getResourceAsStream("/static/index.html").readAllBytes());
        org.junit.jupiter.api.Assertions.assertFalse(pageCss.matches("(?s).*\\.c-[a-z]+\\s*\\{\\s*--c.*"), "app.css keeps its own copy");
        org.junit.jupiter.api.Assertions.assertFalse(page.contains("'rose'"), "the page keeps its own copy");
    }

    @Test
    void listsCanBeAddedAndDeletedButNotTheLastOne() throws Exception {
        String s = mvc.perform(json(post("/api/categories"), "{\"name\":\"Clothes\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.categories[3].name").value("Clothes"))
                .andExpect(jsonPath("$.categories[3].colour").value("violet"))
                .andReturn().getResponse().getContentAsString();
        mvc.perform(json(post("/api/categories"), "{\"name\":\"clothes\"}")).andExpect(status().isBadRequest());
        long apartment = list(s, "Apartment");
        mvc.perform(delete("/api/categories/" + apartment).cookie(SIGNED_IN).with(csrf()))
                .andExpect(jsonPath("$.categories", hasSize(3)))
                .andExpect(jsonPath("$.items[?(" + apartment + " in @.categoryIds)]", hasSize(0)));
        for (String name : List.of("Groceries", "Gifts")) {
            mvc.perform(delete("/api/categories/" + list(state(), name)).cookie(SIGNED_IN).with(csrf())).andExpect(status().isOk());
        }
        mvc.perform(delete("/api/categories/" + list(state(), "Clothes")).cookie(SIGNED_IN).with(csrf()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void oneItemCanBeOnSeveralListsAndIsBoughtOnAllOfThem() throws Exception {
        String s = state();
        long groceries = list(s, "Groceries"), gifts = list(s, "Gifts"), apartment = list(s, "Apartment");
        s = mvc.perform(json(post("/api/items"), "{\"title\":\"Candles\",\"categoryId\":" + groceries + "}"))
                .andReturn().getResponse().getContentAsString();
        long candles = item(s, "Candles");
        // Adding it again on another list, while still to buy, puts the same item there too.
        s = mvc.perform(json(post("/api/items"), "{\"title\":\"candles\",\"categoryId\":" + gifts + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.id == " + candles + ")].categoryIds").value(contains(List.of((int) groceries, (int) gifts))))
                .andReturn().getResponse().getContentAsString();
        item(s, "Candles");
        mvc.perform(json(patch("/api/items/" + candles), "{\"categoryIds\":[" + gifts + "," + apartment + "]}"))
                .andExpect(jsonPath("$.items[?(@.id == " + candles + ")].categoryIds").value(contains(List.of((int) gifts, (int) apartment))));
        mvc.perform(json(patch("/api/items/" + candles), "{\"checked\":true}"))
                .andExpect(jsonPath("$.items[?(@.id == " + candles + ")].checkedAt", hasSize(1)))
                .andExpect(jsonPath("$.items[?(@.id == " + candles + " && @.checkedAt == null)]", hasSize(0)));
        mvc.perform(json(patch("/api/items/" + candles), "{\"categoryIds\":[]}")).andExpect(status().isBadRequest());
        // Deleting one of its lists keeps it on the other.
        mvc.perform(delete("/api/categories/" + gifts).cookie(SIGNED_IN).with(csrf()))
                .andExpect(jsonPath("$.items[?(@.id == " + candles + ")].categoryIds").value(contains(List.of((int) apartment))));
    }

    @Test
    void badChangesAreRefused() throws Exception {
        long groceries = list(state(), "Groceries");
        mvc.perform(json(post("/api/items"), "{\"title\":\"   \",\"categoryId\":" + groceries + "}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/items").cookie(SIGNED_IN).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Bread\",\"categoryId\":" + groceries + "}"))
                .andExpect(status().isForbidden());
        mvc.perform(json(patch("/api/items/999999"), "{\"checked\":true}")).andExpect(status().isNotFound());
        mvc.perform(json(post("/api/items"), "{\"title\":\"Bread\",\"categoryId\":999999}")).andExpect(status().isNotFound());
    }
}
