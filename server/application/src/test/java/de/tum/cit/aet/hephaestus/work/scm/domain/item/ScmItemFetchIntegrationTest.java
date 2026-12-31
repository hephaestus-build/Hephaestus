package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import static de.tum.cit.aet.hephaestus.connections.integrations.GitCredentialFixtures.signIn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectedWorkspaces;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.platform.logging.LogCapture;
import de.tum.cit.aet.hephaestus.reviews.result.ResultFreshness;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.GraphQlResponses;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGraphQlClient;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemEventService;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContentState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceFingerprint;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.work.fabric.EvidenceSpoolFixtures;
import de.tum.cit.aet.hephaestus.work.fabric.FabricLayout;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabIssueProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issuecomment.GitLabIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issuecomment.GitLabNoteSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.GitLabMergeRequestSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequestreview.GitLabReviewReconciler;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequestreviewcomment.GitLabDiscussionReader;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequestreviewcomment.GitLabDiscussionSyncService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequestreviewcomment.GitLabPullRequestReviewCommentProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequestreviewthread.GitLabPullRequestReviewThreadProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.sync.backfill.GitLabHistoricalBackfillService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.GeneralReviewCommentContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.IssueContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.IssueMentions;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.LinkedWorkItemContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.RepositoryTreeContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ReviewRepositoryPreparer;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ReviewThreadContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmDiffVersion;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmDiffVersionSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.ScmDiscussionSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitAddressRules;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitAuthorResolver;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitDetails;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue.UnstoredNotes;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.ErasedGitLabReviews;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitCredentials;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryLockManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager.CommitSignature;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager.GitOperationException;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryProperties;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitTransportFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitTreeSnapshots;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryFetchException;
import de.tum.cit.aet.hephaestus.work.scm.metrics.ScmMetrics;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredPullRequestCommentLookup;
import de.tum.cit.aet.hephaestus.work.spi.FoundBy;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventInput;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitors;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.work.spi.SyncContextProvider.SyncContext;
import de.tum.cit.aet.hephaestus.work.spi.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.work.spi.SyncTargetTestBuilder;
import de.tum.cit.aet.hephaestus.work.spi.WorkPeople;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider.SyncSession;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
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
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import org.eclipse.jgit.api.errors.InvalidRemoteException;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;

/**
 * The item source runs against the real database and its transactions. Only the provider is replaced: the credential
 * mint and the fetch record whether a transaction was active when they were called.
 */
class ScmItemFetchIntegrationTest extends BaseIntegrationTest {
    private static final String URL = "https://gitlab.example.test";

    @Autowired
    private ItemIndexService writer;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private IdentityProviderLookup providerLookup;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ActiveConnections sourceConnections;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private RepositoryMonitors workspaceMonitors;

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
    private GitLabSyncProperties properties;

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
    private ScmContributorQueryRepository contributorQueries;

    @Autowired
    private WorkPeople workPeople;

    @Autowired
    private CommitAuthorResolver authorResolver;

    @Autowired
    private List<CommitAddressRules> addressRules;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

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
    private MeetingTransactions meetings;

    @Autowired
    private JdbcTemplate jdbc;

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
    private final GitCredentials credentials = mock(GitCredentials.class);
    private final ScmDiffVersionSource diffVersions = mock(ScmDiffVersionSource.class);

    /** Whether a transaction was active at each credential mint and each fetch, in order. */
    private final List<Boolean> transactionAtProvider = new CopyOnWriteArrayList<>();

    private ScmItemService sources;
    private ScmSourceFingerprints reader;
    private ScmReviewHold hold;

    @BeforeEach
    void setUp() {
        when(git.isEnabled()).thenReturn(true);
        when(credentials.find(anyLong(), anyLong(), eq(IntegrationKind.GITLAB), startsWith(URL + "/")))
                .thenAnswer(call -> {
                    transactionAtProvider.add(TransactionSynchronizationManager.isActualTransactionActive());
                    return Optional.of(signIn("token"));
                });
        doAnswer(call -> {
                    transactionAtProvider.add(TransactionSynchronizationManager.isActualTransactionActive());
                    return null;
                })
                .when(git)
                .ensureRepository(any(), anyString(), any());
        when(git.reviewBase(any(), anyString(), anyString())).thenAnswer(call -> call.getArgument(1));
        var built = pipeline(git);
        sources = built.sources();
        reader = built.reader();
        hold = built.hold();
    }

    private record Pipeline(ScmItemService sources, ScmSourceFingerprints reader, ScmReviewHold hold) {}

    /** The item source and its fingerprint reader on {@code git}, with this test's provider double. */
    private Pipeline pipeline(GitRepositoryManager git) {
        return pipeline(git, null);
    }

    private Pipeline pipeline(GitRepositoryManager git, @Nullable GitTreeSnapshots snapshots) {
        var access = new ScmRepositoryAccess(sourceConnections, repositories, providerLookup);
        var preparer = new ReviewRepositoryPreparer(
                git, pulls, sourceConnections, credentials, repositories, workspaceMonitors, providerLookup);
        // Built on the provider double, so that linked work reads this test's mirror rather than a disabled one.
        var linked = new LinkedWorkItemContentSource(mapper, pulls, issues, git, preparer, consent);
        var workLookup = new ScmWorkLookup(
                issues,
                pulls,
                reviews,
                context.getBean(ErasedGitLabReviews.class),
                List.of(discussionReader()),
                discussionMeters);
        var rangeAuthors = new ScmRangeAuthors(git, contributorQueries, authorResolver, providerLookup, addressRules);
        var capture = new ScmWorkCapture(
                pullContent,
                issueContent,
                generalComments,
                threads,
                linked,
                snapshots == null
                        ? repositoryTree
                        : new RepositoryTreeContentSource(
                                git, snapshots, preparer, context.getBean(PersonDataCopyRecorder.class)),
                new ScmCaptureContributors(users, consent, workPeople, rangeAuthors),
                preparer,
                workLookup,
                occasionEvidence,
                List.of(diffVersions),
                Clock.systemUTC());
        var service = new ScmItemService(
                items,
                access,
                workLookup,
                issueVersions,
                mapper,
                capture,
                mock(ScmGitTree.class),
                occasionEvidence,
                itemTransactions,
                Clock.systemUTC());
        return new Pipeline(
                service,
                new ScmSourceFingerprints(service, capture, itemTransactions),
                new ScmReviewHold(capture, preparer, rangeAuthors, itemTransactions));
    }

    private GitLabDiscussionReader discussionReader() {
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
        return new GitLabDiscussionReader(clients, properties, admission, discussions, notes, issues);
    }

    private ConnectionFencingToken grant(ItemRef item) {
        return sourceConnections
                .findActive(item.workspaceId(), Objects.requireNonNull(item.connectionId()))
                .orElseThrow()
                .fencingToken();
    }

    private void answer(
            ItemRef item, String document, Function<ScriptedGraphQlClient.Request, Mono<ClientGraphQlResponse>> reply) {
        var grant = grant(item);
        when(clients.forConnection(eq(item.workspaceId()), eq(grant), any()))
                .thenReturn(ScriptedGraphQlClient.of(request -> {
                    transactionAtProvider.add(TransactionSynchronizationManager.isActualTransactionActive());
                    assertThat(request.document()).isEqualTo(document);
                    return reply.apply(request);
                }));
    }

    @ParameterizedTest
    @CsvSource({"true, false", "false, false", "true, true", "false, true"})
    void shouldCaptureTheOpenedDiscussionWholeOnlyWhenTheProviderReachedTheEnd(boolean success, boolean upgraded) {
        var item = pullRequestItem(fixture());
        // Upgraded rows have read progress but no observation of unstored notes.
        if (upgraded)
            assertThat(pulls.recordCapturedDiscussionRead(
                            item.workspaceId(), Objects.requireNonNull(item.sourceId()), true))
                    .isOne();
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
                item,
                "GetMergeRequestDiscussions",
                call -> success
                        ? Mono.just(GraphQlResponses.of(
                                Map.of(
                                        "project",
                                        Map.of(
                                                "mergeRequest",
                                                Map.of("id", gitLabParentId(item), "discussions", empty))),
                                List.of()))
                        : Mono.error(new IllegalStateException("Provider unavailable")));
        var selected = ScmDiscussionSource.PULL_REQUEST;
        var request =
                new CaptureRequest(UUID.randomUUID(), UUID.randomUUID(), 1, selected, "3.5.0", 3, selected, event);
        var pinned = sources.pinOccasion(item, version, event);

        var captured = sources.capture(pinned, request);

        assertThat(transactionAtProvider).containsExactly(false);
        assertThat(jdbc.queryForObject(
                        "SELECT discussion_read_whole IS TRUE FROM issue WHERE id = ?", Boolean.class, item.sourceId()))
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
            var again = sources.capture(pinned, request);
            assertThat(again.completeness()).isEqualTo(captured.completeness());
            assertThat(transactionAtProvider).containsExactly(false);
        } else {
            for (var kind : selected)
                assertThat(captured.captureLimitations()).containsEntry(kind, List.of("DISCUSSION_NOT_READ_WHOLE"));
        }
        assertDiscussionOutcome(success ? "whole" : "provider_error");
    }

    @Test
    void shouldLogOnlyTheExceptionTypeWhenTheReadThrows() {
        var item = pullRequestItem(fixture());
        var grant = grant(item);
        when(clients.forConnection(eq(item.workspaceId()), eq(grant), any()))
                .thenThrow(new IllegalStateException("private detail"));
        var request = new CaptureRequest(
                UUID.randomUUID(), UUID.randomUUID(), 1, ScmDiscussionSource.PULL_REQUEST, "3.5.0", 3);
        try (var read = new LogCapture(GitLabDiscussionSyncService.class);
                var outcome = new LogCapture(ScmWorkLookup.class)) {
            sources.capture(sources.pin(item, null), request);
            assertThat(read.messagesAtLeast(Level.WARN))
                    .singleElement()
                    .asString()
                    .contains("error=IllegalStateException")
                    .doesNotContain("private detail");
            assertThat(outcome.messagesAtLeast(Level.WARN))
                    .singleElement()
                    .asString()
                    .contains("outcome=PROVIDER_ERROR", "reason=IllegalStateException")
                    .doesNotContain("private detail");
        }
        assertDiscussionOutcome("provider_error");
    }

    @Test
    void shouldReportARateLimitOnce() {
        var item = pullRequestItem(fixture());
        var limited = new ProviderReply.ThrottleException(Instant.now().plus(Duration.ofHours(1)));
        var grant = grant(item);
        when(clients.forConnection(eq(item.workspaceId()), eq(grant), any()))
                .thenReturn(ScriptedGraphQlClient.of(request -> Mono.error(limited)));
        var request = new CaptureRequest(
                UUID.randomUUID(), UUID.randomUUID(), 1, ScmDiscussionSource.PULL_REQUEST, "3.5.0", 3);
        try (var logs = new LogCapture(ScmWorkLookup.class)) {
            var captured = sources.capture(sources.pin(item, null), request);

            assertThat(captured.captureLimitations())
                    .containsEntry(PullRequestContentSource.COMMENTS, List.of("DISCUSSION_NOT_READ_WHOLE"));
            assertThat(logs.messagesAtLeast(Level.WARN))
                    .containsExactly(
                            "Discussion read before capture: provider=GITLAB, outcome=RATE_LIMITED, workspaceId="
                                    + item.workspaceId() + ", issueId=" + item.sourceId()
                                    + ", reason=ThrottleException");
        }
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
        var fixture = fixture();
        var item = pullRequestItem(fixture);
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
        answer(item, "GetMergeRequestDiscussions", call -> {
            var page = "next".equals(call.text("after")) ? last : first;
            return Mono.just(GraphQlResponses.of(
                    Map.of("project", Map.of("mergeRequest", Map.of("id", gitLabParentId(item), "discussions", page))),
                    List.of()));
        });

        long id = Objects.requireNonNull(item.sourceId());
        var request = new CaptureRequest(
                UUID.randomUUID(), UUID.randomUUID(), 1, ScmDiscussionSource.PULL_REQUEST, "3.5.0", 3);
        var pinned = sources.pin(item, null);
        var captured = sources.capture(pinned, request);

        assertThat(transactionAtProvider).containsExactly(false, false);
        boolean whole = replies.equals("complete");
        boolean reachedEnd = !replies.equals("more");
        var missing = switch (replies) {
            case "internal" -> UnstoredNotes.INTERNAL;
            case "missing_id" -> UnstoredNotes.REFUSED;
            default -> UnstoredNotes.NONE;
        };
        assertThat(issueComments.countByIssueId(id)).isOne();
        assertThat(jdbc.queryForObject("SELECT discussion_read_whole FROM issue WHERE id = ?", Boolean.class, id))
                .isEqualTo(reachedEnd);
        var stored = pulls.findById(id).orElseThrow();
        if (reachedEnd) {
            assertThat(stored.getDiscussionUnstoredNotes()).isEqualTo(missing);
            assertThat(pulls.existsUnfinishedDiscussionRead(fixture.repository().getId()))
                    .isFalse();
            var again = sources.capture(pinned, request);
            assertThat(again.captureLimitations()).isEqualTo(captured.captureLimitations());
            assertThat(transactionAtProvider).containsExactly(false, false);
        } else assertThat(stored.getDiscussionUnstoredNotes()).isNull();
        for (var kind : ScmDiscussionSource.PULL_REQUEST) {
            assertThat(captured.completeness())
                    .containsEntry(kind, whole ? SourceCompleteness.COMPLETE : SourceCompleteness.PARTIAL);
            if (!whole)
                assertThat(captured.captureLimitations())
                        .containsEntry(
                                kind,
                                List.of(
                                        switch (replies) {
                                            case "internal" -> "INTERNAL_NOTE";
                                            case "missing_id" -> "NOTE_NOT_STORED";
                                            default -> "DISCUSSION_NOT_READ_WHOLE";
                                        }));
        }
        assertDiscussionOutcome(outcome);
        var comments = mapper.readTree(Objects.requireNonNull(captured.files().get("context/general_comments.json")))
                .path("comments");
        assertThat(comments.path(0).path("body").asString()).isEqualTo("Run the import twice.");
    }

    private String gitLabParentId(ItemRef item) {
        Issue parent = issues.findById(Objects.requireNonNull(item.sourceId())).orElseThrow();
        return "gid://gitlab/" + (parent instanceof PullRequest ? "MergeRequest/" : "Issue/") + parent.getNativeId();
    }

    private ItemRef issueItem(Fixture fixture) {
        var root = repositoryItem(fixture);
        var issue = new Issue();
        issue.setProviderId(fixture.repository().getProviderId());
        issue.setRepository(fixture.repository());
        issue.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        issue.setNumber(9);
        issue.setTitle("Document the change");
        issue.setState(Issue.State.OPEN);
        issue.setCreatedAt(Instant.now());
        issue.setUpdatedAt(Instant.now());
        issue.setHtmlUrl(fixture.repository().getHtmlUrl() + "/-/issues/9");
        long id = issues.saveAndFlush(issue).getId();
        return writer.upsert(new ItemRegistration(root.workspaceId(), ScmItemEvents.ISSUE, id, root.itemId()));
    }

    @ParameterizedTest
    @CsvSource({
        "0, false, whole",
        "2, false, count_mismatch",
        "1, true, internal_note",
        "1, false, note_not_stored",
        "1, false, not_admitted"
    })
    void shouldCompleteGitLabIssueCommentsOnlyWhenEveryNoteCanBeRead(int count, boolean internal, String outcome) {
        var fixture = fixture();
        var item = issueItem(fixture);
        long id = Objects.requireNonNull(item.sourceId());
        if (internal)
            assertThat(issues.supplyCommentCount(item.workspaceId(), id, 0)).isOne();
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
        var note = new HashMap<String, Object>(Map.of("body", "An issue note", "internal", internal, "system", false));
        if (!outcome.equals("note_not_stored"))
            note.put("id", "gid://gitlab/Note/" + ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        var page = Map.of(
                "count",
                count,
                "nodes",
                count == 0 ? List.of() : List.of(note),
                "pageInfo",
                Map.of("hasNextPage", false));
        boolean replaced = outcome.equals("not_admitted");
        String parent = replaced ? "gid://gitlab/Issue/90000001" : gitLabParentId(item);
        answer(
                item,
                "GetIssueNotes",
                call -> Mono.just(GraphQlResponses.of(
                        Map.of("project", Map.of("issue", Map.of("id", parent, "notes", page))), List.of())));
        var selected = Set.of(IssueContentSource.COMMENTS);
        var request =
                new CaptureRequest(UUID.randomUUID(), UUID.randomUUID(), 1, selected, "3.5.0", 3, selected, event);

        var captured = sources.capture(sources.pinOccasion(item, version, event), request);

        assertThat(transactionAtProvider).containsExactly(false);
        assertDiscussionOutcome(outcome);
        assertThat(issueComments.countByIssueId(id)).isZero();
        var stored = issues.findById(id).orElseThrow();
        if (count <= 1 && !replaced) {
            assertThat(stored.getCommentsCount()).isEqualTo(count);
            var expected = count == 0 ? UnstoredNotes.NONE : internal ? UnstoredNotes.INTERNAL : UnstoredNotes.REFUSED;
            assertThat(stored.getDiscussionUnstoredNotes()).isEqualTo(expected);
            assertThat(issues.existsUnknownCommentCount(
                            item.workspaceId(), fixture.repository().getId()))
                    .isFalse();
            var again = sources.capture(sources.pinOccasion(item, version, event), request);
            assertThat(again.captureLimitations()).isEqualTo(captured.captureLimitations());
            assertThat(transactionAtProvider).containsExactly(false);
        } else {
            assertThat(stored.getCommentsCount()).isNull();
            assertThat(stored.getDiscussionUnstoredNotes()).isNull();
        }
        assertThat(captured.completeness())
                .containsEntry(
                        IssueContentSource.COMMENTS,
                        count == 0 ? SourceCompleteness.COMPLETE : SourceCompleteness.PARTIAL);
        if (count != 0)
            assertThat(captured.captureLimitations())
                    .containsEntry(
                            IssueContentSource.COMMENTS,
                            List.of(
                                    internal
                                            ? "INTERNAL_NOTE"
                                            : count == 1 && !replaced ? "NOTE_NOT_STORED" : "COMMENT_COUNT_UNKNOWN"));
        assertThat(captured.contentStates()).containsEntry(IssueContentSource.COMMENTS, SourceContentState.EMPTY);
    }

    @Test
    void shouldAskGitLabForTheCommentsOfAnIssueOnceBeforeAReviewReadsThem() {
        var item = issueItem(fixture());
        var page = Map.of("count", 0, "nodes", List.of(), "pageInfo", Map.of("hasNextPage", false));
        answer(
                item,
                "GetIssueNotes",
                call -> Mono.just(GraphQlResponses.of(
                        Map.of("project", Map.of("issue", Map.of("id", gitLabParentId(item), "notes", page))),
                        List.of())));
        var pinned = sources.pin(item, null);

        assertThat(sources.fetchMissing(pinned)).isTrue();

        assertThat(issues.findById(Objects.requireNonNull(item.sourceId()))
                        .orElseThrow()
                        .getDiscussionUnstoredNotes())
                .isEqualTo(UnstoredNotes.NONE);
        assertThat(sources.fetchMissing(pinned)).isFalse();
        assertThat(transactionAtProvider).containsExactly(false);
    }

    /**
     * The other reads here get a Java number for the count. This one goes through the client of the application, whose
     * mapper decides which Java type the reader sees.
     */
    @Test
    void shouldReadTheNotesOfAGitLabIssueWholeFromTheAnswersThatGitLabSends() throws Exception {
        var fixture = fixture();
        var item = issueItem(fixture);
        var issue = issues.findById(Objects.requireNonNull(item.sourceId())).orElseThrow();
        long issueId = Objects.requireNonNull(issue.getId());
        long authorId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        var target = new ScmDiscussionSource.Target(
                issueId,
                issue.getNumber(),
                false,
                fixture.repository().getNameWithOwner(),
                Objects.requireNonNull(fixture.repository().getId()));
        try (var gitLab = new MockWebServer()) {
            gitLab.start();
            for (boolean more : new boolean[] {true, false})
                gitLab.enqueue(new MockResponse.Builder()
                        .addHeader("Content-Type", "application/json")
                        .body("""
                        {"data":{"project":{"issue":{"id":"%1$s","notes":{
                          "count":2,"pageInfo":{"hasNextPage":%4$b,"endCursor":"cursor-%4$b"},
                          "nodes":[{"id":"gid://gitlab/Note/%2$d","body":"An issue note","system":false,
                            "internal":false,"url":"https://gitlab.example.test/note/%2$d",
                            "author":{"id":"gid://gitlab/User/%3$d","username":"author-%3$d","name":"Author",
                              "avatarUrl":null,"webUrl":"https://gitlab.example.test/author-%3$d",
                              "publicEmail":"","bot":false},
                            "createdAt":"2025-01-03T10:00:00Z","updatedAt":"2025-01-03T10:00:00Z"}]}}}}}
                        """.formatted(
                                        gitLabParentId(item),
                                        ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                                        authorId,
                                        more))
                        .build());
            var grant = grant(item);
            var stored = new ConnectedWorkspaces();
            var source =
                    ActiveConnectionFixtures.gitLab(grant.connectionId(), 42L, "http://127.0.0.1:" + gitLab.getPort());
            stored.connect(item.workspaceId(), ActiveConnectionFixtures.withGrant(source, grant), "synthetic-token");
            var application = new GitLabGraphQlClientProvider(
                    GitLabCallsFixture.over(stored, () -> context.getBean(WebClient.Builder.class)));
            when(clients.forConnection(eq(item.workspaceId()), eq(grant), any()))
                    .thenAnswer(call ->
                            application.forConnection(item.workspaceId(), grant, call.<Duration>getArgument(2)));

            assertThat(discussionReader()
                            .read(item.workspaceId(), Objects.requireNonNull(item.connectionId()), target)
                            .outcome())
                    .isEqualTo(ScmDiscussionSource.Outcome.WHOLE);
            assertThat(gitLab.getRequestCount()).isEqualTo(2);
            assertThat(Objects.requireNonNull(gitLab.takeRequest().getBody()).utf8())
                    .doesNotContain("cursor-true");
            assertThat(Objects.requireNonNull(gitLab.takeRequest().getBody()).utf8())
                    .contains("\"after\":\"cursor-true\"");
        }

        assertThat(issueComments.countByIssueId(issueId)).isEqualTo(2);
        assertThat(issues.findById(issueId).orElseThrow().getCommentsCount()).isEqualTo(2);
    }

    /**
     * The sync holds the issue and has not yet written its author, who also wrote the note. A reader that held the
     * author's row while it waits for the issue would deadlock with the sync.
     */
    @Test
    void shouldStoreTheNotesOfAGitLabIssueWhileASyncWritesTheirAuthor() {
        var fixture = fixture();
        var item = issueItem(fixture);
        var issue = issues.findById(Objects.requireNonNull(item.sourceId())).orElseThrow();
        long issueId = Objects.requireNonNull(issue.getId());
        long repositoryId = Objects.requireNonNull(fixture.repository().getId());
        long authorId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        String login = "author-" + authorId;
        var note = Map.of(
                "id",
                "gid://gitlab/Note/" + ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                "body",
                "An issue note",
                "internal",
                false,
                "system",
                false,
                "author",
                Map.of("id", "gid://gitlab/User/" + authorId, "username", login, "name", "Author"));
        var page = Map.of("count", 1, "nodes", List.of(note), "pageInfo", Map.of("hasNextPage", false));
        answer(
                item,
                "GetIssueNotes",
                call -> Mono.just(GraphQlResponses.of(
                        Map.of("project", Map.of("issue", Map.of("id", gitLabParentId(item), "notes", page))),
                        List.of())));
        var target = new ScmDiscussionSource.Target(
                issueId, issue.getNumber(), false, fixture.repository().getNameWithOwner(), repositoryId);
        var issueSync = context.getBean(GitLabIssueProcessor.class);
        var synced = new GitLabIssueProcessor.SyncIssueData(
                gitLabParentId(item),
                String.valueOf(issue.getNumber()),
                "Document the change again",
                null,
                "opened",
                false,
                issue.getHtmlUrl(),
                Instant.now().toString(),
                Instant.now().plusSeconds(1).toString(),
                null,
                "gid://gitlab/User/" + authorId,
                login,
                "Author",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null);

        var result = meetings.meet(
                Tx.stopping(
                        () -> issueSync.processFromSync(
                                synced,
                                ProcessingContext.forSync(
                                        item.workspaceId(), fixture.repository(), IdentityProviderType.GITLAB)),
                        "AND issue_type = 'ISSUE' AND NOT retired FOR NO KEY UPDATE"),
                Tx.running(() -> discussionReader()
                        .read(item.workspaceId(), Objects.requireNonNull(item.connectionId()), target)));

        assertThat(result.secondWaited()).as("the reader waits for the issue").isTrue();
        assertThat(result.second().outcome()).isEqualTo(ScmDiscussionSource.Outcome.WHOLE);
        assertThat(issueComments.countByIssueId(issueId)).isOne();
        var stored = issues.findById(issueId).orElseThrow();
        assertThat(stored.getTitle()).isEqualTo("Document the change again");
        assertThat(stored.getCommentsCount()).isOne();
    }

    @Test
    void shouldRefuseDiscussionReadsAndWritesForAnotherWorkspaceOnTheSameProvider() {
        var owner = fixture();
        long other = fixture().workspaceId();
        long issueId = Objects.requireNonNull(issueItem(owner).sourceId());
        long pullId = Objects.requireNonNull(pullRequestItem(owner).sourceId());

        assertThat(issues.findDiscussionTarget(other, issueId)).isEmpty();
        assertThat(issues.findDiscussionTarget(other, pullId)).isEmpty();
        assertThat(issues.supplyCommentCount(other, issueId, 3)).isZero();
        assertThat(issues.recordIssueDiscussion(other, issueId, null, 2, UnstoredNotes.INTERNAL, null))
                .isZero();
        assertThat(issues.recordUnstoredNote(other, issueId, UnstoredNotes.INTERNAL))
                .isZero();
        assertThat(issues.recordUnstoredNote(other, pullId, UnstoredNotes.INTERNAL))
                .isZero();
        assertThat(pulls.recordCapturedDiscussionRead(other, pullId, true)).isZero();
        assertThat(pulls.recordMergeRequestDiscussion(other, pullId, true, UnstoredNotes.INTERNAL, null))
                .isZero();

        var issue = issues.findById(issueId).orElseThrow();
        var pull = pulls.findById(pullId).orElseThrow();
        assertThat(issue.getCommentsCount()).isNull();
        assertThat(issue.getDiscussionUnstoredNotes()).isNull();
        assertThat(pull.getDiscussionReadWhole()).isNull();
        assertThat(pull.getDiscussionUnstoredNotes()).isNull();
        assertThat(issues.recordUnstoredNote(owner.workspaceId(), issueId, UnstoredNotes.INTERNAL))
                .isOne();
        assertThat(issues.recordUnstoredNote(owner.workspaceId(), pullId, UnstoredNotes.INTERNAL))
                .isOne();
        assertThat(issues.findById(issueId).orElseThrow().getDiscussionUnstoredNotes())
                .isEqualTo(UnstoredNotes.INTERNAL);
        assertThat(pulls.findById(pullId).orElseThrow().getDiscussionUnstoredNotes())
                .isEqualTo(UnstoredNotes.INTERNAL);

        assertThat(pulls.recordMergeRequestDiscussion(owner.workspaceId(), pullId, false, null, UnstoredNotes.INTERNAL))
                .isOne();
        assertThat(pulls.findById(pullId).orElseThrow().getDiscussionUnstoredNotes())
                .isEqualTo(UnstoredNotes.INTERNAL);
        // A whole read that saw no gap must not clear one that a webhook recorded while it read.
        assertThat(pulls.recordMergeRequestDiscussion(
                        owner.workspaceId(), pullId, true, UnstoredNotes.NONE, UnstoredNotes.NONE))
                .isZero();
        assertThat(issues.recordIssueDiscussion(owner.workspaceId(), issueId, null, 0, UnstoredNotes.NONE, null))
                .isZero();
        assertThat(pulls.findById(pullId).orElseThrow().getDiscussionUnstoredNotes())
                .isEqualTo(UnstoredNotes.INTERNAL);
        assertThat(issues.findById(issueId).orElseThrow().getDiscussionUnstoredNotes())
                .isEqualTo(UnstoredNotes.INTERNAL);
        assertThat(pulls.recordMergeRequestDiscussion(
                        owner.workspaceId(), pullId, true, UnstoredNotes.NONE, UnstoredNotes.INTERNAL))
                .isOne();
        assertThat(issues.recordIssueDiscussion(
                        owner.workspaceId(), issueId, null, 0, UnstoredNotes.NONE, UnstoredNotes.INTERNAL))
                .isOne();
        assertThat(issues.findById(issueId).orElseThrow().getDiscussionUnstoredNotes())
                .isEqualTo(UnstoredNotes.NONE);
        assertThat(pulls.findById(pullId).orElseThrow().getDiscussionUnstoredNotes())
                .isEqualTo(UnstoredNotes.NONE);

        // A partial read never downgrades a refusal, whatever it finds.
        assertThat(pulls.recordMergeRequestDiscussion(
                        owner.workspaceId(), pullId, true, UnstoredNotes.REFUSED, UnstoredNotes.NONE))
                .isOne();
        assertThat(pulls.recordMergeRequestDiscussion(
                        owner.workspaceId(), pullId, false, UnstoredNotes.INTERNAL, UnstoredNotes.REFUSED))
                .isOne();
        assertThat(pulls.recordMergeRequestDiscussion(owner.workspaceId(), pullId, false, null, UnstoredNotes.REFUSED))
                .isOne();
        assertThat(pulls.findById(pullId).orElseThrow().getDiscussionUnstoredNotes())
                .isEqualTo(UnstoredNotes.REFUSED);
    }

    @ParameterizedTest
    @CsvSource({"true, INTERNAL_NOTE", "false, INTERNAL_NOTE", "true, NOTE_NOT_STORED", "false, NOTE_NOT_STORED"})
    void shouldStopRepairAfterOneFullReadEvenWhenAnUnstoredNoteLimitsCapture(boolean mergeRequest, String reason) {
        var fixture = fixture();
        long workspaceId = fixture.workspaceId();
        var repository = fixture.repository();
        String path = repository.getNameWithOwner();
        var item = mergeRequest ? pullRequestItem(fixture) : issueItem(fixture);
        var project = admission.capture(workspaceId, repository).orElseThrow();
        var target = SyncTargetTestBuilder.syncTarget()
                .nativeId(repository.getNativeId())
                .id(project.monitorId())
                .scopeId(workspaceId)
                .repositoryNameWithOwner(path)
                .pullRequestBackfillHighWaterMark(7)
                .pullRequestBackfillCheckpoint(0)
                .build();
        var targets = mock(SyncTargetProvider.class);
        var repositorySources = mock(RepositorySources.class);
        var mergeRequests = mock(GitLabMergeRequestSyncService.class);
        var handle = mock(SyncExecutionHandle.class);
        var repair = new GitLabHistoricalBackfillService(
                targets,
                repositories,
                repositorySources,
                null,
                mergeRequests,
                new SyncSchedulerProperties(7, "0 0 3 * * *", 15, null, null),
                mock(),
                pulls,
                issues,
                admission);
        int total = mergeRequest ? 1 : 0;
        when(repositorySources.providerId(workspaceId, IntegrationKind.GITLAB.path()))
                .thenReturn(Optional.of(project.connection().providerId()));
        when(mergeRequests.countMergeRequests(workspaceId, path)).thenReturn(total);
        when(targets.getSyncSession(workspaceId, IntegrationKind.GITLAB))
                .thenReturn(Optional.of(new SyncSession(
                        workspaceId,
                        "group",
                        "Group",
                        "group",
                        null,
                        URL,
                        List.of(target),
                        new SyncContext(workspaceId, "group", "Group", null),
                        project.connection().connectionId())));
        when(targets.restartCompletedBackfill(workspaceId, target.id(), total, total, true))
                .thenReturn(Optional.of(target));
        repair.repairCompletedRepositories(workspaceId, handle);
        verify(targets).restartCompletedBackfill(workspaceId, target.id(), total, total, true);

        var end = Map.of("hasNextPage", false);
        var hidden = Map.of("id", "gid://gitlab/Note/1", "internal", true, "system", false);
        var refused = Map.of("body", "Missing id", "internal", false, "system", false);
        var nodes = reason.equals("INTERNAL_NOTE") ? List.of(hidden) : List.of(hidden, refused);
        var page = Map.of("count", nodes.size(), "nodes", nodes, "pageInfo", end);
        var discussion = Map.of("id", "gid://gitlab/Discussion/1", "notes", page);
        var projectData = mergeRequest
                ? Map.of(
                        "mergeRequest",
                        Map.of(
                                "id",
                                gitLabParentId(item),
                                "discussions",
                                Map.of("nodes", List.of(discussion), "pageInfo", end)))
                : Map.of("issue", Map.of("id", gitLabParentId(item), "notes", page));
        answer(
                item,
                mergeRequest ? "GetMergeRequestDiscussions" : "GetIssueNotes",
                call -> Mono.just(GraphQlResponses.of(Map.of("project", projectData), List.of())));
        var kind = mergeRequest ? GeneralReviewCommentContentSource.KIND : IssueContentSource.COMMENTS;
        var captured = sources.capture(
                sources.pin(item, null),
                new CaptureRequest(UUID.randomUUID(), UUID.randomUUID(), 1, Set.of(kind), "3.5.0", 3));
        assertThat(captured.captureLimitations()).containsEntry(kind, List.of(reason));
        assertThat(captured.completeness()).containsEntry(kind, SourceCompleteness.PARTIAL);
        assertThat(transactionAtProvider).containsExactly(false);

        repair.repairCompletedRepositories(workspaceId, handle);
        verify(mergeRequests, times(2)).countMergeRequests(workspaceId, path);
        verify(targets).restartCompletedBackfill(workspaceId, target.id(), total, total, true);
        verify(handle, never()).reportWarnings();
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
                        fixture.connectionId(),
                        fixture.repository().getNameWithOwner(),
                        7,
                        "b".repeat(40),
                        "a".repeat(40)))
                .thenAnswer(call -> {
                    transactionAtProvider.add(TransactionSynchronizationManager.isActualTransactionActive());
                    throw unavailable;
                });
        var request = new CaptureRequest(
                UUID.randomUUID(), UUID.randomUUID(), 1, Set.of(PullRequestContentSource.DIFF), "3.5.0", 3);
        assertThatThrownBy(() -> sources.capture(pinned, request)).isSameAs(unavailable);
        assertThat(transactionAtProvider).containsExactly(false, false, false);
    }

    @Test
    void shouldFetchTheReviewedRepositoryWithNoTransactionWhenAPullRequestCaptureReadsTheClone() {
        doAnswer(call -> {
                    transactionAtProvider.add(TransactionSynchronizationManager.isActualTransactionActive());
                    throw new RepositoryFetchException(new InvalidRemoteException("unreachable"), false);
                })
                .when(git)
                .ensureRepository(any(), anyString(), any());
        var pullRef = pullRequestItem(fixture());
        var pinned = sources.pin(pullRef, null);

        var captured = sources.capture(
                pinned,
                new CaptureRequest(
                        UUID.randomUUID(), UUID.randomUUID(), 1, Set.of(LinkedWorkItemContentSource.KIND), "3.5.0", 3));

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
                new CaptureRequest(UUID.randomUUID(), UUID.randomUUID(), 1, kinds, "3.5.0", 3));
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
                    throw new RepositoryFetchException(new InvalidRemoteException("unreachable"), false);
                })
                .when(git)
                .ensureRepository(any(), anyString(), any());
        doAnswer(call -> {
                    call.<Consumer<CommitSignature>>getArgument(3)
                            .accept(new CommitSignature("a".repeat(40), "", "", "Fixes #12"));
                    return null;
                })
                .when(git)
                .forEachCommitSignature(any(), anyString(), anyString(), any());
        var pullRef = pullRequestItem(fixture());
        var kinds = Set.of(LinkedWorkItemContentSource.KIND);
        var captured = sources.capture(
                sources.pin(pullRef, null),
                new CaptureRequest(UUID.randomUUID(), UUID.randomUUID(), 1, kinds, "3.5.0", 3));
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

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldPrepareTheTreeOutsideTheTransactionAndReleaseItWhenThePinChanges(boolean pinChanges, @TempDir Path root)
            throws Exception {
        mirrorHolds(true);
        var pull = pullRequestItem(fixture());
        var snapshots = mock(GitTreeSnapshots.class);
        var source = pipeline(git, snapshots).sources();
        var pinned = source.pin(pull, null);
        var request = new CaptureRequest(
                UUID.randomUUID(), UUID.randomUUID(), 1, Set.of(RepositoryTreeContentSource.KIND), "3.5.0", 3);
        var layout = new FabricLayout(root.toString());
        try (var copy = EvidenceSpoolFixtures.directory(layout.spool(), pull.workspaceId())) {
            Path staging = copy.path();
            when(snapshots.readTreeSnapshot(any(), eq("a".repeat(40)), eq("b".repeat(40))))
                    .thenAnswer(call -> {
                        assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                                .isFalse();
                        Files.writeString(staging.resolve("App.java"), "class App {}\n");
                        if (pinChanges) {
                            var update = new TransactionTemplate(transactions);
                            update.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                            update.executeWithoutResult(status ->
                                    jdbc.update("UPDATE issue SET title=? WHERE id=?", "A new title", pull.sourceId()));
                        }
                        return new GitTreeSnapshots.GitTreeSnapshot(
                                staging, "a".repeat(40), "c".repeat(40), 13, 1, true, Set.of());
                    });

            if (pinChanges) {
                assertThatThrownBy(() -> source.capture(pinned, request))
                        .isInstanceOfSatisfying(
                                ItemCaptureException.class,
                                failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.VERSION_UNAVAILABLE));
                assertThat(staging).doesNotExist();
            } else {
                var captured = source.capture(pinned, request);
                try (var cleanup = captured.cleanup()) {
                    assertThat(cleanup).isNotNull();
                    assertThat(captured.directories())
                            .singleElement()
                            .satisfies(
                                    directory -> assertThat(directory.source()).isEqualTo(staging));
                }
                assertThat(staging).doesNotExist();
            }
        }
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
                UUID.randomUUID(), UUID.randomUUID(), 1, Set.of(LinkedWorkItemContentSource.KIND), "3.5.0", 3);

        assertThatThrownBy(
                        () -> new TransactionTemplate(transactions).execute(status -> sources.capture(pinned, request)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("outside a database transaction");
        assertThat(transactionAtProvider).isEmpty();
    }

    @Test
    void shouldHoldAPullRequestWithoutAFetchWhileACommitOfTheHeldRangeNamesSomebodyUnknown() {
        mirrorHolds(true);
        String address = UUID.randomUUID() + "@example.com";
        var pullRef = pullRequestItem(fixture());
        commitsNameTheirAuthor(address);
        var pinned = sources.pin(pullRef, null);

        assertThat(hold.hold(pinned, null)).contains(ReviewRequestReason.COMMIT_AUTHOR_UNKNOWN);

        // Exactly the pinned base and head.
        verify(git).forEachCommitSignature(any(), eq("b".repeat(40)), eq("a".repeat(40)), any());
        assertThat(transactionAtProvider).isEmpty();

        var author = author(pullRef);
        author.setEmail(address);
        users.saveAndFlush(author);

        assertThat(hold.hold(pinned, null)).isEmpty();
    }

    @Test
    void shouldFetchTheRangeOnceOutsideATransactionWhenTheMirrorDoesNotHoldIt() {
        mirrorHolds(false);
        doAnswer(call -> {
                    transactionAtProvider.add(TransactionSynchronizationManager.isActualTransactionActive());
                    mirrorHolds(true);
                    return null;
                })
                .when(git)
                .ensureRepository(any(), anyString(), any());
        commitsNameTheirAuthor(UUID.randomUUID() + "@example.com");
        var pinned = sources.pin(pullRequestItem(fixture()), null);

        assertThat(hold.hold(pinned, null)).contains(ReviewRequestReason.COMMIT_AUTHOR_UNKNOWN);
        assertThat(hold.hold(pinned, null)).contains(ReviewRequestReason.COMMIT_AUTHOR_UNKNOWN);

        // One credential mint and one fetch for both requests.
        assertThat(transactionAtProvider).containsExactly(false, false);
    }

    @ParameterizedTest
    @ValueSource(strings = {"fetch fails", "fetch brings no commit", "no credential", "commit unreadable"})
    void shouldSayThatTheCommitsCannotBeReadAndLogNoAddress(String cause) {
        mirrorHolds(cause.equals("commit unreadable"));
        switch (cause) {
            case "fetch fails" ->
                doThrow(new RepositoryFetchException(new InvalidRemoteException("ada@example.com"), false))
                        .when(git)
                        .ensureRepository(any(), anyString(), any());
            case "no credential" ->
                doReturn(Optional.empty())
                        .when(credentials)
                        .find(anyLong(), anyLong(), eq(IntegrationKind.GITLAB), anyString());
            case "commit unreadable" ->
                doThrow(new GitOperationException("Cannot read", new IllegalStateException("ada@example.com")))
                        .when(git)
                        .forEachCommitSignature(any(), anyString(), anyString(), any());
            default -> {}
        }
        var pinned = sources.pin(pullRequestItem(fixture()), null);

        try (var logs = new LogCapture(ScmReviewHold.class)) {
            assertThat(hold.hold(pinned, null)).contains(ReviewRequestReason.COMMITS_UNREADABLE);

            assertThat(logs.messagesAtLeast(Level.WARN))
                    .singleElement()
                    .asString()
                    .contains("workspaceId=" + pinned.item().workspaceId())
                    .doesNotContain("ada@example.com");
        }
    }

    @Test
    void shouldHoldNothingWhenTheServerReadsNoClone() {
        when(git.isEnabled()).thenReturn(false);

        assertThat(hold.hold(sources.pin(pullRequestItem(fixture()), null), null))
                .isEmpty();

        verify(git, never()).forEachCommitSignature(any(), anyString(), anyString(), any());
    }

    @Test
    void shouldHoldNoIssue() {
        assertThat(hold.hold(sources.pin(issueItem(fixture()), null), null)).isEmpty();

        verify(git, never()).forEachCommitSignature(any(), anyString(), anyString(), any());
    }

    /** The hold passed, because the address leads to exactly one person. That person then chose No AI. */
    @Test
    void shouldWithholdTheCaptureWhenTheAddressOfACommitLeadsToAPersonWhoChoseNoAi() {
        mirrorHolds(true);
        String address = UUID.randomUUID() + "@example.com";
        commitsNameTheirAuthor(address);
        var fixture = fixture();
        var pullRef = pullRequestItem(fixture);
        var other = TestUserFactory.createUser(
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                "committed-" + UUID.randomUUID(),
                providers.findById(fixture.repository().getProviderId()).orElseThrow());
        other.setEmail(address);
        other = users.saveAndFlush(other);
        TestUserFactory.ensureAccountForUser(accounts, identities, other);
        var pinned = sources.pin(pullRef, null);
        assertThat(hold.hold(pinned, null)).isEmpty();
        jdbc.update(
                "UPDATE account SET ai_choice='NO_AI', ai_choice_at=now() WHERE id="
                        + "(SELECT account_id FROM identity WHERE provider_id=? AND provider_user_key=?)",
                other.getProviderId(),
                Long.toString(other.getNativeId()));

        assertThatThrownBy(() -> sources.capture(pinned, diffRequest()))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        refusal -> assertThat(refusal.code()).isEqualTo(ItemCaptureCode.CONSENT_WITHHELD));
    }

    /** The link went after the hold passed, so the next request gives the reason. */
    @Test
    void shouldCaptureNothingWhenAPersonOfThePinnedCommitsIsNoLongerKnown() {
        mirrorHolds(true);
        commitsNameTheirAuthor(UUID.randomUUID() + "@example.com");
        var pinned = sources.pin(pullRequestItem(fixture()), null);

        assertThatThrownBy(() -> sources.capture(pinned, diffRequest()))
                .isInstanceOfSatisfying(ItemCaptureException.class, refusal -> {
                    assertThat(refusal.code()).isEqualTo(ItemCaptureCode.VERSION_UNAVAILABLE);
                    assertThat(refusal.getMessage()).doesNotContain("@");
                });
    }

    /** A comparison with an earlier review reads the linked work of commits that a review would wait for. */
    @Test
    void shouldStillReadLinkedWorkWhenACommitNamesSomebodyUnknown() {
        mirrorHolds(true);
        commitsNameTheirAuthor(UUID.randomUUID() + "@example.com");
        var pullRef = pullRequestItem(fixture());
        var kinds = Set.of(LinkedWorkItemContentSource.KIND);

        var read = new TransactionTemplate(transactions)
                .execute(status -> reader.fingerprints(pullRef, kinds, null, mapper));

        assertThat(read).containsOnlyKeys(LinkedWorkItemContentSource.KIND);
    }

    @Test
    void shouldReadTheCommitsAndTheNamedIssuesOfAMergeRequest() {
        mirrorHolds(true);
        // The application's own content source reads a git storage that is off here.
        pullContent = new PullRequestContentSource(
                mapper,
                git,
                pulls,
                context.getBean(PullRequestReviewCommentRepository.class),
                new ReviewRepositoryPreparer(
                        git, pulls, sourceConnections, credentials, repositories, workspaceMonitors, providerLookup),
                context.getBean(DeliveredPullRequestCommentLookup.class));
        sources = pipeline(git).sources();
        String address = UUID.randomUUID() + "@example.com";
        var fixture = fixture();
        var pullRef = pullRequestItem(fixture);
        var author = author(pullRef);
        author.setEmail(address);
        users.saveAndFlush(author);
        jdbc.update("UPDATE issue SET body='See #7 and #9' WHERE id=?", pullRef.sourceId());
        long issue = Objects.requireNonNull(issueItem(fixture).sourceId());
        doAnswer(call -> {
                    call.<Consumer<CommitSignature>>getArgument(3)
                            .accept(new CommitSignature("a".repeat(40), address, address, "Fixes #11"));
                    return null;
                })
                .when(git)
                .forEachCommitSignature(any(), anyString(), anyString(), any());
        doAnswer(call -> {
                    call.<Consumer<CommitDetails>>getArgument(3)
                            .accept(new CommitDetails(
                                    "a".repeat(40),
                                    "Fixes #11",
                                    null,
                                    "Ada",
                                    address,
                                    Instant.EPOCH,
                                    "Ada",
                                    address,
                                    Instant.EPOCH,
                                    0,
                                    0,
                                    0,
                                    List.of(),
                                    List.of("b".repeat(40)),
                                    "Fixes #11"));
                    return null;
                })
                .when(git)
                .forEachCommitBetween(any(), anyString(), anyString(), any());
        var pinned = sources.pin(pullRef, null);

        var mentions = sources.issueMentions(pinned, true).orElseThrow();
        assertThat(mentions.commits()).isTrue();
        assertThat(mentions.numbers()).containsExactly(7, 9, 11);
        assertThat(mentions.occurrences())
                .extracting(IssueMentions.Occurrence::field)
                .containsExactly("body", "body");
        // Issue 7 and merge request 7 are different work on GitLab.
        long repository = fixture.repository().getId();
        assertThat(issues.findAllByRepositoryIdAndNumberIn(repository, mentions.numbers(), false))
                .extracting(Issue::getId)
                .containsExactly(issue);
        assertThat(issues.findAllByRepositoryIdAndNumberIn(repository, mentions.numbers(), true))
                .extracting(Issue::getId)
                .containsExactlyInAnyOrder(issue, pullRef.sourceId());

        var commits = new ArrayList<String>();
        assertThat(sources.readCommits(
                        pinned, commit -> commits.add(commit.path("message").asString())))
                .isTrue();
        assertThat(commits).containsExactly("Fixes #11");

        // A person of the commits is not known any more: nobody can tell who must agree.
        commitsNameTheirAuthor(UUID.randomUUID() + "@example.com");
        assertThat(sources.readCommits(pinned, commit -> commits.add("another")))
                .isFalse();
        // A server that stores no repositories holds no range either.
        commitsNameTheirAuthor(address);
        mirrorHolds(false);
        assertThat(sources.readCommits(pinned, commit -> commits.add("another")))
                .isFalse();
        assertThat(commits).hasSize(1);
    }

    private CaptureRequest diffRequest() {
        when(diffVersions.kind()).thenReturn(IntegrationKind.GITLAB);
        when(diffVersions.capture(anyLong(), anyLong(), anyString(), eq(7), anyString(), anyString()))
                .thenReturn(new ScmDiffVersion(71, "b".repeat(40), "b".repeat(40), "a".repeat(40)));
        return new CaptureRequest(
                UUID.randomUUID(),
                UUID.randomUUID(),
                1,
                Set.of(PullRequestContentSource.DIFF),
                ClasspathSourceCatalogRegistry.CURRENT_VERSION_VALUE,
                3);
    }

    private void mirrorHolds(boolean range) {
        when(git.isRepositoryCloned(any())).thenReturn(range);
        when(git.commitExists(any(), anyString())).thenReturn(range);
    }

    private void commitsNameTheirAuthor(String address) {
        doAnswer(call -> {
                    call.<Consumer<CommitSignature>>getArgument(3)
                            .accept(new CommitSignature("a".repeat(40), address, address, "Change"));
                    return null;
                })
                .when(git)
                .forEachCommitSignature(any(), anyString(), anyString(), any());
    }

    private User author(ItemRef pullRef) {
        return users.findById(Objects.requireNonNull(
                        jdbc.queryForObject("SELECT author_id FROM issue WHERE id=?", Long.class, pullRef.sourceId())))
                .orElseThrow();
    }

    private record Fixture(long workspaceId, Repository repository, long connectionId) {}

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
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setName("source");
        repository.setNameWithOwner(slug + "/source");
        repository.setHtmlUrl(URL + "/" + slug + "/source");
        repository.setDefaultBranch("main");
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository = repositories.saveAndFlush(repository);
        var monitor = monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                workspace, repository.getNameWithOwner(), repository.getNativeId()));
        return new Fixture(workspace.getId(), repository, monitor.getConnectionId());
    }

    private ItemRef pullRequestItem(Fixture fixture) {
        var repository = fixture.repository();
        var root = repositoryItem(fixture);
        var author = users.saveAndFlush(TestUserFactory.createUser(
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                "author-" + UUID.randomUUID(),
                providers.findById(repository.getProviderId()).orElseThrow()));
        var pull = new PullRequest();
        pull.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        pull.setProviderId(repository.getProviderId());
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
        return writer.upsert(
                new ItemRegistration(root.workspaceId(), ScmItemEvents.PULL_REQUEST, pull.getId(), root.itemId()));
    }

    private ItemRef repositoryItem(Fixture fixture) {
        return writer.importRoot(
                new ItemRegistration(
                        fixture.workspaceId(),
                        ScmItemEvents.REPOSITORY,
                        fixture.repository().getId(),
                        null),
                fixture.connectionId());
    }
}
