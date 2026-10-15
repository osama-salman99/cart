package work.osmosis.cart.web;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Item photos, one file each under data/photos, next to the database so they survive a redeploy.
 * The page shrinks a photo before sending it, so each is a few hundred kilobytes at most.
 */
@Component
public class Photos {

    private final Path dir;

    public Photos(@Value("${cart.photos-dir:./data/photos}") String dir) {
        this.dir = Path.of(dir);
    }

    /** Saves the bytes under a new name and returns it; a new name per photo keeps caches honest. */
    String save(byte[] bytes, String extension) {
        try {
            Files.createDirectories(dir);
            String name = UUID.randomUUID() + "." + extension;
            Files.write(dir.resolve(name), bytes);
            return name;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    Path file(String name) {
        return dir.resolve(name);
    }

    void delete(String name) {
        if (name == null) {
            return;
        }
        try {
            Files.deleteIfExists(dir.resolve(name));
        } catch (IOException e) {
            // A file left behind costs a little disk; it must not stop the change itself.
        }
    }
}
