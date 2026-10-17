package work.osmosis.cart;

import java.util.List;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import work.osmosis.cart.domain.Category;
import work.osmosis.cart.domain.CategoryRepository;
import work.osmosis.cart.web.ApiController;

/** Lists were once allowed Cart's own lime; any that still have it, or a colour dropped later (orange, indigo, magenta), get a free one. */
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
