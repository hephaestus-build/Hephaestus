package de.tum.cit.aet.hephaestus.work.integration.submission;

import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.core.web.TimeUuidCursor;
import de.tum.cit.aet.hephaestus.work.integration.submission.dto.TeamVersionDTO;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.time.Instant;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The versions that a project team submitted, for its current members. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamVersionHistory {

    /** Before every version: no submission is later, and no UUID sorts higher. */
    private static final TimeUuidCursor NEWEST =
            new TimeUuidCursor(Instant.parse("9999-12-31T23:59:59Z"), new UUID(-1, -1));

    private final TeamItemVersionRepository versions;
    private final WorkspaceQueries workspaces;
    private final ContentAudienceGuard guard;

    /**
     * One page, newest submission first. An ended version stays in the list without its title, and the list never says
     * why it ended. Every refusal reads as a team project that does not exist.
     */
    @Transactional(readOnly = true)
    public CursorPageDTO<TeamVersionDTO> list(
            long workspaceId, UUID teamId, long accountId, @Nullable String cursor, int size) {
        // The guard refuses while team mentoring is off.
        boolean admitted = workspaces
                        .findById(workspaceId)
                        .filter(WorkspaceQueries.ReviewWorkspace::active)
                        .isPresent()
                && guard.mayReadTeam(workspaceId, teamId, accountId);
        if (!admitted) throw new EntityNotFoundException("Team project", teamId.toString());
        var given = TimeUuidCursor.decode(cursor);
        var position = given == null ? NEWEST : given;
        var rows = versions.findOfTeamBefore(workspaceId, teamId, position.at(), position.id(), size + 1);
        var page = rows.subList(0, Math.min(size, rows.size()));
        return new CursorPageDTO<>(
                page, rows.size() > size ? positionOf(page.getLast()).encode() : null);
    }

    private static TimeUuidCursor positionOf(TeamVersionDTO version) {
        return new TimeUuidCursor(version.submittedAt(), version.versionId());
    }
}
