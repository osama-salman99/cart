package work.osmosis.cart;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import eu.osmosis.auth.core.SsoCookie;
import jakarta.servlet.http.Cookie;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Who gets in: the owner everywhere, a guest of another app nowhere (the "no access" page, never the
 * login), a cart:view user reads the lists and photos but changes nothing, and the icons stay public.
 * Each test uses its own guest name, because the wall remembers osmosis-auth's answer for 15 seconds.
 */
@SpringBootTest(properties = {
        "SSO_SIGNING_KEY=" + AccessTest.KEY,
        "spring.datasource.url=jdbc:h2:mem:${random.uuid};DB_CLOSE_DELAY=-1",
        "management.server.port=0",
        "cart.photos-dir=build/test-photos-access"
})
@AutoConfigureMockMvc
class AccessTest {

    static final String KEY = "access-test-key";
    static final FakeAuthServer AUTH = FakeAuthServer.start();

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

    static final String[] PUBLIC_FILES = {"/favicon.svg", "/favicon.png", "/apple-touch-icon.png", "/manifest.json",
            "/icon-192.png", "/icon-512.png", "/icon-maskable-512.png", "/startup-light.png", "/startup-dark.png",
            "/app.css", "/brand.css", "/version"};

    static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 1, 2, 3};

    private static Cookie owner() {
        return new Cookie(SsoCookie.NAME, TestCookies.v1(KEY, "owner", TestCookies.inAnHour()));
    }

    private static Cookie guest(String user) {
        return new Cookie(SsoCookie.NAME, TestCookies.v2(KEY, user, TestCookies.inAnHour()));
    }

    private static MockHttpServletRequestBuilder page(String path, Cookie c) {
        return get(path).cookie(c).accept(MediaType.TEXT_HTML, MediaType.ALL);
    }

    private static MockHttpServletRequestBuilder api(MockHttpServletRequestBuilder b, Cookie c) {
        return b.cookie(c).accept(MediaType.APPLICATION_JSON);
    }

    private static MockHttpServletRequestBuilder change(MockHttpServletRequestBuilder b, Cookie c, String body) {
        return b.cookie(c).with(csrf()).accept(MediaType.APPLICATION_JSON)
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static MockHttpServletRequestBuilder photo(long item, Cookie c) {
        return post("/api/items/" + item + "/photo").cookie(c).with(csrf()).accept(MediaType.APPLICATION_JSON)
                .contentType("image/jpeg").content(JPEG);
    }

    private String state() throws Exception {
        return mvc.perform(api(get("/api/cart"), owner())).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    private static long first(String state, String path) {
        return ((Number) JsonPath.read(state, path)).longValue();
    }

    /** Gives the first item a photo (as the owner) and answers the photo's path. */
    private String aPhoto() throws Exception {
        long item = first(state(), "$.items[0].id");
        String s = mvc.perform(photo(item, owner())).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<String> names = JsonPath.read(s, "$.items[?(@.id == " + item + ")].photo");
        return "/photos/" + names.get(0);
    }

    @Test
    void theOwnerGetsEverythingWithoutAskingOsmosisAuth() throws Exception {
        mvc.perform(page("/", owner())).andExpect(status().isOk());
        mvc.perform(page("/index.html", owner())).andExpect(status().isOk())
                .andExpect(content().string(containsString("<title>Cart</title>")));
        for (String path : new String[] {"/api/cart", "/api/csrf", "/palette.css", aPhoto()}) {
            mvc.perform(get(path).cookie(owner())).andExpect(status().isOk());
        }
        long list = first(state(), "$.categories[0].id");
        String added = mvc.perform(change(post("/api/items"), owner(), "{\"title\":\"Owner was here\",\"categoryId\":" + list + "}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<Number> ids = JsonPath.read(added, "$.items[?(@.title == 'Owner was here')].id");
        mvc.perform(change(delete("/api/items/" + ids.get(0)), owner(), "")).andExpect(status().isOk());
        assertThat(state()).doesNotContain("Owner was here");
        assertThat(AUTH.hits("owner")).isZero();
    }

    @Test
    void aGuestOfAnotherAppSeesTheNoAccessPageNeverTheLogin() throws Exception {
        AUTH.grant("notes-guest", "notes:edit");
        String photo = aPhoto();
        long list = first(state(), "$.categories[0].id");
        String html = mvc.perform(page("/", guest("notes-guest")))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Location"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_HTML))
                .andReturn().getResponse().getContentAsString();
        assertThat(html).contains("<h1>Cart</h1>", "Ask the owner for access.",
                "https://auth.example.test/logout?next=", "Sign out");

        for (MockHttpServletRequestBuilder r : new MockHttpServletRequestBuilder[] {
                api(get("/api/cart"), guest("notes-guest")),
                api(get("/api/csrf"), guest("notes-guest")),
                api(get("/palette.css"), guest("notes-guest")),
                api(get(photo), guest("notes-guest")),
                api(get("/osmosis/me"), guest("notes-guest")),
                change(post("/api/items"), guest("notes-guest"), "{\"title\":\"Sneaky\",\"categoryId\":" + list + "}")}) {
            mvc.perform(r)
                    .andExpect(status().isForbidden())
                    .andExpect(header().doesNotExist("Location"))
                    .andExpect(content().json("{\"error\":\"no access\"}", JsonCompareMode.STRICT));
        }
        // Their phone still gets the icons the home-screen app shows.
        mvc.perform(get("/manifest.json").cookie(guest("notes-guest"))).andExpect(status().isOk());
        assertThat(state()).doesNotContain("Sneaky");
    }

    @Test
    void aViewerReadsTheListsAndPhotosButCannotChangeAnything() throws Exception {
        AUTH.grant("viewer", "cart:view", "notes:edit");
        String photo = aPhoto();
        String before = state();
        long item = first(before, "$.items[0].id");
        long list = first(before, "$.categories[0].id");

        mvc.perform(page("/", guest("viewer"))).andExpect(status().isOk());
        for (String path : new String[] {"/api/cart", "/api/csrf", "/palette.css"}) {
            mvc.perform(get(path).cookie(guest("viewer"))).andExpect(status().isOk());
        }
        mvc.perform(get(photo).cookie(guest("viewer"))).andExpect(status().isOk()).andExpect(content().bytes(JPEG));
        mvc.perform(api(get("/osmosis/me"), guest("viewer")))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"user\":\"viewer\",\"owner\":false,\"privileges\":[\"cart:view\"]}",
                        JsonCompareMode.STRICT));

        for (MockHttpServletRequestBuilder r : new MockHttpServletRequestBuilder[] {
                change(post("/api/items"), guest("viewer"), "{\"title\":\"Sneaky\",\"categoryId\":" + list + "}"),
                change(patch("/api/items/" + item), guest("viewer"), "{\"title\":\"Sneaky\"}"),
                change(delete("/api/items/" + item), guest("viewer"), ""),
                change(post("/api/items/order"), guest("viewer"), "{\"ids\":[]}"),
                change(post("/api/categories"), guest("viewer"), "{\"name\":\"Sneaky\"}"),
                change(patch("/api/categories/" + list), guest("viewer"), "{\"name\":\"Sneaky\"}"),
                change(delete("/api/categories/" + list), guest("viewer"), ""),
                change(post("/api/categories/order"), guest("viewer"), "{\"ids\":[]}"),
                photo(item, guest("viewer")),
                change(delete("/api/items/" + item + "/photo"), guest("viewer"), "")}) {
            mvc.perform(r)
                    .andExpect(status().isForbidden())
                    .andExpect(header().doesNotExist("Location"))
                    .andExpect(content().json("{\"error\":\"forbidden\"}", JsonCompareMode.STRICT));
        }
        assertThat(state()).isEqualTo(before);
    }

    @Test
    void anEditorCanChangeTheLists() throws Exception {
        AUTH.grant("editor", "cart:view", "cart:edit");
        String added = mvc.perform(change(post("/api/categories"), guest("editor"), "{\"name\":\"Shared one\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<Number> ids = JsonPath.read(added, "$.categories[?(@.name == 'Shared one')].id");
        mvc.perform(change(delete("/api/categories/" + ids.get(0)), guest("editor"), "")).andExpect(status().isOk());
        assertThat(state()).doesNotContain("Shared one");
    }

    @Test
    void theIconsAnswerAnyoneAndTheRestStillAsksForTheLogin() throws Exception {
        for (String path : PUBLIC_FILES) {
            mvc.perform(get(path)).andExpect(status().isOk());
        }
        for (String path : new String[] {"/", "/index.html", "/api/cart", "/api/csrf", "/palette.css",
                "/photos/00000000-0000-0000-0000-000000000000.jpg", "/osmosis/me", "/nothing-here"}) {
            mvc.perform(get(path))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(header().string("Location", startsWith("https://auth.example.test/?next=")));
        }
    }
}
