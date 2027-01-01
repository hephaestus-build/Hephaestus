package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapsId;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import java.util.Locale;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.jspecify.annotations.Nullable;

/**
 * A person asked to review a merge request, with GitLab's state of that review. A note of GitLab dates a request for
 * changes, but makes no row.
 */
@Entity
@Table(schema = "gitlab", name = "reviewer")
@Getter
@Setter
@NoArgsConstructor
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class Reviewer {

    @EmbeddedId
    @EqualsAndHashCode.Include
    private Id id;

    @ManyToOne(fetch = FetchType.LAZY)
    @MapsId("mergeRequestId")
    @JoinColumn(name = "merge_request_id", foreignKey = @ForeignKey(name = "fk_reviewer_merge_request"))
    private MergeRequest mergeRequest;

    @ManyToOne(fetch = FetchType.LAZY)
    @MapsId("userId")
    @JoinColumn(name = "user_id", foreignKey = @ForeignKey(name = "fk_reviewer_user"))
    private ProviderUser user;

    @Enumerated(EnumType.STRING)
    @Column(length = 32)
    private @Nullable State state;

    private @Nullable Instant stateChangedAt;

    private @Nullable Instant requestedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "requested_by_id", foreignKey = @ForeignKey(name = "fk_reviewer_requested_by"))
    private @Nullable ProviderUser requestedBy;

    public Reviewer(MergeRequest mergeRequest, ProviderUser user) {
        this.mergeRequest = mergeRequest;
        this.user = user;
        this.id = new Id(mergeRequest.getId(), user.getId());
    }

    /**
     * GitLab's reviewer states. A reviewer asked again goes back to {@link #UNREVIEWED}.
     *
     * @see <a href="https://docs.gitlab.com/user/project/integrations/webhook_events/#merge-request-events">GitLab
     *     merge request events: reviewers</a>
     */
    public enum State {
        UNREVIEWED,
        REVIEW_STARTED,
        REVIEWED,
        REQUESTED_CHANGES,
        APPROVED,
        UNAPPROVED;

        /** The state as a webhook ({@code approved}) or GraphQL ({@code APPROVED}) spells it, or null for an unknown one. */
        public static @Nullable State of(String word) {
            try {
                return valueOf(word.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException unknown) {
                return null;
            }
        }
    }

    @Embeddable
    public record Id(
            @Column(name = "merge_request_id") Long mergeRequestId,
            @Column(name = "user_id") Long userId) implements Serializable {}
}
