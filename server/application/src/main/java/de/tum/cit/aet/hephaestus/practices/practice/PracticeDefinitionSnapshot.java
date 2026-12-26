package de.tum.cit.aet.hephaestus.practices.practice;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditSnapshot;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.json.JsonMapper;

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
        @Nullable FeedbackMode feedbackMode,
        @Nullable String catalogSlug,
        @Nullable String catalogBaseDigest)
        implements ConfigAuditSnapshot {
    public static PracticeDefinitionSnapshot of(Practice practice, JsonMapper mapper) {
        return new PracticeDefinitionSnapshot(
                practice.getSlug(),
                practice.getState(),
                practice.getKind().value(),
                Objects.requireNonNull(practice.getCurrentVersion().getId()),
                practice.getCurrentVersion().getReviewDigest(),
                practice.getCurrentVersion().getSourceCommit(),
                practice.getGroup() == null ? null : practice.getGroup().getSlug(),
                practice.getPosition(),
                practice.getFeedbackMode(),
                practice.getCatalogSlug(),
                practice.getCatalogBase() == null
                        ? null
                        : new CanonicalDigest()
                                .add(mapper.writeValueAsString(practice.getCatalogBase()))
                                .hex());
    }
}
