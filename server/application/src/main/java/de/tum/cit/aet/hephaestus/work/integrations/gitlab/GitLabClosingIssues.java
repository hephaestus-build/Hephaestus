package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.GitLabClosingIssueClient;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.GitLabMergeRequestProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.GitLabMergeRequestProcessor.StoredVersion;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.sync.WorkReadTarget;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Reads for a review the issues that a merge request closes, if the stored list does not have them all. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
@RequiredArgsConstructor
class GitLabClosingIssues {
    private final MergeRequestRepository mergeRequests;
    private final GitLabIssueRepository issues;
    private final GitLabMergeRequestProcessor processor;
    private final GitLabClosingIssueClient client;
    private final GitLabProjectAdmission admission;

    /**
     * The caller holds no transaction. A failed read stores nothing, so the list stays unread. A limit of GitLab and the
     * end of the connection come out as they are, so the review does not go on without the list.
     *
     * @return whether the stored list may have changed
     */
    boolean fetchMissing(ItemSnapshot pinned) {
        var item = pinned.item();
        Long connection = item.connectionId();
        if (connection == null || !item.kind().isChange()) return false;
        var request = mergeRequests
                .selected(item.workspaceId(), connection, item.itemId(), item.kind())
                .orElse(null);
        // Nobody read the list for the content of now, or an issue of it was not stored then.
        if (request == null
                || request.getDeletedAt() != null
                || Objects.equals(
                        request.currentClosingIssuesListed(),
                        issues.findClosedBy(item.workspaceId(), connection, item.itemId())
                                .size())) return false;
        var readFor = new StoredVersion(request.getNativeId(), request.getHeadSha(), request.getUpdatedAt());
        var project = request.getProject();
        return WorkReadTarget.withConnection(item.workspaceId(), connection, () -> {
            var read = admission.capture(item.workspaceId(), project).orElse(null);
            if (read == null || read.connection().connectionId() != connection) return false;
            var closing = client.closesIssues(
                    item.workspaceId(),
                    project.getNativeId(),
                    request.getIid(),
                    new GitLabClosingIssueClient.Reviewed(
                            request.getHeadSha(), request.getTitle(), request.getDescription()));
            return closing != null
                    && admission.runWrite(
                            read,
                            () -> processor.replaceClosingIssues(
                                    item.workspaceId(), project, request.getIid(), closing, readFor, null));
        });
    }
}
