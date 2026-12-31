package de.tum.cit.aet.hephaestus.work.integrations.github;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.spi.ToolChangeEvidence;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** What the evidence of a review shows of a GitHub issue or pull request. */
@Component
@RequiredArgsConstructor
class GitHubChangeEvidence implements ToolChangeEvidence {
    private final GitHubChangeEvidenceRepository rows;

    @Override
    public Optional<Work> work(long workspaceId, long connectionId, long itemId, String tool, boolean header) {
        if (!IntegrationKind.GITHUB.name().equals(tool)) return Optional.empty();
        return rows.findWork(
                        workspaceId,
                        connectionId,
                        itemId,
                        tool,
                        header,
                        ScmItemEvents.PULL_REQUEST_REVIEW.value(),
                        ScmItemEvents.PULL_REQUEST.value(),
                        ScmItemEvents.ISSUE.value(),
                        ScmItemEvents.REPOSITORY.value())
                .map(row -> new Work(
                        row.getId(),
                        row.getProviderId(),
                        row.getRepositoryId(),
                        row.getNameWithOwner(),
                        row.getRepositoryUrl(),
                        row.getHtmlUrl(),
                        row.getNumber(),
                        row.getTitle(),
                        row.getDraft(),
                        row.getBaseRefName(),
                        row.getHeadRefName(),
                        row.getHeadSha(),
                        row.getReadWholeAt(),
                        row.getChecksRuns(),
                        row.getChecksState(),
                        row.getChecksSha(),
                        row.getMergeStateStatus(),
                        row.getDiscussionReadWhole(),
                        null,
                        row.getDiscussionsObservedAt()));
    }

    @Override
    public boolean boundedComments(long workspaceId, long connectionId, long changeId) {
        return rows.hasBoundedComments(workspaceId, connectionId, ScmItemEvents.PULL_REQUEST.value(), changeId);
    }

    @Override
    public List<ThreadState> thread(long workspaceId, long connectionId, long changeId, long threadId) {
        return rows
                .findThread(workspaceId, connectionId, ScmItemEvents.PULL_REQUEST.value(), changeId, threadId)
                .stream()
                .map(row -> new ThreadState(
                        row.getId(),
                        row.getState(),
                        row.getResolutionChangedAt(),
                        row.getStartLine(),
                        row.getOriginalCommitId(),
                        row.getHtmlUrl()))
                .toList();
    }
}
