package de.tum.cit.aet.hephaestus.mentor.together;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** The one number of an item. Each piece of news raises it. The lock on this row orders every step on the item. */
@Entity
@Table(name = "item_news_head")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class ItemNumber {
    @Id
    @Column(name = "item_id", nullable = false)
    private long itemId;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "n", nullable = false)
    private long n;

    /** Empty until the first revision arrives. */
    @Column(name = "revision", nullable = false, columnDefinition = "TEXT")
    private String revision;

    long raise() {
        n += 1;
        return n;
    }

    void revision(String next) {
        revision = next;
    }
}
