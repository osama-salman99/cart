package work.osmosis.cart.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import java.time.Instant;

/**
 * One thing to buy. Ticked off once bought, but kept: the ticked ones are the memory the add field
 * suggests from, and unticking one puts it straight back on the list.
 */
@Entity
public class Item {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "category_id", nullable = false)
    private Category category;

    @Column(nullable = false, length = 200)
    private String title;

    /** Optional: a size, a brand, who a gift is for. */
    @Column(length = 500)
    private String note;

    /** The file name of its photo under data/photos, if one was added. */
    @Column(length = 80)
    private String photo;

    /** Place among the ones still to buy in its list, smallest first. */
    @Column(nullable = false, columnDefinition = "integer default 0")
    private int position;

    @Column(nullable = false)
    private Instant createdAt;

    /** When it was ticked off; null while it is still to buy. */
    private Instant checkedAt;

    /** How many times it has been bought, so the things bought most come first in the suggestions. */
    @Column(nullable = false, columnDefinition = "integer default 0")
    private int timesBought;

    protected Item() {
    }

    public Item(Category category, String title, int position) {
        this.category = category;
        this.title = title;
        this.position = position;
        this.createdAt = Instant.now();
    }

    public Long getId() { return id; }
    public Category getCategory() { return category; }
    public void setCategory(Category category) { this.category = category; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getNote() { return note; }
    public void setNote(String note) { this.note = note; }
    public String getPhoto() { return photo; }
    public void setPhoto(String photo) { this.photo = photo; }
    public int getPosition() { return position; }
    public void setPosition(int position) { this.position = position; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getCheckedAt() { return checkedAt; }
    public void setCheckedAt(Instant checkedAt) { this.checkedAt = checkedAt; }
    public int getTimesBought() { return timesBought; }
    public void setTimesBought(int timesBought) { this.timesBought = timesBought; }
}
