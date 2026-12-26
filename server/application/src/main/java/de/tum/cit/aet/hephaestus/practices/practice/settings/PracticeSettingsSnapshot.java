package de.tum.cit.aet.hephaestus.practices.practice.settings;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditSnapshot;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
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
