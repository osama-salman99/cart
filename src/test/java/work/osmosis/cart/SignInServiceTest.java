package work.osmosis.cart;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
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
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Cart holds no signing key: the sign-in service vouches for every cookie. The contract's owner cookie it
 * vouches for opens everything, and Care's calls (the owner's own cookie passed along, then Cart's own CSRF
 * token) still put things on the list. A forged cookie, or one nobody can vouch for while the sign-in
 * service is unavailable, is nobody: the sign-in page, not the "no access" page.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:${random.uuid};DB_CLOSE_DELAY=-1",
        "management.server.port=0",
        "cart.photos-dir=build/test-photos-owner"
})
@AutoConfigureMockMvc
class SignInServiceTest {

    /** The contract's test vectors (key test-signing-key-0123456789, owner owner, exp 4102444800). */
    static final String OWNER_V1 = "b3duZXI6NDEwMjQ0NDgwMDo0N2RlODcxNDA1MmFlN2VmMzgxMWQ1M2YwMWQ1ZmRmMWMyNGE1ZDc0MThjZjBmYmEzYWFjMTMyNjg5NjFjNzNh";
    static final String ALICE_V2 = "YWxpY2U6NDEwMjQ0NDgwMDoyOGY1NWQxMWYwODFlNmIzMGMzM2M1YzUwNDZlMjQ3NmRhNmE2MGQ3MGMyMTY5NjEwNzljYzgwOTU2MTc2NjU1";
    static final String V1_ON_ALICE = "YWxpY2U6NDEwMjQ0NDgwMDo1Zjk1MTU2YTY1YzEzNGZhNTUyMjdiZDk3NzUwMmIxZmM4MjljNTkyNDQ4YjhiNzJkMWM1MGZhMTQ3ODMyMjFm";
    static final String V2_ON_OWNER = "b3duZXI6NDEwMjQ0NDgwMDowNzY0NzgwODRmMjdiM2IzZjE1MmM2YmVmZDM3ZTUwNWE0NWYzMmE5NDdhMGQ2NDFjYjY3Y2ZkMjFhYzhiZDI3";

    static final FakeAuthServer AUTH = FakeAuthServer.start("test-signing-key-0123456789");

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

    private static Cookie cookie(String value) {
        return new Cookie(SsoCookie.NAME, value);
    }

    @Test
    void theOwnersCookieOpensEverythingOnceTheSignInServiceVouchesForIt() throws Exception {
        Cookie owner = cookie(OWNER_V1);
        mvc.perform(get("/").cookie(owner).accept(MediaType.TEXT_HTML)).andExpect(status().isOk());
        for (String path : new String[] {"/api/cart", "/api/csrf", "/palette.css"}) {
            mvc.perform(get(path).cookie(owner)).andExpect(status().isOk());
        }
        assertThat(AUTH.hits("owner")).isPositive();
    }

    /** Exactly what Care sends: the owner's cookie it was called with, the token from /api/csrf and its session. */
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
    void aCookieNobodyCanVouchForIsNobodyWhileTheSignInServiceIsUnavailable() throws Exception {
        AUTH.fail("alice", 503);
        mvc.perform(get("/").cookie(cookie(ALICE_V2)).accept(MediaType.TEXT_HTML))
                .andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", startsWith("https://auth.example.test/?next=")))
                .andExpect(content().string(not(containsString("Ask the owner for access."))));
        mvc.perform(get("/api/cart").cookie(cookie(ALICE_V2)).accept(MediaType.APPLICATION_JSON))
                .andExpect(status().is3xxRedirection());
        assertThat(AUTH.hits("alice")).isPositive();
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
