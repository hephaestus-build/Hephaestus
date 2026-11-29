package de.tum.cit.aet.hephaestus.integration.submission;

import de.tum.cit.aet.hephaestus.core.exception.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.project.spi.ProjectTeams;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceQueries;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Withdraws a version at the request of the member who submitted it. Until the course owner decides who else may
 * (ADR 0165, open questions), nobody else can. A withdrawal cannot be undone: the member submits the work again.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamVersionWithdrawals {

    private static final Logger log = LoggerFactory.getLogger(TeamVersionWithdrawals.class);

    private final TeamItemVersionRepository versions;
    private final WorkspaceQueries workspaces;
    private final WorkspaceLocks workspaceLocks;
    private final PersonDataWriteFence writes;
    private final ProjectTeams teams;
    private final PrivacyJournal journal;

    /**
     * Ends the version, which deletes its content; the database and its jobs then delete what rests on it. A version
     * that has already ended stays as it is.
     *
     * <p>Locks, in this order: the workspace, the account, the team's key, the member row, the team, the version. Each
     * wait is bounded, and a busy row fails the request as a conflict.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void withdraw(long workspaceId, UUID teamId, UUID versionId, long accountId) {
        boolean admitted = workspaceLocks.holdActive(workspaceId)
                && workspaces
                        .findById(workspaceId)
                        .filter(workspace -> workspace.features().teamMentorEnabled())
                        .isPresent()
                && writes.holdForAccountRecordWrite(accountId)
                && teams.lockCurrentMember(workspaceId, teamId, accountId);
        // One answer for each refusal, as for a version that does not exist.
        if (!admitted) throw notFound(versionId);
        var version = versions.lockOfTeam(workspaceId, teamId, versionId).orElseThrow(() -> notFound(versionId));
        if (!Objects.equals(version.submittedBy(), accountId)) {
            throw new AccessForbiddenException("Only the person who submitted this version can withdraw it.");
        }
        Map<String, Object> fact = Map.of("workspaceId", workspaceId, "versionId", versionId);
        if (versions.withdraw(workspaceId, versionId) == 0) {
            // A repeated request answers only once the first one's recovery record is stored.
            journal.confirmPending(PrivacyJournalKind.TEAM_VERSION_WITHDRAWN, fact);
            return;
        }
        // A restore of an older backup withdraws the version again.
        journal.record(PrivacyJournalKind.TEAM_VERSION_WITHDRAWN, fact);
        log.info("team.withdrawal: withdrew a version: workspaceId={}, versionId={}", workspaceId, versionId);
    }

    private static EntityNotFoundException notFound(UUID versionId) {
        return new EntityNotFoundException("TeamItemVersion", versionId.toString());
    }
}
