package de.tum.cit.aet.hephaestus.learning.practice;

import de.tum.cit.aet.hephaestus.learning.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditSnapshot;
import org.jspecify.annotations.Nullable;

public record PracticeGroupSnapshot(
        String slug,
        String name,
        @Nullable String description,
        boolean shownToPeople,
        @Nullable String icon,
        @Nullable String color,
        int position,
        @Nullable FeedbackMode feedbackMode,
        boolean workCopyEnabled)
        implements ConfigAuditSnapshot {
    public static PracticeGroupSnapshot of(PracticeGroup group) {
        return new PracticeGroupSnapshot(
                group.getSlug(),
                group.getName(),
                group.getDescription(),
                group.isShownToPeople(),
                group.getIcon(),
                group.getColor(),
                group.getPosition(),
                group.getFeedbackMode(),
                group.isWorkCopyEnabled());
    }
}
