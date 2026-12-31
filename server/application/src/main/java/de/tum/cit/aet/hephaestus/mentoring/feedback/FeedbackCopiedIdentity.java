package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.jspecify.annotations.Nullable;

/**
 * A person whose words the composition of one feedback read, or whom it only names: an exact provider instance and
 * native subject.
 * {@link FeedbackCopiedIdentities} writes them.
 */
@Entity
@Table(
        name = "feedback_copied_identity",
        indexes = {
            @Index(name = "idx_feedback_copied_identity_feedback", columnList = "feedback_id, workspace_id"),
            @Index(
                    name = "idx_feedback_copied_identity_person",
                    columnList = "provider_type, provider_origin, subject"),
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class FeedbackCopiedIdentity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "feedback_id", nullable = false)
    private UUID feedbackId;

    @Column(name = "provider_type", nullable = false, length = 16)
    private String providerType;

    @Column(name = "provider_origin", nullable = false, length = 1024)
    private String providerOrigin;

    @Column(name = "subject", nullable = false, length = 255)
    private String subject;

    @Column(name = "team_id", length = 255)
    private @Nullable String teamId;

    /** Whether the copy only names the person. A row from before this column can hold the person's words. */
    @Column(name = "only_named", nullable = false)
    @ColumnDefault("false")
    private boolean onlyNamed;

    static FeedbackCopiedIdentity of(Feedback feedback, PersonCopyIdentity identity) {
        var copy = new FeedbackCopiedIdentity();
        copy.workspaceId = feedback.getWorkspaceId();
        copy.feedbackId = feedback.getId();
        copy.providerType = identity.providerType();
        copy.providerOrigin = identity.providerOrigin();
        copy.subject = identity.subject();
        copy.teamId = identity.teamId();
        copy.onlyNamed = identity.onlyNamed();
        return copy;
    }

    PersonCopyIdentity identity() {
        return new PersonCopyIdentity(providerType, providerOrigin, subject, teamId, onlyNamed);
    }
}
