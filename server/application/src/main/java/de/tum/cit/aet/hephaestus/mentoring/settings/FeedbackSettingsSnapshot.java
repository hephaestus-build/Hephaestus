package de.tum.cit.aet.hephaestus.mentoring.settings;

import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeDeliveryStatus;

/**
 * The stored values in the settings history. The names of its fields are those of older entries, which the review
 * settings recorded with their own fields.
 */
public record FeedbackSettingsSnapshot(PracticeDeliveryStatus deliveryStatus, long revision)
        implements ConfigAuditSnapshot {
    static FeedbackSettingsSnapshot of(FeedbackSettings settings) {
        return new FeedbackSettingsSnapshot(settings.getDeliveryStatus(), settings.getPauseCount());
    }
}
