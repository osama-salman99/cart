package work.osmosis.cart.web;

import eu.osmosis.auth.core.RequiresPrivilege;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import work.osmosis.cart.domain.Item;
import work.osmosis.cart.domain.ItemRepository;

/**
 * An item's optional photo: sent as the raw image, read back by the photo's own name. Adding or
 * removing one needs cart:edit; seeing one needs cart:view.
 */
@RestController
@Transactional
@RequiresPrivilege("cart:edit")
public class PhotoController {

    static final int MAX_BYTES = 6 * 1024 * 1024;

    private final ItemRepository items;
    private final Photos photos;
    private final ApiController api;

    public PhotoController(ItemRepository items, Photos photos, ApiController api) {
        this.items = items;
        this.photos = photos;
        this.api = api;
    }

    @PostMapping(path = "/api/items/{id}/photo", consumes = {"image/jpeg", "image/png", "image/webp"})
    public Map<String, Object> upload(@PathVariable long id, @RequestHeader("Content-Type") String type, @RequestBody byte[] bytes) {
        Item item = item(id);
        if (bytes.length == 0 || bytes.length > MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "That photo is too big; try a smaller one.");
        }
        String extension = type.startsWith("image/png") ? "png" : type.startsWith("image/webp") ? "webp" : "jpg";
        String old = item.getPhoto();
        item.setPhoto(photos.save(bytes, extension));
        photos.delete(old);
        return api.list();
    }

    @DeleteMapping("/api/items/{id}/photo")
    public Map<String, Object> remove(@PathVariable long id) {
        Item item = item(id);
        photos.delete(item.getPhoto());
        item.setPhoto(null);
        return api.list();
    }

    /** The photo by its file name, which changes with every new photo, so it may be kept for long. */
    @GetMapping("/photos/{name:[0-9a-f-]{36}\\.(?:jpg|png|webp)}")
    @Transactional(readOnly = true)
    @RequiresPrivilege("cart:view")
    public ResponseEntity<byte[]> read(@PathVariable String name) throws IOException {
        Path file = photos.file(name);
        if (!Files.isRegularFile(file)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        MediaType type = name.endsWith(".png") ? MediaType.IMAGE_PNG
                : name.endsWith(".webp") ? MediaType.parseMediaType("image/webp") : MediaType.IMAGE_JPEG;
        return ResponseEntity.ok().contentType(type)
                .cacheControl(CacheControl.maxAge(java.time.Duration.ofDays(365)).cachePrivate().immutable())
                .body(Files.readAllBytes(file));
    }

    private Item item(long id) {
        return items.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }
}
