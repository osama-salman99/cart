package work.osmosis.cart.web;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import work.osmosis.cart.domain.ListColour;

/** The list colours as a stylesheet, drawn from {@link ListColour} so they are written down once. */
@RestController
public class PaletteController {

    private static final String CSS = ListColour.css();

    @GetMapping(value = "/palette.css", produces = "text/css")
    public ResponseEntity<String> palette() {
        return ResponseEntity.ok().contentType(MediaType.valueOf("text/css"))
                .cacheControl(CacheControl.noCache()).body(CSS);
    }
}
