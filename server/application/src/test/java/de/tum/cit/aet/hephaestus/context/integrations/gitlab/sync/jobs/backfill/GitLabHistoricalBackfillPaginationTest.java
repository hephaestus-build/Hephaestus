package de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs.backfill;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncContextProvider.SyncContext;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncCursorKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncTargetTestBuilder;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabItemWrite;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabListReader;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabSyncConstants;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.GitLabDiscussionSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.discussion.GitLabNoteSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.Project;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project.ProjectRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabApprovalClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabClosingIssueClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabAdmissionTestFixtures;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider.SyncPass;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider.SyncSession;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider.SyncTarget;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties.BackfillProperties;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties.FilterProperties;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.GraphQlResponses;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGraphQlClient;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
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

    @ParameterizedTest
    @EnumSource
    void shouldReadAPageWhoseItemsAllFailedAgainBeforeHistoryCompletes(Kind kind) {
        var history = new History(kind);
        history.pages.put(null, history.page(5, 2, true, "A"));
        history.pages.put("A", history.page(3, 3, false, null));
        history.failing.addAll(history.ids(5, 2));

        assertThat(history.runPass()).isEqualTo(1);
        assertThat(history.storedIds).containsExactlyElementsOf(history.ids(3, 3));
        assertThat(history.highWaterMark).isEqualTo(5);
        assertThat(history.checkpoint).isEqualTo(1);
        assertThat(history.cursor).isNull();
        assertThat(history.lastError).isEqualTo(history.skipError(2));
        assertThat(history.runPass())
                .as("the re-read waits for the error cooldown")
                .isZero();

        history.failing.clear();
        history.restart();
        assertThat(history.runPass()).isEqualTo(1);
        history.assertTerminal(5);
        assertThat(history.storedIds).containsAll(history.ids(5, 5));
        assertThat(history.lastError).isNull();
        assertThat(history.requests)
                .containsExactly(
                        new PageRequest(null, 30),
                        new PageRequest("A", 30),
                        new PageRequest(null, 30),
                        new PageRequest("A", 30));
    }

    @ParameterizedTest
    @EnumSource
    void shouldContinuePastAFailedItemAndReadItsPageAgainUntilItIsStored(Kind kind) {
        var history = new History(kind);
        history.pages.put(null, history.page(80, 30, true, "A"));
        history.pages.put("A", history.page(50, 20, true, "B"));
        history.pages.put("B", history.page(30, 30, false, null));
        String failed = history.globalId(45);
        history.failing.add(failed);

        assertThat(history.runPass()).isEqualTo(1);
        assertThat(history.cursor)
                .as("the saved cursor holds the failed item's page")
                .isEqualTo("A");
        assertThat(history.checkpoint).isEqualTo(31);
        assertThat(history.lastError).isEqualTo(history.skipError(1));

        assertThat(history.runPass()).as("the rest of history goes on").isEqualTo(1);
        assertThat(history.cursor).isEqualTo("A");
        assertThat(history.checkpoint)
                .as("history does not complete while an item is owed")
                .isEqualTo(1);
        assertThat(history.storedIds).hasSize(79).doesNotContain(failed);
        assertThat(history.runPass())
                .as("the re-read waits for the error cooldown")
                .isZero();
        assertThat(history.requests)
                .containsExactly(new PageRequest(null, 30), new PageRequest("A", 20), new PageRequest("B", 30));

        history.restart();
        assertThat(history.runPass())
                .as("an item that still fails is owed again")
                .isEqualTo(1);
        assertThat(history.cursor).isEqualTo("A");
        assertThat(history.checkpoint).isEqualTo(1);
        assertThat(history.lastError).isEqualTo(history.skipError(1));

        history.failing.clear();
        history.restart();
        assertThat(history.runPass()).isEqualTo(1);
        history.assertTerminal(80);
        assertThat(history.storedIds).contains(failed);
        assertThat(history.lastError).isNull();
        assertThat(history.requests)
                .containsExactly(
                        new PageRequest(null, 30),
                        new PageRequest("A", 20),
                        new PageRequest("B", 30),
                        new PageRequest("A", 30),
                        new PageRequest("B", 30),
                        new PageRequest("A", 30),
                        new PageRequest("B", 30));
    }

    @ParameterizedTest
    @EnumSource
    void shouldSaveTheCursorWhenTheBatchReachesItsPageCap(Kind kind) {
        var history = new History(kind);
        int cap = GitLabSyncConstants.BACKFILL_MAX_PAGES_PER_BATCH;
        history.pages.put(null, history.page(0, 0, true, "P1"));
        for (int page = 1; page < cap; page++) {
            history.pages.put("P" + page, history.page(0, 0, true, "P" + (page + 1)));
        }
        history.pages.put("P" + cap, history.page(2, 2, false, null));

        assertThat(history.runPass()).isEqualTo(1);
        assertThat(history.requests).hasSize(cap);
        assertThat(history.cursor).isEqualTo("P" + cap);
        assertThat(history.highWaterMark).isNull();
        assertThat(history.checkpoint).isNull();

        assertThat(history.runPass()).isEqualTo(1);
        assertThat(history.requests).hasSize(cap + 1).endsWith(new PageRequest("P" + cap, 30));
        history.assertTerminal(2);
    }

    @ParameterizedTest
    @EnumSource
    void shouldKeepTheCheckpointWhenAContinuingPageHasNoCursor(Kind kind) {
        var history = new History(kind);
        history.highWaterMark = 4;
        history.checkpoint = 3;
        history.cursor = "A";
        history.pages.put("A", history.page(2, 1, true, null));

        history.assertFailedResume(new PageRequest("A", 30));
    }

    @ParameterizedTest
    @EnumSource
    void shouldContinuePastAnEmptyPageInMidHistory(Kind kind) {
        var history = new History(kind);
        history.pages.put(null, history.page(5, 2, true, "A"));
        history.pages.put("A", history.page(0, 0, true, "B"));
        history.pages.put("B", history.page(3, 3, false, null));

        assertThat(history.runPass()).isEqualTo(1);
        history.assertTerminal(5);
        assertThat(history.storedIds).containsExactlyElementsOf(history.ids(5, 5));
        assertThat(history.requests)
                .containsExactly(new PageRequest(null, 30), new PageRequest("A", 30), new PageRequest("B", 30));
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
        private final Set<String> failing = new HashSet<>();
        private final SyncTargetProvider targets = mock(SyncTargetProvider.class);
        private final Supplier<GitLabHistoricalBackfillService> services;
        private GitLabHistoricalBackfillService service;
        private final SyncExecutionHandle handle = mock(SyncExecutionHandle.class);
        private @Nullable Integer highWaterMark;
        private @Nullable Integer checkpoint;
        private @Nullable String cursor;
        private @Nullable String lastError;

        private History(Kind kind) {
            this.kind = kind;
            var repository = new Project();
            repository.setId(42L);
            repository.setNativeId(1L);
            repository.setServerId(20L);
            repository.setPathWithNamespace(REPO);
            var admission = mock(GitLabProjectAdmission.class);
            GitLabAdmissionTestFixtures.permit(admission, SCOPE_ID, repository, TARGET_ID);
            var repositories = mock(ProjectRepository.class);
            when(repositories.findByServerIdAndNativeId(20L, 1L)).thenReturn(Optional.of(repository));
            var repositorySources = mock(RepositorySources.class);
            when(repositorySources.serverId(SCOPE_ID, IntegrationKind.GITLAB.path()))
                    .thenReturn(Optional.of(20L));

            when(targets.getSyncSession(SCOPE_ID, IntegrationKind.GITLAB))
                    .thenAnswer(invocation -> Optional.of(new SyncSession(
                            SCOPE_ID,
                            "acme",
                            "Acme",
                            "acme",
                            null,
                            null,
                            List.of(target()),
                            new SyncContext(SCOPE_ID, "acme", "Acme", null),
                            1L)));
            lenient().when(targets.findSyncTargetById(TARGET_ID)).thenAnswer(invocation -> Optional.of(target()));
            when(targets.getSyncTargetsForScope(SCOPE_ID, IntegrationKind.GITLAB))
                    .thenAnswer(invocation -> List.of(target()));
            lenient()
                    .doAnswer(invocation -> {
                        updateCheckpoint(invocation.getArgument(2), invocation.getArgument(3));
                        return null;
                    })
                    .when(targets)
                    .updateBackfillState(eq(TARGET_ID), eq(kind.cursorKind), any(), any(), any());
            lenient()
                    .doAnswer(invocation -> {
                        cursor = invocation.getArgument(2);
                        return null;
                    })
                    .when(targets)
                    .updateSyncCursor(eq(TARGET_ID), eq(kind.cursorKind), nullable(String.class));
            lenient()
                    .doAnswer(invocation -> {
                        lastError = invocation.getArgument(2);
                        return null;
                    })
                    .when(targets)
                    .updateSyncError(eq(TARGET_ID), eq(SyncPass.HISTORICAL_BACKFILL), nullable(String.class));

            var provider = mock(GitLabGraphQlClientProvider.class);
            when(provider.getRateLimitRemaining(SCOPE_ID)).thenReturn(100);
            when(provider.forScope(eq(SCOPE_ID), any())).thenReturn(ScriptedGraphQlClient.of(request -> {
                assertThat(request.document()).isEqualTo(kind.document);
                assertThat(request.variables()).containsEntry("fullPath", REPO).containsKey("after");
                String after = (String) request.variables().get("after");
                int size = Integer.parseInt(request.text("first"));
                requests.add(new PageRequest(after, size));
                return Mono.just(Objects.requireNonNull(pages.get(after), "Unexpected history read"));
            }));

            var handler = new GitLabGraphQlResponseHandler(new SimpleMeterRegistry());
            var properties = new GitLabSyncProperties(Duration.ofSeconds(30), Duration.ofSeconds(60), Duration.ZERO);
            services = () -> new GitLabHistoricalBackfillService(
                    targets,
                    repositories,
                    repositorySources,
                    kind == Kind.ISSUE ? issueReader(provider, handler, properties, admission) : null,
                    kind == Kind.MERGE_REQUEST ? mergeRequestReader(provider, handler, properties, admission) : null,
                    new SyncSchedulerProperties(
                            7,
                            "0 0 3 * * *",
                            15,
                            new BackfillProperties(true, 50, 100, 60),
                            new FilterProperties(Set.of())),
                    mock(MergeRequestRepository.class),
                    mock(GitLabIssueRepository.class),
                    admission);
            service = services.get();
        }

        /** A new process: no cooldown and no continuation survive, only the saved state. */
        private void restart() {
            service = services.get();
        }

        private String skipError(int skipped) {
            return "Historical " + (kind == Kind.ISSUE ? "issue" : "merge request")
                    + " backfill could not store some items (" + skipped
                    + " in the last batch). It reads them again before history completes.";
        }

        private GitLabIssueSyncService issueReader(
                GitLabGraphQlClientProvider provider,
                GitLabGraphQlResponseHandler handler,
                GitLabSyncProperties properties,
                GitLabProjectAdmission admission) {
            var processor = mock(GitLabIssueProcessor.class);
            lenient().when(processor.processFromSync(any(), any())).thenAnswer(invocation -> {
                GitLabIssueProcessor.SyncIssueData data = invocation.getArgument(0);
                if (failing.contains(data.globalId())) throw new IllegalStateException("Unstorable work item");
                storedIds.add(Objects.requireNonNull(data.globalId()));
                return new GitLabItemWrite.Stored<>(new GitLabIssue());
            });
            return new GitLabIssueSyncService(
                    provider,
                    handler,
                    processor,
                    mock(GitLabNoteSyncService.class),
                    properties,
                    admission,
                    mock(),
                    new GitLabListReader(provider, handler, properties));
        }

        private GitLabMergeRequestSyncService mergeRequestReader(
                GitLabGraphQlClientProvider provider,
                GitLabGraphQlResponseHandler handler,
                GitLabSyncProperties properties,
                GitLabProjectAdmission admission) {
            var processor = mock(GitLabMergeRequestProcessor.class);
            lenient().when(processor.processFromSync(any(), any())).thenAnswer(invocation -> {
                GitLabMergeRequestProcessor.SyncMergeRequestData data = invocation.getArgument(0);
                if (failing.contains(data.globalId())) throw new IllegalStateException("Unstorable work item");
                storedIds.add(Objects.requireNonNull(data.globalId()));
                var pullRequest = new MergeRequest();
                pullRequest.setDiscussionsReadWhole(true);
                return new GitLabItemWrite.Stored<>(pullRequest);
            });
            return new GitLabMergeRequestSyncService(
                    provider,
                    handler,
                    processor,
                    mock(GitLabDiscussionSyncService.class),
                    mock(GitLabClosingIssueClient.class),
                    properties,
                    mock(GitLabApprovalClient.class),
                    admission,
                    mock(),
                    new GitLabListReader(provider, handler, properties));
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
