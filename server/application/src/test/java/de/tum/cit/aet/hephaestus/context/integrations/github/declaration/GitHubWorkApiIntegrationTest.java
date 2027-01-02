package de.tum.cit.aet.hephaestus.context.integrations.github.declaration;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.RepositoryWorkContract;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.evidence.pin.InMemoryEvidenceObjects;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRequests;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubWorkRequests;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubDeliveries;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.dto.GitHubIssueCommentEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanning;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning.GitHubPlanningViews;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewcomment.dto.GitHubPullRequestReviewCommentEventDTO;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.StoredBranches;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

@Import({InMemoryEvidenceObjects.class, StoredBranches.class})
class GitHubWorkApiIntegrationTest extends RepositoryWorkContract {
    /** The payloads of a test name only the fields that it needs. */
    private static final JsonMapper PAYLOADS = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .build();

    @MockitoBean
    private GitHubPlanningViews views;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate rows;

    @Override
    protected IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    protected IdentityProvider provider() {
        return ensureGitHubProvider();
    }

    @Override
    protected List<Type> types() {
        return List.of(new Type("github.pull_request", null, true), new Type("github.issue", null, true));
    }

    @Override
    protected Noun noun() {
        return new Noun("/work/github/repositories", "repository", "repositoryId");
    }

    @Override
    protected Set<Requests.Read<?, ?>> operations() {
        return new GitHubIntegration().reads();
    }

    @Override
    protected void comment(
            Requests.Transport tool, StoredWorkFixtures.Work issue, long author, String words, Instant at) {
        var ref = new GitHubWorkRequests.Ref("b".repeat(40));
        when(tool.read(eq(GitHubWorkRequests.REVISION), any()))
                .thenReturn(new GitHubWorkRequests.Revision("issue-node", "open", at, ref, false, false, false));
        when(tool.read(eq(GitHubRequests.MESSAGES), any()))
                .thenReturn(List.of(
                        new GitHubRequests.Message(5, new GitHubRequests.Author(author), words, null, null, at, null)));
    }

    @Override
    protected void discuss(
            Requests.Transport tool,
            StoredWorkFixtures.Work change,
            long author,
            String file,
            String head,
            Instant at) {
        var threads = new GitHubRequests.Conversation(change.place().path(), change.number(), true, Optional.empty());
        when(tool.read(GitHubWorkRequests.REVISION, threads))
                .thenReturn(new GitHubWorkRequests.Revision(
                        "PR_" + change.nativeId(), "open", at, new GitHubWorkRequests.Ref(head), false, false, false));
        when(tool.read(GitHubRequests.MESSAGES, threads))
                .thenReturn(List.of(new GitHubRequests.Message(
                        7,
                        new GitHubRequests.Author(author),
                        "Say why once is enough.",
                        null,
                        null,
                        at,
                        420_004L,
                        file,
                        1,
                        null,
                        1,
                        null,
                        "RIGHT",
                        head,
                        head)));
        when(tool.read(GitHubRequests.THREADS, threads))
                .thenReturn(List.of(new GitHubRequests.ReviewThread("T1", 7, false, false, false)));
    }

    /** With a discussion in the repository and a Project of the organization. */
    @Override
    protected Whole whole() {
        var whole = super.whole();
        long workspace = workspaceId(whole.work());
        long connection = whole.connection();
        long repository = whole.addresses().stream()
                .filter(address -> address.kind().equals(ItemKind.GITHUB_REPOSITORY))
                .mapToLong(address -> Long.parseLong(address.item()))
                .findFirst()
                .orElseThrow();
        long discussion = WorkFixtures.supply(
                        workspace, connection, new ItemKind(ItemKind.GITHUB_DISCUSSION), "D1", repository)
                .itemId();
        long project = WorkFixtures.supply(workspace, connection, new ItemKind(ItemKind.GITHUB_PROJECT), "P1", null)
                .itemId();
        WorkspaceTestFixtures.inWorkspace(rows, workspace, jdbc -> {
            jdbc.update("""
                    INSERT INTO github.discussion(workspace_id, connection_id, id, item_id, number, author_subject, title,
                        body, category_id, category, answerable, closed, created_at, updated_at, observed_at, url)
                    VALUES (?, ?, 'D1', ?, 8, '420001', 'Retry', 'Which limit?', 'C1', 'Q&A', TRUE, FALSE, now(), now(),
                        now(), 'https://github.com/acme/api/discussions/8')
                    """, workspace, connection, discussion);
            jdbc.update("""
                    INSERT INTO github.discussion_comment(workspace_id, connection_id, id, item_id, author_subject, body,
                        created_at, updated_at, url)
                    VALUES (?, ?, 'DC1', ?, '420002', 'Once.', now(), now(),
                        'https://github.com/acme/api/discussions/8#discussioncomment-9')
                    """, workspace, connection, discussion);
            jdbc.update("""
                    UPDATE github.discussion SET answer_id = 'DC1', chosen_by_subject = '420001', answer_chosen_at = now()
                    WHERE workspace_id = ? AND connection_id = ? AND id = 'D1'
                    """, workspace, connection);
            jdbc.update("""
                    INSERT INTO github.project(workspace_id, connection_id, id, item_id, owner_id, number, creator_subject,
                        title, description, closed, created_at, updated_at, observed_at, url)
                    VALUES (?, ?, 'P1', ?, 'O1', 1, '420001', 'Roadmap', 'Plan the launch.', FALSE, now(), now(), now(),
                        'https://github.com/orgs/acme/projects/1')
                    """, workspace, connection, project);
            jdbc.update("""
                    INSERT INTO github.project_status_update(workspace_id, connection_id, id, item_id, creator_subject,
                        body, status, created_at, updated_at)
                    VALUES (?, ?, 'U1', ?, '420002', 'We are on track.', 'ON_TRACK', now(), now())
                    """, workspace, connection, project);
        });
        when(views.view(workspace, connection, "P1", 1))
                .thenReturn(
                        Optional.of(new GitHubPlanningViews.View("PVTV_1", "Board", "BOARD_LAYOUT", "status:open")));
        var plan = Address.item(ItemKind.GITHUB_PROJECT, Long.toString(project));
        var addresses = new ArrayList<>(whole.addresses());
        addresses.add(Address.item(ItemKind.GITHUB_DISCUSSION, Long.toString(discussion)));
        addresses.add(plan);
        addresses.add(plan.part(GitHubPlanning.VIEW, "1"));
        return new Whole(whole.work(), connection, addresses);
    }

    /** A delivery claims its event only after the stored work, the live comment and its pin were read. */
    @Test
    void shouldTakeANewCommentOnAnIssueAndOnALineOfAPullRequest(@Autowired GitHubDeliveries deliveries) {
        var whole = whole();
        long workspace = workspaceId(whole.work());
        EventSteps onIssue = mock();
        EventSteps onLine = mock();

        inWorkspace(workspace, () -> {
            deliveries.issue(
                    event("repository.issue_comment", workspace, whole.connection()),
                    PAYLOADS.readValue("""
                            {"action": "created", "issue": {"number": 2}, "repository": {"full_name": "acme/api"},
                             "comment": {"id": 5, "body": "Please keep the old retry here.", "user": {"id": 420002}}}
                            """, GitHubIssueCommentEventDTO.class),
                    onIssue);
            deliveries.review(
                    event("repository.pull_request_review_comment", workspace, whole.connection()),
                    PAYLOADS.readValue("""
                            {"action": "created", "pull_request": {"number": 1}, "repository": {"full_name": "acme/api"},
                             "comment": {"id": 7, "body": "Say why once is enough.", "user": {"id": 420002}}}
                            """, GitHubPullRequestReviewCommentEventDTO.class),
                    onLine);
            return null;
        });

        verify(onIssue).claimEvent();
        verify(onLine).claimEvent();
    }

    private static Event event(String name, long workspace, long connection) {
        return new Event("github", name, workspace, Instant.now(), "", null, connection);
    }
}
