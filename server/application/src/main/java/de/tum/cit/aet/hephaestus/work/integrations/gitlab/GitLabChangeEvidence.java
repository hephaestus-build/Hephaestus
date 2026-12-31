package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabChangeEvidenceRepository.Kinds;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabChangeEvidenceRepository.WorkRow;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.GitLabGeneralWords;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.spi.ToolChangeEvidence;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * What the evidence of a review shows of a GitLab issue or merge request. GitLab names no single check runs for the
 * head, so {@link Work#checks} is always empty.
 */
@Component
@RequiredArgsConstructor
class GitLabChangeEvidence implements ToolChangeEvidence {
    private static final Kinds KINDS = new Kinds(
            ScmItemEvents.PULL_REQUEST_REVIEW.value(),
            ScmItemEvents.PULL_REQUEST.value(),
            ScmItemEvents.ISSUE.value(),
            ScmItemEvents.REPOSITORY.value());

    private final GitLabChangeEvidenceRepository rows;

    @Override
    public Optional<Work> work(long workspaceId, long connectionId, long itemId, String tool, boolean header) {
        if (!IntegrationKind.GITLAB.name().equals(tool)) return Optional.empty();
        return rows.findWork(workspaceId, connectionId, itemId, tool, KINDS).map(GitLabChangeEvidence::work);
    }

    private static Work work(WorkRow row) {
        var state = GitLabGeneralWords.checks(row.getPipelineSha(), row.getPipelineStatus());
        return new Work(
                row.getId(),
                row.getProviderId(),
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
        return rows.hasBoundedNotes(workspaceId, connectionId, ScmItemEvents.PULL_REQUEST.value(), changeId);
    }

    @Override
    public List<ThreadState> thread(long workspaceId, long connectionId, long changeId, long threadId) {
        return rows
                .findThread(workspaceId, connectionId, ScmItemEvents.PULL_REQUEST.value(), changeId, threadId)
                .stream()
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
