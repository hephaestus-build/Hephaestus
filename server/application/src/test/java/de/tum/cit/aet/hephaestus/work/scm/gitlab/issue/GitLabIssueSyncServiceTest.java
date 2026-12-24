package de.tum.cit.aet.hephaestus.work.scm.gitlab.issue;

import static de.tum.cit.aet.hephaestus.work.scm.GraphQlResponseStubValidator.Vendor.GITLAB;
import static de.tum.cit.aet.hephaestus.work.scm.GraphQlResponseStubValidator.assertVendorCouldReturn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.GraphQlResponses;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabItemWrite;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabSyncConstants;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.issuecomment.GitLabNoteSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.milestone.dto.GitLabMilestoneDTO;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.sync.backfill.BackfillBatchResult;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabAdmissionTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.spi.RecentSyncResult;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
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
                new GitLabGraphQlResponseHandler(mock(GitLabExceptionClassifier.class)),
                issueProcessor,
                noteSyncService,
                new GitLabSyncProperties(Duration.ofSeconds(30), Duration.ofSeconds(60), Duration.ZERO),
                projectAdmission);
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
        when(issueProcessor.processFromSync(any(), any())).thenReturn(new GitLabItemWrite.Stored<>(new Issue()));

        assertThat(service.syncIssues(SCOPE_ID, repository(), null)).isEqualTo(SyncResult.completed(1));
    }

    @Test
    void shouldAbortAConcurrentWriteWithoutReadingTheNextPageAndAllowAFreshSync() {
        Repository repository = repository();
        scriptedResponses.add(page("GetProjectIssues", true));
        scriptedResponses.add(page("GetProjectIssues", false));
        when(issueProcessor.processFromSync(any(), any()))
                .thenThrow(
                        new ObjectOptimisticLockingFailureException("private-repository-canary", "private-row-canary"))
                .thenReturn(new GitLabItemWrite.Stored<>(new Issue()));

        assertThat(service.syncIssues(SCOPE_ID, repository, null)).isEqualTo(SyncResult.abortedError(0));
        assertThat(scriptedResponses).hasSize(1);
        assertConcurrentWriteStayedLocal();

        assertThat(service.syncIssues(SCOPE_ID, repository, null)).isEqualTo(SyncResult.completed(1));
        assertThat(scriptedResponses).isEmpty();
    }

    @Test
    void shouldAbortAConcurrentHistoricalWriteWithoutAdvancingItsCheckpointAndAllowAFreshBatch() {
        Repository repository = repository();
        scriptedResponses.add(page("GetProjectIssuesHistorical", true));
        scriptedResponses.add(page("GetProjectIssuesHistorical", false));
        when(issueProcessor.processFromSync(any(), any()))
                .thenThrow(
                        new ObjectOptimisticLockingFailureException("private-repository-canary", "private-row-canary"))
                .thenReturn(new GitLabItemWrite.Stored<>(new Issue()));

        assertThat(service.backfillIssues(SCOPE_ID, repository, null, 1))
                .isEqualTo(BackfillBatchResult.abortedWithError());
        assertThat(scriptedResponses).hasSize(1);
        assertConcurrentWriteStayedLocal();

        assertThat(service.backfillIssues(SCOPE_ID, repository, null, 1))
                .isEqualTo(new BackfillBatchResult(1, 3, 3, null, true, false));
        assertThat(scriptedResponses).isEmpty();
    }

    @Test
    void shouldAbortWithoutReadingTheNextPageAndAllowAFreshSyncWhenANoteWriteConflicts() {
        Repository repository = repository();
        scriptedResponses.add(page("GetProjectIssues", true, 1));
        scriptedResponses.add(page("GetProjectIssues", false, 1));
        when(issueProcessor.processFromSync(any(), any())).thenReturn(new GitLabItemWrite.Stored<>(new Issue()));
        when(noteSyncService.syncNotesForIssue(any(), any(), anyInt(), any(), any()))
                .thenThrow(
                        new ObjectOptimisticLockingFailureException("private-repository-canary", "private-row-canary"))
                .thenReturn(1);

        assertThat(service.syncIssues(SCOPE_ID, repository, null)).isEqualTo(SyncResult.abortedError(0));
        assertThat(scriptedResponses).hasSize(1);
        assertConcurrentWriteStayedLocal();

        assertThat(service.syncIssues(SCOPE_ID, repository, null)).isEqualTo(SyncResult.completed(1));
        assertThat(scriptedResponses).isEmpty();
    }

    @Test
    void shouldAbortWithoutAdvancingTheCheckpointAndAllowAFreshBatchWhenAHistoricalNoteWriteConflicts() {
        Repository repository = repository();
        scriptedResponses.add(page("GetProjectIssuesHistorical", true, 1));
        scriptedResponses.add(page("GetProjectIssuesHistorical", false, 1));
        when(issueProcessor.processFromSync(any(), any())).thenReturn(new GitLabItemWrite.Stored<>(new Issue()));
        when(noteSyncService.syncNotesForIssue(any(), any(), anyInt(), any(), any()))
                .thenThrow(
                        new ObjectOptimisticLockingFailureException("private-repository-canary", "private-row-canary"))
                .thenReturn(1);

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
        Repository repository = repository();
        scriptedResponses.add(page("GetProjectIssues", true, 1));
        scriptedResponses.add(page("GetProjectIssues", false, 1));
        when(issueProcessor.processFromSync(any(), any())).thenReturn(new GitLabItemWrite.Stored<>(new Issue()));
        when(noteSyncService.syncNotesForIssue(any(), any(), anyInt(), any(), any()))
                .thenThrow(new IllegalStateException("ordinary failure"))
                .thenReturn(1);

        assertThat(service.syncIssues(SCOPE_ID, repository, null)).isEqualTo(SyncResult.completed(2));
        assertThat(scriptedResponses).isEmpty();
        assertThat(appender.list)
                .noneMatch(
                        event -> event.getFormattedMessage().equals("Mirror write conflicts with another transaction"));
    }

    @Test
    void shouldNotCompleteAListLongerThanARunAndResumeItWhereItStopped() {
        Repository repository = new Repository();
        repository.setId(7L);
        repository.setNameWithOwner(FULL_PATH);
        var read = GitLabAdmissionTestFixtures.permit(projectAdmission, SCOPE_ID, repository, 7L);
        for (int page = 0; page < GitLabSyncConstants.MAX_PAGINATION_PAGES; page++) {
            scriptedResponses.add(page("GetProjectIssues", "cursor-" + page));
        }
        when(issueProcessor.processFromSync(any(), any())).thenReturn(new GitLabItemWrite.Stored<>(new Issue()));

        RecentSyncResult capped = service.syncIssues(SCOPE_ID, repository, null, null, read);

        // Completed with warnings would let the watermark move past the issues this run never reached.
        assertThat(capped.result().status()).isEqualTo(SyncResult.Status.ABORTED_ERROR);
        assertThat(capped.resumeCursor()).isEqualTo("cursor-" + (GitLabSyncConstants.MAX_PAGINATION_PAGES - 1));

        scriptedResponses.add(page("GetProjectIssues", false));
        RecentSyncResult resumed = service.syncIssues(SCOPE_ID, repository, null, capped.resumeCursor(), read);

        assertThat(resumed).isEqualTo(new RecentSyncResult(SyncResult.completed(1), null));
        verify(requestSpec).variable("after", capped.resumeCursor());
    }

    @ParameterizedTest
    @ValueSource(strings = {"GetProjectIssues", "GetProjectIssuesHistorical"})
    void shouldHandOnTheMilestoneAsTheIssueNamesIt(String document) {
        Repository repository = repository();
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
                        "id", "gid://gitlab/Milestone/801",
                        "iid", "4",
                        "title", "Sprint",
                        "state", "closed",
                        "webPath", "/groups/course/-/milestones/4",
                        "groupMilestone", true)));
        assertVendorCouldReturn(GITLAB, document, "project.issues.nodes", nodes);
        scriptedResponses.add(GraphQlResponses.of(
                Map.of("project", Map.of("issues", Map.of("nodes", nodes, "pageInfo", Map.of("hasNextPage", false)))),
                List.of()));
        when(issueProcessor.processFromSync(any(), any())).thenReturn(new GitLabItemWrite.Stored<>(new Issue()));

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
                        null,
                        null,
                        null));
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

    private Repository repository() {
        Repository repository = new Repository();
        repository.setId(7L);
        repository.setNameWithOwner(FULL_PATH);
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
                Map.of("project", Map.of("issues", Map.of("nodes", nodes, "pageInfo", pageInfo))), List.of());
    }
}
