package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedTeamReviewHandoff.SealedTeamReview;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedTeamReviewHandoff.TeamAdmission;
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
 * Locks team members before the submitted version and binds the seal's event to the team. A purge, a removal and a
 * leave take the workspace before any team or member row. The workspace decides whether team work may reach a model.
 */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class MentorReviewSealedIntake {
    private final PersonDataCopyFence copies;
    private final OwnerScope owners;
    private final MentorEventRepository events;
    private final ProjectTeams teams;
    private final WorkspaceLocks workspaces;
    private final Clock clock;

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
}
