package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue;

import static de.tum.cit.aet.hephaestus.context.entities.items.scm.GraphQlResponseStubValidator.Vendor.GITLAB;
import static de.tum.cit.aet.hephaestus.context.entities.items.scm.GraphQlResponseStubValidator.assertVendorCouldReturn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecentSyncResult;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncCursorKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabItemWrite;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabListReader;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabSyncConstants;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.UnstoredNotes;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.GitLabNoteSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.milestone.dto.GitLabMilestoneDTO;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabAdmissionTestFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabReadProgress;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs.backfill.BackfillBatchResult;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider.RecentWindow;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.GraphQlResponses;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.stream.Collectors;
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
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import reactor.core.publisher.Mono;

class GitLabIssueSyncServiceTest extends BaseUnitTest {
    private static final Long SCOPE_ID = 100L;
    private static final String FULL_PATH = "hephaestustest/demo-repository";
    private final Logger logger = (Logger) LoggerFactory.getLogger(GitLabIssueSyncService.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    @Mock
    private GitLabGraphQlClientProvider graphQlClientProvider;

    @Mock
    private GitLabIssueProcessor issueProcessor;

    @Mock
    private GitLabNoteSyncService noteSyncService;

    @Mock
    private GitLabProjectAdmission projectAdmission;

    @Mock
    private GitLabReadProgress progress;

    @Mock
    private HttpGraphQlClient client;

    @Mock
    private GraphQlClient.RequestSpec requestSpec;

    private final Deque<ClientGraphQlResponse> scriptedResponses = new ArrayDeque<>();
    private GitLabIssueSyncService service;

    @BeforeEach
    void setUp() {
        appender.start();
        logger.addAppender(appender);
        service = new GitLabIssueSyncService(
                graphQlClientProvider,
                new GitLabGraphQlResponseHandler(new SimpleMeterRegistry()),
                issueProcessor,
                noteSyncService,
                new GitLabSyncProperties(Duration.ofSeconds(30), Duration.ofSeconds(60), Duration.ZERO),
                projectAdmission,
                progress,
                new GitLabListReader(
                        graphQlClientProvider,
                        new GitLabGraphQlResponseHandler(new SimpleMeterRegistry()),
                        new GitLabSyncProperties(Duration.ofSeconds(30), Duration.ofSeconds(60), Duration.ZERO)));
        when(graphQlClientProvider.forScope(eq(SCOPE_ID), any())).thenReturn(client);
        when(graphQlClientProvider.getRateLimitRemaining(SCOPE_ID)).thenReturn(100);
        when(client.documentName(anyString())).thenReturn(requestSpec);
        when(requestSpec.variable(anyString(), any())).thenReturn(requestSpec);
        when(requestSpec.execute())
                .thenAnswer(invocation ->
                        scriptedResponses.isEmpty() ? Mono.empty() : Mono.just(scriptedResponses.removeFirst()));
    }

    @AfterEach
    void releaseEvents() {
        logger.detachAppender(appender);
        appender.stop();
    }

    @Test
    void shouldStopForALongRateLimitDeadline() {
        var deadline = Instant.now().plusSeconds(600);
        when(requestSpec.execute()).thenReturn(Mono.error(new ProviderReply.ThrottleException(deadline)));

        assertThat(service.syncIssues(SCOPE_ID, repository(), null)).isEqualTo(SyncResult.abortedRateLimit(0));
    }

    @Test
    void shouldRetryTheSameIssuePageAfterTheProviderDeadline() {
        var deadline = Instant.now().plusMillis(100);
        when(requestSpec.execute())
                .thenReturn(Mono.error(new ProviderReply.ThrottleException(deadline)))
                .thenAnswer(invocation -> {
                    assertThat(Instant.now()).isAfterOrEqualTo(deadline);
                    return Mono.just(page("GetProjectIssues", false));
                });
        when(issueProcessor.processFromSync(any(), any())).thenReturn(new GitLabItemWrite.Stored<>(new GitLabIssue()));

        assertThat(service.syncIssues(SCOPE_ID, repository(), null)).isEqualTo(SyncResult.completed(1));
    }

    @Test
    void shouldStoreChangedItemsWhenReadingTheRetryPageFails() {
        var since = OffsetDateTime.parse("2026-03-04T00:00:00Z");
        when(progress.retryPage(any(), eq(SyncCursorKind.ISSUE), any(), anyInt()))
                .thenReturn(List.of(17));
        when(requestSpec.execute())
                .thenReturn(Mono.error(new IllegalStateException("Read failed")))
                .thenReturn(Mono.just(page("GetProjectIssues", false)));
        when(issueProcessor.processFromSync(any(), any())).thenReturn(new GitLabItemWrite.Stored<>(new GitLabIssue()));

        assertThat(service.syncIssues(SCOPE_ID, repository(), since)).isEqualTo(SyncResult.completed(1));
        verify(requestSpec).variable("iids", List.of("17"));
        verify(requestSpec).variable("updatedAfter", since.toString());
        verify(progress, never()).resolved(any(), eq(SyncCursorKind.ISSUE), eq(Set.of(17)));
    }

    @Test
    void shouldReadTheFailedIssueByNumberBesideTheNextWindow() {
        Project project = repository();
        var since = OffsetDateTime.parse("2026-03-04T00:00:00Z");
        List<Map<String, Object>> nodes = List.of(Map.of(
                "id",
                "gid://gitlab/Issue/3003",
                "iid",
                "3",
                "title",
                "Issue #3",
                "state",
                "opened",
                "confidential",
                false,
                "userNotesCount",
                0));
        assertVendorCouldReturn(GITLAB, "GetProjectIssues", "project.issues.nodes", nodes);
        var item = GraphQlResponses.of(
                Map.of(
                        "project",
                        Map.of(
                                "id",
                                "gid://gitlab/Project/7",
                                "issues",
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
                                "issues",
                                Map.of("nodes", List.of(), "count", 0, "pageInfo", Map.of("hasNextPage", false)))),
                List.of()));
        when(progress.retryPage(any(), eq(SyncCursorKind.ISSUE), any(), anyInt()))
                .thenReturn(List.of())
                .thenReturn(List.of(3))
                .thenReturn(List.of());
        when(issueProcessor.processFromSync(any(), any()))
                .thenThrow(new IllegalStateException("store failed"))
                .thenReturn(new GitLabItemWrite.Stored<>(new GitLabIssue()));

        assertThat(service.syncIssues(SCOPE_ID, project, null)).isEqualTo(SyncResult.completed(0));
        verify(progress).retryLater(any(), eq(SyncCursorKind.ISSUE), eq(3));

        assertThat(service.syncIssues(SCOPE_ID, project, since)).isEqualTo(SyncResult.completed(1));
        verify(requestSpec).variable("iids", List.of("3"));
        verify(requestSpec).variable("updatedAfter", since.toString());
        verify(progress).resolved(any(), eq(SyncCursorKind.ISSUE), eq(Set.of(3)));
        assertThat(scriptedResponses).isEmpty();
    }

    @Test
    void shouldReadEveryWaitingNumberInOneRun() {
        when(progress.retryPage(any(), eq(SyncCursorKind.ISSUE), any(), anyInt()))
                .thenReturn(List.of(3))
                .thenReturn(List.of(4))
                .thenReturn(List.of());
        scriptedResponses.add(named(0, 3));
        scriptedResponses.add(named(0, 4));
        scriptedResponses.add(page("GetProjectIssues", false));
        when(issueProcessor.processFromSync(any(), any())).thenReturn(new GitLabItemWrite.Stored<>(new GitLabIssue()));

        assertThat(service.syncIssues(SCOPE_ID, repository(), null)).isEqualTo(SyncResult.completed(3));
        verify(requestSpec).variable("iids", List.of("3"));
        verify(requestSpec).variable("iids", List.of("4"));
        verify(progress).resolved(any(), eq(SyncCursorKind.ISSUE), eq(Set.of(4)));
        assertThat(scriptedResponses).isEmpty();
    }

    /** Nothing else asks for the notes of an issue that does not change any more. */
    @Test
    void shouldKeepAnIssueWaitingWhenItsNotesWereNotReadToTheEnd() {
        when(progress.retryPage(any(), eq(SyncCursorKind.ISSUE), any(), anyInt()))
                .thenReturn(List.of(3, 4, 5))
                .thenReturn(List.of());
        scriptedResponses.add(named(1, 3, 4, 5));
        scriptedResponses.add(named(1));
        when(issueProcessor.processFromSync(any(), any())).thenReturn(new GitLabItemWrite.Stored<>(new GitLabIssue()));
        when(noteSyncService.syncNotesForIssue(anyLong(), any(), any(), any()))
                .thenReturn(new GitLabNoteSyncService.Sync(1, false))
                .thenThrow(new IllegalStateException("ordinary failure"))
                .thenReturn(new GitLabNoteSyncService.Sync(1, true));

        assertThat(service.syncIssues(SCOPE_ID, repository(), null)).isEqualTo(SyncResult.completed(3));

        verify(progress).resolved(any(), eq(SyncCursorKind.ISSUE), eq(Set.of(5)));
    }

    /** The whole answer for these numbers. */
    private static ClientGraphQlResponse named(int notes, int... iids) {
        List<Map<String, Object>> nodes = Arrays.stream(iids)
                .mapToObj(iid -> Map.<String, Object>of(
                        "id",
                        "gid://gitlab/Issue/300" + iid,
                        "iid",
                        Integer.toString(iid),
                        "title",
                        "Issue #" + iid,
                        "state",
                        "closed",
                        "confidential",
                        false,
                        "userNotesCount",
                        notes))
                .toList();
        assertVendorCouldReturn(GITLAB, "GetProjectIssues", "project.issues.nodes", nodes);
        return GraphQlResponses.of(
                Map.of(
                        "project",
                        Map.of(
                                "id",
                                "gid://gitlab/Project/7",
                                "issues",
                                Map.of(
                                        "nodes",
                                        nodes,
                                        "count",
                                        nodes.size(),
                                        "pageInfo",
                                        Map.of("hasNextPage", false)))),
                List.of());
    }

    @Test
    void shouldStopBeforeAdvancingIfItCannotRememberTheFailure() {
        Project project = repository();
        scriptedResponses.add(page("GetProjectIssues", true));
        scriptedResponses.add(page("GetProjectIssues", false));
        when(issueProcessor.processFromSync(any(), any())).thenThrow(new IllegalStateException("store failed"));
        doThrow(new IllegalStateException("cannot record failure"))
                .when(progress)
                .retryLater(any(), eq(SyncCursorKind.ISSUE), eq(3));

        assertThat(service.syncIssues(SCOPE_ID, project, null)).isEqualTo(SyncResult.abortedError(0));
        assertThat(scriptedResponses).hasSize(1);
    }

    @Test
    void shouldKeepTheRetryWhenThePathNowNamesAnotherProject() {
        when(progress.retryPage(any(), eq(SyncCursorKind.ISSUE), any(), anyInt()))
                .thenReturn(List.of(3));
        var page = GraphQlResponses.of(
                Map.of(
                        "project",
                        Map.of(
                                "id",
                                "gid://gitlab/Project/8",
                                "issues",
                                Map.of(
                                        "nodes",
                                        List.of(Map.of(
                                                "id",
                                                "gid://gitlab/Issue/8003",
                                                "iid",
                                                "3",
                                                "title",
                                                "Issue #3",
                                                "state",
                                                "opened",
                                                "userNotesCount",
                                                0)),
                                        "count",
                                        1,
                                        "pageInfo",
                                        Map.of("hasNextPage", true, "endCursor", "foreign")))),
                List.of());
        scriptedResponses.add(page);
        scriptedResponses.add(page);

        assertThat(service.syncIssues(SCOPE_ID, repository(), null)).isEqualTo(SyncResult.abortedError(0));
        assertThat(scriptedResponses).isEmpty();
        verify(issueProcessor, never()).processFromSync(any(), any());
        verify(progress, never()).retryLater(any(), any(), anyInt());
        verify(progress, never()).resolved(any(), any(), any());
        verify(progress, never()).checkpoint(any(), any(), any());
    }

    @Test
    void shouldForgetOnlyNumbersProvedAbsentByAWholeAnswer() {
        Project project = repository();
        when(progress.retryPage(any(), eq(SyncCursorKind.ISSUE), any(), anyInt()))
                .thenReturn(List.of(3))
                .thenReturn(List.of(3))
                .thenReturn(List.of());
        var empty = GraphQlResponses.of(
                Map.of(
                        "project",
                        Map.of(
                                "id",
                                "gid://gitlab/Project/7",
                                "issues",
                                Map.of("nodes", List.of(), "count", 0, "pageInfo", Map.of("hasNextPage", false)))),
                List.of());
        scriptedResponses.add(GraphQlResponses.of(
                Map.of(
                        "project",
                        Map.of(
                                "id",
                                "gid://gitlab/Project/7",
                                "issues",
                                Map.of("nodes", List.of(), "count", 1, "pageInfo", Map.of("hasNextPage", false)))),
                List.of()));
        scriptedResponses.add(empty);
        scriptedResponses.add(empty);
        scriptedResponses.add(empty);

        assertThat(service.syncIssues(SCOPE_ID, project, null)).isEqualTo(SyncResult.completed(0));
        verify(progress, never()).resolved(any(), any(), any());
        assertThat(service.syncIssues(SCOPE_ID, project, null)).isEqualTo(SyncResult.completed(0));
        verify(progress).resolved(any(), eq(SyncCursorKind.ISSUE), eq(Set.of(3)));
    }

    @Test
    void shouldAbortAConcurrentWriteWithoutReadingTheNextPageAndAllowAFreshSync() {
        Project repository = repository();
        scriptedResponses.add(page("GetProjectIssues", true));
        scriptedResponses.add(page("GetProjectIssues", false));
        when(issueProcessor.processFromSync(any(), any()))
                .thenThrow(
                        new ObjectOptimisticLockingFailureException("private-repository-canary", "private-row-canary"))
                .thenReturn(new GitLabItemWrite.Stored<>(new GitLabIssue()));

        assertThat(service.syncIssues(SCOPE_ID, repository, null)).isEqualTo(SyncResult.abortedError(0));
        assertThat(scriptedResponses).hasSize(1);
        assertConcurrentWriteStayedLocal();

        assertThat(service.syncIssues(SCOPE_ID, repository, null)).isEqualTo(SyncResult.completed(1));
        assertThat(scriptedResponses).isEmpty();
    }

    @Test
    void shouldAbortAConcurrentHistoricalWriteWithoutAdvancingItsCheckpointAndAllowAFreshBatch() {
        Project repository = repository();
        scriptedResponses.add(page("GetProjectIssuesHistorical", true));
        scriptedResponses.add(page("GetProjectIssuesHistorical", false));
        when(issueProcessor.processFromSync(any(), any()))
                .thenThrow(
                        new ObjectOptimisticLockingFailureException("private-repository-canary", "private-row-canary"))
                .thenReturn(new GitLabItemWrite.Stored<>(new GitLabIssue()));

        assertThat(service.backfillIssues(SCOPE_ID, repository, null, 1))
                .isEqualTo(BackfillBatchResult.abortedWithError());
        assertThat(scriptedResponses).hasSize(1);
        assertConcurrentWriteStayedLocal();

        assertThat(service.backfillIssues(SCOPE_ID, repository, null, 1))
                .isEqualTo(new BackfillBatchResult(1, 3, 3, null, true, false));
        assertThat(scriptedResponses).isEmpty();
    }

    @Test
    void shouldPassCancellationThroughWhenReadingNotes() {
        Project project = repository();
        scriptedResponses.add(page("GetProjectIssues", true, 1));
        var stop = new CancellationException();
        when(issueProcessor.processFromSync(any(), any())).thenReturn(new GitLabItemWrite.Stored<>(new GitLabIssue()));
        when(noteSyncService.syncNotesForIssue(anyLong(), any(), any(), any())).thenThrow(stop);
        assertThatThrownBy(() -> service.syncIssues(SCOPE_ID, project, null)).isSameAs(stop);
    }

    /** Someone can delete the last note that was missing. Only a read of the notes then clears the gap. */
    @ParameterizedTest
    @CsvSource({", 0", "NONE, 0", "INTERNAL, 1", "REFUSED, 1"})
    void shouldReadTheNotesOfAnIssueWithoutNotesOnlyWhileSomeAreMissing(@Nullable UnstoredNotes missing, int reads) {
        Project project = repository();
        scriptedResponses.add(page("GetProjectIssues", false, 0));
        var issue = new GitLabIssue();
        issue.setDiscussionsUnstoredNotes(missing);
        when(issueProcessor.processFromSync(any(), any())).thenReturn(new GitLabItemWrite.Stored<>(issue));

        assertThat(service.syncIssues(SCOPE_ID, project, null)).isEqualTo(SyncResult.completed(1));

        verify(noteSyncService, times(reads)).syncNotesForIssue(anyLong(), any(), any(), any());
    }

    @Test
    void shouldAbortWithoutReadingTheNextPageAndAllowAFreshSyncWhenANoteWriteConflicts() {
        Project repository = repository();
        scriptedResponses.add(page("GetProjectIssues", true, 1));
        scriptedResponses.add(page("GetProjectIssues", false, 1));
        when(issueProcessor.processFromSync(any(), any())).thenReturn(new GitLabItemWrite.Stored<>(new GitLabIssue()));
        when(noteSyncService.syncNotesForIssue(anyLong(), any(), any(), any()))
                .thenThrow(
                        new ObjectOptimisticLockingFailureException("private-repository-canary", "private-row-canary"))
                .thenReturn(new GitLabNoteSyncService.Sync(1, true));

        assertThat(service.syncIssues(SCOPE_ID, repository, null)).isEqualTo(SyncResult.abortedError(0));
        assertThat(scriptedResponses).hasSize(1);
        assertConcurrentWriteStayedLocal();

        assertThat(service.syncIssues(SCOPE_ID, repository, null)).isEqualTo(SyncResult.completed(1));
        assertThat(scriptedResponses).isEmpty();
    }

    @Test
    void shouldAbortWithoutAdvancingTheCheckpointAndAllowAFreshBatchWhenAHistoricalNoteWriteConflicts() {
        Project repository = repository();
        scriptedResponses.add(page("GetProjectIssuesHistorical", true, 1));
        scriptedResponses.add(page("GetProjectIssuesHistorical", false, 1));
        when(issueProcessor.processFromSync(any(), any())).thenReturn(new GitLabItemWrite.Stored<>(new GitLabIssue()));
        when(noteSyncService.syncNotesForIssue(anyLong(), any(), any(), any()))
                .thenThrow(
                        new ObjectOptimisticLockingFailureException("private-repository-canary", "private-row-canary"))
                .thenReturn(new GitLabNoteSyncService.Sync(1, true));

        assertThat(service.backfillIssues(SCOPE_ID, repository, null, 1))
                .isEqualTo(BackfillBatchResult.abortedWithError());
        assertThat(scriptedResponses).hasSize(1);
        assertConcurrentWriteStayedLocal();

        assertThat(service.backfillIssues(SCOPE_ID, repository, null, 1))
                .isEqualTo(new BackfillBatchResult(1, 3, 3, null, true, false));
        assertThat(scriptedResponses).isEmpty();
    }

    @Test
    void shouldKeepTheIssueAndReadTheNextPageWhenItsNoteSyncFailsForAnotherReason() {
        Project repository = repository();
        scriptedResponses.add(page("GetProjectIssues", true, 1));
        scriptedResponses.add(page("GetProjectIssues", false, 1));
        when(issueProcessor.processFromSync(any(), any())).thenReturn(new GitLabItemWrite.Stored<>(new GitLabIssue()));
        when(noteSyncService.syncNotesForIssue(anyLong(), any(), any(), any()))
                .thenThrow(new IllegalStateException("ordinary failure"))
                .thenReturn(new GitLabNoteSyncService.Sync(1, true));

        assertThat(service.syncIssues(SCOPE_ID, repository, null)).isEqualTo(SyncResult.completed(2));
        assertThat(scriptedResponses).isEmpty();
        assertThat(appender.list)
                .noneMatch(
                        event -> event.getFormattedMessage().equals("Mirror write conflicts with another transaction"));
    }

    @Test
    void shouldNotCompleteAListLongerThanARunAndResumeItWhereItStopped() {
        Project repository = new Project();
        repository.setId(7L);
        repository.setNativeId(7L);
        repository.setPathWithNamespace(FULL_PATH);
        var read = GitLabAdmissionTestFixtures.permit(projectAdmission, SCOPE_ID, repository, 7L);
        Instant databaseTime = Instant.now().minusSeconds(120);
        when(progress.databaseTime()).thenReturn(databaseTime);
        for (int page = 0; page < GitLabSyncConstants.MAX_PAGINATION_PAGES; page++) {
            scriptedResponses.add(page("GetProjectIssues", "cursor-" + page));
        }
        when(issueProcessor.processFromSync(any(), any())).thenReturn(new GitLabItemWrite.Stored<>(new GitLabIssue()));

        RecentSyncResult capped = service.syncIssues(SCOPE_ID, repository, null, null, read);

        // Completed with warnings would let the watermark move past the issues this run never reached.
        assertThat(capped.result().status()).isEqualTo(SyncResult.Status.ABORTED_ERROR);
        verify(progress)
                .checkpoint(
                        eq(read),
                        eq(SyncCursorKind.ISSUE),
                        argThat(window ->
                                "cursor-0".equals(window.resumeCursor()) && databaseTime.equals(window.startedAt())));
        assertThat(capped.resumeCursor()).isEqualTo("cursor-" + (GitLabSyncConstants.MAX_PAGINATION_PAGES - 1));

        scriptedResponses.add(page("GetProjectIssues", false));
        RecentSyncResult resumed = service.syncIssues(
                SCOPE_ID,
                repository,
                null,
                new RecentWindow(Objects.requireNonNull(capped.resumeCursor()), Instant.now()),
                read);

        assertThat(resumed).isEqualTo(new RecentSyncResult(SyncResult.completed(1), null));
        verify(requestSpec).variable("after", capped.resumeCursor());
    }

    @ParameterizedTest
    @ValueSource(strings = {"GetProjectIssues", "GetProjectIssuesHistorical"})
    void shouldHandOnTheMilestoneAsTheIssueNamesIt(String document) {
        Project repository = repository();
        List<Map<String, Object>> nodes = List.of(Map.of(
                "id",
                "gid://gitlab/Issue/3003",
                "iid",
                "3",
                "title",
                "Issue #3",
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
        assertVendorCouldReturn(GITLAB, document, "project.issues.nodes", nodes);
        scriptedResponses.add(GraphQlResponses.of(
                Map.of(
                        "project",
                        Map.of(
                                "id",
                                "gid://gitlab/Project/7",
                                "issues",
                                Map.of("nodes", nodes, "pageInfo", Map.of("hasNextPage", false)))),
                List.of()));
        when(issueProcessor.processFromSync(any(), any())).thenReturn(new GitLabItemWrite.Stored<>(new GitLabIssue()));

        if (document.endsWith("Historical")) {
            service.backfillIssues(SCOPE_ID, repository, null, 10);
        } else {
            service.syncIssues(SCOPE_ID, repository, null);
        }

        ArgumentCaptor<GitLabIssueProcessor.SyncIssueData> synced =
                ArgumentCaptor.forClass(GitLabIssueProcessor.SyncIssueData.class);
        verify(issueProcessor).processFromSync(synced.capture(), any());
        assertThat(synced.getValue().milestone())
                .isEqualTo(new GitLabMilestoneDTO(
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

    @ParameterizedTest(name = "{0}: {2}")
    @CsvSource({
        "labels, GetIssueLabels, fails",
        "labels, GetIssueLabels, refused",
        "labels, GetIssueLabels, circle",
        "labels, GetIssueLabels, other issue",
        "assignees, GetIssueAssignees, fails",
        "assignees, GetIssueAssignees, refused",
        "assignees, GetIssueAssignees, circle",
        "assignees, GetIssueAssignees, other issue"
    })
    void shouldLeaveTheStoredListWhenALaterPageOfItCannotBeRead(String list, String document, String laterPage) {
        scriptedResponses.add(issuePage(list, listPage(list, 1, "a")));
        scriptedResponses.add(followUp(document, list, 3003, listPage(list, 2, "b")));
        switch (laterPage) {
            case "fails" -> {
                // The script ends here, so the next page has no answer.
            }
            case "refused" ->
                scriptedResponses.add(GraphQlResponses.of(
                        nullable("project", null), List.of(GraphQlResponses.error("Not found", "project"))));
            case "circle" -> {
                // GitLab leads back to the page before the last one.
                scriptedResponses.add(followUp(document, list, 3003, listPage(list, 3, "a")));
                scriptedResponses.add(followUp(document, list, 3003, listPage(list, 2, null)));
            }
            default -> scriptedResponses.add(followUp(document, list, 4004, listPage(list, 9, null)));
        }

        var issue = syncedIssue();

        assertThat(issue.globalId()).isEqualTo("gid://gitlab/Issue/3003");
        assertThat(list.equals("labels") ? issue.syncLabels() : issue.syncAssignees())
                .isNull();
    }

    @ParameterizedTest
    @CsvSource({"labels, GetIssueLabels", "assignees, GetIssueAssignees"})
    void shouldHandOnTheWholeListWhenTheLaterPagesReachItsEnd(String list, String document) {
        scriptedResponses.add(issuePage(list, listPage(list, 1, "a")));
        scriptedResponses.add(followUp(document, list, 3003, listPage(list, 2, "b")));
        scriptedResponses.add(followUp(document, list, 3003, listPage(list, 3, null)));

        var issue = syncedIssue();

        assertThat(list.equals("labels") ? issue.syncLabels() : issue.syncAssignees())
                .hasSize(3);
        verify(requestSpec).variable("after", "a");
        verify(requestSpec).variable("after", "b");
    }

    private GitLabIssueProcessor.SyncIssueData syncedIssue() {
        when(issueProcessor.processFromSync(any(), any())).thenReturn(new GitLabItemWrite.Stored<>(new GitLabIssue()));
        assertThat(service.syncIssues(SCOPE_ID, repository(), null)).isEqualTo(SyncResult.completed(1));
        ArgumentCaptor<GitLabIssueProcessor.SyncIssueData> synced =
                ArgumentCaptor.forClass(GitLabIssueProcessor.SyncIssueData.class);
        verify(issueProcessor).processFromSync(synced.capture(), any());
        return synced.getValue();
    }

    /** A page of {@code list} with one of its three entries. The next page starts at {@code endCursor}, if any. */
    private static Map<String, Object> listPage(String list, int id, @Nullable String endCursor) {
        Map<String, Object> entry = list.equals("labels")
                ? Map.of("id", "gid://gitlab/ProjectLabel/" + id, "title", "label-" + id, "color", "#ffffff")
                : Map.of("id", "gid://gitlab/User/" + id, "username", "user" + id);
        Map<String, @Nullable Object> pageInfo = nullable("endCursor", endCursor);
        pageInfo.put("hasNextPage", endCursor != null);
        return Map.of("count", 3, "pageInfo", pageInfo, "nodes", List.of(entry));
    }

    private static ClientGraphQlResponse issuePage(String list, Map<String, Object> firstPage) {
        return issues(
                "GetProjectIssues",
                Map.of(
                        "id",
                        "gid://gitlab/Issue/3003",
                        "iid",
                        "3",
                        "title",
                        "Issue #3",
                        "state",
                        "opened",
                        list,
                        firstPage));
    }

    private static ClientGraphQlResponse followUp(String document, String list, long issue, Map<String, Object> page) {
        return issues(document, Map.of("id", "gid://gitlab/Issue/" + issue, list, page));
    }

    private static ClientGraphQlResponse issues(String document, Map<String, Object> node) {
        assertVendorCouldReturn(GITLAB, document, "project.issues.nodes", List.of(node));
        return GraphQlResponses.of(
                Map.of(
                        "project",
                        Map.of(
                                "id",
                                "gid://gitlab/Project/7",
                                "issues",
                                Map.of("nodes", List.of(node), "pageInfo", Map.of("hasNextPage", false)))),
                List.of());
    }

    private static Map<String, @Nullable Object> nullable(String key, @Nullable Object value) {
        Map<String, @Nullable Object> map = new HashMap<>();
        map.put(key, value);
        return map;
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
                                    ObjectOptimisticLockingFailureException.class.getName(),
                                    "workspace.id",
                                    SCOPE_ID));
                    assertThat(event.getArgumentArray()).isNullOrEmpty();
                });
        assertThat(appender.list).allSatisfy(event -> {
            assertThat(event.getFormattedMessage()).doesNotContain("canary");
            assertThat(event.getThrowableProxy()).isNull();
        });
    }

    private Project repository() {
        Project repository = new Project();
        repository.setId(7L);
        repository.setNativeId(7L);
        repository.setPathWithNamespace(FULL_PATH);
        GitLabAdmissionTestFixtures.permit(projectAdmission, SCOPE_ID, repository, 7L);
        return repository;
    }

    private static ClientGraphQlResponse page(String document, boolean hasNextPage) {
        return page(document, hasNextPage, 0);
    }

    /** One page holding issue #3 whose next page starts at {@code endCursor}. */
    private static ClientGraphQlResponse page(String document, String endCursor) {
        List<Map<String, Object>> nodes = List.of(Map.of(
                "id", "gid://gitlab/Issue/3003",
                "iid", "3",
                "title", "Issue #3",
                "state", "opened",
                "confidential", false,
                "userNotesCount", 0));
        assertVendorCouldReturn(GITLAB, document, "project.issues.nodes", nodes);
        return GraphQlResponses.of(
                Map.of(
                        "project",
                        Map.of(
                                "id",
                                "gid://gitlab/Project/7",
                                "issues",
                                Map.of(
                                        "nodes",
                                        nodes,
                                        "pageInfo",
                                        Map.of("hasNextPage", true, "endCursor", endCursor)))),
                List.of());
    }

    /** One page holding issue #3; a nonzero {@code userNotesCount} makes the sync read its notes. */
    private static ClientGraphQlResponse page(String document, boolean hasNextPage, int userNotesCount) {
        List<Map<String, Object>> nodes = List.of(Map.of(
                "id", "gid://gitlab/Issue/3003",
                "iid", "3",
                "title", "Issue #3",
                "state", "opened",
                "confidential", false,
                "userNotesCount", userNotesCount));
        assertVendorCouldReturn(GITLAB, document, "project.issues.nodes", nodes);
        Map<String, @Nullable Object> pageInfo = new HashMap<>();
        pageInfo.put("hasNextPage", hasNextPage);
        pageInfo.put("endCursor", hasNextPage ? "next-page" : null);
        return GraphQlResponses.of(
                Map.of(
                        "project",
                        Map.of("id", "gid://gitlab/Project/7", "issues", Map.of("nodes", nodes, "pageInfo", pageInfo))),
                List.of());
    }
}
