package de.tum.cit.aet.hephaestus.integration.scm.domain.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import de.tum.cit.aet.hephaestus.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.evidence.SourceContentState;
import de.tum.cit.aet.hephaestus.evidence.SourceFingerprint;
import de.tum.cit.aet.hephaestus.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.integration.core.api.ItemEventService;
import de.tum.cit.aet.hephaestus.integration.core.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.integration.core.spi.FoundBy;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemEventInput;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemRef;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.integration.scm.domain.capture.GeneralReviewCommentContentSource;
import de.tum.cit.aet.hephaestus.integration.scm.domain.capture.IssueContentSource;
import de.tum.cit.aet.hephaestus.integration.scm.domain.capture.LinkedWorkItemContentSource;
import de.tum.cit.aet.hephaestus.integration.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.integration.scm.domain.capture.RepositoryTreeContentSource;
import de.tum.cit.aet.hephaestus.integration.scm.domain.capture.ReviewRepositoryPreparer;
import de.tum.cit.aet.hephaestus.integration.scm.domain.capture.ReviewThreadContentSource;
import de.tum.cit.aet.hephaestus.integration.scm.domain.capture.ScmDiffVersionSource;
import de.tum.cit.aet.hephaestus.integration.scm.domain.capture.ScmDiscussionSource;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.workdir.GitRepositoryLockManager;
import de.tum.cit.aet.hephaestus.integration.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.integration.scm.domain.workdir.GitRepositoryProperties;
import de.tum.cit.aet.hephaestus.integration.scm.domain.workdir.GitTransportFixtures;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabProperties;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.issuecomment.GitLabIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.issuecomment.GitLabNoteSyncService;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.pullrequestreview.GitLabReviewReconciler;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.pullrequestreviewcomment.GitLabDiscussionReader;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.pullrequestreviewcomment.GitLabDiscussionSyncService;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.pullrequestreviewcomment.GitLabPullRequestReviewCommentProcessor;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.pullrequestreviewthread.GitLabPullRequestReviewThreadProcessor;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.integration.scm.metrics.ScmMetrics;
import de.tum.cit.aet.hephaestus.integration.scm.spi.ScmTokenSource;
import de.tum.cit.aet.hephaestus.observability.LogCapture;
import de.tum.cit.aet.hephaestus.practices.result.ResultFreshness;
import de.tum.cit.aet.hephaestus.practices.spi.Currentness;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.GraphQlResponses;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGraphQlClient;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;
import org.eclipse.jgit.api.errors.InvalidRemoteException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;

/**
 * The item source runs against the real database and its transactions. Only the provider is replaced: the credential
 * mint and the fetch record whether a transaction was active when they were called.
 */
class ScmItemFetchIntegrationTest extends BaseIntegrationTest {
    private static final String URL = "https://gitlab.example.test";
    private static final String COMMIT = "c".repeat(40);

    @Autowired
    private ItemIndexService writer;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionService connectionService;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private PullRequestRepository pulls;

    @Autowired
    private UserRepository users;

    @Autowired
    private ScmItemAccess items;

    @Autowired
    private ItemEventService events;

    @Autowired
    private PullRequestReviewRepository reviews;

    @Autowired
    private GitLabProperties properties;

    @Autowired
    private GitLabProjectAdmission admission;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private GitLabNoteSyncService notes;

    private final GitLabGraphQlClientProvider clients = mock(GitLabGraphQlClientProvider.class);

    @Autowired
    private IssueEvidenceVersion issueVersions;

    @Autowired
    private ScmFileVersions fileVersions;

    @Autowired
    private ScmCaptureContributors contributors;

    @Autowired
    private PullRequestContentSource pullContent;

    @Autowired
    private IssueContentSource issueContent;

    @Autowired
    private GeneralReviewCommentContentSource generalComments;

    @Autowired
    private ReviewThreadContentSource threads;

    @Autowired
    private IssueRepository issues;

    @Autowired
    private IssueCommentRepository issueComments;

    private final SimpleMeterRegistry discussionMeters = new SimpleMeterRegistry();

    @Autowired
    private ScmCaptureConsent consent;

    @Autowired
    private RepositoryTreeContentSource repositoryTree;

    @Autowired
    private ScmRetainedOccasionEvidence occasionEvidence;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private ScmItemTransactions itemTransactions;

    @Autowired
    private PlatformTransactionManager transactions;

    private final GitRepositoryManager git = mock(GitRepositoryManager.class);
    private final ScmTokenSource tokens = mock(ScmTokenSource.class);
    private final ScmDiffVersionSource diffVersions = mock(ScmDiffVersionSource.class);
    private final ScmGitTree tree = mock(ScmGitTree.class);

    /** Whether a transaction was active at each credential mint and each fetch, in order. */
    private final List<Boolean> transactionAtProvider = new CopyOnWriteArrayList<>();

    private ScmItemService sources;
    private ScmSourceFingerprints reader;

    @BeforeEach
    void setUp() {
        when(git.isEnabled()).thenReturn(true);
        when(tokens.kind()).thenReturn(IntegrationKind.GITLAB);
        when(tokens.serverUrl(anyLong())).thenReturn(Optional.of(URL));
        when(tokens.accessToken(anyLong())).thenAnswer(call -> {
            transactionAtProvider.add(TransactionSynchronizationManager.isActualTransactionActive());
            return Optional.of("token");
        });
        doAnswer(call -> {
                    transactionAtProvider.add(TransactionSynchronizationManager.isActualTransactionActive());
                    return null;
                })
                .when(git)
                .ensureRepository(any(), anyString(), any());
        when(tree.resolve(any(), eq("refs/heads/main"))).thenReturn(COMMIT);
        when(tree.inventory(any(), eq(COMMIT)))
                .thenReturn(List.of(new ScmFileVersions.Entry("src/a.ts", "100644", "d".repeat(40))));
        var built = pipeline(git);
        sources = built.sources();
        reader = built.reader();
    }

    private record Pipeline(ScmItemService sources, ScmSourceFingerprints reader) {}

    /** The item source and its fingerprint reader on {@code git}, with this test's provider double. */
    private Pipeline pipeline(GitRepositoryManager git) {
        var access = new ScmRepositoryAccess(connectionService, items, repositories, List.of(tokens), git);
        var preparer = new ReviewRepositoryPreparer(git, pulls, connectionService, List.of(tokens), repositories);
        // Built on the provider double, so that linked work reads this test's mirror rather than a disabled one.
        var linked = new LinkedWorkItemContentSource(mapper, pulls, issues, git, preparer, consent);
        var discussions = new GitLabDiscussionSyncService(
                clients,
                context.getBean(GitLabGraphQlResponseHandler.class),
                context.getBean(GitLabPullRequestReviewThreadProcessor.class),
                context.getBean(GitLabPullRequestReviewCommentProcessor.class),
                context.getBean(GitLabIssueCommentProcessor.class),
                context.getBean(GitLabReviewReconciler.class),
                properties,
                admission,
                pulls);
        var discussion = new GitLabDiscussionReader(clients, properties, admission, discussions, notes, issues, pulls);
        var workLookup = new ScmWorkLookup(issues, pulls, reviews, List.of(discussion), discussionMeters);
        var capture = new ScmWorkCapture(
                pullContent,
                issueContent,
                generalComments,
                threads,
                linked,
                repositoryTree,
                contributors,
                preparer,
                workLookup,
                occasionEvidence,
                List.of(diffVersions),
                Clock.systemUTC());
        var service = new ScmItemService(
                items,
                access,
                repositories,
                workLookup,
                issueVersions,
                tree,
                fileVersions,
                mapper,
                capture,
                occasionEvidence,
                itemTransactions,
                Clock.systemUTC());
        return new Pipeline(service, new ScmSourceFingerprints(service, capture, itemTransactions));
    }

    private void answer(
            long workspaceId,
            String document,
            Function<ScriptedGraphQlClient.Request, Mono<ClientGraphQlResponse>> reply) {
        when(clients.forScope(workspaceId)).thenReturn(ScriptedGraphQlClient.of(request -> {
            transactionAtProvider.add(TransactionSynchronizationManager.isActualTransactionActive());
            assertThat(request.document()).isEqualTo(document);
            return reply.apply(request);
        }));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldCaptureTheOpenedDiscussionWholeOnlyWhenTheProviderReachedTheEnd(boolean success) {
        var item = pullRequestItem(fixture());
        var version = sources.pin(item, null).version();
        var event = Objects.requireNonNull(new TransactionTemplate(transactions)
                .execute(status -> events.record(new ItemEventInput(
                        item.workspaceId(),
                        item.itemId(),
                        ScmItemEvents.PULL_REQUEST_OPENED,
                        version.value(),
                        null,
                        Instant.now(),
                        FoundBy.WEBHOOK,
                        null,
                        null,
                        sources.retain(item, version, FoundBy.WEBHOOK)))));
        var empty = Map.of("nodes", List.of(), "pageInfo", Map.of("hasNextPage", false));
        answer(
                item.workspaceId(),
                "GetMergeRequestDiscussions",
                call -> success
                        ? Mono.just(GraphQlResponses.of(
                                Map.of("project", Map.of("mergeRequest", Map.of("discussions", empty))), List.of()))
                        : Mono.error(new IllegalStateException("Provider unavailable")));
        var selected = ScmDiscussionSource.PULL_REQUEST;
        var request = new CaptureRequest(
                UUID.randomUUID(), UUID.randomUUID(), 1, selected, "3.1.0", 3, null, selected, event);
        var pinned = sources.pinOccasion(item, version, event);

        var captured = sources.capture(pinned, request);

        assertThat(transactionAtProvider).containsExactly(false);
        assertThat(pulls.isDiscussionReadWhole(Objects.requireNonNull(item.sourceId())))
                .isEqualTo(success);
        assertThat(captured.completeness())
                .containsOnlyKeys(
                        PullRequestContentSource.COMMENTS,
                        ReviewThreadContentSource.KIND,
                        GeneralReviewCommentContentSource.KIND)
                .allSatisfy((kind, coverage) -> assertThat(coverage)
                        .isEqualTo(success ? SourceCompleteness.COMPLETE : SourceCompleteness.PARTIAL));
        if (success) {
            assertThat(captured.captureLimitations()).isEmpty();
            sources.capture(pinned, request);
            assertThat(transactionAtProvider).containsExactly(false);
        } else {
            for (var kind : selected)
                assertThat(captured.captureLimitations()).containsEntry(kind, List.of("DISCUSSION_NOT_READ_WHOLE"));
        }
        assertDiscussionOutcome(success ? "whole" : "provider_error");
    }

    @Test
    void shouldReportARateLimitOnceWithoutRequestingTheDiscussion() {
        var item = pullRequestItem(fixture());
        when(clients.isRateLimitCritical(item.workspaceId())).thenReturn(true);
        var request = new CaptureRequest(
                UUID.randomUUID(), UUID.randomUUID(), 1, ScmDiscussionSource.PULL_REQUEST, "3.1.0", 3);
        try (var logs = new LogCapture(ScmWorkLookup.class)) {
            var captured = sources.capture(sources.pin(item, null), request);

            assertThat(captured.captureLimitations())
                    .containsEntry(PullRequestContentSource.COMMENTS, List.of("DISCUSSION_NOT_READ_WHOLE"));
            assertThat(logs.messagesAtLeast(Level.WARN))
                    .containsExactly(
                            "Discussion read before capture: provider=GITLAB, outcome=RATE_LIMITED, workspaceId="
                                    + item.workspaceId() + ", issueId=" + item.sourceId());
        }
        assertThat(transactionAtProvider).isEmpty();
        assertDiscussionOutcome("rate_limited");
    }

    private void assertDiscussionOutcome(String outcome) {
        var counters = discussionMeters.find(ScmMetrics.DISCUSSION_READS).counters();
        assertThat(counters).singleElement().satisfies(counter -> {
            assertThat(counter.getId().getTag("provider")).isEqualTo("gitlab");
            assertThat(counter.getId().getTag("outcome")).isEqualTo(outcome);
            assertThat(counter.count()).isEqualTo(1);
        });
    }

    @ParameterizedTest
    @CsvSource({"complete, whole", "more, partial_more_pages", "missing_id, note_not_stored", "internal, internal_note"
    })
    void shouldCaptureOnlyStoredNotesAndRequireEveryReplyForWholeCoverage(String replies, String outcome) {
        var item = pullRequestItem(fixture());
        var note = Map.of(
                "id",
                "gid://gitlab/Note/" + ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                "body",
                "Run the import twice.",
                "system",
                false,
                "internal",
                false,
                "url",
                URL + "/group/source/-/merge_requests/7#note_1",
                "createdAt",
                "2026-01-02T03:04:05Z",
                "updatedAt",
                "2026-01-02T03:04:05Z");
        var notesOnPage = switch (replies) {
            case "internal" ->
                List.of(
                        note,
                        Map.of(
                                "id",
                                "gid://gitlab/Note/"
                                        + ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                                "internal",
                                true,
                                "system",
                                false,
                                "body",
                                "Internal reply"));
            case "missing_id" -> List.of(note, Map.of("internal", false, "system", false, "body", "No identity"));
            default -> List.of(note);
        };
        var discussion = Map.of(
                "id",
                "gid://gitlab/Discussion/" + UUID.randomUUID(),
                "notes",
                Map.of("nodes", notesOnPage, "pageInfo", Map.of("hasNextPage", replies.equals("more"))));
        var first = Map.of("nodes", List.of(), "pageInfo", Map.of("hasNextPage", true, "endCursor", "next"));
        var last = Map.of("nodes", List.of(discussion), "pageInfo", Map.of("hasNextPage", false));
        answer(item.workspaceId(), "GetMergeRequestDiscussions", call -> {
            var page = "next".equals(call.text("after")) ? last : first;
            return Mono.just(GraphQlResponses.of(
                    Map.of("project", Map.of("mergeRequest", Map.of("discussions", page))), List.of()));
        });

        var kind = GeneralReviewCommentContentSource.KIND;
        var captured = sources.capture(
                sources.pin(item, null),
                new CaptureRequest(UUID.randomUUID(), UUID.randomUUID(), 1, Set.of(kind), "3.1.0", 3));

        assertThat(transactionAtProvider).containsExactly(false, false);
        boolean whole = replies.equals("complete");
        long id = Objects.requireNonNull(item.sourceId());
        assertThat(issueComments.countByIssueId(id)).isOne();
        assertThat(pulls.isDiscussionReadWhole(id)).isEqualTo(whole);
        assertThat(captured.completeness())
                .containsEntry(kind, whole ? SourceCompleteness.COMPLETE : SourceCompleteness.PARTIAL);
        if (!whole) assertThat(captured.captureLimitations()).containsEntry(kind, List.of("DISCUSSION_NOT_READ_WHOLE"));
        assertDiscussionOutcome(outcome);
        var comments = mapper.readTree(Objects.requireNonNull(captured.files().get("context/general_comments.json")))
                .path("comments");
        assertThat(comments.path(0).path("body").asString()).isEqualTo("Run the import twice.");
    }

    @ParameterizedTest
    @CsvSource({"0, false, whole", "2, false, count_mismatch", "1, true, internal_note"})
    void shouldCompleteGitLabIssueCommentsOnlyWhenEveryNoteCanBeRead(int count, boolean internal, String outcome) {
        var fixture = fixture();
        var root = repositoryItem(fixture);
        var issue = new Issue();
        issue.setProvider(fixture.repository().getProvider());
        issue.setRepository(fixture.repository());
        issue.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        issue.setNumber(9);
        issue.setTitle("Document the change");
        issue.setState(Issue.State.OPEN);
        issue.setCreatedAt(Instant.now());
        issue.setUpdatedAt(Instant.now());
        issue.setHtmlUrl(fixture.repository().getHtmlUrl() + "/-/issues/9");
        long id = issues.saveAndFlush(issue).getId();
        var item =
                writer.upsert(new ItemRegistration(root.workspaceId(), ScmItemEvents.ISSUE, id, root.itemId(), null));
        var version = sources.pin(item, null).version();
        var event = events.record(new ItemEventInput(
                item.workspaceId(),
                item.itemId(),
                ScmItemEvents.ISSUE_OPENED,
                version.value(),
                Instant.now(),
                FoundBy.WEBHOOK,
                null,
                null));
        var note = Map.of(
                "id",
                "gid://gitlab/Note/" + ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                "body",
                "An issue note",
                "internal",
                internal,
                "system",
                false);
        var page = Map.of(
                "count",
                count,
                "nodes",
                count == 0 ? List.of() : List.of(note),
                "pageInfo",
                Map.of("hasNextPage", false));
        answer(
                item.workspaceId(),
                "GetIssueNotes",
                call -> Mono.just(GraphQlResponses.of(
                        Map.of("project", Map.of("issue", Map.of("notes", page))), List.of())));
        var selected = Set.of(IssueContentSource.COMMENTS);
        var request = new CaptureRequest(
                UUID.randomUUID(), UUID.randomUUID(), 1, selected, "3.1.0", 3, null, selected, event);

        var captured = sources.capture(sources.pinOccasion(item, version, event), request);

        assertThat(transactionAtProvider).containsExactly(false);
        assertDiscussionOutcome(outcome);
        assertThat(issueComments.countByIssueId(id)).isZero();
        var storedCount = issues.findById(id).orElseThrow().getCommentsCount();
        if (count == 0) {
            assertThat(storedCount).isZero();
            assertThat(captured.completeness()).containsEntry(IssueContentSource.COMMENTS, SourceCompleteness.COMPLETE);
        } else {
            assertThat(storedCount).isNull();
            assertThat(captured.completeness()).containsEntry(IssueContentSource.COMMENTS, SourceCompleteness.PARTIAL);
            assertThat(captured.captureLimitations())
                    .containsEntry(IssueContentSource.COMMENTS, List.of("COMMENT_COUNT_UNKNOWN"));
        }
        assertThat(captured.contentStates()).containsEntry(IssueContentSource.COMMENTS, SourceContentState.EMPTY);
    }

    @Test
    void shouldSyncTheMirrorWithNoTransactionWhenARepositoryOrFilePinOrCaptureFetches() {
        var root = repositoryItem(fixture());
        var file = writer.upsert(
                new ItemRegistration(root.workspaceId(), ScmItemEvents.FILE, null, root.itemId(), "src/a.ts"));

        var repository = sources.pin(root, null);
        var pinnedFile = sources.pin(file, null);
        sources.capture(repository, new CaptureRequest(UUID.randomUUID(), UUID.randomUUID(), 1, Set.of(), "3.1.0", 3));

        assertThat(repository.version().value()).isEqualTo(COMMIT);
        assertThat(pinnedFile.version().baseVersion()).isEqualTo(COMMIT);
        assertThat(transactionAtProvider).isNotEmpty().containsOnly(false);
    }

    @Test
    void shouldRefuseToSyncTheMirrorWhenTheCallerHoldsATransaction() {
        var root = repositoryItem(fixture());

        assertThatThrownBy(() -> new TransactionTemplate(transactions).execute(status -> sources.pin(root, null)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(transactionAtProvider).isEmpty();
    }

    @Test
    void shouldReadOnlyTheAuthorizedPairOutsideTheTransactionAndStopOnFailure() {
        var fixture = fixture();
        var pinned = sources.pin(pullRequestItem(fixture), null);
        when(git.commitExists(any(), anyString())).thenReturn(true);
        when(diffVersions.kind()).thenReturn(IntegrationKind.GITLAB);
        var unavailable = new IllegalStateException("version unavailable");
        when(diffVersions.capture(
                        fixture.workspaceId(),
                        fixture.repository().getNameWithOwner(),
                        7,
                        "b".repeat(40),
                        "a".repeat(40)))
                .thenAnswer(call -> {
                    transactionAtProvider.add(TransactionSynchronizationManager.isActualTransactionActive());
                    throw unavailable;
                });
        var request = new CaptureRequest(
                UUID.randomUUID(), UUID.randomUUID(), 1, Set.of(PullRequestContentSource.DIFF), "3.1.0", 3);
        assertThatThrownBy(() -> sources.capture(pinned, request)).isSameAs(unavailable);
        assertThat(transactionAtProvider).containsExactly(false, false, false);
    }

    @Test
    void shouldFetchTheReviewedRepositoryWithNoTransactionWhenAPullRequestCaptureReadsTheClone() {
        doAnswer(call -> {
                    transactionAtProvider.add(TransactionSynchronizationManager.isActualTransactionActive());
                    throw new GitRepositoryManager.RepositoryFetchException(new InvalidRemoteException("unreachable"));
                })
                .when(git)
                .ensureRepository(any(), anyString(), any());
        var pullRef = pullRequestItem(fixture());
        var pinned = sources.pin(pullRef, null);

        var captured = sources.capture(
                pinned,
                new CaptureRequest(
                        UUID.randomUUID(), UUID.randomUUID(), 1, Set.of(LinkedWorkItemContentSource.KIND), "3.1.0", 3));

        assertThat(captured.stateOverrides().get(LinkedWorkItemContentSource.KIND))
                .isEqualTo(new SourceCaptureState.Unavailable(SourceAbsenceReason.REPOSITORY_FETCH_FAILED));
        assertThat(transactionAtProvider).containsExactly(false, false);
    }

    @Test
    void shouldReadLinkedWorkFingerprintsFromTheMirrorWithoutFetchingUntilASyncFillsIt() {
        var mirrored = new AtomicBoolean(false);
        when(git.isRepositoryCloned(any())).thenAnswer(call -> mirrored.get());
        when(git.commitExists(any(), anyString())).thenAnswer(call -> mirrored.get());
        doAnswer(call -> {
                    transactionAtProvider.add(TransactionSynchronizationManager.isActualTransactionActive());
                    mirrored.set(true);
                    return null;
                })
                .when(git)
                .ensureRepository(any(), anyString(), any());
        var pullRef = pullRequestItem(fixture());
        var kinds = Set.of(LinkedWorkItemContentSource.KIND);
        var locked = new TransactionTemplate(transactions);

        var beforeSync = locked.execute(status -> reader.fingerprints(pullRef, kinds, null, mapper));

        assertThat(beforeSync).doesNotContainKey(LinkedWorkItemContentSource.KIND);
        assertThat(transactionAtProvider).isEmpty();

        reader.sync(pullRef, kinds, null);
        var afterSync = locked.execute(status -> reader.fingerprints(pullRef, kinds, null, mapper));

        assertThat(transactionAtProvider).containsExactly(false, false);
        var captured = sources.capture(
                sources.pin(pullRef, null),
                new CaptureRequest(UUID.randomUUID(), UUID.randomUUID(), 1, kinds, "3.1.0", 3));
        assertThat(afterSync)
                .containsEntry(
                        LinkedWorkItemContentSource.KIND,
                        SourceFingerprint.of(mapper, LinkedWorkItemContentSource.KIND, captured));
    }

    @Test
    void shouldRefuseToSyncTheReviewedRepositoryWhenTheCallerHoldsATransaction() {
        var pullRef = pullRequestItem(fixture());
        var kinds = Set.of(LinkedWorkItemContentSource.KIND);

        assertThatThrownBy(() -> new TransactionTemplate(transactions).execute(status -> {
                    reader.sync(pullRef, kinds, null);
                    return null;
                }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("outside a database transaction");
        assertThat(transactionAtProvider).isEmpty();
    }

    @Test
    void shouldStoreNoLinkedWorkFingerprintWhenTheCaptureFetchFailsSoAFullReadCannotFindAChange() {
        doAnswer(call -> {
                    throw new GitRepositoryManager.RepositoryFetchException(new InvalidRemoteException("unreachable"));
                })
                .when(git)
                .ensureRepository(any(), anyString(), any());
        doAnswer(call -> {
                    call.<Consumer<String>>getArgument(3).accept("Fixes #12");
                    return null;
                })
                .when(git)
                .forEachCommitMessage(any(), anyString(), anyString(), any());
        var pullRef = pullRequestItem(fixture());
        var kinds = Set.of(LinkedWorkItemContentSource.KIND);
        var captured = sources.capture(
                sources.pin(pullRef, null),
                new CaptureRequest(UUID.randomUUID(), UUID.randomUUID(), 1, kinds, "3.1.0", 3));
        var recorded = new HashMap<SourceKind, String>();
        var fingerprint = SourceFingerprint.of(mapper, LinkedWorkItemContentSource.KIND, captured);
        if (fingerprint != null) recorded.put(LinkedWorkItemContentSource.KIND, fingerprint);

        // Later this server's mirror holds the range, and its commit names an issue that the title does not.
        when(git.isRepositoryCloned(any())).thenReturn(true);
        when(git.commitExists(any(), anyString())).thenReturn(true);
        var full = new TransactionTemplate(transactions)
                .execute(status -> reader.fingerprints(pullRef, kinds, null, mapper));

        assertThat(recorded).isEmpty();
        assertThat(full).containsKey(LinkedWorkItemContentSource.KIND);
        assertThat(ResultFreshness.compare(recorded, Objects.requireNonNull(full)))
                .isNotEqualTo(Currentness.STALE);
    }

    @Test
    void shouldKeepTheDiffFingerprintWhenThisServerHasNoMirror(@TempDir Path root) {
        var noMirror = new GitRepositoryManager(
                new GitRepositoryProperties(true, 2, 64 * 1024 * 1024, 1L << 40),
                new GitRepositoryLockManager(),
                new FabricLayout(root.resolve("fabric").toString()),
                GitTransportFixtures.guarded(),
                new SimpleMeterRegistry());
        var cold = pipeline(noMirror).reader();
        var pullRef = pullRequestItem(fixture());
        var kinds = Set.of(PullRequestContentSource.DIFF, LinkedWorkItemContentSource.KIND);

        var read = new TransactionTemplate(transactions)
                .execute(status -> cold.fingerprints(pullRef, kinds, null, mapper));

        assertThat(read).containsKey(PullRequestContentSource.DIFF).doesNotContainKey(LinkedWorkItemContentSource.KIND);
        assertThat(transactionAtProvider).isEmpty();
    }

    @Test
    void shouldRefuseToFetchTheReviewedRepositoryWhenTheCallerHoldsATransaction() {
        var pullRef = pullRequestItem(fixture());
        var pinned = sources.pin(pullRef, null);
        var request = new CaptureRequest(
                UUID.randomUUID(), UUID.randomUUID(), 1, Set.of(LinkedWorkItemContentSource.KIND), "3.1.0", 3);

        assertThatThrownBy(
                        () -> new TransactionTemplate(transactions).execute(status -> sources.capture(pinned, request)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("outside a database transaction");
        assertThat(transactionAtProvider).isEmpty();
    }

    private record Fixture(long workspaceId, Repository repository) {}

    private Fixture fixture() {
        String slug = "scm-fetch-" + UUID.randomUUID();
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, URL)
                .orElseGet(() -> providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, URL)));
        var workspace = WorkspaceTestFixtures.persistGitLabWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.gitLabPatWorkspace(slug).withSlug(slug),
                URL);
        var repository = new Repository();
        repository.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        repository.setProvider(provider);
        repository.setName("source");
        repository.setNameWithOwner(slug + "/source");
        repository.setHtmlUrl(URL + "/" + slug + "/source");
        repository.setDefaultBranch("main");
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setPushedAt(Instant.now());
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository = repositories.saveAndFlush(repository);
        monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                workspace, repository.getNameWithOwner(), repository.getNativeId()));
        return new Fixture(workspace.getId(), repository);
    }

    private ItemRef pullRequestItem(Fixture fixture) {
        var repository = fixture.repository();
        var root = repositoryItem(fixture);
        var author = users.saveAndFlush(TestUserFactory.createUser(
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                "author-" + UUID.randomUUID(),
                repository.getProvider()));
        var pull = new PullRequest();
        pull.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        pull.setProvider(repository.getProvider());
        pull.setRepository(repository);
        pull.setNumber(7);
        pull.setTitle("A pull request");
        pull.setBody("Description");
        pull.setState(Issue.State.OPEN);
        pull.setAuthor(author);
        pull.setHtmlUrl(repository.getHtmlUrl() + "/-/merge_requests/7");
        pull.setCreatedAt(Instant.now());
        pull.setUpdatedAt(Instant.now());
        pull.setHeadRefOid("a".repeat(40));
        pull.setBaseRefOid("b".repeat(40));
        pull.setHeadRefName("topic");
        pull.setBaseRefName("main");
        pull = pulls.saveAndFlush(pull);
        return writer.upsert(new ItemRegistration(
                root.workspaceId(), ScmItemEvents.PULL_REQUEST, pull.getId(), root.itemId(), null));
    }

    private ItemRef repositoryItem(Fixture fixture) {
        return writer.upsert(new ItemRegistration(
                fixture.workspaceId(),
                ScmItemEvents.REPOSITORY,
                fixture.repository().getId(),
                null,
                null));
    }
}
