package de.tum.cit.aet.hephaestus.practices.review;

import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.core.auth.spi.CommittedConsentQuery;
import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.integration.core.framework.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.integration.core.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemRef;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemSourceAccess;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.integration.core.spi.SourceReadAudience;
import de.tum.cit.aet.hephaestus.integration.core.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamItems;
import de.tum.cit.aet.hephaestus.practices.review.model.Review;
import de.tum.cit.aet.hephaestus.practices.review.model.ReviewItem;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewContentAvailability;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.practices.spi.TeamAiReviewCheck;
import de.tum.cit.aet.hephaestus.workspace.spi.TeamAiPermission;
import java.util.HashSet;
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
    /** A trial shows its outcome to the admin who started it, as feedback delivery shows a review result. */
    private static final SourceUsePurpose PURPOSE = SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY;

    private final ItemDescriptorRegistry descriptors;
    private final TeamItems teams;
    private final ContentAudienceGuard audience;
    private final SubmittedVersions submittedVersions;
    private final TeamAiReviewCheck teamAi;
    private final TeamAiPermission teamWorkRule;
    private final ReviewContentAvailability content;
    private final ProductItemQuery items;
    private final PersonProcessingSuppression suppression;
    private final ReviewRepository reviews;
    private final CommittedConsentQuery consents;
    private final List<ItemSourceAccess> sources;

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

    /**
     * What a trial read shows.
     *
     * @param report the stored report that the trial shows, or null when it shows nothing it found
     * @param withheld whether the trial shows nothing it found because the review routes withhold the content of the
     *     same work now, or its version ended, not because it found nothing
     * @param mayRead whether the requester may read what the trial found in detail. For team work it decides the
     *     outcome too ({@code PracticeTrialService.withTeamRule}); for other work, the problems and citations that an
     *     MCP client reads
     */
    record Shown(@Nullable String report, boolean withheld, boolean mayRead) {}

    /**
     * What the requester's read of the trial shows. The report goes as the results of a review of the same work go,
     * and it ends with its version.
     *
     * <ol>
     *   <li>The content checks come first.
     *   <li>The report is read from the database after them, never from the loaded trial: an erasure can clear the
     *       report before it clears the attribution that the checks read, and admission can store a report after the
     *       trial loaded.
     *   <li>The freezes of an erasure, of the report through content availability and of the trial's review jobs, are
     *       read again after the report: an erasure admitted after the first checks froze the report that this read
     *       holds. One that cleared the report and ended since leaves it unconfirmed below.
     *   <li>The rules of who may read it are read after that report: a report stored after a person changed their
     *       choice, after the requester left the team, or after the team AI rule turned off, is read under the
     *       changed rule.
     *   <li>The report is confirmed after the rules: a report cleared while the rules were read shows nothing.
     *   <li>The version is read last: a version can end by the database clock while an erasure clears that
     *       attribution, and an ended version stays ended.
     * </ol>
     *
     * @param members the trial's memberships, which name the people that the review attributes the item to
     */
    Shown read(long workspaceId, Review trial, List<ReviewItem> members, long accountId) {
        boolean withheld = withholdsContent(workspaceId, trial, members);
        var report = withheld
                ? null
                : reviews.findStoredReport(workspaceId, trial.getId()).orElse(null);
        if (report != null && (!content.available(workspaceId, trial.getId()) || jobsFrozen(members))) {
            withheld = true;
            report = null;
        }
        boolean mayRead = mayRead(workspaceId, trial, members, accountId);
        boolean stored = report != null && reviews.hasStoredReport(workspaceId, trial.getId());
        // A trial that stored no report, such as one that admission refused, ends with its version too.
        boolean ended = readEndedVersion(workspaceId, trial);
        if (stored && !ended) return new Shown(report, false, mayRead);
        return new Shown(null, withheld || ended, mayRead);
    }

    /**
     * Whether the review routes withhold the content of the trial's work now, or the work is gone. The work's source
     * must still permit the read as it permits a review result: a contributor who is blocked or restricted, a
     * repository that is no longer connected or monitored, or work marked deleted withholds it. The read is the
     * requester's own human read of an outcome, so a person's AI choice does not decide it here; {@link #mayRead}
     * decides the detail that a model reads. An erasure that froze one of the trial's review jobs withholds it
     * too; content availability holds the freeze of the trial's report itself.
     */
    private boolean withholdsContent(long workspaceId, Review trial, List<ReviewItem> members) {
        if (!content.available(workspaceId, trial.getId())) return true;
        if (jobsFrozen(members)) return true;
        var item = items.find(workspaceId, trial.getItemId()).orElse(null);
        if (item == null) return true;
        if (item.sourceId() != null
                && suppression.isSourceSuppressed(workspaceId, item.kind().value(), item.sourceId())) return true;
        return !sourcePermits(item);
    }

    /** Whether an erasure froze one of the review jobs that the members ran in. */
    private boolean jobsFrozen(List<ReviewItem> members) {
        var jobs = members.stream()
                .map(ReviewItem::getJobId)
                .filter(Objects::nonNull)
                .toList();
        return !jobs.isEmpty() && !suppression.suppressedReviewJobs(jobs).isEmpty();
    }

    /**
     * The check of the one adapter that owns the kind, as a review result reads it: a kind that no adapter or two
     * adapters claim is withheld. A team's item has no person's AI choice in its check, so its processing check is the
     * whole check.
     */
    private boolean sourcePermits(ItemRef item) {
        var owners = sources.stream()
                .filter(owner -> owner.kinds().contains(item.kind()))
                .toList();
        if (owners.size() != 1) return false;
        var owner = owners.getFirst();
        return item.kind().isTeamWork()
                ? owner.permits(item, PURPOSE)
                : owner.permits(item, PURPOSE, SourceReadAudience.HUMAN_RECORDED_STANDING);
    }

    /**
     * Whether the requester may read what the trial found in detail, as an MCP client sends it to the requester's own
     * model (ADR 0110, update of 2026-11-16). For a team's submitted work, the requester must still belong to the
     * team and the team AI rule must permit it (ADR 0118, amendment of 2026-12-09). For other work, every person whose
     * work it read chose Cloud and is not suppressed, and on one person's work only that person reads it (ADR 0110,
     * update of 2026-12-15). The people are those the review attributes the item to, as model routing reads them.
     * Work attributed to nobody, or to an account that is gone, has no one who chose Cloud.
     */
    private boolean mayRead(long workspaceId, Review trial, List<ReviewItem> members, long accountId) {
        var item = items.find(workspaceId, trial.getItemId()).orElse(null);
        if (item == null) return false;
        // A team's submitted work is the team's shared work: the team AI rule governs it, not each member's choice.
        if (trial.getAudience() == ReviewAudience.TEAM || item.kind().isTeamWork())
            return mayReadTeam(workspaceId, trial, accountId);
        var people = new HashSet<Long>();
        for (var member : members) {
            var developer =
                    member.getDetail() == null ? null : member.getDetail().get("developerId");
            if (developer == null || !developer.isIntegralNumber()) return false;
            people.add(developer.longValue());
        }
        if (people.isEmpty()) return false;
        // On one person's work, the answer would tell the caller that person's AI choice, which no staff path may
        // show (ADR 0125 decision 1). Only that person reads it.
        if (people.size() == 1 && !people.contains(accountId)) return false;
        return people.stream().allMatch(this::chosenCloud);
    }

    /** The review guard excludes private trials. Check membership in their receiving team directly. */
    private boolean mayReadTeam(long workspaceId, Review trial, long accountId) {
        var team = trial.getAudienceTeamId();
        return team != null
                && audience.mayReadTeam(workspaceId, team, accountId)
                && teamAi.permits(workspaceId, trial.getId());
    }

    /**
     * The choice comes from the account's row, not an account that this transaction already loaded. Only an active or
     * unclaimed account chose something that still counts, as the source check reads it: a blocked account, or one
     * that is being erased or is erased, did not.
     */
    private boolean chosenCloud(long developerId) {
        return !suppression.isAccountSuppressed(developerId)
                && consents.committedConsent(developerId)
                        .map(consent -> (consent.status() == Account.Status.ACTIVE
                                        || consent.status() == Account.Status.UNCLAIMED)
                                && consent.aiChoice() == AiChoice.CLOUD)
                        .orElse(false);
    }

    private static EntityNotFoundException unknownVersion(@Nullable UUID version) {
        return new EntityNotFoundException("Submitted version", version == null ? "newest" : version.toString());
    }

    /**
     * Whether the trial read a submitted version that can no longer be read. Nothing derived from a version outlives it
     * (ADR 0165), so the trial then shows nothing it found, even before the cleanup clears its report. A version that
     * the workspace does not know reads as ended.
     */
    private boolean readEndedVersion(long workspaceId, Review trial) {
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
