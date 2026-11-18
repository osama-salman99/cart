package work.osmosis.cart.web;

import eu.osmosis.auth.core.RequiresPrivilege;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import work.osmosis.cart.domain.ListColour;

/**
 * The list colours as a stylesheet, drawn from {@link ListColour} so they are written down once. Part of
 * the page itself, so anyone holding a cart privilege may load it. Not stored unless asked for with the release in
 * the address (see {@link CachePolicyConfig}): a {@code no-cache} answer picked up Cloudflare's four-hour browser cache.
 */
@RestController
public class PaletteController {

    private static final String CSS = ListColour.css();

    @GetMapping(value = "/palette.css", produces = "text/css")
    @RequiresPrivilege("cart:*")
    public ResponseEntity<String> palette() {
        return ResponseEntity.ok().contentType(MediaType.valueOf("text/css"))
                .cacheControl(CacheControl.noStore()).body(CSS);
    }
}
