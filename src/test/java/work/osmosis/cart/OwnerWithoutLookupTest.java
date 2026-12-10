package work.osmosis.cart;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import eu.osmosis.auth.core.SsoCookie;
import jakarta.servlet.http.Cookie;
import java.io.IOException;
import java.net.ServerSocket;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The owner can never be locked out: with the sign-in service unreachable, the contract's owner cookie still
 * opens everything, and another service's calls (an owner cookie it makes itself, then Cart's own CSRF token)
 * still put things on the list. A guest, holding nothing anyone could confirm, is refused without a loop.
 */
@SpringBootTest(properties = {
        "SSO_SIGNING_KEY=test-signing-key-0123456789",
        "spring.datasource.url=jdbc:h2:mem:${random.uuid};DB_CLOSE_DELAY=-1",
        "management.server.port=0",
        "cart.photos-dir=build/test-photos-owner"
})
@AutoConfigureMockMvc
class OwnerWithoutLookupTest {

    /** The contract's test vectors (key test-signing-key-0123456789, owner owner, exp 4102444800). */
    static final String OWNER_V1 = "b3duZXI6NDEwMjQ0NDgwMDo0N2RlODcxNDA1MmFlN2VmMzgxMWQ1M2YwMWQ1ZmRmMWMyNGE1ZDc0MThjZjBmYmEzYWFjMTMyNjg5NjFjNzNh";
    static final String ALICE_V2 = "YWxpY2U6NDEwMjQ0NDgwMDoyOGY1NWQxMWYwODFlNmIzMGMzM2M1YzUwNDZlMjQ3NmRhNmE2MGQ3MGMyMTY5NjEwNzljYzgwOTU2MTc2NjU1";
    static final String V1_ON_ALICE = "YWxpY2U6NDEwMjQ0NDgwMDo1Zjk1MTU2YTY1YzEzNGZhNTUyMjdiZDk3NzUwMmIxZmM4MjljNTkyNDQ4YjhiNzJkMWM1MGZhMTQ3ODMyMjFm";
    static final String V2_ON_OWNER = "b3duZXI6NDEwMjQ0NDgwMDowNzY0NzgwODRmMjdiM2IzZjE1MmM2YmVmZDM3ZTUwNWE0NWYzMmE5NDdhMGQ2NDFjYjY3Y2ZkMjFhYzhiZDI3";

    @DynamicPropertySource
    static void lookupIsDown(DynamicPropertyRegistry registry) throws IOException {
        int closed;
        try (ServerSocket s = new ServerSocket(0)) {
            closed = s.getLocalPort();
        }
        registry.add("osmosis.auth.lookup-url", () -> "http://127.0.0.1:" + closed + "/api/me");
    }

    @Autowired
    MockMvc mvc;

    private static Cookie cookie(String value) {
        return new Cookie(SsoCookie.NAME, value);
    }

    @Test
    void theOwnersCookieOpensEverythingWhileOsmosisAuthIsDown() throws Exception {
        Cookie owner = cookie(OWNER_V1);
        mvc.perform(get("/").cookie(owner).accept(MediaType.TEXT_HTML)).andExpect(status().isOk());
        for (String path : new String[] {"/api/cart", "/api/csrf", "/palette.css"}) {
            mvc.perform(get(path).cookie(owner)).andExpect(status().isOk());
        }
    }

    /** Exactly what another service sends: its owner cookie, the token from /api/csrf and its session. */
    @Test
    void anotherServiceStillPutsSomethingOnTheList() throws Exception {
        Cookie owner = cookie(OWNER_V1);
        MvcResult token = mvc.perform(get("/api/csrf").cookie(owner)).andExpect(status().isOk()).andReturn();
        MockHttpSession session = (MockHttpSession) token.getRequest().getSession(false);
        String body = token.getResponse().getContentAsString();
        String header = JsonPath.read(body, "$.headerName");
        String value = JsonPath.read(body, "$.token");

        mvc.perform(get("/api/cart").cookie(owner).session(session)).andExpect(status().isOk());
        String made = mvc.perform(post("/api/categories").cookie(owner).session(session).header(header, value)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Errands\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<Number> errands = JsonPath.read(made, "$.categories[?(@.name == 'Errands')].id");
        mvc.perform(post("/api/items").cookie(owner).session(session).header(header, value)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Stamps\",\"categoryId\":" + errands.get(0) + ",\"note\":\"Running low\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.title == 'Stamps' && @.note == 'Running low')]", hasSize(1)));
    }

    @Test
    void aGuestIsRefusedWithoutALoopWhenNothingCanBeConfirmed() throws Exception {
        mvc.perform(get("/").cookie(cookie(ALICE_V2)).accept(MediaType.TEXT_HTML))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Location"))
                .andExpect(content().string(containsString("Ask the owner for access.")));
        mvc.perform(get("/api/cart").cookie(cookie(ALICE_V2)).accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isForbidden())
                .andExpect(content().json("{\"error\":\"no access\"}", JsonCompareMode.STRICT));
    }

    @Test
    void forgedCookiesAreNobody() throws Exception {
        for (String forged : new String[] {V1_ON_ALICE, V2_ON_OWNER}) {
            mvc.perform(get("/api/cart").cookie(cookie(forged)))
                    .andExpect(status().is3xxRedirection())
                    .andExpect(header().string("Location", startsWith("https://auth.example.test/?next=")));
        }
    }
}
