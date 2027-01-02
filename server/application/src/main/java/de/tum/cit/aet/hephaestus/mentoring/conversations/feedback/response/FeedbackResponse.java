package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackUsefulness;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Immutable;
import org.jspecify.annotations.Nullable;

@Entity
@Immutable
@Table(
        name = "feedback_response",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_feedback_response_workspace_id",
                    columnNames = {"id", "workspace_id"})
        },
        indexes = {@Index(name = "idx_feedback_response_latest", columnList = "finding_id, created_at DESC, id DESC")})
@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FeedbackResponse {

    @Id
    @Column(name = "id", nullable = false, columnDefinition = "UUID")
    private UUID id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    /** Who answers. */
    @Column(name = "account_id", nullable = false)
    private long accountId;

    /** The feedback on the practice page that it answers. An answer has one target: this, the comment or the Finding. */
    @Column(name = "recurring_feedback_id", columnDefinition = "UUID")
    private @Nullable UUID recurringFeedbackId;

    /** The comment on the work that it answers, by the key of its send. */
    @Column(name = "comment_key", columnDefinition = "TEXT")
    private @Nullable String commentKey;

    /** What it answers if that was said in the private conversation, where no message has a row. */
    @Column(name = "finding_version_id", columnDefinition = "UUID")
    private @Nullable UUID findingVersionId;

    /** An answer to a Finding of the earlier practice reviews. Nothing writes it any more. */
    @Column(name = "finding_id", columnDefinition = "UUID")
    private @Nullable UUID findingId;

    @Enumerated(EnumType.STRING)
    @Column(name = "resolution", nullable = true, length = 16)
    private @Nullable FeedbackResolution resolution;

    @Enumerated(EnumType.STRING)
    @Column(name = "usefulness", nullable = true, length = 16)
    private @Nullable FeedbackUsefulness usefulness;

    @Column(name = "comment", nullable = true, columnDefinition = "TEXT")
    private @Nullable String comment;

    /** Each page that wrote this response, from its first words on, said that the workspace admins can read it. */
    @ColumnDefault("false")
    @Column(name = "admins_may_read", nullable = false)
    private boolean adminsMayRead;

    @ColumnDefault("CURRENT_TIMESTAMP")
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
}
