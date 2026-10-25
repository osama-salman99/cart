package work.osmosis.cart;

import java.util.List;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import work.osmosis.cart.domain.Category;
import work.osmosis.cart.domain.CategoryRepository;
import work.osmosis.cart.web.ApiController;

/** Lists with a colour no longer offered get a free one: sky and teal, too close to Cart's own
 *  bright blue and sea green, and the dropped orange, indigo and magenta. */
@Component
public class NoAppColour implements ApplicationRunner {

    private final CategoryRepository categories;

    public NoAppColour(CategoryRepository categories) {
        this.categories = categories;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        List<Category> all = categories.findAllByOrderByPositionAscIdAsc();
        for (Category c : all) {
            if (!ApiController.PALETTE.contains(c.getColour())) {
                c.setColour(ApiController.freeColour(all));
            }
        }
    }
}
