package work.osmosis.cart;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * cart.example.test — the lists of things to buy.
 *
 * <p>Each list (Groceries, Apartment, Gifts…) holds things still to buy and, ticked off below them,
 * everything bought before, so buying bread again is one tap or a few typed letters away.
 */
@SpringBootApplication
public class CartApplication {
    public static void main(String[] args) {
        SpringApplication.run(CartApplication.class, args);
    }
}
