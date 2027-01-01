package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ToolChangeEvidence;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabChangeEvidenceRepository.Kinds;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabChangeEvidenceRepository.WorkRow;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.GitLabGeneralWords;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * What the evidence of a review shows of a GitLab issue or merge request. GitLab names no single check runs for the
 * head, so {@link Work#checks} is always empty.
 */
@Component
@RequiredArgsConstructor
class GitLabChangeEvidence implements ToolChangeEvidence {
    private static final Kinds KINDS =
            new Kinds(ItemKind.GITLAB_MERGE_REQUEST, ItemKind.GITLAB_WORK_ITEM, ItemKind.GITLAB_PROJECT);

    private final GitLabChangeEvidenceRepository rows;

    @Override
    public List<UUID> superseded(long workspaceId, int limit) {
        return rows.superseded(workspaceId, KINDS.change(), limit);
    }

    @Override
    public Optional<Work> work(long workspaceId, long connectionId, long itemId, String tool, boolean header) {
        if (!IntegrationKind.GITLAB.name().equals(tool)) return Optional.empty();
        return rows.findWork(workspaceId, connectionId, itemId, tool, KINDS).map(GitLabChangeEvidence::work);
    }

    private static Work work(WorkRow row) {
        var state = GitLabGeneralWords.checks(row.getPipelineSha(), row.getPipelineStatus());
        return new Work(
                row.getId(),
                row.getServerId(),
                row.getProjectId(),
                row.getPathWithNamespace(),
                row.getProjectUrl(),
                row.getWebUrl(),
                row.getIid(),
                row.getTitle(),
                row.getDraft(),
                row.getTargetBranch(),
                row.getSourceBranch(),
                row.getHeadSha(),
                row.getReadWholeAt(),
                null,
                state == null ? null : state.name(),
                row.getPipelineSha(),
                GitLabGeneralWords.mergeState(row.getMergeStatus()),
                row.getDiscussionsReadWhole(),
                row.getDiscussionsUnstoredNotes(),
                row.getDiscussionsObservedAt());
    }

    @Override
    public boolean boundedComments(long workspaceId, long connectionId, long changeId) {
        return rows.hasBoundedNotes(workspaceId, connectionId, ItemKind.GITLAB_MERGE_REQUEST, changeId);
    }

    @Override
    public List<ThreadState> thread(long workspaceId, long connectionId, long changeId, long threadId) {
        return rows.findThread(workspaceId, connectionId, ItemKind.GITLAB_MERGE_REQUEST, changeId, threadId).stream()
                .map(row -> new ThreadState(
                        row.getId(),
                        Boolean.TRUE.equals(row.getResolved()) ? "RESOLVED" : "UNRESOLVED",
                        row.getResolutionChangedAt(),
                        row.getStartLine(),
                        row.getCommitSha(),
                        row.getWebUrl()))
                .toList();
    }
}
