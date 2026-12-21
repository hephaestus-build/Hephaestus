package de.tum.cit.aet.hephaestus.workspaces.project;

import de.tum.cit.aet.hephaestus.platform.errors.RefusalProblem;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.HostSourceReviewDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.HostSourceReviewDTO.HostLatestReviewDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.HostTeamDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.HostTeamDetailDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.HostTeamDetailDTO.HostTeamItemDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.TeamWorkReads;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.TeamWorkReads.TeamItem;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.ErrorResponseException;

/** Reads the teams of an editor session and the work of its selected team. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class HostTeamQuery {
    private final ProjectTeamRepository teams;
    private final ProjectTeamMemberRepository members;
    private final WorkspaceMemberships workspaceMembers;
    private final WorkspaceSummaryQuery workspaces;
    private final TeamWorkReads work;

    List<HostTeamDTO> list(long accountId) {
        var standing = members.findStandingTeamsOfAccount(accountId).stream()
                .filter(team -> workspaceMembers
                                .activeRole(team.workspaceId(), accountId)
                                .isPresent()
                        && workspaces
                                .findState(team.workspaceId())
                                .filter(WorkspaceSummaryQuery.WorkspaceState::active)
                                .isPresent()
                        && work.admits(team.workspaceId(), team.teamId(), accountId))
                .toList();
        var names = workspaces.findAllByIds(standing.stream()
                .map(ProjectTeamMemberRepository.AccountTeam::workspaceId)
                .collect(Collectors.toSet()));
        return standing.stream()
                .filter(team -> names.containsKey(team.workspaceId()))
                .map(team -> {
                    var workspace = Objects.requireNonNull(names.get(team.workspaceId()));
                    return new HostTeamDTO(team.teamId(), team.teamName(), workspace.slug(), workspace.displayName());
                })
                .toList();
    }

    HostTeamDetailDTO read(WorkspaceContext workspace, UUID teamId, long accountId) {
        // A team that went away since the chain checked it answers like an unknown team.
        String name = teams.findStandingName(workspace.id(), teamId)
                .orElseThrow(() -> new ErrorResponseException(
                        RefusalProblem.UNKNOWN_TEAM.status(), RefusalProblem.UNKNOWN_TEAM.create(), null));
        // The items' read checks the membership again, as a submission does.
        var items = work.items(workspace.id(), teamId, accountId);
        var latest = work.latestReviews(
                workspace.id(),
                teamId,
                accountId,
                items.stream()
                        .limit(HostTeamDetailDTO.REVIEWED_ITEMS)
                        .map(TeamItem::itemId)
                        .toList());
        return new HostTeamDetailDTO(
                teamId,
                name,
                workspace.slug(),
                workspace.displayName(),
                items.stream()
                        .map(item -> HostTeamItemDTO.from(item, latest.get(item.itemId())))
                        .toList());
    }

    HostSourceReviewDTO latestReview(WorkspaceContext workspace, UUID teamId, long accountId, UUID source) {
        // The items' read checks the membership again, and leaves out the items that the member may not read.
        var items = work.itemsWithSource(workspace.id(), teamId, accountId, source);
        var latest = work.latestReviews(
                workspace.id(),
                teamId,
                accountId,
                items.stream().map(TeamItem::itemId).toList());
        // Items come newest submission first, so a key that a client sent twice answers its newest item.
        for (var item : items) {
            var review = latest.get(item.itemId());
            if (review != null)
                return new HostSourceReviewDTO(
                        new HostLatestReviewDTO(item.itemId(), review.reviewId(), review.requestedAt()));
        }
        return new HostSourceReviewDTO(null);
    }
}
