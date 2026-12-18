package de.tum.cit.aet.hephaestus.project;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamReviewObservations;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamReviewObservations.Latest;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissionRefusedException;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions.Item;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamSubmissions.Sender;
import de.tum.cit.aet.hephaestus.project.ProjectTeamMemberRepository.AccountTeam;
import de.tum.cit.aet.hephaestus.project.dto.HostNodeFeedbackDTO;
import de.tum.cit.aet.hephaestus.project.dto.HostNodeFeedbackDTO.HostNodeReviewDTO;
import de.tum.cit.aet.hephaestus.project.dto.HostTeamDTO;
import de.tum.cit.aet.hephaestus.project.dto.HostTeamDetailDTO;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceMemberships;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceSummaryQuery;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The teams that an editor host's session may act for. One session covers every team of its account across workspaces,
 * so the host asks which they are, and names the chosen team and its workspace in the path of every later call
 * ({@link WorkspaceHostTeamController}).
 */
@RestController
@ConditionalOnServerRole
@RequestMapping("/host/teams")
@Tag(name = "Host")
@SecurityRequirement(name = "hostSession")
@RequiredArgsConstructor
public class HostTeamController {

    private final ProjectTeamMemberRepository members;
    private final WorkspaceMemberships workspaceMembers;
    private final WorkspaceSummaryQuery workspaces;
    private final TeamSubmissions submissions;
    private final TeamReviewObservations reviews;

    @GetMapping
    @Operation(
            operationId = "listHostTeams",
            summary = "List the team projects this session may act for",
            description = "The teams of the session's account that are not removed, in active workspaces with the team"
                    + " mentor on where the account is still a member, in name order: each team that the"
                    + " team's own read answers.")
    public List<HostTeamDTO> list(@AuthenticationPrincipal HostSessionPrincipal session) {
        var standing = standing(session);
        var names = workspaces.findAllByIds(
                standing.stream().map(AccountTeam::workspaceId).collect(Collectors.toSet()));
        return standing.stream()
                .filter(team -> names.containsKey(team.workspaceId()))
                .map(team -> {
                    var workspace = Objects.requireNonNull(names.get(team.workspaceId()));
                    return new HostTeamDTO(team.teamId(), team.teamName(), workspace.slug(), workspace.displayName());
                })
                .toList();
    }

    @GetMapping("/latest-review")
    @Operation(
            operationId = "getHostNodeFeedback",
            summary = "Find the latest review of work that held an editor node",
            description = "Of the teams that the team list answers, each item whose available version holds the node"
                    + " as an element. Of those items, the latest review that the item's team read names, the one"
                    + " asked for last. The answer has no review where none exists and where the account may read"
                    + " none, so it never tells whether another team's review exists.")
    public HostNodeFeedbackDTO latestReview(
            @AuthenticationPrincipal HostSessionPrincipal session,
            @Parameter(description = "The element id of the node, such as a Figma node id") @RequestParam String node) {
        @Nullable AccountTeam newestTeam = null;
        @Nullable Item newestItem = null;
        @Nullable Latest newest = null;
        for (var team : standing(session)) {
            List<Item> items;
            try {
                items = submissions.itemsWithElement(
                        new Sender(team.workspaceId(), team.teamId(), session.accountId()), node);
            } catch (TeamSubmissionRefusedException leftMeanwhile) {
                // The account left the team after the list read it: it may read none of the team's reviews.
                continue;
            }
            var latest = reviews.latest(
                    team.workspaceId(),
                    team.teamId(),
                    session.accountId(),
                    items.stream()
                            .limit(HostTeamDetailDTO.REVIEWED_ITEMS)
                            .map(Item::itemId)
                            .toList());
            for (var item : items) {
                var review = latest.get(item.itemId());
                if (review != null && (newest == null || review.requestedAt().isAfter(newest.requestedAt()))) {
                    newestTeam = team;
                    newestItem = item;
                    newest = review;
                }
            }
        }
        if (newestTeam == null || newestItem == null || newest == null) return new HostNodeFeedbackDTO(null);
        var workspace =
                workspaces.findAllByIds(Set.of(newestTeam.workspaceId())).get(newestTeam.workspaceId());
        if (workspace == null) return new HostNodeFeedbackDTO(null);
        return new HostNodeFeedbackDTO(new HostNodeReviewDTO(
                workspace.slug(), newestTeam.teamId(), newestItem.itemId(), newest.reviewId(), newest.requestedAt()));
    }

    /** The account's teams that every team-scoped host read admits now. */
    private List<AccountTeam> standing(HostSessionPrincipal session) {
        return members.findStandingTeamsOfAccount(session.accountId()).stream()
                .filter(team -> workspaceMembers
                                .activeRole(team.workspaceId(), session.accountId())
                                .isPresent()
                        && workspaces
                                .findState(team.workspaceId())
                                .filter(WorkspaceSummaryQuery.WorkspaceState::active)
                                .isPresent()
                        && submissions.admits(new Sender(team.workspaceId(), team.teamId(), session.accountId())))
                .toList();
    }
}
