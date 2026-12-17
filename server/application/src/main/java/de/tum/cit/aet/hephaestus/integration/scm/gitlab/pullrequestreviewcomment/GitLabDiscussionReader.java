package de.tum.cit.aet.hephaestus.integration.scm.gitlab.pullrequestreviewcomment;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.scm.domain.capture.ScmDiscussionSource;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequestRepository;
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
    private final PullRequestRepository pulls;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public void read(long workspaceId, Target target) {
        if (clients.isRateLimitCritical(workspaceId)) return;
        // The merge request sync needs the repository and its provider after the query closes.
        Issue work = target.pullRequest()
                ? pulls.findByIdWithAuthorAndRepository(target.id()).orElseThrow()
                : issues.findByIdWithRepository(target.id()).orElseThrow();
        if (!target.equals(Target.of(work))) return;
        var repository = work.requireRepository();
        var read = admission.capture(workspaceId, repository).orElse(null);
        if (read == null) return;
        if (work instanceof PullRequest pull) {
            discussions.syncDiscussionsForMergeRequest(workspaceId, repository, target.number(), pull, read);
            return;
        }
        var response = clients.forScope(workspaceId)
                .documentName("GetIssueNotes")
                .variable("fullPath", target.repositoryPath())
                .variable("iid", String.valueOf(target.number()))
                .variable("first", 50)
                .execute()
                .block(properties.graphqlTimeout());
        if (response == null || !response.isValid() || !response.getErrors().isEmpty()) return;
        String path = "project.issue.notes";
        if (!Boolean.FALSE.equals(response.field(path + ".pageInfo.hasNextPage").getValue())) return;
        var field = response.field(path + ".nodes");
        if (!(field.getValue() instanceof List<?>)) return;
        var nodes = field.toEntityList(new ParameterizedTypeReference<Map<String, Object>>() {});
        if (!(response.field(path + ".count").getValue() instanceof Integer count) || count != nodes.size()) return;
        admission.runWrite(read, () -> {
            for (var node : nodes) {
                if (!notes.processNoteNode(node, work, read.connection().providerId(), workspaceId)) return;
            }
            issues.supplyCommentCount(target.id(), count);
        });
    }
}
