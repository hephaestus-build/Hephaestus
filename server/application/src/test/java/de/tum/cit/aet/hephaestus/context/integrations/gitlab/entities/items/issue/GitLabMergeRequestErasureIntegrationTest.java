package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectedWorkspaces;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceErased;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.issue.ProvenDeletions;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabTablesIntegrationTest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.Approval;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.GitLabDeletedItem;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.GitLabDeletedItems;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabAdmissionTestFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectWriteAccess;
import de.tum.cit.aet.hephaestus.context.sync.scm.ScmRepositoryItemLifecycle.SharedItemDeleted;
import de.tum.cit.aet.hephaestus.testconfig.DuePublications;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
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
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.modulith.events.ResubmissionOptions;
import org.springframework.modulith.events.core.EventPublicationRegistry;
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
    private TransactionTemplate transactions;

    @Test
    void shouldEraseADeletedMergeRequestWithItsApprovalsAndNotes() {
        var issue = issue(NUMBER, 0);
        note(issue, null, reviewer, "a note on the issue");
        var mergeRequest = mergeRequest(NUMBER, true);
        StoredWorkFixtures.closes(workspaceId, mergeRequest.getId(), issue.getId());
        note(mergeRequest, null, reviewer, "a note");
        var discussion = discussion(mergeRequest);
        note(mergeRequest, discussion, reviewer, "a comment on a line");
        note(mergeRequest, discussion, author, "a reply");
        var approval = new Approval();
        approval.setMergeRequest(mergeRequest);
        approval.setUser(reviewer);
        approval.setApprovedAt(AT);
        approvals.saveAndFlush(approval);

        var kept = new ArrayList<Long>();
        var erased = new ArrayList<Long>();
        for (long workspace : List.of(workspaceId, otherWorkspace())) {
            long projectItem = StoredWorkFixtures.selectPlace(
                            workspace, WorkspaceTestFixtures.sourceId(workspace), project.getId())
                    .itemId();
            kept.add(projectItem);
            kept.add(item(workspace, issue.getId(), projectItem));
            long mergeRequestItem = item(workspace, mergeRequest.getId(), projectItem);
            erased.add(mergeRequestItem);
        }

        assertThat(eraseEveryMergeRequest().numbers()).containsExactly(NUMBER);

        assertThat(mergeRequests.existsById(mergeRequest.getId())).isFalse();
        for (String table : List.of("note", "discussion", "approval")) {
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
        long nativeId = mergeRequest.getNativeId();
        Boolean remembered = transactions.execute(
                status -> deletedItems.contains(project.getId(), GitLabDeletedItem.Kind.MERGE_REQUEST, nativeId));
        assertThat(remembered).isTrue();
    }

    @Test
    void shouldFinishADeletionAfterARestartEvenWhenTheOtherWorkspacePauses(
            @Autowired EventPublicationRegistry publications,
            @Autowired FailedEventPublications failed,
            @Autowired SharedEventRecorder events) {
        var change = mergeRequest(NUMBER, true);
        long other = otherWorkspace();
        var parent = StoredWorkFixtures.selectPlace(other, WorkspaceTestFixtures.sourceId(other), project.getId());
        long target = item(other, change.getId(), parent.itemId());
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.execute("""
                CREATE FUNCTION block_shared_deletion() RETURNS trigger LANGUAGE plpgsql AS $$
                BEGIN RAISE EXCEPTION 'interrupted withdrawal'; END $$
                """);
        try {
            owner.execute("CREATE TRIGGER block_shared_deletion BEFORE DELETE ON item_connection FOR EACH ROW"
                    + " WHEN (OLD.item_id = " + target + ") EXECUTE FUNCTION block_shared_deletion()");
            assertThat(eraseEveryMergeRequest().numbers()).containsExactly(NUMBER);
            assertThat(mergeRequests.existsById(change.getId())).isFalse();
            assertThat(isShown(target)).isTrue();
        } finally {
            owner.execute("DROP TRIGGER IF EXISTS block_shared_deletion ON item_connection");
            owner.execute("DROP FUNCTION block_shared_deletion()");
        }
        var notice = events.of(SharedItemDeleted.class, SharedItemDeleted::workspaceId, other)
                .getFirst();
        assertThat(notice.itemId()).isEqualTo(target);
        // A crash leaves the publication in progress. Restart recovery must no longer need the provider row.
        assertThat(jdbc.update("""
                UPDATE event_publication SET status='PROCESSING' WHERE completion_date IS NULL AND event_type=?
                AND serialized_event::jsonb->>'itemId'=?
                """, SharedItemDeleted.class.getName(), Long.toString(target)))
                .isOne();
        jdbc.update("UPDATE workspace SET status='SUSPENDED' WHERE id=?", other);
        DuePublications.age(jdbc, SharedItemDeleted.class);
        publications.markStalePublicationsFailed(status -> Duration.ofMinutes(15));
        failed.resubmit(ResubmissionOptions.defaults());
        assertThat(isShown(target)).isFalse();
        transactions.executeWithoutResult(status -> publisher.publishEvent(notice));
        assertThat(events.of(SourceErased.class, SourceErased::workspaceId, other))
                .hasSize(1);
        assertThat(isShown(parent.itemId())).isTrue();
    }

    private long otherWorkspace() {
        String slug = "other-" + UUID.randomUUID();
        return Objects.requireNonNull(fixtureSql
                .anotherCaller(() -> WorkspaceTestFixtures.persistGitLabWorkspace(
                        workspaces,
                        connections,
                        WorkspaceTestFixtures.gitLabPatWorkspace(slug).withSlug(slug),
                        "https://gitlab.example.org",
                        ThreadLocalRandom.current().nextLong(1_000_000, Integer.MAX_VALUE)))
                .getId());
    }

    private long item(long workspace, long source, long parent) {
        return StoredWorkFixtures.selectWork(workspace, parent, source).itemId();
    }

    private boolean isShown(long item) {
        // The items belong to two workspaces.
        return !PostgreSQLTestContainer.ownerJdbc()
                .queryForList("SELECT 1 FROM item WHERE id = ? AND removed_at IS NULL", Integer.class, item)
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
