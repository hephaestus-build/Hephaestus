package de.tum.cit.aet.hephaestus.ai.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.actions.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.actions.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentoring.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.reviews.handler.RetainedFeedbackTestData;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Place;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Work;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.contract.ItemOrigins;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredIssueCommentLookup;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredPullRequestCommentLookup;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredPullRequestCommentLookup.CommentIds;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** The comments on one pull request that a workspace's own delivery records name, matched against the mirror. */
class DeliveredPullRequestCommentAdapterIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private ItemIndexService itemWriter;

    @Autowired
    private JdbcTemplate jdbc;

    private long recipientAccountId;

    @Autowired
    private DeliveredPullRequestCommentLookup lookup;

    @Autowired
    private DeliveredIssueCommentLookup issues;

    @Autowired
    private SqlReadMeasurement reads;

    @Autowired
    private ItemOrigins origins;

    @Autowired
    private FeedbackRepository feedback;

    @Autowired
    private FeedbackCopyRepository copies;

    private record Source(long workspaceId, long providerId) {}

    private final Map<Source, Long> sources = new HashMap<>();

    private Workspace workspace;
    private Workspace elsewhere;
    private User owner;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        owner = persistUser("provenance-owner");
        workspace = createWorkspace("provenance", "Provenance", "provenance", AccountType.ORG, owner);
        elsewhere = createWorkspace("provenance-other", "Other", "provenance-other", AccountType.ORG, owner);
        recipientAccountId = accountId(owner);
    }

    @Test
    void shouldFindOnlySummariesOfTheSameIssueAcrossWorkspacesEvenAfterRetraction() {
        var project = project(ensureGitLabProvider(), 90_002L);
        long issueId = StoredWorkFixtures.work(jdbc, project, false, 7, "An issue", null)
                .id();
        for (var scope : Set.of(workspace, elsewhere)) {
            var parent = itemWriter.importRoot(
                    new ItemRegistration(scope.getId(), ScmItemEvents.REPOSITORY, project.id(), null),
                    source(scope, project));
            var item = itemWriter.upsert(
                    new ItemRegistration(scope.getId(), ScmItemEvents.ISSUE, issueId, parent.itemId()));
            var summary =
                    RetainedFeedbackTestData.onWork(jdbc, feedback, item, recipientAccountId, FeedbackState.DELIVERED);
            copy(summary, FeedbackCopyKind.SUMMARY, "gid://gitlab/Note/" + scope.getId(), null);
            jdbc.update(
                    "UPDATE comment_placement SET state='RETRACTED',seen='GONE',wanted='GONE' WHERE workspace_id=? AND owner_id=?",
                    scope.getId(),
                    summary.getId());
            copy(
                    RetainedFeedbackTestData.onWork(jdbc, feedback, item, recipientAccountId, FeedbackState.DELIVERED),
                    FeedbackCopyKind.LINE_NOTE,
                    "gid://gitlab/Note/987654321",
                    null);
        }
        var result = reads.measure(() -> issues.findForIssue(issueId, ScmItemEvents.ISSUE));
        assertThat(result.value()).containsExactlyInAnyOrder(workspace.getId(), elsewhere.getId());
        assertThat(result.cost().statements()).isEqualTo(2);
        assertThat(issues.findForIssue(issueId + 1, ScmItemEvents.ISSUE)).isEmpty();
    }

    @Test
    void shouldReadTheToolOfRemovedWorkOnlyInItsOwnWorkspace() {
        var work = pullRequest(ensureGitLabProvider(), 90_001L, 7);
        var item = imported(workspace, work);
        jdbc.queryForList("SELECT item_end(?,?,now())", workspace.getId(), item.itemId());
        assertThat(origins.origin(workspace.getId(), item.itemId()))
                .isEqualTo(new ItemOrigins.Origin("scm.pull_request", "GITLAB"));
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

        copy(save(workspace, work, FeedbackState.REPLACED), FeedbackCopyKind.SUMMARY, "gid://gitlab/Note/101", null);
        copy(save(workspace, work, FeedbackState.FAILED), FeedbackCopyKind.FILE_NOTE, "gid://gitlab/Note/102", null);
        copy(
                save(workspace, work, FeedbackState.DELIVERED),
                FeedbackCopyKind.LINE_NOTE,
                "gid://gitlab/DiffNote/201",
                null);
        copy(save(workspace, work, FeedbackState.DELIVERED), FeedbackCopyKind.SUMMARY, null, null);
        copy(save(workspace, work, FeedbackState.DELIVERED), FeedbackCopyKind.SUMMARY, "103", null);
        copy(save(workspace, work, FeedbackState.DELIVERED), FeedbackCopyKind.SUMMARY, "gid://gitlab/Note/104", null);
        copy(
                save(workspace, work, FeedbackState.DELIVERED),
                FeedbackCopyKind.LINE_NOTE,
                "gid://gitlab/DiffNote/202",
                null);
        // Identities that exist on this merge request, but were recorded for other work or another workspace.
        copy(
                save(workspace, otherWork, FeedbackState.DELIVERED),
                FeedbackCopyKind.SUMMARY,
                "gid://gitlab/Note/109",
                null);
        copy(save(elsewhere, work, FeedbackState.DELIVERED), FeedbackCopyKind.LINE_NOTE, "gid://gitlab/Note/209", null);

        var recorded = reads.measure(
                () -> lookup.findForPullRequest(workspace.getId(), work.id(), ScmItemEvents.PULL_REQUEST));
        // The item, the receipts, and the comments and line comments of each source-control tool.
        assertThat(recorded.cost().statements()).isEqualTo(6);
        assertThat(recorded.value())
                .isEqualTo(new CommentIds(Set.of(101L, 102L, 103L, 104L), Set.of(201L, 202L), Set.of()));
        assertThat(lookup.findForPullRequest(elsewhere.getId(), work.id(), ScmItemEvents.PULL_REQUEST))
                .isEqualTo(new CommentIds(Set.of(), Set.of(209L), Set.of()));
        assertThat(lookup.findForPullRequest(workspace.getId(), otherWork.id(), ScmItemEvents.PULL_REQUEST))
                .isEqualTo(new CommentIds(Set.of(), Set.of(), Set.of()));
    }

    @Test
    void shouldMatchGitHubCopiesOnlyByThePermalinkOfTheirOwnCommentKind() {
        IdentityProvider github = ensureGitHubProvider();
        Work work = pullRequest(github, 92_001L, 7);
        String url = work.url();
        general(work, 5_001, "Summary");
        general(work, 7_001, "A reviewer's comment");
        inline(work, 5_001);
        inline(work, 6_001);

        copy(
                save(workspace, work, FeedbackState.REPLACED),
                FeedbackCopyKind.SUMMARY,
                "IC_kwDOsummary",
                url + "#issuecomment-5001");
        copy(
                save(workspace, work, FeedbackState.DELIVERED),
                FeedbackCopyKind.LINE_NOTE,
                "PRRC_kwDOinline",
                url + "#discussion_r6001");
        // Neither a GitLab identity nor an opaque reference without its permalink names a GitHub comment.
        copy(save(workspace, work, FeedbackState.DELIVERED), FeedbackCopyKind.SUMMARY, "gid://gitlab/Note/7001", null);
        copy(save(workspace, work, FeedbackState.DELIVERED), FeedbackCopyKind.SUMMARY, "IC_kwDOunmapped", null);

        assertThat(lookup.findForPullRequest(workspace.getId(), work.id(), ScmItemEvents.PULL_REQUEST))
                .isEqualTo(new CommentIds(Set.of(5_001L), Set.of(6_001L), Set.of()));
    }

    @Test
    void shouldIdentifyARecordedGitHubReviewWithoutUsingItsBodyOrAnotherWorkspacesReceipt() {
        var work = pullRequest(ensureGitHubProvider(), 93_001L, 7);
        String reviewUrl = work.url() + "#pullrequestreview-8001";
        new SchemaRowSeeder(jdbc)
                .insert(
                        "github.review",
                        Map.of(
                                "provider_id",
                                work.place().providerId(),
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
        copy(save(workspace, work, FeedbackState.REPLACED), FeedbackCopyKind.SUMMARY, "PRR_recorded", reviewUrl);
        assertThat(lookup.findForPullRequest(workspace.getId(), work.id(), ScmItemEvents.PULL_REQUEST))
                .isEqualTo(new CommentIds(Set.of(), Set.of(), Set.of(8_001L)));
        assertThat(lookup.findForPullRequest(elsewhere.getId(), work.id(), ScmItemEvents.PULL_REQUEST))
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
            var found = reads.measure(
                    () -> lookup.findForPullRequest(workspace.getId(), work.id(), ScmItemEvents.PULL_REQUEST));
            assertThat(found.value()).isEqualTo(new CommentIds(Set.of(102L), Set.of(202L), Set.of(), Set.of()));
            assertThat(found.cost().statements()).isEqualTo(6);
            assertThat(lookup.findForPullRequest(elsewhere.getId(), work.id(), ScmItemEvents.PULL_REQUEST))
                    .isEqualTo(new CommentIds(Set.of(), Set.of(), Set.of()));
        }
    }

    private String marker(IdentityProvider provider, long comment) {
        String key = "review-command:" + workspace.getId() + ":" + provider.getType() + ":" + comment;
        return DeliveryKeys.replyMarker(DeliveryKeys.key(DeliveryKeys.Kind.REPLY, workspace.getId(), key));
    }

    private Place project(IdentityProvider provider, long nativeId) {
        return StoredWorkFixtures.place(jdbc, provider, "team/project-" + nativeId, nativeId, "PRIVATE");
    }

    private Work pullRequest(IdentityProvider provider, long nativeId, int number) {
        return StoredWorkFixtures.work(jdbc, project(provider, nativeId), true, number, "Provider work", null);
    }

    private void general(Work work, long nativeId, String body) {
        jdbc.update(
                "INSERT INTO "
                        + (work.place().gitHub()
                                ? "github.comment (pull_request_id, html_url, "
                                : "gitlab.note (merge_request_id, web_url, ")
                        + "provider_id, native_id, author_id, body) VALUES (?, ?, ?, ?, ?, ?)",
                work.id(),
                work.url() + "#note_" + nativeId,
                work.place().providerId(),
                nativeId,
                owner.getId(),
                body);
    }

    private void inline(Work work, long nativeId) {
        inline(work, nativeId, "Edited without a marker");
    }

    private void inline(Work work, long nativeId, String body) {
        boolean gitHub = work.place().gitHub();
        long provider = work.place().providerId();
        String threads = gitHub ? "github.review_thread" : "gitlab.discussion";
        String change = gitHub ? "pull_request_id" : "merge_request_id";
        var rows = new SchemaRowSeeder(jdbc);
        rows.insert(
                threads,
                gitHub
                        ? Map.of(
                                "provider_id",
                                provider,
                                "native_id",
                                nativeId,
                                "node_id",
                                "thread-" + nativeId,
                                "state",
                                "UNRESOLVED",
                                change,
                                work.id())
                        : Map.of("provider_id", provider, "native_id", "thread-" + nativeId, change, work.id()));
        long thread = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM " + threads + " WHERE " + change + " = ? AND CAST(native_id AS text) = ?",
                Long.class,
                work.id(),
                (gitHub ? "" : "thread-") + nativeId));
        var comment = new HashMap<String, Object>(Map.of(
                gitHub ? "thread_id" : "discussion_id",
                thread,
                "provider_id",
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
        new SchemaRowSeeder(jdbc)
                .insert(
                        "github.review",
                        Map.of(
                                "provider_id",
                                work.place().providerId(),
                                "pull_request_id",
                                work.id(),
                                "native_id",
                                nativeId,
                                "state",
                                "COMMENTED",
                                "html_url",
                                work.url() + "#pullrequestreview-" + nativeId));
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM github.review WHERE pull_request_id = ? AND native_id = ?",
                Long.class,
                work.id(),
                nativeId));
    }

    private long source(Workspace scope, Place project) {
        return sources.computeIfAbsent(new Source(scope.getId(), project.providerId()), key -> {
            connectActivitySource(
                    scope, gitProviderRepository.findById(key.providerId()).orElseThrow());
            return Objects.requireNonNull(jdbc.queryForObject(
                    "SELECT connection_id FROM workspace_source_provider WHERE workspace_id=? AND provider_id=?",
                    Long.class,
                    key.workspaceId(),
                    key.providerId()));
        });
    }

    private ItemRef imported(Workspace scope, Work work) {
        var project = work.place();
        var parent = itemWriter.importRoot(
                new ItemRegistration(scope.getId(), ScmItemEvents.REPOSITORY, project.id(), null),
                source(scope, project));
        return itemWriter.upsert(
                new ItemRegistration(scope.getId(), ScmItemEvents.PULL_REQUEST, work.id(), parent.itemId()));
    }

    private Feedback save(Workspace scope, Work work, FeedbackState state) {
        var item = imported(scope, work);
        return RetainedFeedbackTestData.onWork(jdbc, feedback, item, recipientAccountId, state);
    }

    private void copy(Feedback parent, FeedbackCopyKind type, @Nullable String ref, @Nullable String url) {
        copies.saveAndFlush(RetainedFeedbackTestData.posted(parent, type, 0, ref, url));
    }
}
