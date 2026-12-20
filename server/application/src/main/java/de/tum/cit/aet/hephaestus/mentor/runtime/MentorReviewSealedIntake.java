package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.CommittedConsentQuery;
import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.SealedReviewHandoff.Outcome;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.SealedReviewHandoff.Refusal;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.SealedReviewHandoff.SealedReview;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.SealedReviewHandoff.SealedWorkPlaceReview;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.SealedReviewHandoff.WorkPlaceAdmission;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.SealedTeamReviewHandoff.SealedTeamReview;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.SealedTeamReviewHandoff.TeamAdmission;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.ProjectTeams;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Binds a sealed review's mailbox event to its reviewed account (ADR 0160). The seal holds the copy fence shared, the job
 * and the review. Then this takes the account's write fence, rereads the account under it, and holds the membership
 * row, in that order, so a leave, a hide, a status change or a preference change commits after the seal or refuses it.
 * The seal named the account, so its owner is stored, not a principal.
 *
 * <p>For a team's review (ADR 0165), it locks the team's members before the seal holds the submitted version, then
 * binds the event to the team. The workspace is held before any team or member row, as a purge, a removal and a leave
 * lock them. It reads no member's AI choice: whether team work may reach a model is the workspace's rule.
 *
 * <p>For a work place's review (ADR 0160, amendment of 2026-12-08), it binds the event to the workspace and the reviewed
 * item, and to no account. It reads no person's row: the event holds IDs only, and the mentor that decides on it reads
 * only the review's scoped handoff.
 */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class MentorReviewSealedIntake {
    private final PersonDataWriteFence fence;
    private final PersonDataCopyFence copies;
    private final CommittedConsentQuery consents;
    private final AccountMembershipQuery memberships;
    private final OwnerScope owners;
    private final MentorEventRepository events;
    private final ProjectTeams teams;
    private final WorkspaceLocks workspaces;
    private final Clock clock;

    public Outcome admit(SealedReview sealed) {
        long account = sealed.accountId();
        // The seal holds the copy fence shared, so an erasure that starts now waits for this event's commit.
        if (!copies.heldForCapture())
            throw new IllegalStateException("A sealed review's event needs the seal's copy fence");
        if (!fence.holdForAccountWrite(account)) return new Outcome.Refused(Refusal.OWNER_REFUSED);
        // The fence share-locks the account row, so the committed values hold until the seal commits. A cached account
        // that the seal loaded earlier could predate a withdrawn choice, so this reads the row itself.
        var consent = consents.committedConsent(account).orElse(null);
        if (consent == null || consent.status() != Account.Status.ACTIVE)
            return new Outcome.Refused(Refusal.AUTHOR_INACTIVE);
        if (consent.aiChoice() == null || consent.aiChoice() == AiChoice.NO_AI)
            return new Outcome.Refused(Refusal.AUTHOR_NOT_CONSENTING);
        if (!memberships.holdActiveVisibleMember(sealed.workspaceId(), account))
            return new Outcome.Refused(Refusal.AUTHOR_NOT_MEMBER);
        owners.ofJob(account);
        // A random id keeps the review key the only unique key that two seals of one review can meet, so the
        // targeted conflict absorbs every race between them, and a provider event's keys are never absorbed.
        UUID id = UUID.randomUUID();
        if (events.insertReviewSealed(id, sealed, clock.instant()) == 1) return new Outcome.Admitted(id);
        // The review has an event. Only the same owner, job and admission is this seal again; row-level security hides
        // another owner's event, so that is a mismatch too.
        return events.findReviewSealed(sealed)
                .<Outcome>map(existing -> new Outcome.Admitted(UUID.fromString(existing)))
                .orElse(new Outcome.Refused(Refusal.EVENT_MISMATCH));
    }

    public List<Long> lockMembers(long workspaceId, UUID teamId) {
        // The seal holds the copy fence shared, so an erasure of a member waits for the seal, or committed before it.
        if (!copies.heldForCapture()) throw new IllegalStateException("A team seal needs the seal's copy fence");
        // The workspace before any team row: a purge holds it first, then deletes the teams. An inactive workspace has
        // no current team.
        if (!workspaces.holdActive(workspaceId)) return List.of();
        return teams.lockCurrentMembers(workspaceId, teamId).stream()
                .map(ProjectTeams.Member::accountId)
                .toList();
    }

    public TeamAdmission admitTeam(SealedTeamReview sealed) {
        if (!copies.heldForCapture()) throw new IllegalStateException("A team review's event needs the seal's fence");
        owners.ofTeamJob(sealed.workspaceId(), sealed.teamId());
        // A random id keeps the review key the only unique key that two seals of one review can meet.
        UUID id = UUID.randomUUID();
        if (events.insertTeamReviewSealed(id, sealed, clock.instant()) == 1) return new TeamAdmission.Admitted(id);
        return events.findTeamReviewSealed(sealed)
                .<TeamAdmission>map(existing -> new TeamAdmission.Admitted(UUID.fromString(existing)))
                .orElse(new TeamAdmission.Mismatched());
    }

    public WorkPlaceAdmission admitWorkPlace(SealedWorkPlaceReview sealed) {
        if (!copies.heldForCapture())
            throw new IllegalStateException("A work place's review event needs the seal's copy fence");
        owners.ofWorkPlaceJob(sealed.workspaceId(), sealed.workPlaceId());
        // A random id keeps the review key the only unique key that two seals of one review can meet.
        UUID id = UUID.randomUUID();
        if (events.insertWorkPlaceReviewSealed(id, sealed, clock.instant()) == 1)
            return new WorkPlaceAdmission.Admitted(id);
        // Row-level security hides another owner's event, so a person's or a team's event of the review mismatches.
        return events.findWorkPlaceReviewSealed(sealed)
                .<WorkPlaceAdmission>map(existing -> new WorkPlaceAdmission.Admitted(UUID.fromString(existing)))
                .orElse(new WorkPlaceAdmission.Mismatched());
    }
}
