package de.tum.cit.aet.hephaestus.learning.practice;

import de.tum.cit.aet.hephaestus.learning.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditSnapshot;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * What the configuration audit keeps of a practice. {@code sourceCommit} is the commit that the
 * current version was read at, for a version from the time when a repository could hold practices.
 */
public record PracticeDefinitionSnapshot(
        String slug,
        PracticeState state,
        String kind,
        Long versionId,
        String reviewDigest,
        @Nullable String sourceCommit,
        @Nullable String groupSlug,
        int position,
        @Nullable FeedbackMode feedbackMode)
        implements ConfigAuditSnapshot {
    public static PracticeDefinitionSnapshot of(Practice practice) {
        return new PracticeDefinitionSnapshot(
                practice.getSlug(),
                practice.getState(),
                practice.getKind().value(),
                Objects.requireNonNull(practice.getCurrentVersion().getId()),
                practice.getCurrentVersion().getReviewDigest(),
                practice.getCurrentVersion().getSourceCommit(),
                practice.getGroup() == null ? null : practice.getGroup().getSlug(),
                practice.getPosition(),
                practice.getFeedbackMode());
    }
}
