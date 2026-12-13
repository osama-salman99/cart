package work.osmosis.cart;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import eu.osmosis.auth.core.SsoCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Why a change was refused reaches the page ("There is already a list called Twice."), not just a bare
 * 400. This needs a real server: the reason is written by Spring's error page, which MockMvc never runs.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:${random.uuid};DB_CLOSE_DELAY=-1",
        "management.server.port=0",
        "cart.photos-dir=build/test-photos-refusal"
})
class RefusalMessageTest {

    static final FakeAuthServer AUTH = FakeAuthServer.start("test-signing-key");

    @DynamicPropertySource
    static void lookup(DynamicPropertyRegistry registry) {
        registry.add("osmosis.auth.lookup-url", AUTH::url);
    }

    @AfterAll
    static void stop() {
        AUTH.close();
    }

    @LocalServerPort
    int port;

    @Test
    void aRefusedChangeSaysWhy() throws Exception {
        HttpClient http = HttpClient.newHttpClient();
        String owner = SsoCookie.NAME + "=" + SsoCookie.mint("test-signing-key", "owner", System.currentTimeMillis() / 1000 + 3600);
        HttpResponse<String> csrf = http.send(HttpRequest.newBuilder(uri("/api/csrf")).header("Cookie", owner).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(csrf.statusCode()).isEqualTo(200);
        String session = csrf.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
        String header = JsonPath.read(csrf.body(), "$.headerName");
        String token = JsonPath.read(csrf.body(), "$.token");

        HttpResponse<String> refused = null;
        for (int i = 0; i < 2; i++) {
            refused = http.send(HttpRequest.newBuilder(uri("/api/categories"))
                    .header("Cookie", owner + "; " + session).header(header, token)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{\"name\":\"Twice\"}")).build(),
                    HttpResponse.BodyHandlers.ofString());
        }
        assertThat(refused.statusCode()).isEqualTo(400);
        assertThat((String) JsonPath.read(refused.body(), "$.message")).isEqualTo("There is already a list called Twice.");
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }
}
