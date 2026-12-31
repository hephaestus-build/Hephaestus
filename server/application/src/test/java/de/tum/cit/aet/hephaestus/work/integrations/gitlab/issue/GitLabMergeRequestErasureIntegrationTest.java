package de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectedWorkspaces;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.activity.ActivityEventService;
import de.tum.cit.aet.hephaestus.work.activity.ActivityEventType;
import de.tum.cit.aet.hephaestus.work.activity.ActivityTargetType;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabTablesIntegrationTest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.Approval;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.GitLabDeletedItem;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.project.GitLabDeletedItems;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabAdmissionTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectWriteAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.ProvenDeletions;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;

/** An issue and a merge request of a GitLab project can have the same number. */
class GitLabMergeRequestErasureIntegrationTest extends GitLabTablesIntegrationTest {
    private static final String SERVER = "https://gitlab.example";
    private static final int NUMBER = 5;
    private static final Instant AT = Instant.parse("2026-12-01T10:00:00Z");

    @Autowired
    private GitLabDeletedItems deletedItems;

    @Autowired
    private ApplicationEventPublisher publisher;

    @Autowired
    private ActivityEventService activity;

    @Autowired
    private TransactionTemplate transactions;

    @Test
    void shouldEraseADeletedMergeRequestWithItsReviewsAndLineComments() {
        var issue = issue(NUMBER, 0);
        note(issue, null, reviewer, "a note on the issue");
        var mergeRequest = mergeRequest(NUMBER, true);
        mergeRequest.getClosingIssues().add(issue);
        mergeRequest = mergeRequests.saveAndFlush(mergeRequest);
        note(mergeRequest, null, reviewer, "a note");
        var discussion = discussion(mergeRequest);
        note(mergeRequest, discussion, reviewer, "a comment on a line");
        note(mergeRequest, discussion, author, "a reply");
        var approval = new Approval();
        approval.setMergeRequest(mergeRequest);
        approval.setUser(reviewer);
        approval.setApprovedAt(AT);
        approval = approvals.saveAndFlush(approval);

        var reviews = List.of(approval.getId(), discussion.getId());
        var kept = new ArrayList<Long>();
        var erased = new ArrayList<Long>();
        for (long workspace : List.of(workspaceId, otherWorkspace())) {
            long projectItem = index.importRoot(
                            new ItemRegistration(workspace, ScmItemEvents.REPOSITORY, project.getId(), null),
                            WorkspaceTestFixtures.sourceId(workspace))
                    .itemId();
            kept.add(projectItem);
            kept.add(item(workspace, ScmItemEvents.ISSUE, issue.getId(), projectItem));
            long mergeRequestItem = item(workspace, ScmItemEvents.PULL_REQUEST, mergeRequest.getId(), projectItem);
            erased.add(mergeRequestItem);
            for (long review : reviews) {
                erased.add(item(workspace, ScmItemEvents.PULL_REQUEST_REVIEW, review, mergeRequestItem));
                // Without its project: neither workspace monitors it here.
                Boolean recorded = transactions.execute(status -> activity.record(
                        workspace,
                        ActivityEventType.REVIEW_APPROVED,
                        AT,
                        reviewer.getId(),
                        null,
                        ActivityTargetType.REVIEW,
                        review));
                assertThat(recorded).isTrue();
            }
        }

        assertThat(eraseEveryMergeRequest().numbers()).containsExactly(NUMBER);

        assertThat(mergeRequests.existsById(mergeRequest.getId())).isFalse();
        for (String table : List.of("note", "discussion", "approval", "merge_request_closing_issue")) {
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM gitlab." + table + " WHERE merge_request_id = ?",
                            Long.class,
                            mergeRequest.getId()))
                    .as(table)
                    .isZero();
        }
        assertThat(issues.existsById(issue.getId())).isTrue();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM gitlab.note WHERE issue_id = ?", Long.class, issue.getId()))
                .isOne();
        assertThat(kept).allMatch(this::isShown);
        assertThat(erased).noneMatch(this::isShown);
        for (long review : reviews) {
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM activity_event WHERE target_type = 'review' AND target_id = ?",
                            Long.class,
                            review))
                    .isZero();
        }
        assertThat(deletedItems.contains(
                        project.getId(), GitLabDeletedItem.Kind.MERGE_REQUEST, mergeRequest.getNativeId()))
                .isTrue();
    }

    private long otherWorkspace() {
        String slug = "other-" + UUID.randomUUID();
        return Objects.requireNonNull(WorkspaceTestFixtures.persistGitLabWorkspace(
                        workspaces,
                        connections,
                        WorkspaceTestFixtures.gitLabPatWorkspace(slug).withSlug(slug),
                        "https://gitlab.example.test",
                        ThreadLocalRandom.current().nextLong(1_000_000, Integer.MAX_VALUE))
                .getId());
    }

    private long item(long workspace, ItemKind kind, long source, long parent) {
        return index.upsert(new ItemRegistration(workspace, kind, source, parent))
                .itemId();
    }

    private boolean isShown(long item) {
        return !jdbc.queryForList("SELECT 1 FROM item WHERE id = ? AND removed_at IS NULL", Integer.class, item)
                .isEmpty();
    }

    /** GitLab lists no merge request, and says of each stored one that it does not exist. */
    private ProvenDeletions eraseEveryMergeRequest() {
        var admission = mock(GitLabProjectAdmission.class);
        var read = GitLabAdmissionTestFixtures.permit(admission, workspaceId, project, 3L);
        var writeAccess = mock(GitLabProjectWriteAccess.class);
        when(writeAccess.mayWrite(eq(workspaceId), any())).thenReturn(true);
        var credentials = new ConnectedWorkspaces();
        credentials.connect(
                workspaceId,
                ActiveConnectionFixtures.gitLab(read.connection().connectionId(), 41L, SERVER),
                "synthetic-token");
        var deleted = new GitLabDeletedIssues(
                GitLabCallsFixture.answeredBy(credentials, this::answer),
                new GitLabSyncProperties(Duration.ofSeconds(5), Duration.ofSeconds(5), Duration.ZERO),
                issues,
                mergeRequests,
                approvals,
                discussions,
                deletedItems,
                publisher,
                admission,
                writeAccess,
                Clock.systemUTC());
        return Objects.requireNonNull(
                transactions.execute(status -> deleted.eraseMergeRequests(read, project, Set.of(), () -> false)));
    }

    private Mono<ClientResponse> answer(ClientRequest request) {
        var answers = Map.of(
                "/api/graphql",
                """
                        {"data":{"item":null,"project":{"id":"gid://gitlab/Project/%d","withNumber":{"count":0}},
                         "author":{"state":"active"}}}
                        """.formatted(project.getNativeId()),
                "/api/v4/projects/" + project.getNativeId(),
                """
                        {"id":%d,"path_with_namespace":"%s","merge_requests_access_level":"enabled",
                         "permissions":{"project_access":{"access_level":40}}}
                        """.formatted(project.getNativeId(), project.getPathWithNamespace()),
                "/api/v4/personal_access_tokens/self",
                "{\"scopes\":[\"api\"]}");
        String path = request.url().getPath();
        return Mono.just(ClientResponse.create(HttpStatus.OK)
                .header(HttpHeaders.CONTENT_TYPE, "application/json")
                .body(Objects.requireNonNull(answers.get(path), path))
                .build());
    }
}
