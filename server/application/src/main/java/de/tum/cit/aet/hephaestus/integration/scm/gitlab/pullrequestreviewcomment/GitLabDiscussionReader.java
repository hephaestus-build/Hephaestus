package de.tum.cit.aet.hephaestus.integration.scm.gitlab.pullrequestreviewcomment;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.scm.domain.capture.ScmDiscussionSource;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabProperties;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.issuecomment.GitLabNoteSyncService;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.workspace.GitLabProjectAdmission;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
@RequiredArgsConstructor
public class GitLabDiscussionReader implements ScmDiscussionSource {
    private final GitLabGraphQlClientProvider clients;
    private final GitLabProperties properties;
    private final GitLabProjectAdmission admission;
    private final GitLabDiscussionSyncService discussions;
    private final GitLabNoteSyncService notes;
    private final IssueRepository issues;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public void read(long workspaceId, Issue work) {
        var repository = work.requireRepository();
        var read = admission.capture(workspaceId, repository).orElse(null);
        if (read == null || clients.isRateLimitCritical(workspaceId)) return;
        boolean mergeRequest = work instanceof PullRequest;
        var requestedAt = GitLabDiscussionSyncService.readStart();
        var response = clients.forScope(workspaceId)
                .documentName(mergeRequest ? "GetMergeRequestDiscussions" : "GetIssueNotes")
                .variable("fullPath", repository.getNameWithOwner())
                .variable("iid", String.valueOf(work.getNumber()))
                .variable("first", 50)
                .execute()
                .block(properties.graphqlTimeout());
        if (response == null || !response.isValid() || !response.getErrors().isEmpty()) return;
        String path = mergeRequest ? "project.mergeRequest.discussions" : "project.issue.notes";
        if (!Boolean.FALSE.equals(response.field(path + ".pageInfo.hasNextPage").getValue())) return;
        var field = response.field(path + ".nodes");
        if (!(field.getValue() instanceof List<?>)) return;
        var nodes = field.toEntityList(new ParameterizedTypeReference<Map<String, Object>>() {});
        if (work instanceof PullRequest pull) {
            admission.runWrite(read, () -> discussions.storeForCapture(workspaceId, pull, nodes, requestedAt));
        } else {
            if (!(response.field(path + ".count").getValue() instanceof Integer count) || count != nodes.size())
                return;
            admission.runWrite(read, () -> {
                for (var node : nodes) {
                    if (!notes.processNoteNode(node, work, read.connection().providerId(), workspaceId)) return;
                }
                issues.supplyCommentCount(work.getId(), count);
            });
        }
    }
}
