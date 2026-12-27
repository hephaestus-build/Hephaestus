package de.tum.cit.aet.hephaestus.reviews.review.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.util.UUID;
import lombok.Getter;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Immutable;

/**
 * Counts the transactions that changed what a page shows of a running review. Only the triggers of {@code review},
 * {@code review_practice} and {@code review_item} write it, in the transaction of the change.
 */
@Entity
@Immutable
@Table(name = "review_progress")
@IdClass(ReviewProgress.Key.class)
@Getter
public class ReviewProgress {
    @Id
    @Column(name = "review_id", nullable = false)
    private UUID reviewId;

    @Id
    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @ColumnDefault("0")
    @Column(name = "revision", nullable = false)
    private long revision;

    public record Key(UUID reviewId, long workspaceId) implements Serializable {}
}
