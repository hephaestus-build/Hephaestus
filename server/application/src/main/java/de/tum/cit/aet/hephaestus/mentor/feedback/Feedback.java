package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackChecks;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Builder.Default;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.generator.EventType;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

@Entity
@Table(
        name = "feedback",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_feedback_workspace_id",
                    columnNames = {"id", "workspace_id"}),
            @UniqueConstraint(
                    name = "uk_feedback_developer",
                    columnNames = {"id", "person_account_id", "workspace_id"})
        },
        indexes = {
            @Index(
                    name = "idx_feedback_recipient",
                    columnList = "workspace_id, person_account_id, destination, created_at DESC, id DESC"),
            @Index(name = "idx_feedback_review", columnList = "workspace_id, review_id, destination, person_account_id")
        })
@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class Feedback {

    @Id
    @Column(name = "id", nullable = false, columnDefinition = "UUID")
    private UUID id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "review_id", nullable = false, columnDefinition = "UUID")
    private UUID reviewId;

    @Column(name = "item_id", nullable = true)
    private @Nullable Long itemId;

    @Column(name = "item_kind", length = 64, updatable = false)
    private @Nullable String itemKind;

    @Column(name = "item_tool", length = 32, updatable = false)
    private @Nullable String itemTool;

    /** The trigger {@code feedback_review_facts} copies this and the two values below from the review. */
    @Enumerated(EnumType.STRING)
    @Generated(event = EventType.INSERT)
    @Column(name = "audience", length = 16, nullable = false, insertable = false, updatable = false)
    private FeedbackAudience audience;

    @Generated(event = EventType.INSERT)
    @Column(name = "audience_team_id", insertable = false, updatable = false)
    private @Nullable UUID audienceTeamId;

    /** The work that the review is about. Feedback on the practice page has it too, where {@link #itemId} is empty. */
    @Generated(event = EventType.INSERT)
    @Column(name = "reviewed_item_id", nullable = false, insertable = false, updatable = false)
    private Long reviewedItemId;

    @Column(name = "person_account_id", nullable = false)
    private long developerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "destination", nullable = false, length = 24)
    private FeedbackDestination destination;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 24)
    private FeedbackState state;

    @Enumerated(EnumType.STRING)
    @Column(name = "stop_reason", nullable = true, length = 48)
    private @Nullable FeedbackStopReason stopReason;

    @Column(name = "body", nullable = true, columnDefinition = "TEXT")
    private @Nullable String body;

    /**
     * The signed provenance record of {@link #body}, a compact JWS made when the feedback was prepared. Only
     * {@link FeedbackLedgerRecorder} sets it. {@code FeedbackLedgerOwnershipTest} refuses a call to the setter or to the
     * builder's {@code provenance} method from any other class.
     */
    @Column(name = "provenance", nullable = true, columnDefinition = "TEXT")
    @Setter(AccessLevel.PACKAGE)
    private @Nullable String provenance;

    @JdbcTypeCode(SqlTypes.JSON)
    @Default
    @ColumnDefault("'{}'")
    @Column(name = "checks", nullable = false, columnDefinition = "jsonb")
    @Setter(AccessLevel.PACKAGE)
    private Map<FeedbackCheckStage, FeedbackChecks> checks = Map.of();

    @JdbcTypeCode(SqlTypes.JSON)
    @Default
    @ColumnDefault("'{}'")
    @Column(name = "composition", nullable = false, columnDefinition = "jsonb")
    @Setter(AccessLevel.PACKAGE)
    private JsonNode composition = JsonNodeFactory.instance.objectNode();

    /**
     * Whether {@link FeedbackCopiedIdentity} names every person whose words this feedback's composition read. When not,
     * the people whom it names are everyone whose words the piece may hold. Only {@link FeedbackCopiedIdentities} sets
     * it.
     */
    @ColumnDefault("false")
    @Column(name = "copied_identities_recorded", nullable = false)
    @Setter(AccessLevel.PACKAGE)
    private boolean copiedIdentitiesRecorded;

    @Column(name = "replaces_id", nullable = true, columnDefinition = "UUID")
    private @Nullable UUID replacesId;

    @ColumnDefault("CURRENT_TIMESTAMP")
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "seen_at")
    private @Nullable Instant seenAt;

    @Column(name = "delivered_at", nullable = true)
    private @Nullable Instant deliveredAt;
}
