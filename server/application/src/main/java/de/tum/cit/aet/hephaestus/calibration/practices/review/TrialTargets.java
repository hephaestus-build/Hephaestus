package de.tum.cit.aet.hephaestus.calibration.practices.review;

import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.framework.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewRefusal;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.practices.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.TeamAiReviewCheck;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.TeamItems;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamAiPermission;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * What a trial may read (ADR 0118 decision 8 and its amendment of 2026-12-09): GitHub and GitLab work with roles, or a
 * team's submitted work of a reviewable kind. A trial of a team's work reads what a team review reads.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class TrialTargets {
    private final ItemDescriptorRegistry descriptors;
    private final TeamItems teams;
    private final ContentAudienceGuard audience;
    private final SubmittedVersions submittedVersions;
    private final TeamAiReviewCheck teamAi;
    private final TeamAiPermission teamWorkRule;

    /**
     * Refuses an item that a trial cannot read, before its pin fetches anything. For a team's work, the trial pins one
     * submitted version, and its audience is the team that owns the item, as a team review's is.
     *
     * @param versionId the submitted version to try; null tries the newest that can still be read
     * @return whether the trial pins a submitted version
     */
    boolean target(
            long workspaceId,
            long accountId,
            ItemRef item,
            @Nullable UUID versionId,
            ReviewRequest.ReviewRequestBuilder trial) {
        var descriptor = descriptors.descriptorFor(item.kind());
        boolean teamWork = item.kind().isTeamWork()
                && descriptor.map(ItemDescriptor::reviewable).orElse(false);
        // A kind without roles, such as a repository, has nobody to review.
        if (!teamWork
                && (!item.kind().value().startsWith("scm.")
                        || descriptor.map(d -> d.roles().isEmpty()).orElse(true)))
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.ITEM_INELIGIBLE, ReviewRefusal.TRIAL_KIND_UNREADABLE);
        if (!teamWork) {
            if (versionId != null)
                throw new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.ITEM_INELIGIBLE, ReviewRefusal.VERSION_NOT_NAMEABLE);
            return false;
        }
        // The course's team AI rule (ADR 0165) refuses as for a team review request, before the guard answers the team
        // as unknown while team mentoring is off.
        if (!teamWorkRule.permitsTeamWork(workspaceId))
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.ITEM_INELIGIBLE, ReviewRefusal.TEAM_AI_NOT_PERMITTED);
        long teamItem = Objects.requireNonNull(item.sourceId());
        var team = teams.teamOf(workspaceId, teamItem)
                .filter(id -> audience.mayReadTeam(workspaceId, id, accountId))
                .orElseThrow(() -> unknownVersion(versionId));
        trial.version(new ItemVersion(version(workspaceId, teamItem, versionId).toString(), null))
                .audience(ReviewAudience.TEAM)
                .audienceTeamId(team);
        return true;
    }

    /** The review guard excludes private trials. Check membership in their receiving team directly. */
    boolean mayReadTeamDetail(long workspaceId, Review trial, long accountId) {
        var team = trial.getAudienceTeamId();
        return team != null
                && audience.mayReadTeam(workspaceId, team, accountId)
                && teamAi.permits(workspaceId, trial.getId());
    }

    private static EntityNotFoundException unknownVersion(@Nullable UUID version) {
        return new EntityNotFoundException("Submitted version", version == null ? "newest" : version.toString());
    }

    /**
     * Whether the trial read a submitted version that can no longer be read. Nothing derived from a version outlives it
     * (ADR 0165), so the trial then shows nothing it found, even before the cleanup clears its report. A version that
     * the workspace does not know reads as ended.
     */
    boolean readEndedVersion(long workspaceId, Review trial) {
        if (trial.getVersionKind() != ReviewVersionKind.SUBMITTED_VERSION) return false;
        var version = trial.getItemVersion();
        if (version == null) return true;
        UUID id;
        try {
            id = UUID.fromString(version);
        } catch (IllegalArgumentException notAVersion) {
            return true;
        }
        var ref = SubmittedVersions.Ref.of(
                submittedVersions.itemsOf(workspaceId, List.of(id)).get(id), version);
        return ref == null
                || submittedVersions
                                .states(workspaceId, List.of(ref))
                                .getOrDefault(ref, SubmittedVersions.State.UNKNOWN)
                        != SubmittedVersions.State.AVAILABLE;
    }

    /** A version of another item reads as one that does not exist, so a refusal shows nothing of another team's work. */
    private UUID version(long workspaceId, long teamItem, @Nullable UUID named) {
        if (named == null)
            return teams.newestAvailableVersion(workspaceId, teamItem)
                    .orElseThrow(() -> new ReviewRequestRejected(
                            ReviewRequestRejected.Reason.ITEM_INELIGIBLE, ReviewRefusal.NO_READABLE_VERSION));
        if (!Objects.equals(
                submittedVersions.itemsOf(workspaceId, List.of(named)).get(named), teamItem))
            throw unknownVersion(named);
        var ref = new SubmittedVersions.Ref(teamItem, named);
        switch (submittedVersions
                .states(workspaceId, List.of(ref))
                .getOrDefault(ref, SubmittedVersions.State.UNKNOWN)) {
            case AVAILABLE -> {}
            case ENDED -> throw ended(null);
            case UNKNOWN -> throw unknownVersion(named);
        }
        return named;
    }

    /** The answer of a team review request for a version that ended, so a trial of it answers alike. */
    static ReviewRequestRejected ended(@Nullable Throwable cause) {
        return new ReviewRequestRejected(
                ReviewRequestRejected.Reason.ITEM_INELIGIBLE, ReviewRefusal.VERSION_ENDED, null, cause);
    }
}
