package de.tum.cit.aet.hephaestus.activity.overview;

import de.tum.cit.aet.hephaestus.activity.overview.dto.OpenWorkDTO;
import de.tum.cit.aet.hephaestus.activity.overview.dto.ReviewerDTO;
import de.tum.cit.aet.hephaestus.activity.overview.dto.ReviewerDTO.ReviewerState;
import de.tum.cit.aet.hephaestus.activity.overview.dto.TeamRefDTO;
import de.tum.cit.aet.hephaestus.activity.overview.dto.WorkItemDTO;
import de.tum.cit.aet.hephaestus.activity.overview.dto.WorkItemListDTO;
import de.tum.cit.aet.hephaestus.integration.scm.spi.ActivityWorkItems;
import de.tum.cit.aet.hephaestus.integration.scm.spi.ActivityWorkItems.OpenItem;
import de.tum.cit.aet.hephaestus.integration.scm.spi.ActivityWorkItems.OpenList;
import de.tum.cit.aet.hephaestus.integration.scm.spi.ActivityWorkItems.Reviewer;
import de.tum.cit.aet.hephaestus.integration.scm.spi.ActivityWorkItems.Standing;
import java.util.Comparator;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** What is open for one member right now. */
@Service
@RequiredArgsConstructor
public class OpenWorkService {

    /** Enough to see what is waiting; the provider's own lists are one link away. */
    static final int LIMIT = 50;

    /** Listed by {@link ReviewerState}, then by name. */
    private static final Comparator<ReviewerDTO> LISTED = Comparator.comparing(ReviewerDTO::state)
            .thenComparing(reviewer -> reviewer.user().name(), ActivityScopeResolver.NAMES)
            .thenComparing(reviewer -> reviewer.user().login(), ActivityScopeResolver.NAMES);

    private final ActivityWorkItems workItems;
    private final ActivityScopeResolver scopes;

    @Transactional(readOnly = true)
    public OpenWorkDTO openWork(long workspaceId, String login) {
        long memberId = scopes.memberId(workspaceId, login);
        var open = workItems.openWork(workspaceId, memberId, scopes.memberTeamIds(workspaceId, memberId), LIMIT);
        return new OpenWorkDTO(
                list(open.reviewRequests()),
                list(open.teamReviewRequests()),
                list(open.pullRequests()),
                list(open.issues()));
    }

    private static WorkItemListDTO list(OpenList work) {
        return new WorkItemListDTO(
                work.items().stream().map(OpenWorkService::item).toList(), work.hasMore());
    }

    private static WorkItemDTO item(OpenItem item) {
        WorkItemDTO dto = WorkItemDTO.from(item.work());
        List<Reviewer> reviewers = item.reviewers();
        if (reviewers != null) {
            dto = dto.withReviewers(reviewers.stream()
                    .map(reviewer -> new ReviewerDTO(reviewer.user(), state(reviewer.standing())))
                    .sorted(LISTED)
                    .toList());
        }
        var teams = item.requestedTeams();
        if (teams != null) {
            dto = dto.withRequestedTeams(teams.stream()
                    .map(team -> new TeamRefDTO(team.teamId(), team.name()))
                    .sorted(Comparator.comparing(TeamRefDTO::name, ActivityScopeResolver.NAMES))
                    .toList());
        }
        return dto;
    }

    private static ReviewerState state(Standing standing) {
        return switch (standing) {
            case REQUESTED -> ReviewerState.REQUESTED;
            case COMMENTED -> ReviewerState.COMMENTED;
            case APPROVED -> ReviewerState.APPROVED;
            case CHANGES_REQUESTED -> ReviewerState.CHANGES_REQUESTED;
        };
    }
}
