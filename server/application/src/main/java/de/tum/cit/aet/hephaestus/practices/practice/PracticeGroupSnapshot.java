package de.tum.cit.aet.hephaestus.practices.practice;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditSnapshot;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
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
        boolean workCopyEnabled,
        @Nullable String catalogSlug,
        @Nullable String catalogBaseDigest)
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
                group.isWorkCopyEnabled(),
                group.getCatalogSlug(),
                group.getCatalogBase() == null
                        ? null
                        : new CanonicalDigest()
                                .add(group.getCatalogBase().name())
                                .addNullable(group.getCatalogBase().description())
                                .addNullable(group.getCatalogBase().icon())
                                .addNullable(group.getCatalogBase().color())
                                .hex());
    }
}
