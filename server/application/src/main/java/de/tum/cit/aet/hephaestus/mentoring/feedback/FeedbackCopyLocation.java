package de.tum.cit.aet.hephaestus.mentoring.feedback;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * Where a Slack answer or a copy of deleted feedback is outside Hephaestus, for one person whose erasure must ask for its
 * removal: the developer by their account, or a person whose words the copy can hold by their provider identity. It
 * holds no text of the feedback. {@link FeedbackCopyLocations} writes it.
 */
@Entity
@Table(
        name = "feedback_copy_location",
        indexes = {
            @Index(name = "idx_feedback_copy_location_expiry", columnList = "workspace_id, recorded_at"),
            @Index(name = "idx_feedback_copy_location_account", columnList = "person_account_id"),
            @Index(name = "idx_feedback_copy_location_person", columnList = "provider_type, provider_origin, subject"),
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class FeedbackCopyLocation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    /** The deleted copy, or the question ID for an answer in the account's own DM. */
    @Column(name = "copy_id", nullable = false)
    private UUID copyId;

    @Column(name = "locator", nullable = false, columnDefinition = "TEXT")
    private String locator;

    /** Deletion starts the retention period. An account's own Slack answers survive text redaction until erasure. */
    @Column(name = "recorded_at")
    private @Nullable Instant recordedAt;

    @Column(name = "person_account_id")
    private @Nullable Long personAccountId;

    @Column(name = "provider_type", length = 16)
    private @Nullable String providerType;

    @Column(name = "provider_origin", length = 1024)
    private @Nullable String providerOrigin;

    @Column(name = "subject", length = 255)
    private @Nullable String subject;

    @Column(name = "team_id", length = 255)
    private @Nullable String teamId;
}
