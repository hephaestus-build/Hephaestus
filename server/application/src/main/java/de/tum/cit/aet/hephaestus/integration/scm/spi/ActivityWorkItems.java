package de.tum.cit.aet.hephaestus.integration.scm.spi;

import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.ReviewDecision;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.RepositoryInfoDTO;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.UserInfoDTO;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** The pull requests and issues that the Activity pages show, as values. */
public interface ActivityWorkItems {

    /**
     * What is open for one member in the workspace's monitored repositories, most recently updated first.
     *
     * @param teamIds the member's teams in the workspace; a pull request that asks one of them for a review is a team
     *     review request
     * @param limit the most items each list holds
     */
    OpenWork openWork(long workspaceId, long memberId, Set<Long> teamIds, int limit);

    /** The pull requests and issues among {@code ids} that were not deleted upstream; an unknown id has no element. */
    List<WorkItem> available(Collection<Long> ids);

    /** The mirrored users among {@code userIds}; an unknown id has no element. */
    List<UserInfoDTO> people(Collection<Long> userIds);

    record WorkItem(
            long id,
            boolean pullRequest,
            int number,
            String title,
            Issue.State state,
            boolean draft,
            @Nullable ReviewDecision reviewDecision,
            @Nullable CheckState checks,
            @Nullable String htmlUrl,
            @Nullable RepositoryInfoDTO repository,
            @Nullable UserInfoDTO author,
            @Nullable Instant createdAt,
            @Nullable Instant updatedAt) {}

    /**
     * @param reviewers the pull request's reviewers besides its author; {@code null} for an issue
     * @param requestedTeams the member's teams that the pull request asks for a review; {@code null} outside team
     *     review requests
     */
    record OpenItem(
            WorkItem work,
            @Nullable List<Reviewer> reviewers,
            @Nullable List<TeamRequest> requestedTeams) {}

    /** @param hasMore whether more work exists than the list holds */
    record OpenList(List<OpenItem> items, boolean hasMore) {}

    record OpenWork(OpenList reviewRequests, OpenList teamReviewRequests, OpenList pullRequests, OpenList issues) {}

    record Reviewer(UserInfoDTO user, Standing standing) {}

    record TeamRequest(long teamId, String name) {}

    /** Where a reviewer's review stands. */
    enum Standing {
        REQUESTED,
        COMMENTED,
        APPROVED,
        CHANGES_REQUESTED
    }
}
