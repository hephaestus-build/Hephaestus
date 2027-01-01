package de.tum.cit.aet.hephaestus.learning.practice.settings;

import de.tum.cit.aet.hephaestus.learning.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditSnapshot;
import org.jspecify.annotations.Nullable;

/**
 * The stored default in the settings history. The names of its fields are those of older entries, which the review
 * settings recorded with their own fields.
 */
public record PracticeSettingsSnapshot(@Nullable FeedbackMode defaultFeedbackMode, boolean workCopyEnabled)
        implements ConfigAuditSnapshot {
    static PracticeSettingsSnapshot of(PracticeSettings settings) {
        return new PracticeSettingsSnapshot(settings.getDefaultFeedbackMode(), settings.isWorkCopyEnabled());
    }
}
