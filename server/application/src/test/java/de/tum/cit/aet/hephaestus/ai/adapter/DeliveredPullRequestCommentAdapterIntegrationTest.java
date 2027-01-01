package de.tum.cit.aet.hephaestus.ai.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.context.commands.spi.IntegrationActions;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Cause;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.ItemOrigins;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DeliveredIssueCommentLookup;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DeliveredPullRequestCommentLookup;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DeliveredPullRequestCommentLookup.CommentIds;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Place;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Work;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/** The comments on one pull request that a workspace's own delivery records name, matched against the mirror. */
class DeliveredPullRequestCommentAdapterIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private ObjectMapper mapper;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private DeliveredPullRequestCommentLookup lookup;

    @Autowired
    private DeliveredIssueCommentLookup issues;

    @Autowired
    private SqlReadMeasurement reads;

    @Autowired
    private ItemOrigins origins;

    private record Source(long workspaceId, long serverId) {}

    private final Map<Source, Long> sources = new HashMap<>();

    private Workspace workspace;
    private Workspace elsewhere;
    private ProviderUser owner;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        owner = persistUser("provenance-owner");
        workspace = createWorkspace("provenance", "Provenance", "provenance", AccountType.ORG, owner);
        elsewhere = createWorkspace("provenance-other", "Other", "provenance-other", AccountType.ORG, owner);
    }

    @Test
    void shouldFindOnlyOriginalReceiptsOfTheIssueInTheReadingWorkspace() {
        var project = project(ensureGitLabProvider(), 90_002L);
        var issue = StoredWorkFixtures.work(fixtureRows, project, false, 7, "An issue", null);
        long issueId = issue.id();
        for (var scope : Set.of(workspace, elsewhere)) {
            receipt(scope, issue, "note:" + scope.getId(), false);
            receipt(scope, issue, "note:" + scope.getId(), true);
            receipt(scope, issue, "note:987654321", true);
        }
        for (var scope : Set.of(workspace, elsewhere)) {
            var result = reads.measure(() -> issues.findForIssue(scope.getId(), issueId));
            assertThat(result.value()).containsExactly(scope.getId());
            assertThat(result.cost().statements()).isEqualTo(2);
        }
        assertThat(issues.findForIssue(workspace.getId(), issueId + 1)).isEmpty();
    }

    @Test
    void shouldReadTheToolOfRemovedWorkOnlyInItsOwnWorkspace() {
        var work = pullRequest(ensureGitLabProvider(), 90_001L, 7);
        var item = imported(workspace, work);
        assertThat(WorkFixtures.withdraw(workspace.getId(), source(workspace, work.place()), item.itemId()))
                .isTrue();
        assertThat(origins.origin(workspace.getId(), item.itemId()))
                .isEqualTo(new ItemOrigins.Origin("gitlab.merge_request", "GITLAB"));
        assertThat(origins.origin(elsewhere.getId(), item.itemId())).isNull();
        assertThat(origins.origin(workspace.getId(), -1L)).isNull();
    }

    @Test
    void shouldReturnEveryRecordedGitLabNoteOnTheMergeRequestWhateverBecameOfItsFeedback() {
        IdentityProvider gitlab = ensureGitLabProvider();
        Work work = pullRequest(gitlab, 91_001L, 7);
        Work otherWork = pullRequest(gitlab, 91_002L, 8);
        // Markerless and edited bodies: provenance does not read them.
        for (long note : new long[] {101, 102, 103, 104, 109}) general(work, note, "Edited without a marker");
        for (long note : new long[] {201, 202, 209}) inline(work, note);
        general(otherWork, 301, "Another merge request");

        for (var note : List.of(101, 102, 104, 201, 202)) receipt(workspace, work, "note:" + note, false);
        receipt(workspace, work, "103", false);
        receipt(workspace, otherWork, "note:109", false);
        receipt(elsewhere, work, "note:209", false);

        var recorded = reads.measure(() -> lookup.findForPullRequest(workspace.getId(), work.id()));
        // The item, the receipts, and the comments and line comments of each source-control tool.
        assertThat(recorded.cost().statements()).isEqualTo(6);
        assertThat(recorded.value()).isEqualTo(new CommentIds(Set.of(101L, 102L, 104L), Set.of(201L, 202L), Set.of()));
        assertThat(lookup.findForPullRequest(elsewhere.getId(), work.id()))
                .isEqualTo(new CommentIds(Set.of(), Set.of(209L), Set.of()));
        assertThat(lookup.findForPullRequest(workspace.getId(), otherWork.id()))
                .isEqualTo(new CommentIds(Set.of(), Set.of(), Set.of()));
    }

    @Test
    void shouldMatchGitHubReceiptsOnlyByTheirOwnCommentKind() {
        IdentityProvider github = ensureGitHubProvider();
        Work work = pullRequest(github, 92_001L, 7);
        general(work, 5_001, "Summary");
        general(work, 7_001, "A reviewer's comment");
        inline(work, 5_001);
        inline(work, 6_001);

        receipt(workspace, work, "issue:5001", false);
        receipt(workspace, work, "review:6001", false);
        receipt(workspace, work, "note:7001", false);
        receipt(workspace, work, "IC_kwDOunmapped", false);

        assertThat(lookup.findForPullRequest(workspace.getId(), work.id()))
                .isEqualTo(new CommentIds(Set.of(5_001L), Set.of(6_001L), Set.of()));
    }

    @Test
    void shouldNotTreatALineCommentAsAGitHubReviewWithTheSameNumber() {
        var work = pullRequest(ensureGitHubProvider(), 93_001L, 7);
        String reviewUrl = work.url() + "#pullrequestreview-8001";
        new SchemaRowSeeder(fixtureRows)
                .insert(
                        "github.review",
                        Map.of(
                                "server_id",
                                work.place().serverId(),
                                "pull_request_id",
                                work.id(),
                                "native_id",
                                8_001L,
                                "state",
                                "COMMENTED",
                                "body",
                                "Edited review without a marker",
                                "html_url",
                                reviewUrl));
        receipt(workspace, work, "review:8001", false);
        assertThat(lookup.findForPullRequest(workspace.getId(), work.id()))
                .isEqualTo(new CommentIds(Set.of(), Set.of(), Set.of()));
        assertThat(lookup.findForPullRequest(elsewhere.getId(), work.id()))
                .isEqualTo(new CommentIds(Set.of(), Set.of(), Set.of()));
    }

    @Test
    void shouldMatchAnswersOnlyToCommentsOnThisWorkInThisWorkspace() {
        for (var provider : List.of(ensureGitHubProvider(), ensureGitLabProvider())) {
            var work = pullRequest(provider, 94_001L, 7);
            var other = pullRequest(provider, 94_002L, 8);
            for (var scope : Set.of(workspace, elsewhere)) {
                imported(scope, work);
            }
            general(work, 101, "Edited command");
            inline(work, 201);
            general(other, 301, "/hephaestus review");
            String marker = marker(provider, 101);
            general(work, 102, "Already running.\n" + marker);
            inline(work, 202, "Nothing to post.\n" + marker(provider, 201));
            general(work, 103, "> Already running.\n> " + marker);
            general(work, 104, marker + "\nPlease try again.");
            inline(work, 203, "A reply below the answer");
            general(work, 105, marker(provider, 301));
            var found = reads.measure(() -> lookup.findForPullRequest(workspace.getId(), work.id()));
            assertThat(found.value()).isEqualTo(new CommentIds(Set.of(102L), Set.of(202L), Set.of(), Set.of()));
            assertThat(found.cost().statements()).isEqualTo(6);
            assertThat(lookup.findForPullRequest(elsewhere.getId(), work.id()))
                    .isEqualTo(new CommentIds(Set.of(), Set.of(), Set.of()));
        }
    }

    private String marker(IdentityProvider provider, long comment) {
        String key = "review-command:" + workspace.getId() + ":" + provider.getType() + ":" + comment;
        return DeliveryKeys.replyMarker(DeliveryKeys.key(DeliveryKeys.Kind.REPLY, workspace.getId(), key));
    }

    private Place project(IdentityProvider provider, long nativeId) {
        return StoredWorkFixtures.place(fixtureRows, provider, "team/project-" + nativeId, nativeId, "PRIVATE");
    }

    private Work pullRequest(IdentityProvider provider, long nativeId, int number) {
        return StoredWorkFixtures.work(fixtureRows, project(provider, nativeId), true, number, "Provider work", null);
    }

    private void general(Work work, long nativeId, String body) {
        fixtureRows.update(
                "INSERT INTO "
                        + (work.place().gitHub()
                                ? "github.comment (pull_request_id, html_url, "
                                : "gitlab.note (merge_request_id, web_url, ")
                        + "server_id, native_id, author_id, body) VALUES (?, ?, ?, ?, ?, ?)",
                work.id(),
                work.url() + "#note_" + nativeId,
                work.place().serverId(),
                nativeId,
                owner.getId(),
                body);
    }

    private void inline(Work work, long nativeId) {
        inline(work, nativeId, "Edited without a marker");
    }

    private void inline(Work work, long nativeId, String body) {
        boolean gitHub = work.place().gitHub();
        long provider = work.place().serverId();
        String threads = gitHub ? "github.review_thread" : "gitlab.discussion";
        String change = gitHub ? "pull_request_id" : "merge_request_id";
        var rows = new SchemaRowSeeder(fixtureRows);
        rows.insert(
                threads,
                gitHub
                        ? Map.of(
                                "server_id",
                                provider,
                                "native_id",
                                nativeId,
                                "node_id",
                                "thread-" + nativeId,
                                "state",
                                "UNRESOLVED",
                                change,
                                work.id())
                        : Map.of("server_id", provider, "native_id", "thread-" + nativeId, change, work.id()));
        long thread = Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT id FROM " + threads + " WHERE " + change + " = ? AND CAST(native_id AS text) = ?",
                Long.class,
                work.id(),
                (gitHub ? "" : "thread-") + nativeId));
        var comment = new HashMap<String, Object>(Map.of(
                gitHub ? "thread_id" : "discussion_id",
                thread,
                "server_id",
                provider,
                "native_id",
                nativeId,
                change,
                work.id(),
                gitHub ? "path" : "new_path",
                "src/A.java",
                gitHub ? "html_url" : "web_url",
                work.url() + "#discussion_r" + nativeId,
                "body",
                body));
        if (gitHub) comment.put("review_id", submittedReview(work, nativeId));
        rows.insert(gitHub ? "github.review_comment" : "gitlab.note", comment);
    }

    /** Each line comment on GitHub belongs to a review. */
    private long submittedReview(Work work, long nativeId) {
        new SchemaRowSeeder(fixtureRows)
                .insert(
                        "github.review",
                        Map.of(
                                "server_id",
                                work.place().serverId(),
                                "pull_request_id",
                                work.id(),
                                "native_id",
                                nativeId,
                                "state",
                                "COMMENTED",
                                "html_url",
                                work.url() + "#pullrequestreview-" + nativeId));
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT id FROM github.review WHERE pull_request_id = ? AND native_id = ?",
                Long.class,
                work.id(),
                nativeId));
    }

    private long source(Workspace scope, Place project) {
        return sources.computeIfAbsent(new Source(scope.getId(), project.serverId()), key -> {
            connectActivitySource(
                    scope, gitProviderRepository.findById(key.serverId()).orElseThrow());
            return Objects.requireNonNull(fixtureRows.queryForObject(
                    "SELECT connection_id FROM active_connection WHERE kind IN ('GITHUB','GITLAB') AND workspace_id=? AND server_id=?",
                    Long.class,
                    key.workspaceId(),
                    key.serverId()));
        });
    }

    private ItemRef imported(Workspace scope, Work work) {
        var project = work.place();
        return work.select(scope.getId(), source(scope, project));
    }

    private void receipt(Workspace scope, Work work, String reference, boolean undo) {
        long workspaceId = scope.getId();
        long item = imported(scope, work).itemId();
        long connection = source(scope, work.place());
        var owner = new Principal(
                workspaceId,
                connection,
                work.place().serverId(),
                work.place().gitHub() ? "github" : "gitlab",
                "team",
                "bot");
        var cause = new Cause(new Receiver(workspaceId, connection), Optional.empty(), "opened", Instant.now());
        var id = UUID.randomUUID();
        var key = id.toString();
        var state = new Integration.State(new ProviderVersion("v1"), "team", "latest", "open");
        var source = new IntegrationActions.Source(
                owner,
                cause,
                "session",
                key,
                Long.toString(item),
                Optional.empty(),
                state,
                "comment",
                key,
                undo,
                List.of(Set.of()));
        var part = Map.of("location", new Location(reference, "body"), "findings", Set.of());
        fixtureRows.update(
                """
            INSERT INTO agent_action (workspace_id, id, kind, idempotency_key, delivery_key, lane_key,
                  state, wanted, seen, attempts, max_attempts, stop_reason, created_at, updated_at, next_attempt_at,
                  write_started_at, ended_at, action_source, readback_ref)
            VALUES (?, ?, 'INTEGRATION', ?, ?, ?, 'DONE', 'PRESENT', 'PRESENT', 1, 1, 'COMPLETED',
                  now(), now(), now(), now(), now(), ?::jsonb, ?)
            """,
                workspaceId,
                id,
                key,
                key,
                key,
                mapper.writeValueAsString(Map.of("source", source)),
                mapper.writeValueAsString(Map.of("source", source, "parts", List.of(part))));
    }
}
