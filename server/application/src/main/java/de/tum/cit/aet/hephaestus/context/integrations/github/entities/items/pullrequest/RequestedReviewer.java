package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapsId;
import jakarta.persistence.Table;
import java.io.Serial;
import java.io.Serializable;
import java.time.Instant;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;
import org.hibernate.annotations.SQLDelete;
import org.hibernate.jdbc.Expectation;
import org.jspecify.annotations.Nullable;

/**
 * Someone the provider lists as a reviewer of a pull request, and, where the provider says, where their review
 * stands. GitHub lists only the reviewers it is waiting for and says nothing more, so its rows carry no state;
 * GitLab keeps every reviewer listed and states each one's review.
 */
@Entity
@Table(
        name = "requested_reviewer",
        schema = "github",
        indexes = @Index(name = "idx_requested_reviewer_requested_by", columnList = "requested_by_id"))
// Two writers legitimately delete these rows: a refresh that drops a reviewer and the erasure sweep (#6188). An already
// deleted row is not an error. The entity has no version, so no optimistic lock check is skipped.
@SQLDelete(
        sql = "DELETE FROM github.requested_reviewer WHERE pull_request_id = ? AND user_id = ?",
        verify = Expectation.None.class)
@Getter
@NoArgsConstructor
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
@ToString
public class RequestedReviewer {

    @EmbeddedId
    @EqualsAndHashCode.Include
    private Id id = new Id();

    @ManyToOne(fetch = FetchType.LAZY)
    @MapsId("pullRequestId")
    @JoinColumn(
            name = "pull_request_id",
            nullable = false,
            foreignKey = @ForeignKey(name = "fk6dld06xx8rh9xhqfnca070a0i"))
    @ToString.Exclude
    private PullRequest pullRequest;

    @ManyToOne(fetch = FetchType.LAZY)
    @MapsId("userId")
    @JoinColumn(name = "user_id", nullable = false, foreignKey = @ForeignKey(name = "fkioq4g5aksr97l6qyl4g5l63tn"))
    @ToString.Exclude
    private ProviderUser user;

    /** When the request that stands now was made. Null where no event of the provider named it. */
    @Column(name = "requested_at", insertable = false, updatable = false)
    private @Nullable Instant requestedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(
            name = "requested_by_id",
            insertable = false,
            updatable = false,
            foreignKey = @ForeignKey(name = "fk_requested_reviewer_requested_by"))
    @ToString.Exclude
    private @Nullable ProviderUser requestedBy;

    /** Both must already be stored: the pair is the row's key. */
    public RequestedReviewer(PullRequest pullRequest, ProviderUser user) {
        this.id = new Id(pullRequest.getId(), user.getId());
        this.pullRequest = pullRequest;
        this.user = user;
    }

    /** Fields are populated by {@code @MapsId} from the entity relationships. */
    @Embeddable
    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    @ToString
    public static class Id implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Nullable
        private Long pullRequestId;

        @Nullable
        private Long userId;
    }
}
