package de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequestreviewcomment;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issuecomment.GitLabNoteSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequestreview.RefusedReviewRetry;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmDiscussionRead;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmDiscussionSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue.UnstoredNotes;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.sync.WorkReadTarget;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
@RequiredArgsConstructor
public class GitLabDiscussionReader implements ScmDiscussionSource {
    private final GitLabGraphQlClientProvider clients;
    private final GitLabSyncProperties properties;
    private final GitLabProjectAdmission admission;
    private final GitLabDiscussionSyncService discussions;
    private final GitLabNoteSyncService notes;
    private final IssueRepository issues;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public ScmDiscussionRead read(long workspaceId, long connectionId, Target target) {
        return WorkReadTarget.withConnection(
                workspaceId, connectionId, () -> readDiscussion(workspaceId, connectionId, target));
    }

    private ScmDiscussionRead readDiscussion(long workspaceId, long connectionId, Target target) {
        // The merge request sync needs the repository and its provider after the query closes.
        Issue work = issues.findDiscussionTarget(workspaceId, target.id()).orElse(null);
        if (work == null || !target.equals(Target.of(work))) return ScmDiscussionRead.of(Outcome.NOT_ADMITTED);
        var repository = work.requireRepository();
        var read = admission.capture(workspaceId, repository).orElse(null);
        if (read == null || read.connection().connectionId() != connectionId)
            return ScmDiscussionRead.of(Outcome.NOT_ADMITTED);
        if (work instanceof PullRequest pull) {
            try {
                return discussions
                        .syncDiscussionsForMergeRequest(workspaceId, repository, target.number(), pull, read)
                        .read();
            } catch (RefusedReviewRetry.Failed missing) {
                return ScmDiscussionRead.of(Outcome.NOTE_NOT_STORED);
            }
        }
        var nodes = new ArrayList<Map<String, Object>>();
        var seen = new HashSet<String>();
        String path = "project.issue.notes";
        ClientGraphQlResponse response;
        String cursor = null;
        do {
            try {
                var request = clients.forConnection(
                                workspaceId, read.connection().fencingToken(), properties.graphqlTimeout())
                        .documentName("GetIssueNotes")
                        .variable("fullPath", target.repositoryPath())
                        .variable("iid", String.valueOf(target.number()))
                        .variable("first", 50);
                response = ScmGraphQlRead.execute(cursor == null ? request : request.variable("after", cursor));
            } catch (ProviderReply.ThrottleException limited) {
                return ScmDiscussionRead.failed(limited);
            }
            if (response == null) return ScmDiscussionRead.providerError("no response");
            String refusal = ScmGraphQlRead.refusal(response);
            if (refusal != null) return ScmDiscussionRead.providerError(refusal);
            if (!("gid://gitlab/Issue/" + work.getNativeId())
                    .equals(response.field("project.issue.id").getValue()))
                return ScmDiscussionRead.of(Outcome.NOT_ADMITTED);
            if (!(response.field(path + ".pageInfo.hasNextPage").getValue() instanceof Boolean more))
                return ScmDiscussionRead.providerError("unreadable notes.pageInfo.hasNextPage");
            var field = response.field(path + ".nodes");
            if (!(field.getValue() instanceof List<?>))
                return ScmDiscussionRead.providerError("unreadable notes.nodes");
            nodes.addAll(field.toEntityList(new ParameterizedTypeReference<Map<String, Object>>() {}));
            cursor = null;
            if (more) {
                if (!(response.field(path + ".pageInfo.endCursor").getValue() instanceof String next)
                        || !seen.add(next)) return ScmDiscussionRead.of(Outcome.PARTIAL_MORE_PAGES);
                cursor = next;
            }
        } while (cursor != null);
        if (!(response.field(path + ".count").getValue() instanceof Integer count) || count != nodes.size())
            return ScmDiscussionRead.of(Outcome.COUNT_MISMATCH);
        return ScmDiscussionRead.of(admission
                .write(read, () -> {
                    // Locked before the authors below, in the order the note webhook and the issue sync take the locks.
                    issues.lockByRepositoryIdAndNumber(target.repositoryId(), target.number());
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
                .orElse(Outcome.NOT_ADMITTED));
    }
}
