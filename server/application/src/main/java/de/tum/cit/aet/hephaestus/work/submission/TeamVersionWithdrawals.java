package de.tum.cit.aet.hephaestus.work.submission;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.ProjectTeams;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Withdraws a version at the request of any current member of its team, whoever submitted it. A withdrawal cannot be
 * undone: a member submits the work again. The team's work stays the team's to take back while team mentoring is off,
 * so the setting does not decide a withdrawal.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamVersionWithdrawals {

    private static final Logger log = LoggerFactory.getLogger(TeamVersionWithdrawals.class);

    private final TeamItemVersionRepository versions;
    private final WorkspaceLocks workspaceLocks;
    private final PersonDataWriteFence writes;
    private final ProjectTeams teams;
    private final PrivacyJournal journal;

    /**
     * Ends the version, which deletes its content; the database and its jobs then delete what rests on it. A version
     * that has already ended stays as it is.
     *
     * <p>Locks, in this order: the workspace, the account, the team's key, the member row, the team, the version
     * ({@code FOR NO KEY UPDATE}). Each wait is bounded, and a busy row fails the request as a conflict.
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void withdraw(long workspaceId, UUID teamId, UUID versionId, long accountId) {
        boolean admitted = workspaceLocks.holdActive(workspaceId)
                && writes.holdForAccountRecordWrite(accountId)
                && teams.lockCurrentMember(workspaceId, teamId, accountId);
        // One answer for each refusal, as for a version that does not exist.
        if (!admitted) throw notFound(versionId);
        if (versions.lockOfTeam(workspaceId, teamId, versionId).isEmpty()) throw notFound(versionId);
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
