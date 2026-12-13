package work.osmosis.cart;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import eu.osmosis.auth.core.SsoCookie;
import jakarta.persistence.EntityManagerFactory;
import jakarta.servlet.http.Cookie;
import java.util.List;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import work.osmosis.cart.domain.Category;
import work.osmosis.cart.domain.CategoryRepository;
import work.osmosis.cart.domain.Item;
import work.osmosis.cart.domain.ItemRepository;

/**
 * Opening the app reads every list and every item. A full cart holds hundreds of items, and asking the
 * database once per item for the other lists it is on made that read the slowest part of opening the app.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:${random.uuid};DB_CLOSE_DELAY=-1",
        "management.server.port=0",
        "cart.photos-dir=build/test-photos",
        "spring.jpa.properties.hibernate.generate_statistics=true"
})
@AutoConfigureMockMvc
class ListQueriesTest {

    static final FakeAuthServer AUTH = FakeAuthServer.start("test-signing-key");

    @DynamicPropertySource
    static void lookup(DynamicPropertyRegistry registry) {
        registry.add("osmosis.auth.lookup-url", AUTH::url);
    }

    @AfterAll
    static void stop() {
        AUTH.close();
    }

    private static final Cookie SIGNED_IN = new Cookie(SsoCookie.NAME,
            SsoCookie.mint("test-signing-key", "owner", System.currentTimeMillis() / 1000 + 3600));

    @Autowired
    MockMvc mvc;

    @Autowired
    CategoryRepository categories;

    @Autowired
    ItemRepository items;

    @Autowired
    EntityManagerFactory emf;

    @Test
    void readingTheListsTakesAFewQueriesHoweverManyItemsThereAre() throws Exception {
        Category food = categories.save(new Category("Food", "teal", 50));
        Category home = categories.save(new Category("Home", "amber", 51));
        for (int n = 0; n < 60; n++) {
            Item item = new Item(food, "Thing " + n, n);
            if (n % 3 == 0) { item.setLists(List.of(food, home)); }
            items.save(item);
        }

        Statistics stats = emf.unwrap(SessionFactory.class).getStatistics();
        stats.clear();
        mvc.perform(get("/api/cart").cookie(SIGNED_IN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.title == 'Thing 3')].categoryIds[1]").value(home.getId().intValue()));
        assertThat(stats.getPrepareStatementCount())
                .as("queries to read %d items", items.count())
                .isLessThanOrEqualTo(4);
    }
}
