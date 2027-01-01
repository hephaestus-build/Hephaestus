package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.ScmGraphQlRead;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ScmDiscussionRead;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ScmDiscussionSource;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabWork;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.UnstoredNotes;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.context.sync.WorkReadTarget;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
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
    private final GitLabDiscussionWriter writer;
    private final GitLabIssueRepository issues;
    private final MergeRequestRepository mergeRequests;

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
        // Both reads need the project after the query closes.
        GitLabWork work = target.pullRequest()
                ? mergeRequests.findWithProjectById(target.id()).orElse(null)
                : issues.findWithProjectById(target.id()).orElse(null);
        if (work == null || !isAt(work, target)) return ScmDiscussionRead.of(Outcome.NOT_ADMITTED);
        var project = work.getProject();
        var read = admission.capture(workspaceId, project).orElse(null);
        if (read == null || read.connection().connectionId() != connectionId)
            return ScmDiscussionRead.of(Outcome.NOT_ADMITTED);
        if (work instanceof MergeRequest mergeRequest)
            return discussions
                    .syncDiscussionsForMergeRequest(workspaceId, project, mergeRequest, read)
                    .read();
        var issue = (GitLabIssue) work;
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
                    var notes = nodes.stream().map(ReadNote::from).toList();
                    var stored = writer.store(notes, issue.getId(), workspaceId);
                    var unstored =
                            UnstoredNotes.observed(notes.stream().anyMatch(ReadNote::internal), stored.missed() > 0);
                    if (issues.recordDiscussions(
                                    issue.getId(),
                                    issue.getUserNotesCount(),
                                    count,
                                    unstored,
                                    issue.getDiscussionsUnstoredNotes())
                            != 1) return Outcome.NOT_ADMITTED;
                    return GitLabDiscussionSyncService.outcome(unstored);
                })
                .orElse(Outcome.NOT_ADMITTED));
    }

    private static boolean isAt(GitLabWork work, Target target) {
        return work.getDeletedAt() == null
                && work.getIid() == target.number()
                && work.getProject().getId() == target.repositoryId()
                && work.getProject().getPathWithNamespace().equals(target.repositoryPath());
    }
}
