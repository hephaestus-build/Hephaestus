package de.tum.cit.aet.hephaestus.work.integration.submission.adapter;

import de.tum.cit.aet.hephaestus.core.privacy.spi.RestoredTeamWork;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integration.submission.TeamItemVersionRepository;
import de.tum.cit.aet.hephaestus.work.integration.submission.TeamProjectWorkEndRepository;
import de.tum.cit.aet.hephaestus.work.integration.submission.TeamWorkRetentionRepository;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.ProjectTeamMembership;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamWorkRecoveryAdapter implements RestoredTeamWork {
    private final TeamItemVersionRepository versions;
    private final TeamWorkRetentionRepository retention;
    private final TeamProjectWorkEndRepository projectEnds;
    private final ProjectTeamMembership teams;

    @Override
    public boolean withdrawAgain(long workspaceId, UUID versionId) {
        return versions.withdraw(workspaceId, versionId) > 0;
    }

    @Override
    public int deleteDepartedNotesAgain(long workspaceId, long accountId) {
        return versions.deleteNotesSubmittedBy(workspaceId, accountId);
    }

    @Override
    @Transactional
    public void changeDefaultProjectEndAgain(
            long workspaceId, @Nullable LocalDate defaultProjectEndsOn, @Nullable Instant keepUntil) {
        if (defaultProjectEndsOn == null || keepUntil == null) {
            retention.delete(workspaceId);
            return;
        }
        retention.save(workspaceId, defaultProjectEndsOn);
        retention.shorten(workspaceId, keepUntil);
    }

    @Override
    @Transactional
    public void changeTeamProjectEndAgain(
            long workspaceId, UUID teamId, @Nullable LocalDate endsOn, @Nullable Instant keepUntil) {
        if (endsOn == null || keepUntil == null) {
            projectEnds.delete(workspaceId, teamId);
            return;
        }
        // No row for a team that the restore does not hold or that is removed; shortening then finds no version.
        if (teams.isStandingTeam(workspaceId, teamId)) projectEnds.save(workspaceId, teamId, endsOn);
        projectEnds.shorten(workspaceId, teamId, keepUntil);
    }
}
