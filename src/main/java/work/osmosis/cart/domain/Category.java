package work.osmosis.cart.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import java.time.Instant;

/** One list of things to buy: Groceries, Apartment, Gifts. */
@Entity
public class Category {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 60)
    private String name;

    /** A name from the page's palette ("lime", "rose"…), not a colour code. */
    @Column(nullable = false, length = 20)
    private String colour;

    @Column(nullable = false, columnDefinition = "integer default 0")
    private int position;

    @Column(nullable = false)
    private Instant createdAt;

    protected Category() {
    }

    public Category(String name, String colour, int position) {
        this.name = name;
        this.colour = colour;
        this.position = position;
        this.createdAt = Instant.now();
    }

    public Long getId() { return id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getColour() { return colour; }
    public void setColour(String colour) { this.colour = colour; }
    public int getPosition() { return position; }
    public void setPosition(int position) { this.position = position; }
}
