package de.tum.cit.aet.hephaestus.mentoring.settings;

import de.tum.cit.aet.hephaestus.reviews.spi.PracticeDeliveryStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.jspecify.annotations.Nullable;

/** What a workspace sets for the sending of its feedback. Every workspace has one row. It names no person. */
@Entity
@Table(name = "feedback_settings")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class FeedbackSettings {

    @Id
    @Column(name = "workspace_id")
    private Long workspaceId;

    /** Null until the first save, so the repository inserts a new row and never merges it. */
    @Version
    @Column(nullable = false)
    private @Nullable Long version;

    @Enumerated(EnumType.STRING)
    @ColumnDefault("'ACTIVE'")
    @Column(name = "delivery_status", nullable = false, length = 16)
    private PracticeDeliveryStatus deliveryStatus = PracticeDeliveryStatus.ACTIVE;

    /**
     * Counts how often sending was paused. A review keeps the count of its start, and its feedback is sent only while
     * the two are equal, so a resume never releases feedback from before the pause.
     */
    @ColumnDefault("0")
    @Column(name = "pause_count", nullable = false)
    private long pauseCount;

    public FeedbackSettings(long workspaceId) {
        this.workspaceId = workspaceId;
    }

    /** Only the change from active to paused counts as a pause. */
    void changeDelivery(PracticeDeliveryStatus status) {
        if (deliveryStatus != PracticeDeliveryStatus.PAUSED && status == PracticeDeliveryStatus.PAUSED) pauseCount++;
        deliveryStatus = status;
    }
}
