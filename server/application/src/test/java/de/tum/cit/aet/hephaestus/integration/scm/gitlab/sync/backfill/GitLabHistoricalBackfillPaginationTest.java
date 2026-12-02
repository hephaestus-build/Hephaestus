package de.tum.cit.aet.hephaestus.integration.scm.gitlab.sync.backfill;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.activity.spi.ActivityLedgerRepair;
import de.tum.cit.aet.hephaestus.integration.core.framework.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.integration.core.framework.SyncSchedulerProperties.BackfillProperties;
import de.tum.cit.aet.hephaestus.integration.core.framework.SyncSchedulerProperties.FilterProperties;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.SyncContextProvider.SyncContext;
import de.tum.cit.aet.hephaestus.integration.core.spi.SyncCursorKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.integration.core.spi.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.integration.core.spi.SyncTargetProvider.SyncPass;
import de.tum.cit.aet.hephaestus.integration.core.spi.SyncTargetProvider.SyncSession;
import de.tum.cit.aet.hephaestus.integration.core.spi.SyncTargetProvider.SyncTarget;
import de.tum.cit.aet.hephaestus.integration.core.spi.SyncTargetTestBuilder;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabExceptionClassifier;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabProperties;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.issue.GitLabIssueProcessor;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.issue.GitLabIssueSyncService;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.issuecomment.GitLabNoteSyncService;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.pullrequest.GitLabApprovalClient;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.pullrequest.GitLabClosingIssueClient;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.pullrequest.GitLabMergeRequestProcessor;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.pullrequest.GitLabMergeRequestSyncService;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.pullrequestreviewcomment.GitLabDiscussionSyncService;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.workspace.GitLabAdmissionTestFixtures;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.GraphQlResponses;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGraphQlClient;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceActorSelector;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.graphql.client.ClientGraphQlResponse;
import reactor.core.publisher.Mono;

@Tag("unit")
class GitLabHistoricalBackfillPaginationTest extends BaseUnitTest {

    private static final long SCOPE_ID = 100L;
    private static final long TARGET_ID = 7L;
    private static final String REPO = "acme/widgets";

    @ParameterizedTest
    @EnumSource
    void shouldCompleteInOnePassWhenThirtyItemsAreFollowedByTen(Kind kind) {
        var history = new History(kind);
        history.pages.put(null, history.page(40, 30, true, "A"));
        history.pages.put("A", history.page(10, 10, false, "B"));

        assertThat(history.runPass()).isEqualTo(1);
        assertThat(history.storedIds).containsExactlyElementsOf(history.ids(40, 40));
        history.assertTerminal(40);
        assertThat(history.runPass()).isZero();
        assertThat(history.requests).containsExactly(new PageRequest(null, 30), new PageRequest("A", 20));
    }

    @ParameterizedTest
    @EnumSource
    void shouldReadTheFinalPageOnceWhenTheProviderWouldRepeatIt(Kind kind) {
        var history = new History(kind);
        history.pages.put(null, history.page(4, 2, true, "A"));
        history.pages.put("A", history.page(2, 2, false, null));

        assertThat(history.runPass()).isEqualTo(1);
        int followUpProgress = history.runPass();

        assertThat(history.requests).containsExactly(new PageRequest(null, 30), new PageRequest("A", 30));
        assertThat(followUpProgress).isZero();
        assertThat(history.storedIds).containsExactlyElementsOf(history.ids(4, 4));
        history.assertTerminal(4);
    }

    @ParameterizedTest
    @EnumSource
    void shouldClearTheCheckpointAndCursorWhenAnInitializedResumeIsEmpty(Kind kind) {
        var history = new History(kind);
        history.highWaterMark = 4;
        history.checkpoint = 3;
        history.cursor = "A";
        history.storedIds.addAll(history.ids(4, 2));
        history.pages.put("A", history.page(0, 0, false, null));

        assertThat(history.runPass()).isEqualTo(1);
        history.assertTerminal(4);
        assertThat(history.runPass()).isZero();
        assertThat(history.storedIds).containsExactlyElementsOf(history.ids(4, 2));
        assertThat(history.requests).containsExactly(new PageRequest("A", 30));
    }

    @ParameterizedTest
    @EnumSource
    void shouldSaveContinuationWhenTheBatchReachesItsItemCap(Kind kind) {
        var history = new History(kind);
        history.pages.put(null, history.page(51, 30, true, "A"));
        history.pages.put("A", history.page(21, 20, true, "B"));

        assertThat(history.runPass()).isEqualTo(1);
        assertThat(history.storedIds).containsExactlyElementsOf(history.ids(51, 50));
        assertThat(history.requests).containsExactly(new PageRequest(null, 30), new PageRequest("A", 20));
        assertThat(history.highWaterMark).isEqualTo(51);
        assertThat(history.checkpoint).isEqualTo(2);
        assertThat(history.cursor).isEqualTo("B");
    }

    @ParameterizedTest
    @EnumSource
    void shouldKeepTheCheckpointWhenTheNodeListCannotBeParsed(Kind kind) {
        var history = new History(kind);
        history.highWaterMark = 4;
        history.checkpoint = 3;
        history.cursor = "A";
        history.pages.put("A", history.response(List.of("unreadable"), false, null, List.of()));

        history.assertFailedResume(new PageRequest("A", 30));
        assertThat(history.storedIds).isEmpty();
    }

    @ParameterizedTest
    @EnumSource
    void shouldKeepTheCheckpointWhenAPartialResponseOmitsTheNodeList(Kind kind) {
        var history = new History(kind);
        history.highWaterMark = 4;
        history.checkpoint = 3;
        history.cursor = "A";
        history.pages.put(
                "A",
                history.response(
                        null,
                        false,
                        null,
                        List.of(GraphQlResponses.error("Read failed", "project", kind.connection, "nodes"))));

        history.assertFailedResume(new PageRequest("A", 30));
        assertThat(history.storedIds).isEmpty();
    }

    @ParameterizedTest
    @EnumSource
    void shouldKeepTheCheckpointWhenAContinuingPageRepeatsItsCursor(Kind kind) {
        var history = new History(kind);
        history.highWaterMark = 4;
        history.checkpoint = 3;
        history.cursor = "A";
        history.pages.put("A", history.page(2, 1, true, "B"));
        history.pages.put("B", history.page(1, 1, true, "B"));

        history.assertFailedResume(new PageRequest("A", 30), new PageRequest("B", 30));
        assertThat(history.storedIds).containsExactlyElementsOf(history.ids(2, 2));
    }

    @ParameterizedTest
    @EnumSource
    void shouldCompleteWhenHistoryFitsOnOnePage(Kind kind) {
        var history = new History(kind);
        history.pages.put(null, history.page(3, 3, false, null));

        assertThat(history.runPass()).isEqualTo(1);
        history.assertTerminal(3);
        assertThat(history.runPass()).isZero();
        assertThat(history.requests).containsExactly(new PageRequest(null, 30));
        assertThat(history.storedIds).containsExactlyElementsOf(history.ids(3, 3));
    }

    private enum Kind {
        ISSUE("issues", "Issue", "GetProjectIssuesHistorical", SyncCursorKind.ISSUE),
        MERGE_REQUEST(
                "mergeRequests", "MergeRequest", "GetProjectMergeRequestsHistorical", SyncCursorKind.PULL_REQUEST);

        private final String connection;
        private final String globalIdType;
        private final String document;
        private final SyncCursorKind cursorKind;

        Kind(String connection, String globalIdType, String document, SyncCursorKind cursorKind) {
            this.connection = connection;
            this.globalIdType = globalIdType;
            this.document = document;
            this.cursorKind = cursorKind;
        }
    }

    private record PageRequest(@Nullable String cursor, int size) {}

    private static final class History {

        private final Kind kind;
        private final List<PageRequest> requests = new ArrayList<>();
        private final Map<@Nullable String, ClientGraphQlResponse> pages = new HashMap<>();
        private final List<String> storedIds = new ArrayList<>();
        private final SyncTargetProvider targets = mock(SyncTargetProvider.class);
        private final GitLabHistoricalBackfillService service;
        private final SyncExecutionHandle handle = mock(SyncExecutionHandle.class);
        private @Nullable Integer highWaterMark;
        private @Nullable Integer checkpoint;
        private @Nullable String cursor;

        private History(Kind kind) {
            this.kind = kind;
            var repository = new Repository();
            repository.setId(42L);
            repository.setNameWithOwner(REPO);
            var admission = mock(GitLabProjectAdmission.class);
            GitLabAdmissionTestFixtures.permit(admission, SCOPE_ID, repository, TARGET_ID);
            var repositories = mock(RepositoryRepository.class);
            when(repositories.findByNameWithOwnerAndProviderId(REPO, 20L)).thenReturn(Optional.of(repository));
            var actors = mock(WorkspaceActorSelector.class);
            when(actors.connectedProviderId(SCOPE_ID)).thenReturn(Optional.of(20L));

            when(targets.getSyncSession(SCOPE_ID, IntegrationKind.GITLAB))
                    .thenAnswer(invocation -> Optional.of(new SyncSession(
                            SCOPE_ID,
                            "acme",
                            "Acme",
                            "acme",
                            null,
                            null,
                            List.of(target()),
                            new SyncContext(SCOPE_ID, "acme", "Acme", null))));
            lenient().when(targets.findSyncTargetById(TARGET_ID)).thenAnswer(invocation -> Optional.of(target()));
            when(targets.getSyncTargetsForScope(SCOPE_ID)).thenAnswer(invocation -> List.of(target()));
            if (kind == Kind.ISSUE) {
                lenient()
                        .doAnswer(invocation -> {
                            updateCheckpoint(invocation.getArgument(1), invocation.getArgument(2));
                            return null;
                        })
                        .when(targets)
                        .updateIssueBackfillState(eq(TARGET_ID), any(), any(), any());
            } else {
                lenient()
                        .doAnswer(invocation -> {
                            updateCheckpoint(invocation.getArgument(1), invocation.getArgument(2));
                            return null;
                        })
                        .when(targets)
                        .updatePullRequestBackfillState(eq(TARGET_ID), any(), any(), any());
            }
            lenient()
                    .doAnswer(invocation -> {
                        cursor = invocation.getArgument(2);
                        return null;
                    })
                    .when(targets)
                    .updateSyncCursor(eq(TARGET_ID), eq(kind.cursorKind), nullable(String.class));

            var provider = mock(GitLabGraphQlClientProvider.class);
            when(provider.getRateLimitRemaining(SCOPE_ID)).thenReturn(100);
            when(provider.forScope(SCOPE_ID)).thenReturn(ScriptedGraphQlClient.of(request -> {
                assertThat(request.document()).isEqualTo(kind.document);
                assertThat(request.variables()).containsEntry("fullPath", REPO).containsKey("after");
                String after = (String) request.variables().get("after");
                int size = Integer.parseInt(request.text("first"));
                requests.add(new PageRequest(after, size));
                return Mono.just(Objects.requireNonNull(pages.get(after), "Unexpected history read"));
            }));

            var handler = new GitLabGraphQlResponseHandler(mock(GitLabExceptionClassifier.class));
            var properties = new GitLabProperties(
                    "https://gitlab.example.test",
                    Duration.ofSeconds(30),
                    Duration.ofSeconds(60),
                    Duration.ZERO,
                    Duration.ofMinutes(5));
            service = new GitLabHistoricalBackfillService(
                    targets,
                    repositories,
                    actors,
                    kind == Kind.ISSUE ? issueReader(provider, handler, properties, admission) : null,
                    kind == Kind.MERGE_REQUEST ? mergeRequestReader(provider, handler, properties, admission) : null,
                    new SyncSchedulerProperties(
                            true,
                            7,
                            "0 0 3 * * *",
                            15,
                            new BackfillProperties(true, 50, 100, 60),
                            new FilterProperties(Set.of(), Set.of())),
                    mock(ActivityLedgerRepair.class),
                    mock(PullRequestRepository.class),
                    mock(IssueRepository.class),
                    admission);
        }

        private GitLabIssueSyncService issueReader(
                GitLabGraphQlClientProvider provider,
                GitLabGraphQlResponseHandler handler,
                GitLabProperties properties,
                GitLabProjectAdmission admission) {
            var processor = mock(GitLabIssueProcessor.class);
            lenient().when(processor.processFromSync(any(), any())).thenAnswer(invocation -> {
                GitLabIssueProcessor.SyncIssueData data = invocation.getArgument(0);
                storedIds.add(Objects.requireNonNull(data.globalId()));
                return new Issue();
            });
            return new GitLabIssueSyncService(
                    provider, handler, processor, mock(GitLabNoteSyncService.class), properties, admission);
        }

        private GitLabMergeRequestSyncService mergeRequestReader(
                GitLabGraphQlClientProvider provider,
                GitLabGraphQlResponseHandler handler,
                GitLabProperties properties,
                GitLabProjectAdmission admission) {
            var processor = mock(GitLabMergeRequestProcessor.class);
            lenient().when(processor.processFromSync(any(), any())).thenAnswer(invocation -> {
                GitLabMergeRequestProcessor.SyncMergeRequestData data = invocation.getArgument(0);
                storedIds.add(Objects.requireNonNull(data.globalId()));
                var pullRequest = new PullRequest();
                pullRequest.setDiscussionReadWhole(true);
                return pullRequest;
            });
            return new GitLabMergeRequestSyncService(
                    provider,
                    handler,
                    processor,
                    mock(GitLabDiscussionSyncService.class),
                    mock(GitLabClosingIssueClient.class),
                    properties,
                    mock(GitLabApprovalClient.class),
                    admission);
        }

        private int runPass() {
            return service.runBackfillPass(SCOPE_ID, handle);
        }

        private void updateCheckpoint(@Nullable Integer mark, @Nullable Integer nextCheckpoint) {
            if (mark != null) highWaterMark = mark;
            if (nextCheckpoint != null) checkpoint = nextCheckpoint;
        }

        private SyncTarget target() {
            return SyncTargetTestBuilder.syncTarget()
                    .id(TARGET_ID)
                    .scopeId(SCOPE_ID)
                    .repositoryNameWithOwner(REPO)
                    .lastIssuesSyncedAt(Instant.EPOCH)
                    .lastPullRequestsSyncedAt(Instant.EPOCH)
                    .issueBackfillHighWaterMark(kind == Kind.ISSUE ? highWaterMark : Integer.valueOf(0))
                    .issueBackfillCheckpoint(kind == Kind.ISSUE ? checkpoint : Integer.valueOf(0))
                    .issueSyncCursor(kind == Kind.ISSUE ? cursor : null)
                    .pullRequestBackfillHighWaterMark(kind == Kind.MERGE_REQUEST ? highWaterMark : Integer.valueOf(0))
                    .pullRequestBackfillCheckpoint(kind == Kind.MERGE_REQUEST ? checkpoint : Integer.valueOf(0))
                    .pullRequestSyncCursor(kind == Kind.MERGE_REQUEST ? cursor : null)
                    .build();
        }

        private void assertTerminal(int expectedMark) {
            assertThat(highWaterMark).isEqualTo(expectedMark);
            assertThat(checkpoint).isZero();
            assertThat(cursor).isNull();
        }

        private void assertFailedResume(PageRequest... expectedRequests) {
            assertThat(runPass()).isZero();
            assertThat(runPass()).isZero();
            assertThat(requests).containsExactly(expectedRequests);
            assertThat(highWaterMark).isEqualTo(4);
            assertThat(checkpoint).isEqualTo(3);
            assertThat(cursor).isEqualTo("A");
            String subject = kind == Kind.ISSUE ? "issue" : "merge request";
            verify(targets)
                    .updateSyncError(
                            TARGET_ID, SyncPass.HISTORICAL_BACKFILL, "Historical " + subject + " backfill aborted");
        }

        private List<String> ids(int newestIid, int count) {
            return IntStream.range(0, count)
                    .mapToObj(index -> globalId(newestIid - index))
                    .toList();
        }

        private String globalId(int iid) {
            return "gid://gitlab/" + kind.globalIdType + "/" + iid;
        }

        private ClientGraphQlResponse page(int newestIid, int count, boolean hasNext, @Nullable String endCursor) {
            var nodes = IntStream.range(0, count)
                    .mapToObj(index -> {
                        int iid = newestIid - index;
                        return Map.of(
                                "id",
                                globalId(iid),
                                "iid",
                                Integer.toString(iid),
                                "title",
                                "Work item " + iid,
                                "state",
                                "opened",
                                "userNotesCount",
                                0);
                    })
                    .toList();
            return response(nodes, hasNext, endCursor, List.of());
        }

        private ClientGraphQlResponse response(
                @Nullable List<?> nodes, boolean hasNext, @Nullable String endCursor, List<Map<String, ?>> errors) {
            Map<String, @Nullable Object> pageInfo = new HashMap<>();
            pageInfo.put("hasNextPage", hasNext);
            pageInfo.put("endCursor", endCursor);
            Map<String, @Nullable Object> connection = new HashMap<>();
            connection.put("nodes", nodes);
            connection.put("pageInfo", pageInfo);
            return GraphQlResponses.of(Map.of("project", Map.of(kind.connection, connection)), errors);
        }
    }
}
