package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest;

import static de.tum.cit.aet.hephaestus.context.entities.items.scm.GraphQlResponseStubValidator.Vendor.GITLAB;
import static de.tum.cit.aet.hephaestus.context.entities.items.scm.GraphQlResponseStubValidator.assertVendorCouldReturn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ScmDiscussionRead;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ScmDiscussionSource.Outcome;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecentSyncResult;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncCursorKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.BackfillBatchResult;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlFixture;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabItemWrite;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabListReader;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabSyncConstants;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.UnstoredNotes;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.GitLabDiscussionSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone.dto.GitLabMilestoneDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabAdmissionTestFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabReadProgress;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.GraphQlResponses;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.slf4j.LoggerFactory;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpStatus;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

class GitLabMergeRequestSyncServiceTest extends BaseUnitTest {

    private final GitLabProjectAdmission projectAdmission = mock(GitLabProjectAdmission.class);

    private final GitLabReadProgress progress = mock(GitLabReadProgress.class);
    private final Logger logger = (Logger) LoggerFactory.getLogger(GitLabMergeRequestSyncService.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    private static final Long SCOPE_ID = 100L;
    private static final String FULL_PATH = "hephaestustest/demo-repository";
    private static final String LISTING = "GetProjectMergeRequests";
    private static final String REVIEWER_PAGES = "GetMergeRequestReviewers";

    @Mock
    private GitLabGraphQlClientProvider graphQlClientProvider;

    @Mock
    private GitLabMergeRequestProcessor mergeRequestProcessor;

    @Mock
    private GitLabDiscussionSyncService discussionSyncService;

    @Mock
    private GitLabClosingIssueClient closingIssueClient;

    @Mock
    private HttpGraphQlClient client;

    @Mock
    private GraphQlClient.RequestSpec requestSpec;

    private GitLabMergeRequestSyncService service;

    private final Deque<ClientGraphQlResponse> scriptedResponses = new ArrayDeque<>();

    @BeforeEach
    void setUp() {
        appender.start();
        logger.addAppender(appender);
        service = new GitLabMergeRequestSyncService(
                graphQlClientProvider,
                new GitLabGraphQlResponseHandler(new SimpleMeterRegistry()),
                mergeRequestProcessor,
                discussionSyncService,
                closingIssueClient,
                new GitLabSyncProperties(Duration.ofSeconds(30), Duration.ofSeconds(60), Duration.ZERO),
                mock(GitLabApprovalClient.class),
                projectAdmission,
                progress,
                new GitLabListReader(
                        graphQlClientProvider,
                        new GitLabGraphQlResponseHandler(new SimpleMeterRegistry()),
                        new GitLabSyncProperties(Duration.ofSeconds(30), Duration.ofSeconds(60), Duration.ZERO)));
        lenient().when(graphQlClientProvider.forScope(eq(SCOPE_ID), any())).thenReturn(client);
        lenient().when(graphQlClientProvider.getRateLimitRemaining(SCOPE_ID)).thenReturn(100);
        lenient().when(client.documentName(anyString())).thenReturn(requestSpec);
        lenient().when(requestSpec.variable(anyString(), any())).thenReturn(requestSpec);
        lenient()
                .when(requestSpec.execute())
                .thenAnswer(
                        invocation -> scriptedResponses.isEmpty() ? Mono.empty() : Mono.just(scriptedResponses.poll()));
    }

    @AfterEach
    void releaseEvents() {
        logger.detachAppender(appender);
        appender.stop();
    }

    @Test
    void shouldStoreChangedItemsWhenReadingTheRetryPageFails() {
        var since = OffsetDateTime.parse("2026-03-04T00:00:00Z");
        when(progress.retryPage(any(), eq(SyncCursorKind.PULL_REQUEST), any(), anyInt()))
                .thenReturn(List.of(17));
        when(requestSpec.execute())
                .thenReturn(Mono.error(new IllegalStateException("Read failed")))
                .thenReturn(Mono.just(response(nullable(List.of(mergeRequest(3))))));
        when(mergeRequestProcessor.processFromSync(any(), any()))
                .thenReturn(new GitLabItemWrite.Stored<>(new MergeRequest()));

        assertThat(service.syncMergeRequests(SCOPE_ID, repository(), since)).isEqualTo(SyncResult.completed(1));
        verify(requestSpec).variable("iids", List.of("17"));
        verify(requestSpec).variable("updatedAfter", since.toString());
        verify(progress, never()).resolved(any(), eq(SyncCursorKind.PULL_REQUEST), eq(Set.of(17)));
    }

    @Test
    void shouldReadTheFailedMergeRequestByNumberBesideTheNextWindow() {
        Project project = repository();
        var since = OffsetDateTime.parse("2026-03-04T00:00:00Z");
        List<Map<String, Object>> nodes = nullable(List.of(mergeRequest(3)));
        assertVendorCouldReturn(GITLAB, "GetProjectMergeRequests", "project.mergeRequests.nodes", nodes);
        var item = GraphQlResponses.of(
                Map.of(
                        "project",
                        Map.of(
                                "id",
                                "gid://gitlab/Project/7",
                                "mergeRequests",
                                Map.of("nodes", nodes, "count", 1, "pageInfo", Map.of("hasNextPage", false)))),
                List.of());
        scriptedResponses.add(item);
        scriptedResponses.add(item);
        scriptedResponses.add(GraphQlResponses.of(
                Map.of(
                        "project",
                        Map.of(
                                "id",
                                "gid://gitlab/Project/7",
                                "mergeRequests",
                                Map.of("nodes", List.of(), "count", 0, "pageInfo", Map.of("hasNextPage", false)))),
                List.of()));
        when(progress.retryPage(any(), eq(SyncCursorKind.PULL_REQUEST), any(), anyInt()))
                .thenReturn(List.of())
                .thenReturn(List.of(3))
                .thenReturn(List.of());
        when(mergeRequestProcessor.processFromSync(any(), any()))
                .thenThrow(new IllegalStateException("store failed"))
                .thenReturn(new GitLabItemWrite.Stored<>(new MergeRequest()));
        when(discussionSyncService.syncDiscussionsForMergeRequest(anyLong(), any(), any(), any()))
                .thenReturn(new GitLabDiscussionSyncService.Sync(1, ScmDiscussionRead.of(Outcome.WHOLE)));

        assertThat(service.syncMergeRequests(SCOPE_ID, project, null)).isEqualTo(SyncResult.completed(0));
        verify(progress).retryLater(any(), eq(SyncCursorKind.PULL_REQUEST), eq(3));

        assertThat(service.syncMergeRequests(SCOPE_ID, project, since)).isEqualTo(SyncResult.completed(1));
        verify(requestSpec).variable("iids", List.of("3"));
        verify(requestSpec).variable("updatedAfter", since.toString());
        verify(progress).resolved(any(), eq(SyncCursorKind.PULL_REQUEST), eq(Set.of(3)));
        assertThat(scriptedResponses).isEmpty();
    }

    /** Nothing else asks for the discussions of a merge request that does not change any more. */
    @Test
    void shouldKeepAMergeRequestWaitingWhenItsDiscussionsWereNotReadToTheEnd() {
        when(progress.retryPage(any(), eq(SyncCursorKind.PULL_REQUEST), any(), anyInt()))
                .thenReturn(List.of(3, 4, 5))
                .thenReturn(List.of());
        List<Map<String, Object>> nodes = nullable(List.of(mergeRequest(3), mergeRequest(4), mergeRequest(5)));
        scriptedResponses.add(GraphQlResponses.of(
                Map.of(
                        "project",
                        Map.of(
                                "id",
                                "gid://gitlab/Project/7",
                                "mergeRequests",
                                Map.of("nodes", nodes, "count", 3, "pageInfo", Map.of("hasNextPage", false)))),
                List.of()));
        scriptedResponses.add(response(List.of()));
        when(mergeRequestProcessor.processFromSync(any(), any()))
                .thenReturn(new GitLabItemWrite.Stored<>(new MergeRequest()));
        when(discussionSyncService.syncDiscussionsForMergeRequest(anyLong(), any(), any(), any()))
                .thenReturn(new GitLabDiscussionSyncService.Sync(1, ScmDiscussionRead.of(Outcome.PARTIAL_MORE_PAGES)))
                .thenThrow(new IllegalStateException("ordinary failure"))
                .thenReturn(new GitLabDiscussionSyncService.Sync(1, ScmDiscussionRead.of(Outcome.INTERNAL_NOTE)));

        assertThat(service.syncMergeRequests(SCOPE_ID, repository(), null)).isEqualTo(SyncResult.completed(3));

        verify(progress).resolved(any(), eq(SyncCursorKind.PULL_REQUEST), eq(Set.of(5)));
    }

    @Test
    void shouldReadNewerMergeRequestsEvenWhenTheOlderOneFailsAgain() {
        Project project = repository();
        var since = OffsetDateTime.parse("2026-03-04T00:00:00Z");
        when(progress.retryPage(any(), eq(SyncCursorKind.PULL_REQUEST), any(), anyInt()))
                .thenReturn(List.of(3))
                .thenReturn(List.of());
        var failed = nullable(List.of(mergeRequest(3)));
        scriptedResponses.add(GraphQlResponses.of(
                Map.of(
                        "project",
                        Map.of(
                                "id",
                                "gid://gitlab/Project/7",
                                "mergeRequests",
                                Map.of("nodes", failed, "count", 1, "pageInfo", Map.of("hasNextPage", false)))),
                List.of()));
        scriptedResponses.add(response(nullable(List.of(mergeRequest(4)))));
        when(mergeRequestProcessor.processFromSync(any(), any()))
                .thenThrow(new IllegalStateException("store failed"))
                .thenReturn(new GitLabItemWrite.Stored<>(new MergeRequest()));

        when(discussionSyncService.syncDiscussionsForMergeRequest(anyLong(), any(), any(), any()))
                .thenReturn(new GitLabDiscussionSyncService.Sync(1, ScmDiscussionRead.of(Outcome.WHOLE)));

        assertThat(service.syncMergeRequests(SCOPE_ID, project, since)).isEqualTo(SyncResult.completed(1));
        verify(requestSpec).variable("updatedAfter", since.toString());
        verify(progress).retryLater(any(), eq(SyncCursorKind.PULL_REQUEST), eq(3));
        verify(progress).resolved(any(), eq(SyncCursorKind.PULL_REQUEST), eq(Set.of(4)));
    }

    @Test
    void shouldAbortAConcurrentWriteWithoutReadingTheNextPageAndAllowAFreshSync() {
        Project repository = repository();
        List<Map<String, Object>> nodes = nullable(List.of(mergeRequest(3)));
        assertVendorCouldReturn(GITLAB, LISTING, "project.mergeRequests.nodes", nodes);
        scriptedResponses.add(response(nodes, List.of(), true));
        scriptedResponses.add(response(nodes));
        when(mergeRequestProcessor.processFromSync(any(), any()))
                .thenThrow(new PessimisticLockingFailureException(
                        "private-statement-canary", new SQLException("private-row-canary", "55P03")))
                .thenReturn(new GitLabItemWrite.Stored<>(new MergeRequest()));

        assertThat(service.syncMergeRequests(SCOPE_ID, repository, null)).isEqualTo(SyncResult.abortedError(0));
        assertThat(scriptedResponses).hasSize(1);
        assertConcurrentWriteStayedLocal();

        assertThat(service.syncMergeRequests(SCOPE_ID, repository, null)).isEqualTo(SyncResult.completed(1));
        assertThat(scriptedResponses).isEmpty();
    }

    @Test
    void shouldAbortAConcurrentHistoricalWriteWithoutAdvancingItsCheckpointAndAllowAFreshBatch() {
        Project repository = repository();
        List<Map<String, Object>> nodes = nullable(List.of(mergeRequest(3)));
        assertVendorCouldReturn(GITLAB, "GetProjectMergeRequestsHistorical", "project.mergeRequests.nodes", nodes);
        scriptedResponses.add(response(nodes, List.of(), true));
        scriptedResponses.add(response(nodes));
        when(mergeRequestProcessor.processFromSync(any(), any()))
                .thenThrow(new PessimisticLockingFailureException(
                        "private-statement-canary", new SQLException("private-row-canary", "55P03")))
                .thenReturn(new GitLabItemWrite.Stored<>(new MergeRequest()));

        assertThat(service.backfillMergeRequests(SCOPE_ID, repository, null, 1))
                .isEqualTo(BackfillBatchResult.abortedWithError());
        assertThat(scriptedResponses).hasSize(1);
        assertConcurrentWriteStayedLocal();

        assertThat(service.backfillMergeRequests(SCOPE_ID, repository, null, 1))
                .isEqualTo(new BackfillBatchResult(1, 3, 3, null, true, false));
        assertThat(scriptedResponses).isEmpty();
    }

    @Test
    void shouldAbortWithoutReadingTheNextPageAndAllowAFreshSyncWhenADiscussionWriteConflicts() {
        Project repository = repository();
        List<Map<String, Object>> nodes = nullable(List.of(commentedMergeRequest(3)));
        assertVendorCouldReturn(GITLAB, LISTING, "project.mergeRequests.nodes", nodes);
        scriptedResponses.add(response(nodes, List.of(), true));
        scriptedResponses.add(response(nodes));
        when(mergeRequestProcessor.processFromSync(any(), any()))
                .thenReturn(new GitLabItemWrite.Stored<>(new MergeRequest()));
        when(discussionSyncService.syncDiscussionsForMergeRequest(anyLong(), any(), any(), any()))
                .thenThrow(new PessimisticLockingFailureException(
                        "private-statement-canary", new SQLException("private-row-canary", "55P03")))
                .thenReturn(new GitLabDiscussionSyncService.Sync(1, ScmDiscussionRead.of(Outcome.WHOLE)));

        assertThat(service.syncMergeRequests(SCOPE_ID, repository, null)).isEqualTo(SyncResult.abortedError(0));
        assertThat(scriptedResponses).hasSize(1);
        assertConcurrentWriteStayedLocal();

        assertThat(service.syncMergeRequests(SCOPE_ID, repository, null)).isEqualTo(SyncResult.completed(1));
        assertThat(scriptedResponses).isEmpty();
    }

    @Test
    void shouldAbortWithoutAdvancingTheCheckpointAndAllowAFreshBatchWhenAHistoricalDiscussionWriteConflicts() {
        Project repository = repository();
        List<Map<String, Object>> nodes = nullable(List.of(commentedMergeRequest(3)));
        assertVendorCouldReturn(GITLAB, "GetProjectMergeRequestsHistorical", "project.mergeRequests.nodes", nodes);
        scriptedResponses.add(response(nodes, List.of(), true));
        scriptedResponses.add(response(nodes));
        when(mergeRequestProcessor.processFromSync(any(), any()))
                .thenReturn(new GitLabItemWrite.Stored<>(new MergeRequest()));
        when(discussionSyncService.syncDiscussionsForMergeRequest(anyLong(), any(), any(), any()))
                .thenThrow(new PessimisticLockingFailureException(
                        "private-statement-canary", new SQLException("private-row-canary", "55P03")))
                .thenReturn(new GitLabDiscussionSyncService.Sync(1, ScmDiscussionRead.of(Outcome.WHOLE)));

        assertThat(service.backfillMergeRequests(SCOPE_ID, repository, null, 1))
                .isEqualTo(BackfillBatchResult.abortedWithError());
        assertThat(scriptedResponses).hasSize(1);
        assertConcurrentWriteStayedLocal();

        assertThat(service.backfillMergeRequests(SCOPE_ID, repository, null, 1))
                .isEqualTo(new BackfillBatchResult(1, 3, 3, null, true, false));
        assertThat(scriptedResponses).isEmpty();
    }

    @Test
    void shouldKeepTheMergeRequestAndReadTheNextPageWhenItsDiscussionSyncFailsForAnotherReason() {
        Project repository = repository();
        List<Map<String, Object>> nodes = nullable(List.of(commentedMergeRequest(3)));
        assertVendorCouldReturn(GITLAB, LISTING, "project.mergeRequests.nodes", nodes);
        scriptedResponses.add(response(nodes, List.of(), true));
        scriptedResponses.add(response(nodes));
        when(mergeRequestProcessor.processFromSync(any(), any()))
                .thenReturn(new GitLabItemWrite.Stored<>(new MergeRequest()));
        when(discussionSyncService.syncDiscussionsForMergeRequest(anyLong(), any(), any(), any()))
                .thenThrow(new IllegalStateException("ordinary failure"))
                .thenReturn(new GitLabDiscussionSyncService.Sync(1, ScmDiscussionRead.of(Outcome.WHOLE)));

        assertThat(service.syncMergeRequests(SCOPE_ID, repository, null)).isEqualTo(SyncResult.completed(2));
        assertThat(scriptedResponses).isEmpty();
        assertThat(appender.list)
                .noneMatch(
                        event -> event.getFormattedMessage().equals("Mirror write conflicts with another transaction"));
    }

    /** Merge request !{@code iid} with a user note, so the sync reads its discussions. */
    private static Map<String, @Nullable Object> commentedMergeRequest(int iid) {
        Map<String, @Nullable Object> node = mergeRequest(iid);
        node.put("userNotesCount", 1);
        return node;
    }

    @Test
    void shouldReadDiscussionsOfAnApprovedOrSettledMergeRequestWithNoUserNotes() {
        // userNotesCount excludes approval system notes, so zero user notes must not skip discussions.
        assertThat(GitLabMergeRequestSyncService.readsDiscussions(0, true, "opened"))
                .isTrue();
        assertThat(GitLabMergeRequestSyncService.readsDiscussions(0, false, "merged"))
                .isTrue();
        assertThat(GitLabMergeRequestSyncService.readsDiscussions(0, false, "closed"))
                .isTrue();
        assertThat(GitLabMergeRequestSyncService.readsDiscussions(3, false, "opened"))
                .isTrue();
    }

    /** One request is spared only where a whole read stored every note. */
    @ParameterizedTest
    @CsvSource({",,true", "false,,true", "true,NONE,false", "true,INTERNAL,true", "true,REFUSED,true"})
    void shouldReadTheDiscussionsOfAnUntouchedMergeRequestUntilNothingIsMissing(
            @Nullable Boolean whole, @Nullable UnstoredNotes missing, boolean reads) {
        var stored = new MergeRequest();
        stored.setDiscussionsReadWhole(whole);
        stored.setDiscussionsUnstoredNotes(missing);
        when(mergeRequestProcessor.processFromSync(any(), any())).thenReturn(new GitLabItemWrite.Stored<>(stored));
        lenient()
                .when(discussionSyncService.syncDiscussionsForMergeRequest(anyLong(), any(), any(), any()))
                .thenReturn(new GitLabDiscussionSyncService.Sync(0, ScmDiscussionRead.of(Outcome.WHOLE)));
        Map<String, @Nullable Object> node = mergeRequest(3);
        node.put("userNotesCount", 0);
        scriptedResponses.add(response(nullable(List.of(node))));

        assertThat(service.syncMergeRequests(SCOPE_ID, repository(), null)).isEqualTo(SyncResult.completed(1));

        verify(discussionSyncService, times(reads ? 1 : 0))
                .syncDiscussionsForMergeRequest(anyLong(), any(), eq(stored), any());
    }

    @Test
    void shouldReadDiscussionsWhenTheUserNotesCountIsUnknown() {
        assertThat(GitLabMergeRequestSyncService.readsDiscussions(null, false, "opened"))
                .isTrue();
    }

    @Test
    void shouldSpareTheRequestForAnUntouchedOpenMergeRequest() {
        assertThat(GitLabMergeRequestSyncService.readsDiscussions(0, false, "opened"))
                .isFalse();
    }

    @Test
    void shouldHandOnEveryReviewerAndTheirStateWhenTheFollowUpPagesReachTheListsEnd() {
        scriptedResponses.add(listing(reviewers(21, true, "first-end", twentyReviewersFrom(100))));
        scriptedResponses.add(reviewerPage(reviewers(21, false, "second-end", List.of(reviewer(8, "user3", null)))));

        service.syncMergeRequests(SCOPE_ID, repository(), null);

        List<GitLabMergeRequestProcessor.SyncReviewerData> synced = Objects.requireNonNull(syncedReviewers());
        assertThat(synced).hasSize(21);
        assertThat(synced)
                .extracting(
                        reviewer -> reviewer.user().username(),
                        GitLabMergeRequestProcessor.SyncReviewerData::reviewState)
                .startsWith(tuple("user100", "APPROVED"))
                .endsWith(tuple("user3", null));
    }

    @ParameterizedTest
    @ValueSource(strings = {LISTING, "GetProjectMergeRequestsHistorical"})
    void shouldCaptureOnlyTheSelectedPipelinesSummary(String document) {
        var node = mergeRequest(3);
        String sha = "b".repeat(40);
        String path = "/" + FULL_PATH + "/-/pipelines/31";
        node.put("headPipeline", Map.of("sha", sha, "status", "FAILED", "path", path));
        node.put(
                "workPipeline",
                Map.of(
                        "sha",
                        sha,
                        "status",
                        "FAILED",
                        "path",
                        path,
                        "jobs",
                        Map.of("nodes", List.of(), "pageInfo", Map.of("hasNextPage", false))));
        node.put(
                "testPipeline",
                Map.of(
                        "sha",
                        sha,
                        "status",
                        "FAILED",
                        "path",
                        path,
                        "testReportSummary",
                        Map.of(
                                "total",
                                Map.of("count", 6, "success", 2, "failed", 1, "skipped", 2, "error", 1),
                                "testSuites",
                                Map.of(
                                        "pageInfo",
                                        Map.of("hasNextPage", true),
                                        "nodes",
                                        List.of(Map.of(
                                                "name",
                                                "unit",
                                                "total_count",
                                                4,
                                                "success_count",
                                                2,
                                                "failed_count",
                                                1,
                                                "skipped_count",
                                                0,
                                                "error_count",
                                                1))))));
        var nodes = nullable(List.of(node));
        assertVendorCouldReturn(GITLAB, document, "project.mergeRequests.nodes", nodes);
        scriptedResponses.add(response(nodes));
        if (document.endsWith("Historical")) {
            service.backfillMergeRequests(SCOPE_ID, repository(), null, 10);
        } else {
            service.syncMergeRequests(SCOPE_ID, repository(), null);
        }
        var details = Objects.requireNonNull(synced().getFirst().headPipeline().details());
        var report = Objects.requireNonNull(details.testReport());
        assertThat(report.partial()).isTrue();
        assertThat(report.counts().total()).isEqualTo(6);
        assertThat(report.counts().skipped()).isEqualTo(2);
        assertThat(report.suites()).singleElement().satisfies(suite -> {
            assertThat(suite.name()).isEqualTo("unit");
            assertThat(suite.counts().errors()).isOne();
            assertThat(suite.counts().failed()).isOne();
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {LISTING, "GetProjectMergeRequestsHistorical"})
    void shouldHandOnTheMilestoneAsTheMergeRequestNamesIt(String document) {
        List<Map<String, Object>> nodes = List.of(Map.of(
                "id",
                "gid://gitlab/MergeRequest/3003",
                "iid",
                "3",
                "title",
                "Add reviewers",
                "state",
                "opened",
                "milestone",
                Map.of(
                        "id", "gid://gitlab/GitLabMilestone/801",
                        "iid", "4",
                        "title", "Sprint",
                        "state", "closed",
                        "webPath", "/groups/course/-/milestones/4",
                        "groupMilestone", true)));
        assertVendorCouldReturn(GITLAB, document, "project.mergeRequests.nodes", nodes);
        scriptedResponses.add(response(nodes));

        if (document.endsWith("Historical")) {
            service.backfillMergeRequests(SCOPE_ID, repository(), null, 10);
        } else {
            service.syncMergeRequests(SCOPE_ID, repository(), null);
        }

        assertThat(synced())
                .extracting(GitLabMergeRequestProcessor.SyncMergeRequestData::milestone)
                .containsExactly(new GitLabMilestoneDTO(
                        801L,
                        4,
                        "Sprint",
                        null,
                        "closed",
                        null,
                        "/groups/course/-/milestones/4",
                        null,
                        true,
                        null,
                        null));
    }

    @Test
    void shouldHandOnNoReviewerListWhenTheFollowUpPagesRepeatACursor() {
        scriptedResponses.add(listing(reviewers(60, true, "first-end", twentyReviewersFrom(100))));
        scriptedResponses.add(reviewerPage(reviewers(60, true, "second-end", twentyReviewersFrom(200))));
        scriptedResponses.add(reviewerPage(reviewers(60, true, "second-end", twentyReviewersFrom(300))));

        service.syncMergeRequests(SCOPE_ID, repository(), null);

        assertThat(syncedReviewers()).isNull();
    }

    @ParameterizedTest
    @CsvSource({
        "labels, GetMergeRequestLabels, ProjectLabel",
        "assignees, GetMergeRequestAssignees, User",
        "approvedBy, GetMergeRequestApprovals, User"
    })
    void shouldLeaveTheStoredListWhenALaterPageOfItCannotBeRead(String list, String document, String type) {
        Map<String, @Nullable Object> item = mergeRequest(3);
        item.put(list, page(type, 1, "a"));
        scriptedResponses.add(response(nullable(List.of(item))));
        List<Map<String, Object>> later =
                List.of(Map.of("id", Objects.requireNonNull(item.get("id")), list, page(type, 2, "b")));
        assertVendorCouldReturn(GITLAB, document, "project.mergeRequests.nodes", later);
        scriptedResponses.add(response(later));

        service.syncMergeRequests(SCOPE_ID, repository(), null);

        var synced = synced().getFirst();
        assertThat(
                        switch (list) {
                            case "labels" -> synced.syncLabels();
                            case "assignees" -> synced.syncAssignees();
                            default -> synced.syncApprovers();
                        })
                .isNull();
        verify(requestSpec).variable("after", "b");
    }

    /** A page with one entry of a longer list, whose next page starts at {@code endCursor}. */
    private static Map<String, Object> page(String type, int id, String endCursor) {
        return Map.of(
                "count",
                3,
                "pageInfo",
                Map.of("hasNextPage", true, "endCursor", endCursor),
                "nodes",
                List.of(Map.of("id", "gid://gitlab/" + type + "/" + id)));
    }

    @Test
    void anEmptyPageCannotWithdrawApprovalsWhenGitLabCountsAnApprover() {
        var item = mergeRequest(3);
        item.put("approvedBy", Map.of("count", 1, "nodes", List.of(), "pageInfo", Map.of("hasNextPage", false)));
        scriptedResponses.add(response(nullable(List.of(item))));

        service.syncMergeRequests(SCOPE_ID, repository(), null);

        assertThat(synced().getFirst().syncApprovers()).isNull();
    }

    @Test
    void shouldTellAHeadPipelineThatFailedToLoadFromOneGitLabSaysIsNotThere() {
        Map<String, @Nullable Object> failed = mergeRequest(3);
        failed.put("headPipeline", null);
        Map<String, @Nullable Object> none = mergeRequest(4);
        none.put("headPipeline", null);
        Map<String, @Nullable Object> skipped = mergeRequest(5);
        skipped.put("headPipeline", Map.of("status", "SKIPPED", "sha", "c".repeat(40)));
        List<Map<String, Object>> nodes = nullable(List.of(failed, none, skipped));
        assertVendorCouldReturn(GITLAB, LISTING, "project.mergeRequests.nodes", nodes);
        scriptedResponses.add(response(
                nodes,
                List.of(GraphQlResponses.error(
                        "Internal server error", "project", "mergeRequests", "nodes", 0, "headPipeline"))));

        service.syncMergeRequests(SCOPE_ID, repository(), null);

        assertThat(synced())
                .extracting(GitLabMergeRequestProcessor.SyncMergeRequestData::headPipeline)
                .containsExactly(
                        GitLabHeadPipeline.NOT_CAPTURED,
                        GitLabHeadPipeline.NO_PIPELINE,
                        GitLabHeadPipeline.reported("SKIPPED", "c".repeat(40)));
    }

    @ParameterizedTest(name = "{0}: headPipeline {1}")
    @CsvSource({
        "GetProjectMergeRequests, answered as null, NO_PIPELINE,",
        "GetProjectMergeRequests, left out, NOT_CAPTURED, success",
        "GetProjectMergeRequests, failed to load, NOT_CAPTURED, success",
        "GetProjectMergeRequestsHistorical, answered as null, NO_PIPELINE,",
        "GetProjectMergeRequestsHistorical, left out, NOT_CAPTURED, success",
        "GetProjectMergeRequestsHistorical, failed to load, NOT_CAPTURED, success"
    })
    void shouldReplaceTheStoredPipelineOnlyWhenTheProductionCodecsReadThatTheHeadHasNone(
            String document, String headPipeline, GitLabHeadPipeline.Kind read, @Nullable String stored) {
        String head = "b".repeat(40);
        Map<String, @Nullable Object> node = mergeRequest(3);
        if (!headPipeline.equals("left out")) {
            node.put("headPipeline", null);
        }
        List<Map<String, Object>> nodes = nullable(List.of(node));
        assertVendorCouldReturn(GITLAB, document, "project.mergeRequests.nodes", nodes);
        List<Map<String, ?>> errors = headPipeline.equals("failed to load")
                ? List.of(GraphQlResponses.error(
                        "Internal server error", "project", "mergeRequests", "nodes", 0, "headPipeline"))
                : List.of();
        var client = productionCodecClient(body(nodes, errors));
        when(graphQlClientProvider.forScope(eq(SCOPE_ID), any())).thenReturn(client);
        MergeRequest pr = new MergeRequest();
        pr.setHeadSha(head);
        pr.observeHeadPipeline(head, "success", Instant.EPOCH);

        if (document.equals(LISTING)) {
            service.syncMergeRequests(SCOPE_ID, repository(), null);
        } else {
            service.backfillMergeRequests(SCOPE_ID, repository(), null, 10);
        }

        List<GitLabMergeRequestProcessor.SyncMergeRequestData> synced = synced();
        assertThat(synced).hasSize(1);
        GitLabHeadPipeline observed = synced.getFirst().headPipeline();
        assertThat(observed.kind()).isEqualTo(read);
        observed.observeOn(pr, Instant.EPOCH.plusSeconds(60));
        assertThat(pr.getHeadPipelineSha()).isEqualTo(head);
        assertThat(pr.getHeadPipelineStatus()).isEqualTo(stored);
    }

    @Test
    void shouldTreatAPipelineWhoseStatusFailedToLoadAsNotCaptured() {
        Map<String, @Nullable Object> node = mergeRequest(3);
        Map<String, @Nullable Object> pipeline = new HashMap<>();
        pipeline.put("status", null);
        pipeline.put("sha", "c".repeat(40));
        node.put("headPipeline", pipeline);
        List<Map<String, Object>> nodes = nullable(List.of(node));
        assertVendorCouldReturn(GITLAB, LISTING, "project.mergeRequests.nodes", nodes);
        scriptedResponses.add(response(
                nodes,
                List.of(GraphQlResponses.error(
                        "Internal server error", "project", "mergeRequests", "nodes", 0, "headPipeline", "status"))));

        service.syncMergeRequests(SCOPE_ID, repository(), null);

        assertThat(synced())
                .singleElement()
                .satisfies(data -> assertThat(data.headPipeline()).isEqualTo(GitLabHeadPipeline.NOT_CAPTURED));
    }

    @Test
    void shouldHandOnNoApproversAndNoApprovalWhereThoseFieldsFailedToLoad() {
        Map<String, @Nullable Object> node = mergeRequest(3);
        node.put("approved", null);
        node.put("approvedBy", null);
        List<Map<String, Object>> nodes = nullable(List.of(node));
        assertVendorCouldReturn(GITLAB, LISTING, "project.mergeRequests.nodes", nodes);
        scriptedResponses.add(response(
                nodes,
                List.of(
                        GraphQlResponses.error(
                                "Internal server error", "project", "mergeRequests", "nodes", 0, "approved"),
                        GraphQlResponses.error(
                                "Internal server error", "project", "mergeRequests", "nodes", 0, "approvedBy"))));

        service.syncMergeRequests(SCOPE_ID, repository(), null);

        assertThat(synced()).singleElement().satisfies(data -> {
            assertThat(data.approved()).isNull();
            assertThat(data.syncApprovers()).isNull();
        });
    }

    @Test
    void shouldHandOnADiffBaseOnlyBesideTheHeadGitLabPairedItWith() {
        String head = "b".repeat(40);
        String base = "a".repeat(40);
        Map<String, @Nullable Object> paired = mergeRequest(3);
        paired.put("diffRefs", Map.of("headSha", head, "baseSha", base));
        Map<String, @Nullable Object> otherHead = mergeRequest(4);
        otherHead.put("diffRefs", Map.of("headSha", "c".repeat(40), "baseSha", base));
        Map<String, @Nullable Object> noPairedHead = mergeRequest(5);
        noPairedHead.put("diffRefs", Map.of("baseSha", base));
        Map<String, @Nullable Object> blankPairedHead = mergeRequest(6);
        blankPairedHead.put("diffRefs", Map.of("headSha", " ", "baseSha", base));
        Map<String, @Nullable Object> blankBase = mergeRequest(7);
        blankBase.put("diffRefs", Map.of("headSha", head, "baseSha", " "));
        Map<String, @Nullable Object> noBase = mergeRequest(8);
        noBase.put("diffRefs", Map.of("headSha", head));
        Map<String, @Nullable Object> noRefs = mergeRequest(9);
        noRefs.put("diffRefs", null);
        Map<String, @Nullable Object> noHead = mergeRequest(10);
        noHead.put("diffHeadSha", null);
        noHead.put("diffRefs", Map.of("headSha", head, "baseSha", base));
        List<Map<String, Object>> nodes =
                nullable(List.of(paired, otherHead, noPairedHead, blankPairedHead, blankBase, noBase, noRefs, noHead));
        assertVendorCouldReturn(GITLAB, LISTING, "project.mergeRequests.nodes", nodes);
        scriptedResponses.add(response(nodes));

        service.syncMergeRequests(SCOPE_ID, repository(), null);

        assertThat(synced())
                .extracting(GitLabMergeRequestProcessor.SyncMergeRequestData::baseSha)
                .containsExactly(base, null, null, null, null, null, null, null);
    }

    @Test
    void shouldHandOnNoDiffBaseWhereItsHeadOrPairFailedToLoadAndLeaveTheOtherMergeRequestsAlone() {
        String head = "b".repeat(40);
        String base = "a".repeat(40);
        List<Map<String, @Nullable Object>> read = IntStream.rangeClosed(3, 7)
                .mapToObj(iid -> {
                    Map<String, @Nullable Object> node = mergeRequest(iid);
                    node.put("diffRefs", Map.of("headSha", head, "baseSha", base));
                    return node;
                })
                .toList();
        List<Map<String, Object>> nodes = nullable(read);
        assertVendorCouldReturn(GITLAB, LISTING, "project.mergeRequests.nodes", nodes);
        // GitLab names each failed field by its merge request's index; the last merge request has none.
        scriptedResponses.add(response(
                nodes,
                List.of(
                        GraphQlResponses.error(
                                "Internal server error", "project", "mergeRequests", "nodes", 0, "diffHeadSha"),
                        GraphQlResponses.error(
                                "Internal server error", "project", "mergeRequests", "nodes", 1, "diffRefs"),
                        GraphQlResponses.error(
                                "Internal server error", "project", "mergeRequests", "nodes", 2, "diffRefs", "headSha"),
                        GraphQlResponses.error(
                                "Internal server error",
                                "project",
                                "mergeRequests",
                                "nodes",
                                3,
                                "diffRefs",
                                "baseSha"))));

        service.syncMergeRequests(SCOPE_ID, repository(), null);

        assertThat(synced())
                .extracting(
                        GitLabMergeRequestProcessor.SyncMergeRequestData::diffHeadSha,
                        GitLabMergeRequestProcessor.SyncMergeRequestData::baseSha)
                .containsExactly(
                        tuple(null, null), tuple(head, null), tuple(head, null), tuple(head, null), tuple(head, base));
    }

    @Test
    void shouldHandOnTheHistoricalPageDiffBaseOnlyBesideItsPairedHead() {
        String base = "a".repeat(40);
        Map<String, @Nullable Object> paired = mergeRequest(3);
        paired.put("diffRefs", Map.of("headSha", "b".repeat(40), "baseSha", base));
        Map<String, @Nullable Object> otherHead = mergeRequest(4);
        otherHead.put("diffRefs", Map.of("headSha", "c".repeat(40), "baseSha", base));
        List<Map<String, Object>> nodes = nullable(List.of(paired, otherHead));
        assertVendorCouldReturn(GITLAB, "GetProjectMergeRequestsHistorical", "project.mergeRequests.nodes", nodes);
        scriptedResponses.add(response(nodes));

        service.backfillMergeRequests(SCOPE_ID, repository(), null, 10);

        assertThat(synced())
                .extracting(GitLabMergeRequestProcessor.SyncMergeRequestData::baseSha)
                .containsExactly(base, null);
    }

    @Test
    void shouldPreserveMissingMergeRequestCountersAsUnknown() {
        List<Map<String, Object>> nodes = nullable(List.of(mergeRequest(3)));
        assertVendorCouldReturn(GITLAB, LISTING, "project.mergeRequests.nodes", nodes);
        scriptedResponses.add(response(nodes));

        service.syncMergeRequests(SCOPE_ID, repository(), null);

        assertThat(synced()).singleElement().satisfies(data -> {
            assertThat(data.commitCount()).isNull();
            assertThat(data.commentsCount()).isNull();
            assertThat(data.discussionLocked()).isNull();
            assertThat(data.additions()).isNull();
            assertThat(data.deletions()).isNull();
            assertThat(data.fileCount()).isNull();
        });
    }

    @Test
    void shouldPreserveOnlyMissingDiffSummaryFieldsAsUnknown() {
        Map<String, @Nullable Object> node = mergeRequest(3);
        node.put("commitCount", 0);
        node.put("userNotesCount", 0);
        node.put("discussionLocked", false);
        node.put("diffStatsSummary", Map.of("additions", 0));
        List<Map<String, Object>> nodes = nullable(List.of(node));
        assertVendorCouldReturn(GITLAB, LISTING, "project.mergeRequests.nodes", nodes);
        scriptedResponses.add(response(nodes));

        service.syncMergeRequests(SCOPE_ID, repository(), null);

        assertThat(synced()).singleElement().satisfies(data -> {
            assertThat(data.commitCount()).isZero();
            assertThat(data.commentsCount()).isZero();
            assertThat(data.discussionLocked()).isFalse();
            assertThat(data.additions()).isZero();
            assertThat(data.deletions()).isNull();
            assertThat(data.fileCount()).isNull();
        });
    }

    @ParameterizedTest
    @CsvSource({"additions,,0,0", "deletions,0,,0", "fileCount,0,0,"})
    void shouldNotPassFailedCounterFieldsAsKnownValuesOrDiscardValidSiblings(
            String failedField, @Nullable Integer additions, @Nullable Integer deletions, @Nullable Integer fileCount) {
        Map<String, @Nullable Object> failed = countedMergeRequest(3);
        Map<String, @Nullable Object> valid = countedMergeRequest(4);
        List<Map<String, Object>> nodes = nullable(List.of(failed, valid));
        assertVendorCouldReturn(GITLAB, LISTING, "project.mergeRequests.nodes", nodes);
        scriptedResponses.add(response(
                nodes,
                List.of(
                        GraphQlResponses.error("Read failed", "project", "mergeRequests", "nodes", 0, "commitCount"),
                        GraphQlResponses.error("Read failed", "project", "mergeRequests", "nodes", 0, "userNotesCount"),
                        GraphQlResponses.error(
                                "Read failed", "project", "mergeRequests", "nodes", 0, "discussionLocked"),
                        GraphQlResponses.error(
                                "Read failed",
                                "project",
                                "mergeRequests",
                                "nodes",
                                0,
                                "diffStatsSummary",
                                failedField))));

        service.syncMergeRequests(SCOPE_ID, repository(), null);

        assertThat(synced())
                .extracting(
                        GitLabMergeRequestProcessor.SyncMergeRequestData::commitCount,
                        GitLabMergeRequestProcessor.SyncMergeRequestData::commentsCount,
                        GitLabMergeRequestProcessor.SyncMergeRequestData::discussionLocked,
                        GitLabMergeRequestProcessor.SyncMergeRequestData::additions,
                        GitLabMergeRequestProcessor.SyncMergeRequestData::deletions,
                        GitLabMergeRequestProcessor.SyncMergeRequestData::fileCount)
                .containsExactly(tuple(null, null, null, additions, deletions, fileCount), tuple(0, 0, false, 0, 0, 0));
    }

    @Test
    void shouldNotPassFailedDiffSummaryAsKnownCountsOnHistoricalPages() {
        List<Map<String, Object>> nodes = nullable(List.of(countedMergeRequest(3), countedMergeRequest(4)));
        assertVendorCouldReturn(GITLAB, "GetProjectMergeRequestsHistorical", "project.mergeRequests.nodes", nodes);
        scriptedResponses.add(response(
                nodes,
                List.of(GraphQlResponses.error(
                        "Read failed", "project", "mergeRequests", "nodes", 0, "diffStatsSummary"))));

        service.backfillMergeRequests(SCOPE_ID, repository(), null, 10);

        assertThat(synced())
                .extracting(
                        GitLabMergeRequestProcessor.SyncMergeRequestData::additions,
                        GitLabMergeRequestProcessor.SyncMergeRequestData::deletions,
                        GitLabMergeRequestProcessor.SyncMergeRequestData::fileCount)
                .containsExactly(tuple(null, null, null), tuple(0, 0, 0));
    }

    private static Map<String, @Nullable Object> countedMergeRequest(int iid) {
        Map<String, @Nullable Object> node = mergeRequest(iid);
        node.put("commitCount", 0);
        node.put("userNotesCount", 0);
        node.put("discussionLocked", false);
        node.put("diffStatsSummary", Map.of("additions", 0, "deletions", 0, "fileCount", 0));
        return node;
    }

    private void assertConcurrentWriteStayedLocal() {
        assertThat(appender.list)
                .filteredOn(
                        event -> event.getFormattedMessage().equals("Mirror write conflicts with another transaction"))
                .singleElement()
                .satisfies(event -> {
                    assertThat(event.getLevel()).isEqualTo(Level.WARN);
                    assertThat(event.getKeyValuePairs()).isNotNull();
                    assertThat(event.getKeyValuePairs().stream()
                                    .collect(Collectors.toMap(pair -> pair.key, pair -> pair.value)))
                            .containsExactlyInAnyOrderEntriesOf(Map.of(
                                    "event.name",
                                    "integration.mirror.write.conflict",
                                    "error.type",
                                    PessimisticLockingFailureException.class.getName(),
                                    "workspace.id",
                                    SCOPE_ID));
                    assertThat(event.getArgumentArray()).isNullOrEmpty();
                });
        assertThat(appender.list).allSatisfy(event -> {
            assertThat(event.getFormattedMessage()).doesNotContain("canary");
            assertThat(event.getThrowableProxy()).isNull();
        });
    }

    /** Merge request !{@code iid} as the listing names it, with fields a test adds. */
    private static Map<String, @Nullable Object> mergeRequest(int iid) {
        Map<String, @Nullable Object> node = new HashMap<>();
        node.put("id", "gid://gitlab/MergeRequest/300" + iid);
        node.put("iid", String.valueOf(iid));
        node.put("title", "MR !" + iid);
        node.put("state", "opened");
        node.put("diffHeadSha", "b".repeat(40));
        return node;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> nullable(List<Map<String, @Nullable Object>> nodes) {
        return (List<Map<String, Object>>) (List<?>) nodes;
    }

    private List<GitLabMergeRequestProcessor.SyncMergeRequestData> synced() {
        ArgumentCaptor<GitLabMergeRequestProcessor.SyncMergeRequestData> synced =
                ArgumentCaptor.forClass(GitLabMergeRequestProcessor.SyncMergeRequestData.class);
        verify(mergeRequestProcessor, atLeastOnce()).processFromSync(synced.capture(), any());
        return synced.getAllValues();
    }

    private @Nullable List<GitLabMergeRequestProcessor.SyncReviewerData> syncedReviewers() {
        ArgumentCaptor<GitLabMergeRequestProcessor.SyncMergeRequestData> synced =
                ArgumentCaptor.forClass(GitLabMergeRequestProcessor.SyncMergeRequestData.class);
        verify(mergeRequestProcessor).processFromSync(synced.capture(), any());
        return synced.getValue().syncReviewers();
    }

    @Test
    void shouldNotCompleteAListLongerThanARunAndReturnWhereTheNextRunResumes() {
        Project repository = new Project();
        repository.setId(7L);
        repository.setNativeId(7L);
        repository.setServerId(2L);
        repository.setPathWithNamespace(FULL_PATH);
        var read = GitLabAdmissionTestFixtures.permit(projectAdmission, SCOPE_ID, repository, 7L);
        Instant databaseTime = Instant.now().minusSeconds(120);
        when(progress.databaseTime()).thenReturn(databaseTime);
        scriptCappedListing();
        when(mergeRequestProcessor.processFromSync(any(), any()))
                .thenReturn(new GitLabItemWrite.Stored<>(new MergeRequest()));

        RecentSyncResult capped = service.syncMergeRequests(SCOPE_ID, repository, null, null, read);

        assertThat(capped.result().status()).isEqualTo(SyncResult.Status.ABORTED_ERROR);
        verify(progress)
                .checkpoint(
                        eq(read),
                        eq(SyncCursorKind.PULL_REQUEST),
                        argThat(window ->
                                "cursor-0".equals(window.resumeCursor()) && databaseTime.equals(window.startedAt())));
        assertThat(capped.resumeCursor()).isEqualTo("cursor-" + (GitLabSyncConstants.MAX_PAGINATION_PAGES - 1));
    }

    @Test
    void shouldResumeACappedListEvenWhenADiscussionWasReadInPart() {
        Project repository = new Project();
        repository.setId(7L);
        repository.setNativeId(7L);
        repository.setServerId(2L);
        repository.setPathWithNamespace(FULL_PATH);
        var read = GitLabAdmissionTestFixtures.permit(projectAdmission, SCOPE_ID, repository, 7L);
        scriptCappedListing();
        when(mergeRequestProcessor.processFromSync(any(), any()))
                .thenReturn(new GitLabItemWrite.Stored<>(new MergeRequest()));
        when(discussionSyncService.hasUnfinishedReadSince(eq(repository), any()))
                .thenReturn(true);

        RecentSyncResult capped = service.syncMergeRequests(SCOPE_ID, repository, null, null, read);

        // That merge request stays marked partial on its own row; withholding the cursor would stall the whole list.
        assertThat(capped.result().status()).isEqualTo(SyncResult.Status.ABORTED_ERROR);
        assertThat(capped.resumeCursor()).isEqualTo("cursor-" + (GitLabSyncConstants.MAX_PAGINATION_PAGES - 1));
    }

    /** As many listing pages as one run reads, each with its own next cursor. */
    private void scriptCappedListing() {
        List<Map<String, Object>> nodes = nullable(List.of(mergeRequest(3)));
        assertVendorCouldReturn(GITLAB, LISTING, "project.mergeRequests.nodes", nodes);
        for (int page = 0; page < GitLabSyncConstants.MAX_PAGINATION_PAGES; page++) {
            scriptedResponses.add(GraphQlResponses.of(
                    Map.of(
                            "project",
                            Map.of(
                                    "id",
                                    "gid://gitlab/Project/7",
                                    "mergeRequests",
                                    Map.of(
                                            "nodes",
                                            nodes,
                                            "pageInfo",
                                            Map.of("hasNextPage", true, "endCursor", "cursor-" + page)))),
                    List.of()));
        }
    }

    private Project repository() {
        Project repository = new Project();
        repository.setId(7L);
        repository.setNativeId(7L);
        repository.setServerId(2L);
        repository.setPathWithNamespace(FULL_PATH);
        GitLabAdmissionTestFixtures.permit(projectAdmission, SCOPE_ID, repository, 7L);
        return repository;
    }

    /** A reviewer node; GitLab's {@code mergeRequestInteraction} is null for one who lost access, so no state. */
    private static Map<String, @Nullable Object> reviewer(long id, String username, @Nullable String state) {
        Map<String, @Nullable Object> reviewer =
                new HashMap<>(Map.of("id", "gid://gitlab/User/" + id, "username", username));
        reviewer.put("mergeRequestInteraction", state == null ? null : Map.of("reviewState", state));
        return reviewer;
    }

    /** A full first page of {@code reviewers(first: 20)}: users {@code from}, {@code from + 1}, …, all approved. */
    private static List<Map<String, @Nullable Object>> twentyReviewersFrom(int from) {
        return IntStream.range(from, from + 20)
                .mapToObj(id -> reviewer(id, "user" + id, "APPROVED"))
                .toList();
    }

    /** A {@code reviewers} connection; {@code count} is every reviewer, on this page and the others. */
    private static Map<String, Object> reviewers(
            int count, boolean hasNextPage, String endCursor, List<Map<String, @Nullable Object>> nodes) {
        return Map.of(
                "count", count, "pageInfo", Map.of("hasNextPage", hasNextPage, "endCursor", endCursor), "nodes", nodes);
    }

    /** One page of the merge request sync, holding merge request !3 with {@code reviewers}. */
    private static ClientGraphQlResponse listing(Map<String, Object> reviewers) {
        List<Map<String, Object>> nodes = List.of(Map.of(
                "id",
                "gid://gitlab/MergeRequest/3003",
                "iid",
                "3",
                "title",
                "Add reviewers",
                "state",
                "opened",
                "reviewers",
                reviewers));
        assertVendorCouldReturn(GITLAB, LISTING, "project.mergeRequests.nodes", nodes);
        return response(nodes);
    }

    /** One follow-up page of merge request !3's reviewers. */
    private static ClientGraphQlResponse reviewerPage(Map<String, Object> reviewers) {
        List<Map<String, Object>> nodes =
                List.of(Map.of("id", "gid://gitlab/MergeRequest/3003", "reviewers", reviewers));
        assertVendorCouldReturn(GITLAB, REVIEWER_PAGES, "project.mergeRequests.nodes", nodes);
        return response(nodes);
    }

    private static ClientGraphQlResponse response(List<Map<String, Object>> nodes) {
        return response(nodes, List.of());
    }

    /** A page holding {@code nodes} and no further page, with {@code errors} beside the data. */
    private static ClientGraphQlResponse response(List<Map<String, Object>> nodes, List<Map<String, ?>> errors) {
        return response(nodes, errors, false);
    }

    private static ClientGraphQlResponse response(
            List<Map<String, Object>> nodes, List<Map<String, ?>> errors, boolean hasNextPage) {
        Map<String, @Nullable Object> pageInfo = new HashMap<>();
        pageInfo.put("hasNextPage", hasNextPage);
        pageInfo.put("endCursor", hasNextPage ? "next-page" : null);
        return GraphQlResponses.of(
                Map.of(
                        "project",
                        Map.of(
                                "id",
                                "gid://gitlab/Project/7",
                                "mergeRequests",
                                Map.of("nodes", nodes, "pageInfo", pageInfo))),
                errors);
    }

    /**
     * The JSON body of a page holding {@code nodes}, with {@code errors} beside the data and no further page. It keeps
     * every explicit null, whatever the codecs under test do with one.
     */
    private static String body(List<Map<String, Object>> nodes, List<Map<String, ?>> errors) {
        Map<String, @Nullable Object> pageInfo = new HashMap<>();
        pageInfo.put("hasNextPage", false);
        pageInfo.put("endCursor", null);
        Map<String, Object> body = new HashMap<>();
        body.put(
                "data",
                Map.of(
                        "project",
                        Map.of(
                                "id",
                                "gid://gitlab/Project/7",
                                "mergeRequests",
                                Map.of("nodes", nodes, "pageInfo", pageInfo))));
        if (!errors.isEmpty()) {
            body.put("errors", errors);
        }
        return JsonMapper.builder()
                .changeDefaultPropertyInclusion(inclusion -> inclusion
                        .withValueInclusion(JsonInclude.Include.ALWAYS)
                        .withContentInclusion(JsonInclude.Include.ALWAYS))
                .build()
                .writeValueAsString(body);
    }

    private static HttpGraphQlClient productionCodecClient(String body) {
        return GitLabGraphQlFixture.answering(HttpStatus.OK, body, new ArrayList<>());
    }
}
