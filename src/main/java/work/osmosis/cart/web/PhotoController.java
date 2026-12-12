package work.osmosis.cart.web;

import eu.osmosis.auth.core.RequiresPrivilege;
import jakarta.servlet.http.HttpServletRequest;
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
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import work.osmosis.cart.domain.Item;
import work.osmosis.cart.domain.ItemRepository;

/**
 * An item's optional photo: sent as the raw image, checked to be the kind it claims and kept without
 * the place, camera or date it may carry, then read back by the photo's own name. Adding or removing
 * one needs cart:edit; seeing one needs cart:view.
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
    public Map<String, Object> upload(@PathVariable long id, @RequestHeader("Content-Type") String type,
            HttpServletRequest request) throws IOException {
        byte[] bytes = body(request);
        Item item = item(id);
        PhotoCleaner.Kind claimed = type.startsWith("image/png") ? PhotoCleaner.Kind.PNG
                : type.startsWith("image/webp") ? PhotoCleaner.Kind.WEBP : PhotoCleaner.Kind.JPEG;
        byte[] picture;
        try {
            if (PhotoCleaner.kindOf(bytes) != claimed) {
                throw new PhotoCleaner.Unreadable();
            }
            picture = PhotoCleaner.clean(bytes, claimed);
        } catch (PhotoCleaner.Unreadable e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "That photo could not be read. Try a JPEG or PNG.");
        }
        String old = item.getPhoto();
        item.setPhoto(photos.save(picture, claimed.extension));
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

    /**
     * The photo as sent, refused before it is read when it says it is too big, and never read past
     * the limit when it does not say, so one oversized upload cannot fill the memory.
     */
    private static byte[] body(HttpServletRequest request) throws IOException {
        if (request.getContentLengthLong() > MAX_BYTES) {
            throw tooBig();
        }
        byte[] bytes = request.getInputStream().readNBytes(MAX_BYTES + 1);
        if (bytes.length == 0 || bytes.length > MAX_BYTES) {
            throw tooBig();
        }
        return bytes;
    }

    private static ResponseStatusException tooBig() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "That photo is too big; try a smaller one.");
    }

    private Item item(long id) {
        return items.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }
}
