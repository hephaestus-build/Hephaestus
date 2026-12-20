package de.tum.cit.aet.hephaestus.integration.scm.gitlab.pullrequestreviewcomment;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.integration.scm.domain.capture.ScmDiscussionSource;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.Issue.UnstoredNotes;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabProperties;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.issuecomment.GitLabNoteSyncService;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.pullrequestreview.RefusedReviewRetry;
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
    public Outcome read(long workspaceId, Target target) {
        if (clients.isRateLimitCritical(workspaceId)) return Outcome.RATE_LIMITED;
        // The merge request sync needs the repository and its provider after the query closes.
        Issue work = issues.findDiscussionTarget(workspaceId, target.id()).orElse(null);
        if (work == null || !target.equals(Target.of(work))) return Outcome.NOT_ADMITTED;
        var repository = work.requireRepository();
        var read = admission.capture(workspaceId, repository).orElse(null);
        if (read == null) return Outcome.NOT_ADMITTED;
        if (work instanceof PullRequest pull) {
            try {
                return discussions
                        .syncDiscussionsForMergeRequest(workspaceId, repository, target.number(), pull, read)
                        .outcome();
            } catch (RefusedReviewRetry.Failed missing) {
                return Outcome.NOTE_NOT_STORED;
            }
        }
        var response = clients.forScope(workspaceId)
                .documentName("GetIssueNotes")
                .variable("fullPath", target.repositoryPath())
                .variable("iid", String.valueOf(target.number()))
                .variable("first", 50)
                .execute()
                .block(properties.graphqlTimeout());
        if (response == null) return Outcome.PROVIDER_ERROR;
        if (!response.isValid() || !response.getErrors().isEmpty())
            return ScmGraphQlRead.rateLimited(response) ? Outcome.RATE_LIMITED : Outcome.PROVIDER_ERROR;
        if (!("gid://gitlab/Issue/" + work.getNativeId())
                .equals(response.field("project.issue.id").getValue())) return Outcome.NOT_ADMITTED;
        String path = "project.issue.notes";
        if (!(response.field(path + ".pageInfo.hasNextPage").getValue() instanceof Boolean more))
            return Outcome.PROVIDER_ERROR;
        if (more) return Outcome.PARTIAL_MORE_PAGES;
        var field = response.field(path + ".nodes");
        if (!(field.getValue() instanceof List<?>)) return Outcome.PROVIDER_ERROR;
        var nodes = field.toEntityList(new ParameterizedTypeReference<Map<String, Object>>() {});
        if (!(response.field(path + ".count").getValue() instanceof Integer count) || count != nodes.size())
            return Outcome.COUNT_MISMATCH;
        return admission
                .write(read, () -> {
                    boolean internal = false;
                    boolean refused = false;
                    for (var node : nodes) {
                        if (Boolean.TRUE.equals(node.get("internal"))) internal = true;
                        else if (!notes.processNoteNode(
                                node, work, read.connection().providerId(), workspaceId)) refused = true;
                    }
                    var unstored = UnstoredNotes.observed(internal, refused);
                    if (issues.recordIssueDiscussion(
                                    workspaceId,
                                    target.id(),
                                    work.getCommentsCount(),
                                    count,
                                    unstored,
                                    work.getDiscussionUnstoredNotes())
                            != 1) return Outcome.NOT_ADMITTED;
                    return Outcome.forNotes(unstored);
                })
                .orElse(Outcome.NOT_ADMITTED);
    }
}
