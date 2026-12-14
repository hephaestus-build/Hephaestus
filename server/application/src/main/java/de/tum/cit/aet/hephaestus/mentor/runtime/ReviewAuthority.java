package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.core.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.core.auth.spi.CommittedConsentQuery;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEvent.Reason;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewSeals;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackProducer;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Whether a scope may still act on a sealed review: database only, and it denies by default. The personal scope needs
 * what the seal needed (ADR 0160): the account's write fence, an active account with an explicit AI choice, a current,
 * visible membership, and the review still pinned to the mentor by this event's own job. Comments on the work do not
 * count: they govern only the copy on the work, which the feedback gate checks. It takes the fence, then the membership
 * row, both shared, so a leave, a hide or a change of the AI choice commits after the caller or refuses it.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewAuthority {
    private final PersonDataWriteFence fence;
    private final CommittedConsentQuery consents;
    private final AccountMembershipQuery memberships;
    private final ReviewSeals seals;

    /** Why the scope may not act on the review now, or empty when it may. MANDATORY. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Reason> refusal(ReviewScope scope, SealedReviewRef review) {
        return switch (scope) {
            case ReviewScope.Personal(long account) -> personal(account, review);
            // The team's mentor has no authority check yet, so a team review is never admitted here.
            case ReviewScope.Team ignored -> Optional.of(Reason.TEAM_NOT_ADMITTED);
            // A work place has no person to ask: only the pin of this event's own job admits it.
            case ReviewScope.WorkPlace ignored ->
                seals.sealedFor(review, FeedbackProducer.WORK_PLACE)
                        ? Optional.empty()
                        : Optional.of(Reason.EVENT_MISMATCH);
        };
    }

    private Optional<Reason> personal(long account, SealedReviewRef review) {
        if (!fence.holdForAccountWrite(account)) return Optional.of(Reason.OWNER_REFUSED);
        // The fence holds the account row, so these values hold until the caller commits.
        var consent = consents.committedConsent(account).orElse(null);
        if (consent == null
                || consent.status() != Account.Status.ACTIVE
                || consent.aiChoice() == null
                || consent.aiChoice() == AiChoice.NO_AI) return Optional.of(Reason.AUTHOR_NOT_CONSENTING);
        if (!seals.sealedFor(review, FeedbackProducer.MENTOR)) return Optional.of(Reason.EVENT_MISMATCH);
        if (!memberships.holdActiveVisibleMember(review.workspaceId(), account))
            return Optional.of(Reason.AUTHOR_NOT_MEMBER);
        return Optional.empty();
    }
}
