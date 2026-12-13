package work.osmosis.cart;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import eu.osmosis.auth.core.SsoCookie;
import jakarta.servlet.http.Cookie;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * A photo sent as it was taken keeps only the picture: no place, camera, comments or hidden extra
 * pictures, though a JPEG still knows which way up it goes. Bytes that are not the picture they
 * claim to be are refused.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:${random.uuid};DB_CLOSE_DELAY=-1",
        "management.server.port=0",
        "cart.photos-dir=build/test-photos-cleaning"
})
@AutoConfigureMockMvc
class PhotoCleaningTest {

    static final FakeAuthServer AUTH = FakeAuthServer.start("test-signing-key");

    @DynamicPropertySource
    static void lookup(DynamicPropertyRegistry registry) {
        registry.add("osmosis.auth.lookup-url", AUTH::url);
    }

    @AfterAll
    static void stop() {
        AUTH.close();
    }

    private static final Cookie OWNER = new Cookie(SsoCookie.NAME,
            SsoCookie.mint("test-signing-key", "owner", System.currentTimeMillis() / 1000 + 3600));

    @Autowired
    MockMvc mvc;

    @Test
    void aJpegLosesWhereAndWithWhatItWasTakenButKeepsWhichWayUp() throws Exception {
        byte[] plain = TestImages.jpeg();
        ByteArrayOutputStream sent = new ByteArrayOutputStream();
        sent.write(plain, 0, 2);
        sent.writeBytes(segment(0xE1, exif()));
        sent.writeBytes(segment(0xE1, ascii("http://ns.adobe.com/xap/1.0/\0<x:xmpmeta>SecretPlace</x:xmpmeta>")));
        sent.writeBytes(segment(0xFE, ascii("SecretComment")));
        sent.write(plain, 2, plain.length - 2);
        sent.writeBytes(ascii("SecretTrailer"));

        byte[] kept = readBack(upload("image/jpeg", sent.toByteArray()));

        for (String secret : new String[] {"SecretCam", "SecretPlace", "SecretComment", "SecretTrailer"}) {
            assertThat(TestImages.contains(kept, secret)).as(secret).isFalse();
        }
        assertThat(orientation(kept)).isEqualTo(6);
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(kept));
        assertThat(image.getWidth()).isEqualTo(24);
        assertThat(image.getHeight()).isEqualTo(16);
    }

    @Test
    void aPlainJpegIsKeptByteForByte() throws Exception {
        byte[] plain = TestImages.jpeg();
        assertThat(readBack(upload("image/jpeg", plain))).isEqualTo(plain);
    }

    @Test
    void aProgressiveJpegIsKeptWhole() throws Exception {
        byte[] progressive = TestImages.progressiveJpeg();
        assertThat(readBack(upload("image/jpeg", progressive))).isEqualTo(progressive);
    }

    @Test
    void aPngLosesItsNotes() throws Exception {
        byte[] plain = TestImages.png();
        ByteArrayOutputStream sent = new ByteArrayOutputStream();
        sent.write(plain, 0, 33);
        sent.writeBytes(TestImages.pngChunk("tEXt", ascii("Comment\0SecretComment")));
        sent.writeBytes(TestImages.pngChunk("eXIf", exif()));
        sent.write(plain, 33, plain.length - 33);

        byte[] kept = readBack(upload("image/png", sent.toByteArray()));

        assertThat(TestImages.contains(kept, "SecretComment")).isFalse();
        assertThat(TestImages.contains(kept, "SecretCam")).isFalse();
        assertThat(ImageIO.read(new ByteArrayInputStream(kept)).getWidth()).isEqualTo(24);
    }

    @Test
    void aWebpLosesItsExifAndTheHeaderNoLongerPromisesIt() throws Exception {
        byte[] vp8x = {0x08 | 0x04, 0, 0, 0, 23, 0, 0, 15, 0, 0};
        ByteArrayOutputStream chunks = new ByteArrayOutputStream();
        chunks.writeBytes(TestImages.riffChunk("VP8X", vp8x));
        chunks.writeBytes(TestImages.riffChunk("VP8L", new byte[] {0x2F, 1, 2, 3, 4}));
        chunks.writeBytes(TestImages.riffChunk("EXIF", exif()));
        chunks.writeBytes(TestImages.riffChunk("XMP ", ascii("SecretPlace")));
        byte[] sent = riff(chunks.toByteArray());

        byte[] kept = readBack(upload("image/webp", sent));

        assertThat(TestImages.contains(kept, "SecretCam")).isFalse();
        assertThat(TestImages.contains(kept, "SecretPlace")).isFalse();
        assertThat(kept[20] & 0x0C).isZero();
        long size = (kept[4] & 0xFF) | (kept[5] & 0xFF) << 8 | (kept[6] & 0xFF) << 16 | (long) (kept[7] & 0xFF) << 24;
        assertThat(size).isEqualTo(kept.length - 8);
        assertThat(TestImages.contains(kept, "VP8L")).isTrue();
    }

    @Test
    void somethingElseDressedAsAPhotoIsRefused() throws Exception {
        long item = firstItem();
        mvc.perform(post("/api/items/" + item + "/photo").cookie(OWNER).with(csrf())
                .contentType("image/png").content(TestImages.jpeg())).andExpect(status().isBadRequest());
        mvc.perform(post("/api/items/" + item + "/photo").cookie(OWNER).with(csrf())
                .contentType("image/jpeg").content(ascii("<html><script>alert(1)</script></html>")))
                .andExpect(status().isBadRequest());
        byte[] cut = Arrays.copyOf(TestImages.jpeg(), 40);
        mvc.perform(post("/api/items/" + item + "/photo").cookie(OWNER).with(csrf())
                .contentType("image/jpeg").content(cut)).andExpect(status().isBadRequest());
    }

    // ── helpers ──

    private long firstItem() throws Exception {
        String cart = mvc.perform(get("/api/cart").cookie(OWNER)).andReturn().getResponse().getContentAsString();
        List<Number> ids = JsonPath.read(cart, "$.items[*].id");
        return ids.get(0).longValue();
    }

    private String upload(String type, byte[] bytes) throws Exception {
        long item = firstItem();
        String s = mvc.perform(post("/api/items/" + item + "/photo").cookie(OWNER).with(csrf())
                        .contentType(type).content(bytes))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<String> names = JsonPath.read(s, "$.items[?(@.id == " + item + ")].photo");
        return names.get(0);
    }

    private byte[] readBack(String name) throws Exception {
        return mvc.perform(get("/photos/" + name).cookie(OWNER)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
    }

    private static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.ISO_8859_1);
    }

    private static byte[] segment(int marker, byte[] data) {
        int length = data.length + 2;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0xFF);
        out.write(marker);
        out.write(length >>> 8);
        out.write(length);
        out.writeBytes(data);
        return out.toByteArray();
    }

    /** EXIF saying: turned (orientation 6), made by "SecretCam", with a place block. */
    private static byte[] exif() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(ascii("Exif\0\0"));
        out.writeBytes(new byte[] {'M', 'M', 0, 42, 0, 0, 0, 8});
        out.writeBytes(new byte[] {0, 3});
        out.writeBytes(new byte[] {0x01, 0x0F, 0, 2, 0, 0, 0, 10, 0, 0, 0, 50});
        out.writeBytes(new byte[] {0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, 6, 0, 0});
        out.writeBytes(new byte[] {(byte) 0x88, 0x25, 0, 4, 0, 0, 0, 1, 0, 0, 0, 60});
        out.writeBytes(new byte[] {0, 0, 0, 0});
        out.writeBytes(ascii("SecretCam\0"));
        out.writeBytes(new byte[] {0, 1, 0, 1, 0, 2, 0, 0, 0, 2, 'N', 0, 0, 0, 0, 0, 0, 0});
        return out.toByteArray();
    }

    private static byte[] riff(byte[] chunks) {
        int size = chunks.length + 4;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(ascii("RIFF"));
        out.write(size);
        out.write(size >>> 8);
        out.write(size >>> 16);
        out.write(size >>> 24);
        out.writeBytes(ascii("WEBP"));
        out.writeBytes(chunks);
        return out.toByteArray();
    }

    /** Which way up a JPEG goes, read from its EXIF the way a viewer does; 0 when it says nothing. */
    private static int orientation(byte[] b) {
        int p = 2;
        while (p + 4 <= b.length && (b[p] & 0xFF) == 0xFF) {
            int marker = b[p + 1] & 0xFF;
            int length = (b[p + 2] & 0xFF) << 8 | (b[p + 3] & 0xFF);
            if (marker == 0xDA) {
                return 0;
            }
            if (marker == 0xE1 && TestImages.contains(Arrays.copyOfRange(b, p + 4, p + 10), "Exif")) {
                int tiff = p + 10;
                int count = (b[tiff + 8] & 0xFF) << 8 | (b[tiff + 9] & 0xFF);
                for (int i = 0; i < count; i++) {
                    int e = tiff + 10 + 12 * i;
                    if ((b[e] & 0xFF) == 0x01 && (b[e + 1] & 0xFF) == 0x12) {
                        return (b[e + 8] & 0xFF) << 8 | (b[e + 9] & 0xFF);
                    }
                }
            }
            p += 2 + length;
        }
        return 0;
    }
}
