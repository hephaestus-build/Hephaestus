package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.CommittedConsentQuery;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEvent.Reason;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewSeals;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackProducer;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamAiReviewCheck;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.ProjectTeams;
import de.tum.cit.aet.hephaestus.workspaces.spi.ActiveWorkspaceIds;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingUse;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Whether a scope may still act on a sealed review: database only, and it denies by default. The personal scope needs
 * what the seal needed (ADR 0160): the account's write fence, an active account that did not choose No AI, a current,
 * visible membership, and the review still pinned to the mentor by this event's own job. It holds the fence and the
 * membership row shared, then asks whether the workspace still permits the review for this person. A leave since the
 * review request ends that permission even if the person joined again. A pause allows intake to open the request
 * with the same deadline, 24 hours after the seal. {@link MentorAttempts} requires an active workspace to prepare
 * the attempt, call the model or store the result.
 * Comments on the work govern only the copy on the work, which the feedback gate checks.
 *
 * <p>The team scope needs the team to stand, the workspace's team mentor on, the team AI rule ({@link
 * TeamAiReviewCheck}, the review job's one read) permitting the review, and the review still pinned to the team
 * producer by this event's own job. It reads no member's AI choice: team AI is the course's rule. The caller already
 * holds the workspace row (position -1) and this check holds the team's row, so these values hold until the caller
 * commits. The check holds no member row: a caller that needs the team's members holds them itself.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewAuthority {
    private final Removals removals;
    private final CommittedConsentQuery consents;
    private final AccountMembershipQuery memberships;
    private final Members members;
    private final ReviewSnapshotQuery reviews;
    private final ReviewSeals seals;
    private final ProjectTeams teams;
    private final WorkspaceQueries workspaces;
    private final ActiveWorkspaceIds activeWorkspaces;
    private final TeamAiReviewCheck teamAi;
    private final ReviewAssignmentQuery assignments;

    /** Team and work place claims already hold the workspace as active. A personal claim reads it without a lock. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean waitingForWorkspace(ReviewScope scope, long workspace) {
        return scope instanceof ReviewScope.Personal && !activeWorkspaces.isActive(workspace);
    }

    /** Why the scope may not act on the review now, or empty when it may. MANDATORY. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Reason> refusal(ReviewScope scope, SealedReviewRef review) {
        return switch (scope) {
            case ReviewScope.Personal(long account) -> personal(account, review);
            case ReviewScope.Team team -> team(team, review);
            case ReviewScope.WorkPlace ignored -> workPlace(review);
        };
    }

    /**
     * A work place acts for no person, so the pin of this event's own job admits it. Yet its call sends the work of the
     * people that the review is about: one who chose No AI since the seal stops it, as they stop the review's own calls.
     */
    private Optional<Reason> workPlace(SealedReviewRef review) {
        if (!seals.sealedFor(review, FeedbackProducer.WORK_PLACE)) return Optional.of(Reason.EVENT_MISMATCH);
        return noAiChosen(review.workspaceId(), review.reviewId())
                ? Optional.of(Reason.AUTHOR_NOT_CONSENTING)
                : Optional.empty();
    }

    private boolean noAiChosen(long workspace, UUID review) {
        return assignments.people(workspace, review).stream()
                .flatMap(person -> consents.committedConsent(person).stream())
                .anyMatch(consent -> consent.aiChoice() == AiChoice.NO_AI);
    }

    /**
     * Why a team's sealed event may open no request, or empty when it may. The team's settings are left to the claim,
     * which asks them once the review has ended: one that is off only between the seal and that end then loses nothing.
     * MANDATORY.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Reason> openRefusal(ReviewScope.Team team, SealedReviewRef review) {
        var gone = standing(team, review);
        if (gone.isPresent()) return gone;
        return seals.sealedFor(review, FeedbackProducer.TEAM) ? Optional.empty() : Optional.of(Reason.EVENT_MISMATCH);
    }

    /** Holds the team's row: why the team is not there to have the review, or empty when it is. */
    private Optional<Reason> standing(ReviewScope.Team team, SealedReviewRef review) {
        if (review.workspaceId() != team.workspaceId()) return Optional.of(Reason.EVENT_MISMATCH);
        return teams.hold(team.workspaceId(), team.teamId())
                        .filter(ProjectTeams.Hold.STANDING::equals)
                        .isEmpty()
                ? Optional.of(Reason.TEAM_GONE)
                : Optional.empty();
    }

    private Optional<Reason> team(ReviewScope.Team team, SealedReviewRef review) {
        long workspace = team.workspaceId();
        var gone = standing(team, review);
        if (gone.isPresent()) return gone;
        // The team AI rule first: where it follows the team mentor setting, both refusals end the request the same way
        // as the claim's.
        if (!teamAi.permits(workspace, review.reviewId())) return Optional.of(Reason.TEAM_NOT_ADMITTED);
        boolean teamMentor = workspaces
                .findById(workspace)
                .map(found -> found.features().teamMentorEnabled())
                .orElse(false);
        if (!teamMentor) return Optional.of(Reason.FEATURE_OFF);
        if (!seals.sealedFor(review, FeedbackProducer.TEAM)) return Optional.of(Reason.EVENT_MISMATCH);
        return Optional.empty();
    }

    /**
     * Whether the people of the scope still allow feedback from the review. It only names why a request that ran out of
     * time wrote nothing, so it holds no membership row and a control pass waits for none. MANDATORY.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean stillAllowed(ReviewScope scope, long workspace, UUID review) {
        return switch (scope) {
            case ReviewScope.Personal(long account) ->
                removals.holdForAccount(account, Removals.AccountWrite.CONTENT)
                        && consenting(account)
                        && membershipRefusal(workspace, account, review).isEmpty();
            case ReviewScope.WorkPlace ignored -> !noAiChosen(workspace, review);
            case ReviewScope.Team ignored -> true;
        };
    }

    /** The caller holds the account row through the fence, so the answer holds until the caller commits. */
    private boolean consenting(long account) {
        return consents.committedConsent(account)
                .filter(consent -> consent.status() == Account.Status.ACTIVE && consent.aiChoice() != AiChoice.NO_AI)
                .isPresent();
    }

    private Optional<Reason> personal(long account, SealedReviewRef review) {
        if (!removals.holdForAccount(account, Removals.AccountWrite.CONTENT)) return Optional.of(Reason.OWNER_REFUSED);
        if (!consenting(account)) return Optional.of(Reason.AUTHOR_NOT_CONSENTING);
        if (!seals.sealedFor(review, FeedbackProducer.MENTOR)) return Optional.of(Reason.EVENT_MISMATCH);
        if (!memberships.holdActiveVisibleMember(review.workspaceId(), account))
            return Optional.of(Reason.AUTHOR_NOT_MEMBER);
        return membershipRefusal(review.workspaceId(), account, review.reviewId());
    }

    private Optional<Reason> membershipRefusal(long workspace, long account, UUID review) {
        var requestedAt = reviews.requestedAt(workspace, review).orElse(null);
        if (requestedAt == null) return Optional.of(Reason.AUTHOR_NOT_MEMBER);
        var work = new Members.Work(workspace, new Members.People(Set.of(account)), ServingUse.REVIEW, requestedAt);
        return switch (members.mayServe(work)) {
            case ServingAnswer.Go _, ServingAnswer.Wait _ -> Optional.empty();
            case ServingAnswer.PrivateEnd _ -> Optional.of(Reason.AUTHOR_NOT_CONSENTING);
            case ServingAnswer.Ended(var reason) ->
                Optional.of(
                        reason == ServingAnswer.EndReason.SWITCHED_OFF ? Reason.FEATURE_OFF : Reason.AUTHOR_NOT_MEMBER);
        };
    }
}
