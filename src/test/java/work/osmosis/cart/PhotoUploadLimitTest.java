package work.osmosis.cart;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import eu.osmosis.auth.core.SsoCookie;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * A photo that says it is bigger than the limit is refused straight away, before its bytes are read,
 * so a huge upload cannot fill the app's small memory. Needs a real server: MockMvc has no socket.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:${random.uuid};DB_CLOSE_DELAY=-1",
        "management.server.port=0",
        "cart.photos-dir=build/test-photos-limit"
})
class PhotoUploadLimitTest {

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
    void anOversizedPhotoIsRefusedBeforeItsBytesArrive() throws Exception {
        HttpClient http = HttpClient.newHttpClient();
        String owner = SsoCookie.NAME + "=" + SsoCookie.mint("test-signing-key", "owner", System.currentTimeMillis() / 1000 + 3600);
        HttpResponse<String> csrf = http.send(HttpRequest.newBuilder(uri("/api/csrf")).header("Cookie", owner).build(),
                HttpResponse.BodyHandlers.ofString());
        String session = csrf.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
        String header = JsonPath.read(csrf.body(), "$.headerName");
        String token = JsonPath.read(csrf.body(), "$.token");
        String cart = http.send(HttpRequest.newBuilder(uri("/api/cart")).header("Cookie", owner).build(),
                HttpResponse.BodyHandlers.ofString()).body();
        List<Number> ids = JsonPath.read(cart, "$.items[*].id");

        // Says 50 MB, sends none of it: the answer must come without waiting for the bytes.
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(5000);
            OutputStream out = socket.getOutputStream();
            out.write(("POST /api/items/" + ids.get(0) + "/photo HTTP/1.1\r\n"
                    + "Host: 127.0.0.1:" + port + "\r\n"
                    + "Cookie: " + owner + "; " + session + "\r\n"
                    + header + ": " + token + "\r\n"
                    + "Content-Type: image/jpeg\r\n"
                    + "Content-Length: 50000000\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            out.flush();
            String status = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII))
                    .readLine();
            assertThat(status).startsWith("HTTP/1.1 400");
        }
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + port + path);
    }
}
