package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolChangeEvidence;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubChangeEvidenceRepository.Kinds;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** What the evidence of a review shows of a GitHub issue or pull request. */
@Component
@RequiredArgsConstructor
class GitHubChangeEvidence implements ToolChangeEvidence {
    private static final Kinds KINDS = new Kinds(
            ItemKind.GITHUB_PULL_REQUEST_REVIEW,
            ItemKind.GITHUB_PULL_REQUEST,
            ItemKind.GITHUB_ISSUE,
            ItemKind.GITHUB_REPOSITORY);

    private final GitHubChangeEvidenceRepository rows;

    @Override
    public List<UUID> superseded(long workspaceId, int limit) {
        return rows.superseded(workspaceId, KINDS.change(), limit);
    }

    @Override
    public Optional<Work> work(long workspaceId, long connectionId, long itemId, String tool, boolean header) {
        if (!IntegrationKind.GITHUB.name().equals(tool)) return Optional.empty();
        return rows.findWork(workspaceId, connectionId, itemId, tool, header, KINDS)
                .map(row -> new Work(
                        row.getId(),
                        row.getServerId(),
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
        return rows.hasBoundedComments(workspaceId, connectionId, ItemKind.GITHUB_PULL_REQUEST, changeId);
    }

    @Override
    public List<ThreadState> thread(long workspaceId, long connectionId, long changeId, long threadId) {
        return rows.findThread(workspaceId, connectionId, ItemKind.GITHUB_PULL_REQUEST, changeId, threadId).stream()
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
