package de.tum.cit.aet.hephaestus.work.integrations.gitlab.sync;

import static de.tum.cit.aet.hephaestus.work.scm.GraphQlResponseStubValidator.Vendor.GITLAB;
import static de.tum.cit.aet.hephaestus.work.scm.GraphQlResponseStubValidator.assertVendorCouldReturn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.conformance.ListingContract;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.GitLabGraphQlResponseHandler.HandleResult;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.graphql.GitLabPageInfo;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.issue.GitLabDeletedIssues;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.metrics.GitLabMetrics;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabAdmissionTestFixtures;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabOrganizationLinkService;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.DeletedIssuesFixture;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.StoredItem;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.metrics.ScmMetrics;
import de.tum.cit.aet.hephaestus.work.spi.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.work.spi.SyncPhase;
import de.tum.cit.aet.hephaestus.work.workspace.SyncTargetProvider;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.slf4j.LoggerFactory;
import org.springframework.graphql.GraphQlRequest;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.ClientResponseField;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.GraphQlTransportException;
import org.springframework.graphql.client.HttpGraphQlClient;
import reactor.core.publisher.Mono;

/**
 * The sweep fails closed: it deletes <em>nothing</em> unless it can prove it saw the whole upstream
 * set. A phantom row is a visible, self-correcting annoyance; a wrongly-deleted issue is invisible and
 * takes its feedback with it. {@link FailsClosed} covers one case per way a GitLab listing can come up
 * short.
 */
@Tag("unit")
class GitLabDeletionSweepServiceTest extends BaseUnitTest implements ListingContract {

    private final GitLabProjectAdmission projectAdmission = mock(GitLabProjectAdmission.class);

    private static final Long SCOPE_ID = 100L;
    private static final Long REPO_ID = 7L;
    private static final long PROJECT_ID = 4001L;
    private static final String FULL_PATH = "acme/widgets";
    private static final Long PROVIDER_ID = 77L;

    /** The committed operation document each connection prefix is listed by. */
    private static final Map<String, String> LISTING_DOCUMENTS = Map.of(
            "project.issues", "GetProjectIssueNumbers", "project.mergeRequests", "GetProjectMergeRequestNumbers");

    @Mock
    private IssueRepository issueRepository;

    @Mock
    private GitLabDeletedIssues deletedIssues;

    @Mock
    private RepositoryRepository repositoryRepository;

    @Mock
    private GitLabGraphQlClientProvider graphQlClientProvider;

    @Mock
    private GitLabGraphQlResponseHandler responseHandler;

    @Mock
    private HttpGraphQlClient client;

    @Mock
    private GraphQlClient.RequestSpec requestSpec;

    @Mock
    private SyncExecutionHandle handle;

    @Mock
    private RepositorySources repositorySources;

    @Mock
    private GitLabOrganizationLinkService organizationLinkService;

    private GitLabDeletionSweepService service;

    private final GitLabNoteReconciliationService noteReconciliation = mock(GitLabNoteReconciliationService.class);

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    /** Responses handed to the client in order, so a multi-page listing can be scripted. */
    private final Deque<Mono<ClientGraphQlResponse>> scriptedResponses = new ArrayDeque<>();

    @BeforeEach
    void setUp() {
        // The handle's checkpoint is the code under test, over the stubbed request flag.
        lenient().doCallRealMethod().when(handle).stopsHere();
        // Default: GitLab names no missing item as deleted, so it only gets a mark.
        lenient()
                .when(deletedIssues.eraseIssues(any(), any(), any(), any()))
                .thenReturn(DeletedIssuesFixture.found(true));
        lenient()
                .when(deletedIssues.eraseMergeRequests(any(), any(), any(), any()))
                .thenReturn(DeletedIssuesFixture.found(true));
        lenient()
                .when(noteReconciliation.reconcileRepository(anyLong(), any(), any(), any()))
                .thenReturn(new GitLabNoteReconciliationService.Outcome(0, false, 0));
        service = serviceWithDeadline(Duration.ofSeconds(60));
        // Default: the scope is connected to the repository's instance and may still write it.
        lenient()
                .when(repositorySources.providerId(SCOPE_ID, IntegrationKind.GITLAB.path()))
                .thenReturn(Optional.of(PROVIDER_ID));
        lenient()
                .when(organizationLinkService.mayWriteRepository(eq(SCOPE_ID), any()))
                .thenReturn(true);

        lenient()
                .when(graphQlClientProvider.forScope(eq(SCOPE_ID), any(), any()))
                .thenReturn(client);
        lenient().when(graphQlClientProvider.getRateLimitRemaining(SCOPE_ID)).thenReturn(100);
        lenient().when(client.documentName(anyString())).thenReturn(requestSpec);
        lenient().when(requestSpec.variable(anyString(), any())).thenReturn(requestSpec);
        lenient()
                .when(requestSpec.execute())
                .thenAnswer(invocation -> scriptedResponses.isEmpty() ? Mono.empty() : scriptedResponses.poll());
        // Default: every valid response is CONTINUE. Individual tests override for the invalid ones.
        lenient()
                .when(responseHandler.handle(any(), anyString(), any()))
                .thenReturn(new HandleResult(HandleResult.Action.CONTINUE, null));
    }

    private GitLabDeletionSweepService serviceWithDeadline(Duration extendedGraphqlTimeout) {
        GitLabSyncProperties properties =
                new GitLabSyncProperties(Duration.ofSeconds(30), extendedGraphqlTimeout, Duration.ZERO);
        return new GitLabDeletionSweepService(
                issueRepository,
                deletedIssues,
                repositoryRepository,
                graphQlClientProvider,
                responseHandler,
                properties,
                repositorySources,
                organizationLinkService,
                noteReconciliation,
                mock(SyncTargetProvider.class),
                projectAdmission,
                meters);
    }

    private Repository repository() {
        Repository repository = new Repository();
        repository.setId(REPO_ID);
        repository.setProviderId(PROVIDER_ID);
        repository.setNativeId(PROJECT_ID);
        repository.setNameWithOwner(FULL_PATH);
        GitLabAdmissionTestFixtures.permit(projectAdmission, SCOPE_ID, repository, 7L);
        return repository;
    }

    private ClientGraphQlResponse issuePage(List<Integer> iids, boolean hasNextPage, int count) {
        return page("project.issues", iids, new GitLabPageInfo(hasNextPage, hasNextPage ? "cursor" : null), count);
    }

    private ClientGraphQlResponse mergeRequestPage(List<Integer> iids, boolean hasNextPage, int count) {
        return page(
                "project.mergeRequests", iids, new GitLabPageInfo(hasNextPage, hasNextPage ? "cursor" : null), count);
    }

    private static void identifyProject(ClientGraphQlResponse response, long projectId) {
        ClientResponseField field = mock(ClientResponseField.class);
        lenient().when(field.getValue()).thenReturn("gid://gitlab/Project/" + projectId);
        lenient().when(response.field("project.id")).thenReturn(field);
    }

    /** A valid response whose connection carries the given IIDs, count and pageInfo, at {@code prefix}. */
    private ClientGraphQlResponse page(String prefix, List<Integer> iids, GitLabPageInfo pageInfo, int count) {
        return pageOfNodes(
                prefix,
                iids.stream()
                        .map(iid -> Map.<String, Object>of("iid", String.valueOf(iid)))
                        .toList(),
                pageInfo,
                count);
    }

    private ClientGraphQlResponse pageOfNodes(
            String prefix, List<Map<String, Object>> nodes, GitLabPageInfo pageInfo, int count) {
        ClientGraphQlResponse response = mock(ClientGraphQlResponse.class);
        lenient().when(response.isValid()).thenReturn(true);

        ClientResponseField countField = mock(ClientResponseField.class);
        lenient().when(countField.getValue()).thenReturn(count);
        lenient().when(response.field(prefix + ".count")).thenReturn(countField);

        ClientResponseField nodesField = mock(ClientResponseField.class);
        String document = LISTING_DOCUMENTS.get(prefix);
        assertNotNull(document);
        assertVendorCouldReturn(GITLAB, document, "project.id", "gid://gitlab/Project/" + PROJECT_ID);
        identifyProject(response, PROJECT_ID);
        assertVendorCouldReturn(GITLAB, document, prefix + ".nodes", nodes);
        // doReturn to sidestep the generic signature of toEntityList(Class<T>).
        lenient().doReturn(nodes).when(nodesField).toEntityList(Map.class);
        lenient().when(response.field(prefix + ".nodes")).thenReturn(nodesField);

        ClientResponseField pageInfoField = mock(ClientResponseField.class);
        lenient().when(pageInfoField.toEntity(GitLabPageInfo.class)).thenReturn(pageInfo);
        lenient().when(response.field(prefix + ".pageInfo")).thenReturn(pageInfoField);

        return response;
    }

    /**
     * Stubs a project-level feature flag onto an already-built page mock.
     *
     * <p>Left unstubbed by {@link #page}, the flag reads as {@code null} — "unknown" — which is what an
     * older GitLab or a restricted field looks like and which the sweep deliberately does not treat as
     * evidence. Tests that care about the flag say so explicitly.
     */
    private static ClientGraphQlResponse withFlag(ClientGraphQlResponse response, String path, Boolean value) {
        ClientResponseField field = mock(ClientResponseField.class);
        lenient().when(field.getValue()).thenReturn(value);
        lenient().when(response.field(path)).thenReturn(field);
        return response;
    }

    private ClientGraphQlResponse issuePage(List<Integer> iids, boolean hasNextPage, int count, Boolean issuesEnabled) {
        return withFlag(issuePage(iids, hasNextPage, count), "project.issuesEnabled", issuesEnabled);
    }

    private ClientGraphQlResponse mergeRequestPage(
            List<Integer> iids, boolean hasNextPage, int count, Boolean mergeRequestsEnabled) {
        return withFlag(
                mergeRequestPage(iids, hasNextPage, count), "project.mergeRequestsEnabled", mergeRequestsEnabled);
    }

    /** Both entity classes report an empty, provably-complete upstream — the inert default. */
    private void scriptEmptyUpstream() {
        scriptedResponses.add(Mono.just(issuePage(List.of(), false, 0)));
        scriptedResponses.add(Mono.just(mergeRequestPage(List.of(), false, 0)));
    }

    private void stubLocalNumbers(List<Integer> issues, List<Integer> mergeRequests) {
        lenient().when(issueRepository.findStoredIssues(REPO_ID)).thenReturn(visible(issues));
        lenient().when(issueRepository.findStoredPullRequests(REPO_ID)).thenReturn(visible(mergeRequests));
    }

    private static List<StoredItem> visible(List<Integer> numbers) {
        return numbers.stream()
                .map(number -> new StoredItem(number, 9_000L + number, null, false))
                .toList();
    }

    private static List<StoredItem> hidden(int... numbers) {
        return IntStream.of(numbers)
                .mapToObj(number -> new StoredItem(number, 9_000L + number, Instant.EPOCH, false))
                .toList();
    }

    /**
     * Asserts the sweep wrote no tombstone at all. The write is type-discriminated — issues and merge
     * requests are tombstoned through separate repository methods, since GitLab keeps their IIDs in
     * separate namespaces — so "deleted nothing" means neither was called.
     */
    private void verifyNothingTombstoned() {
        verify(issueRepository, never()).tombstoneIssuesByRepositoryIdAndNumbers(anyLong(), anyCollection(), any());
        verify(issueRepository, never())
                .tombstonePullRequestsByRepositoryIdAndNumbers(anyLong(), anyCollection(), any());
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public String unlistedCopy() {
        return REPO_ID + "/2";
    }

    @Override
    public Set<String> removedCopies(Answer answer) {
        stubLocalNumbers(List.of(1, 2, 3), List.of());
        Set<String> removed = new HashSet<>();
        lenient()
                .when(issueRepository.tombstoneIssuesByRepositoryIdAndNumbers(anyLong(), anyCollection(), any()))
                .thenAnswer(call -> {
                    Collection<Integer> numbers = call.getArgument(1);
                    numbers.forEach(number -> removed.add(call.getArgument(0) + "/" + number));
                    return numbers.size();
                });
        Mono<ClientGraphQlResponse> first = Mono.just(issuePage(List.of(1), true, 2));
        var longest = new AtomicReference<>(Duration.ZERO);
        lenient()
                .when(graphQlClientProvider.forScope(eq(SCOPE_ID), any(), any()))
                .thenAnswer(call -> {
                    longest.set(call.getArgument(1));
                    return client;
                });
        Supplier<Mono<ClientGraphQlResponse>> second = () -> switch (answer) {
            case COMPLETE -> Mono.just(issuePage(List.of(3), false, 2));
            case INCOMPLETE -> Mono.just(issuePage(List.of(), false, 2));
            // The client ends the read after the time that the sweep gave it.
            case SLOW -> Mono.<ClientGraphQlResponse>never().timeout(longest.get());
            case LIMITED ->
                Mono.error(new GraphQlTransportException(
                        "fixture limit",
                        new ProviderReply.ThrottleException(Instant.now().plus(Duration.ofHours(1))),
                        mock(GraphQlRequest.class)));
        };
        Mono<ClientGraphQlResponse> mergeRequests = Mono.just(mergeRequestPage(List.of(), false, 0));
        AtomicInteger calls = new AtomicInteger();
        var issueRequest = answering(() -> calls.getAndIncrement() == 0 ? first : second.get());
        var mergeRequestRequest = answering(() -> mergeRequests);
        lenient().when(client.documentName("GetProjectIssueNumbers")).thenReturn(issueRequest);
        lenient().when(client.documentName("GetProjectMergeRequestNumbers")).thenReturn(mergeRequestRequest);
        serviceWithDeadline(answer == Answer.SLOW ? Duration.ofMillis(100) : Duration.ofSeconds(60))
                .sweepRepository(SCOPE_ID, repository(), handle);
        return removed;
    }

    private static GraphQlClient.RequestSpec answering(Supplier<Mono<ClientGraphQlResponse>> response) {
        GraphQlClient.RequestSpec request = mock(GraphQlClient.RequestSpec.class);
        lenient().when(request.variable(anyString(), any())).thenReturn(request);
        lenient().when(request.execute()).thenAnswer(call -> response.get());
        return request;
    }

    /** The sweep hid these items before, and nobody edits them, so no other sync stores them again. */
    @Nested
    class ShowsWhatUpstreamListsAgain {

        private static final GitLabPageInfo LAST_PAGE = new GitLabPageInfo(false, null);

        private void stubHidden() {
            lenient().when(issueRepository.findStoredIssues(REPO_ID)).thenReturn(hidden(2, 4, 5, 9));
            lenient().when(issueRepository.findStoredPullRequests(REPO_ID)).thenReturn(hidden(3, 9));
        }

        private List<Map<String, Object>> issues() {
            return List.of(
                    Map.of("iid", "2", "id", "gid://gitlab/Issue/9002", "confidential", false),
                    Map.of("iid", "4", "id", "gid://gitlab/Issue/9004", "confidential", true),
                    // GitLab did not say whether this issue is confidential.
                    Map.of("iid", "5", "id", "gid://gitlab/Issue/9005"));
        }

        @Test
        void shouldShowTheHiddenItemsWhoseIdsACompleteListNamesAsPublic() {
            scriptedResponses.add(Mono.just(pageOfNodes("project.issues", issues(), LAST_PAGE, 3)));
            scriptedResponses.add(Mono.just(pageOfNodes(
                    "project.mergeRequests",
                    List.of(Map.of("iid", "3", "id", "gid://gitlab/MergeRequest/9003")),
                    LAST_PAGE,
                    1)));
            stubHidden();

            service.sweepRepository(SCOPE_ID, repository(), handle);

            verify(issueRepository).showIssues(eq(REPO_ID), eq(PROVIDER_ID), eq(List.of(9_002L)), any(Instant.class));
            verify(issueRepository)
                    .showPullRequests(eq(REPO_ID), eq(PROVIDER_ID), eq(List.of(9_003L)), any(Instant.class));
        }

        @Test
        void shouldShowNothingWhenTheListIsIncomplete() {
            scriptedResponses.add(Mono.just(pageOfNodes("project.issues", issues(), LAST_PAGE, 4)));
            scriptedResponses.add(Mono.just(mergeRequestPage(List.of(), false, 0)));
            stubHidden();

            service.sweepRepository(SCOPE_ID, repository(), handle);

            verify(issueRepository, never()).showIssues(anyLong(), anyLong(), anyCollection(), any());
        }
    }

    @Nested
    class ErasesWhatGitLabCallsDeleted {

        @Test
        void shouldMarkOnlyTheMissingIssuesThatWereNotErased() {
            scriptedResponses.add(Mono.just(issuePage(List.of(1), false, 1)));
            scriptedResponses.add(Mono.just(mergeRequestPage(List.of(), false, 0)));
            stubLocalNumbers(List.of(1, 2, 3), List.of());
            when(deletedIssues.eraseIssues(any(), any(), eq(Set.of(1)), any()))
                    .thenReturn(DeletedIssuesFixture.found(true, 2));
            when(issueRepository.tombstoneIssuesByRepositoryIdAndNumbers(anyLong(), anyCollection(), any()))
                    .thenReturn(1);

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verify(issueRepository)
                    .tombstoneIssuesByRepositoryIdAndNumbers(eq(REPO_ID), eq(List.of(3)), any(Instant.class));
            assertThat(outcome.issuesTombstoned()).isEqualTo(2);
            assertThat(outcome.skipped()).isFalse();
        }

        @Test
        void shouldEraseTheLastIssueOfAnEmptyList() {
            scriptEmptyUpstream();
            stubLocalNumbers(List.of(2), List.of());
            when(deletedIssues.eraseIssues(any(), any(), eq(Set.of()), any()))
                    .thenReturn(DeletedIssuesFixture.found(true, 2));

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
            assertThat(outcome.issuesTombstoned()).isEqualTo(1);
            assertThat(outcome.skipped()).isFalse();
        }

        @Test
        void shouldAskForNoIssueWhenTheListIsShort() {
            scriptedResponses.add(Mono.just(issuePage(List.of(1), false, 900)));
            scriptedResponses.add(Mono.just(mergeRequestPage(List.of(), false, 0)));
            stubLocalNumbers(List.of(1, 2), List.of());

            service.sweepRepository(SCOPE_ID, repository(), handle);

            verify(deletedIssues, never()).eraseIssues(any(), any(), any(), any());
        }

        @Test
        void shouldMarkOnlyTheMissingMergeRequestsThatWereNotErased() {
            scriptedResponses.add(Mono.just(issuePage(List.of(), false, 0)));
            scriptedResponses.add(Mono.just(mergeRequestPage(List.of(1), false, 1)));
            stubLocalNumbers(List.of(), List.of(1, 2, 3));
            when(deletedIssues.eraseMergeRequests(any(), any(), eq(Set.of(1)), any()))
                    .thenReturn(DeletedIssuesFixture.found(true, 2));
            when(issueRepository.tombstonePullRequestsByRepositoryIdAndNumbers(anyLong(), anyCollection(), any()))
                    .thenReturn(1);

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verify(issueRepository)
                    .tombstonePullRequestsByRepositoryIdAndNumbers(eq(REPO_ID), eq(List.of(3)), any(Instant.class));
            assertThat(outcome.mergeRequestsTombstoned()).isEqualTo(2);
            assertThat(outcome.skipped()).isFalse();
        }

        @Test
        void shouldAskForNoMergeRequestWhenTheListIsShort() {
            scriptedResponses.add(Mono.just(issuePage(List.of(), false, 0)));
            scriptedResponses.add(Mono.just(mergeRequestPage(List.of(1), false, 900)));
            stubLocalNumbers(List.of(), List.of(1, 2));

            service.sweepRepository(SCOPE_ID, repository(), handle);

            verify(deletedIssues, never()).eraseMergeRequests(any(), any(), any(), any());
        }

        @Test
        void shouldEraseTheLastMergeRequestOfAProject() {
            scriptEmptyUpstream();
            stubLocalNumbers(List.of(), List.of(2));
            when(deletedIssues.eraseMergeRequests(any(), any(), eq(Set.of()), any()))
                    .thenReturn(DeletedIssuesFixture.found(true, 2));

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
            assertThat(outcome.mergeRequestsTombstoned()).isEqualTo(1);
            assertThat(outcome.skipped()).isFalse();
        }

        @Test
        void shouldReportASkippedPartWhenGitLabDidNotAnswerForAnIssue() {
            scriptedResponses.add(Mono.just(issuePage(List.of(1), false, 1)));
            scriptedResponses.add(Mono.just(mergeRequestPage(List.of(), false, 0)));
            stubLocalNumbers(List.of(1, 2), List.of());
            when(deletedIssues.eraseIssues(any(), any(), any(), any())).thenReturn(DeletedIssuesFixture.found(false));

            assertThat(service.sweepRepository(SCOPE_ID, repository(), handle).skipped())
                    .isTrue();
        }

        @Test
        void shouldReportASkippedPartWhenGitLabDidNotAnswerForAMergeRequest() {
            scriptedResponses.add(Mono.just(issuePage(List.of(), false, 0)));
            scriptedResponses.add(Mono.just(mergeRequestPage(List.of(1), false, 1)));
            stubLocalNumbers(List.of(), List.of(1, 2));
            when(deletedIssues.eraseMergeRequests(any(), any(), any(), any()))
                    .thenReturn(DeletedIssuesFixture.found(false));

            assertThat(service.sweepRepository(SCOPE_ID, repository(), handle).skipped())
                    .isTrue();
        }
    }

    @Nested
    class RemovesWhatUpstreamNoLongerHas {

        @Test
        void shouldTombstoneIssuePresentLocallyButAbsentUpstream() {
            // Upstream has #1 and #3; the mirror also thinks it has #2, which was deleted upstream and —
            // GitLab having no issue-deletion webhook — would otherwise live in the mirror forever.
            scriptedResponses.add(Mono.just(issuePage(List.of(1, 3), false, 2)));
            scriptedResponses.add(Mono.just(mergeRequestPage(List.of(), false, 0)));
            stubLocalNumbers(List.of(1, 2, 3), List.of());
            when(issueRepository.tombstoneIssuesByRepositoryIdAndNumbers(anyLong(), anyCollection(), any()))
                    .thenReturn(1);

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            ArgumentCaptor<Collection<Integer>> captor = ArgumentCaptor.captor();
            verify(issueRepository)
                    .tombstoneIssuesByRepositoryIdAndNumbers(eq(REPO_ID), captor.capture(), any(Instant.class));
            assertThat(captor.getValue()).containsExactly(2);
            assertThat(outcome.issuesTombstoned()).isEqualTo(1);
            assertThat(outcome.skipped()).isFalse();
        }

        @Test
        void shouldHideAtTheTimeWhenGitLabAnsweredWithTheFirstPage() {
            var listedAt = Instant.parse("2026-01-01T12:00:00Z");
            AtomicReference<Consumer<Instant>> answeredAt = new AtomicReference<>();
            when(graphQlClientProvider.forScope(eq(SCOPE_ID), any(), any())).thenAnswer(call -> {
                answeredAt.set(call.getArgument(2));
                return client;
            });
            stubLocalNumbers(List.of(1, 2, 3), List.of());
            var first = Mono.just(issuePage(List.of(1), true, 2));
            var second = Mono.just(issuePage(List.of(3), false, 2));
            var mergeRequests = Mono.just(mergeRequestPage(List.of(), false, 0));
            when(requestSpec.execute())
                    .thenAnswer(call -> {
                        answeredAt.get().accept(listedAt);
                        return first;
                    })
                    .thenAnswer(call -> {
                        answeredAt.get().accept(listedAt.plusSeconds(30));
                        return second;
                    })
                    .thenReturn(mergeRequests);

            service.sweepRepository(SCOPE_ID, repository(), handle);

            verify(issueRepository).tombstoneIssuesByRepositoryIdAndNumbers(REPO_ID, List.of(2), listedAt);
        }

        @Test
        void shouldTombstoneMergeRequestPresentLocallyButAbsentUpstream() {
            // GitLab emits no merge-request-deletion event at all, so this sweep is the only thing that
            // will ever notice a vanished MR.
            scriptedResponses.add(Mono.just(issuePage(List.of(), false, 0)));
            scriptedResponses.add(Mono.just(mergeRequestPage(List.of(10), false, 1)));
            stubLocalNumbers(List.of(), List.of(10, 11));
            when(issueRepository.tombstonePullRequestsByRepositoryIdAndNumbers(anyLong(), anyCollection(), any()))
                    .thenReturn(1);

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            ArgumentCaptor<Collection<Integer>> captor = ArgumentCaptor.captor();
            verify(issueRepository)
                    .tombstonePullRequestsByRepositoryIdAndNumbers(eq(REPO_ID), captor.capture(), any(Instant.class));
            assertThat(captor.getValue()).containsExactly(11);
            assertThat(outcome.mergeRequestsTombstoned()).isEqualTo(1);
        }

        @Test
        void shouldCountTheNoteParentsThatTheSweepCouldNotCheck() {
            scriptedResponses.add(Mono.just(issuePage(List.of(1), false, 1)));
            scriptedResponses.add(Mono.just(mergeRequestPage(List.of(), false, 0)));
            stubLocalNumbers(List.of(1), List.of());
            when(noteReconciliation.reconcileRepository(anyLong(), any(), any(), any()))
                    .thenReturn(new GitLabNoteReconciliationService.Outcome(0, true, 3));

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            assertThat(outcome.skipped()).isTrue();
            assertThat(meters.counter(GitLabMetrics.GITLAB_NOTE_RECONCILIATION_UNVERIFIED)
                            .count())
                    .isEqualTo(3);
        }

        @Test
        void shouldTombstoneNothingWhenMirrorAgreesWithUpstream() {
            scriptedResponses.add(Mono.just(issuePage(List.of(1, 2), false, 2)));
            scriptedResponses.add(Mono.just(mergeRequestPage(List.of(), false, 0)));
            stubLocalNumbers(List.of(1, 2), List.of());

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
            assertThat(outcome.total()).isZero();
            assertThat(outcome.skipped()).isFalse();
        }

        @Test
        void shouldAssembleTheUpstreamSetAcrossPagesBeforeDiffing() {
            // Pagination is where a naive sweep goes wrong: page one alone says #3 does not exist.
            scriptedResponses.add(Mono.just(issuePage(List.of(1, 2), true, 3)));
            scriptedResponses.add(Mono.just(issuePage(List.of(3), false, 3)));
            scriptedResponses.add(Mono.just(mergeRequestPage(List.of(), false, 0)));
            stubLocalNumbers(List.of(1, 2, 3), List.of());

            service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
        }
    }

    /**
     * The listing is not instant, and the mirror does not hold still while it runs. An item created
     * upstream mid-listing is legitimately absent from the pages already fetched but present locally
     * moments later via webhook — the one shape of local-but-not-upstream that is NOT a deletion.
     */
    @Nested
    class ToleratesConcurrentWrites {

        @Test
        void shouldNotTombstoneAnIssueInsertedByWebhookWhileTheListingWasRunning() {
            List<Integer> mirror = new ArrayList<>(List.of(1, 3));
            lenient().when(issueRepository.findStoredIssues(REPO_ID)).thenAnswer(invocation -> visible(mirror));
            lenient().when(issueRepository.findStoredPullRequests(REPO_ID)).thenReturn(List.of());
            scriptedResponses.add(Mono.fromSupplier(() -> {
                mirror.add(4); // the webhook insert, landing mid-listing
                return issuePage(List.of(1, 3), false, 2);
            }));
            scriptedResponses.add(Mono.just(mergeRequestPage(List.of(), false, 0)));

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
            assertThat(outcome.issuesTombstoned()).isZero();
            assertThat(outcome.skipped()).isFalse();
        }

        @Test
        void shouldStillTombstoneItemsThatPredatedTheListing() {
            // The guard must not become a blanket amnesty: #2 was already in the mirror before the listing
            // started and upstream does not have it, so it is a genuine deletion.
            List<Integer> mirror = new ArrayList<>(List.of(1, 2, 3));
            lenient().when(issueRepository.findStoredIssues(REPO_ID)).thenAnswer(invocation -> visible(mirror));
            lenient().when(issueRepository.findStoredPullRequests(REPO_ID)).thenReturn(List.of());
            scriptedResponses.add(Mono.fromSupplier(() -> {
                mirror.add(4);
                return issuePage(List.of(1, 3), false, 2);
            }));
            scriptedResponses.add(Mono.just(mergeRequestPage(List.of(), false, 0)));
            when(issueRepository.tombstoneIssuesByRepositoryIdAndNumbers(anyLong(), anyCollection(), any()))
                    .thenReturn(1);

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            ArgumentCaptor<Collection<Integer>> captor = ArgumentCaptor.captor();
            verify(issueRepository)
                    .tombstoneIssuesByRepositoryIdAndNumbers(eq(REPO_ID), captor.capture(), any(Instant.class));
            assertThat(captor.getValue()).containsExactly(2);
            assertThat(outcome.issuesTombstoned()).isEqualTo(1);
        }
    }

    /**
     * The guarantee: an upstream listing that is short for ANY reason authorizes NO deletion. Each test
     * below is one way the listing can come up short, and every one must end in zero deletes.
     */
    @Nested
    class FailsClosed {

        @Test
        void shouldDeleteNothingWhenPaginationAbortsMidListing() {
            // Page one arrives and says there is more; page two is a transport failure. The accumulator
            // holds a real-looking {1,2} — acting on it would tombstone every issue from #3 up.
            scriptedResponses.add(Mono.just(issuePage(List.of(1, 2), true, 4000)));
            scriptedResponses.add(Mono.error(new IllegalStateException("connection reset")));
            scriptedResponses.add(Mono.just(mergeRequestPage(List.of(), false, 0)));
            stubLocalNumbers(List.of(1, 2, 3, 4), List.of());

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
            assertThat(outcome.issuesTombstoned()).isZero();
            assertThat(outcome.skipped()).isTrue();
        }

        @Test
        void shouldDeleteNothingWhenUpstreamCountDisagreesWithWhatWasReceived() {
            // The single most dangerous shape: pagination claims it finished (hasNextPage=false) but handed
            // over fewer IIDs than the connection's own count. Indistinguishable from a small project
            // except for this cross-check.
            scriptedResponses.add(Mono.just(issuePage(List.of(1), false, 900)));
            scriptedResponses.add(Mono.just(mergeRequestPage(List.of(), false, 0)));
            stubLocalNumbers(List.of(1, 2, 3), List.of());

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
            assertThat(outcome.skipped()).isTrue();
        }

        @Test
        void shouldDeleteNothingWhenTheResponseHandlerAborts() {
            // A GraphQL error / auth failure / complexity rejection — the handler says ABORT.
            ClientGraphQlResponse invalid = mock(ClientGraphQlResponse.class);
            lenient().when(invalid.isValid()).thenReturn(false);
            when(responseHandler.handle(eq(invalid), anyString(), any()))
                    .thenReturn(new HandleResult(HandleResult.Action.ABORT, null));
            scriptedResponses.add(Mono.just(invalid));
            scriptedResponses.add(Mono.just(mergeRequestPage(List.of(), false, 0)));
            stubLocalNumbers(List.of(1, 2, 3), List.of());

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
            assertThat(outcome.skipped()).isTrue();
        }

        @Test
        void shouldDeleteNothingWhenUpstreamClaimsMorePagesButHandsBackNoCursor() {
            // hasNextPage=true with a null endCursor: there is more and we have no way to ask for it. The
            // page itself is perfectly valid, so only the cursor check catches this.
            scriptedResponses.add(Mono.just(page("project.issues", List.of(1), new GitLabPageInfo(true, null), 50)));
            scriptedResponses.add(Mono.just(mergeRequestPage(List.of(), false, 0)));
            stubLocalNumbers(List.of(1, 2, 3), List.of());

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
            assertThat(outcome.skipped()).isTrue();
        }

        @Test
        void shouldDeleteNothingWhenAnIidCannotBeParsed() {
            // A node whose iid does not parse would be silently absent from the upstream set and could
            // make a live local row look deleted. The whole listing is refused.
            ClientGraphQlResponse response = mock(ClientGraphQlResponse.class);
            lenient().when(response.isValid()).thenReturn(true);
            identifyProject(response, PROJECT_ID);
            ClientResponseField countField = mock(ClientResponseField.class);
            lenient().when(countField.getValue()).thenReturn(1);
            lenient().when(response.field("project.issues.count")).thenReturn(countField);
            ClientResponseField nodesField = mock(ClientResponseField.class);
            lenient()
                    .doReturn(List.of(Map.of("iid", "not-a-number")))
                    .when(nodesField)
                    .toEntityList(Map.class);
            lenient().when(response.field("project.issues.nodes")).thenReturn(nodesField);
            ClientResponseField pageInfoField = mock(ClientResponseField.class);
            lenient().when(pageInfoField.toEntity(GitLabPageInfo.class)).thenReturn(new GitLabPageInfo(false, null));
            lenient().when(response.field("project.issues.pageInfo")).thenReturn(pageInfoField);

            scriptedResponses.add(Mono.just(response));
            scriptedResponses.add(Mono.just(mergeRequestPage(List.of(), false, 0)));
            stubLocalNumbers(List.of(1, 2), List.of());

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
            assertThat(outcome.skipped()).isTrue();
        }

        @Test
        void shouldStillSweepMergeRequestsWhenOnlyTheIssueListingIsIncomplete() {
            // The two connections fail independently. One being unverifiable must not indefinitely
            // suppress the other, or a single flaky listing freezes drift repair for the project.
            scriptedResponses.add(Mono.just(issuePage(List.of(1), false, 900))); // count mismatch → skip
            scriptedResponses.add(Mono.just(mergeRequestPage(List.of(10), false, 1)));
            stubLocalNumbers(List.of(1, 2), List.of(10, 11));
            when(issueRepository.tombstonePullRequestsByRepositoryIdAndNumbers(anyLong(), anyCollection(), any()))
                    .thenReturn(1);

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            assertThat(outcome.issuesTombstoned()).isZero();
            assertThat(outcome.mergeRequestsTombstoned()).isEqualTo(1);
            assertThat(outcome.skipped()).isTrue();
            verify(issueRepository, never()).tombstoneIssuesByRepositoryIdAndNumbers(anyLong(), anyCollection(), any());
            verify(issueRepository, times(1))
                    .tombstonePullRequestsByRepositoryIdAndNumbers(anyLong(), anyCollection(), any());
        }

        @Test
        void shouldDeleteNothingWhenTheProjectPathIsBlank() {
            Repository blank = new Repository();
            blank.setId(REPO_ID);
            blank.setNameWithOwner("");

            var outcome = service.sweepRepository(SCOPE_ID, blank, handle);

            verifyNothingTombstoned();
            assertThat(outcome.total()).isZero();
        }
    }

    /**
     * The blind spot the completeness proof cannot cover. Every check in {@link FailsClosed} is a check
     * about pagination, and pagination is trivially complete for a listing that returned nothing:
     * {@code count: 0} reconciles with zero received IIDs perfectly. These tests pin the two guards that
     * stop that degenerate agreement from authorizing the deletion of an entire project.
     */
    @Nested
    class RefusesUnprovableEmptiness {

        @Test
        void shouldRefuseTheIssueListingWhenIssuesAreDisabledUpstream() {
            // The isolating case for the flag guard: the mirror is empty, so the emptiness guard cannot
            // fire and the ONLY thing that can mark this degraded is reading issuesEnabled. Without the
            // flag, GitLab's finder scopes the project out and this reads as a clean, complete no-op.
            scriptedResponses.add(Mono.just(issuePage(List.of(), false, 0, false)));
            scriptedResponses.add(Mono.just(mergeRequestPage(List.of(), false, 0, true)));
            stubLocalNumbers(List.of(), List.of());

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
            // A feature that the owner switched off is an expected state: counted, not a warning.
            assertThat(outcome.skipped()).isFalse();
            assertThat(outcome.featureOff()).isEqualTo(1);
        }

        @Test
        void shouldLogADisabledFeatureAsAnExpectedSkipAndADoubtfulListingAsAWarning() {
            Logger logger = (Logger) LoggerFactory.getLogger(GitLabDeletionSweepService.class);
            ListAppender<ILoggingEvent> appender = new ListAppender<>();
            appender.start();
            logger.addAppender(appender);
            try {
                scriptedResponses.add(Mono.just(issuePage(List.of(), false, 0, false)));
                scriptedResponses.add(Mono.just(mergeRequestPage(List.of(), false, 0, true)));
                stubLocalNumbers(List.of(), List.of());
                service.sweepRepository(SCOPE_ID, repository(), handle);

                scriptedResponses.add(Mono.just(issuePage(List.of(), false, 0, true)));
                scriptedResponses.add(Mono.just(mergeRequestPage(List.of(), false, 0, true)));
                stubLocalNumbers(List.of(1, 2, 3), List.of());
                service.sweepRepository(SCOPE_ID, repository(), handle);
            } finally {
                logger.detachAppender(appender);
                appender.stop();
            }

            assertThat(appender.list.stream()
                            .filter(event -> event.getKeyValuePairs() != null
                                    && event.getKeyValuePairs().stream()
                                            .anyMatch(pair -> pair.key.equals("event.name")
                                                    && "integration.deletion_sweep.skipped".equals(pair.value)))
                            .map(event -> event.getLevel() + " "
                                    + event.getKeyValuePairs().stream()
                                            .filter(pair -> pair.key.equals("reason"))
                                            .findFirst()
                                            .orElseThrow()
                                            .value))
                    .containsExactly("INFO featureDisabled", "WARN emptyUpstreamWithLiveMirror");
            assertThat(meters.counter(ScmMetrics.DELETION_SWEEPS_SKIPPED, "provider", "gitlab")
                            .count())
                    .as("only the doubtful listing is a skipped sweep")
                    .isEqualTo(1);
            assertThat(appender.list)
                    .as("the skip is the one record of a disabled feature")
                    .filteredOn(event -> event.getLevel() == Level.WARN)
                    .hasSize(1);
        }

        @Test
        void shouldTombstoneNothingWhenIssuesAreDisabledUpstreamButTheMirrorHasLiveIssues() {
            // The consequential case: switching Issues off hides the project's issues from the finder. It
            // does not delete them, and switching the feature back on returns every one.
            scriptedResponses.add(Mono.just(issuePage(List.of(), false, 0, false)));
            scriptedResponses.add(Mono.just(mergeRequestPage(List.of(), false, 0, true)));
            stubLocalNumbers(List.of(1, 2, 3), List.of());

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
            assertThat(outcome.issuesTombstoned()).isZero();
            // A feature that the owner switched off is an expected state: counted, not a warning.
            assertThat(outcome.skipped()).isFalse();
            assertThat(outcome.featureOff()).isEqualTo(1);
        }

        @Test
        void shouldRefuseTheMergeRequestListingWhenMergeRequestsAreDisabledUpstream() {
            // The merge-request half has its own project-level toggle and its own finder scope. The mirror
            // is empty so the emptiness guard cannot fire — reading mergeRequestsEnabled is the only thing
            // that can mark this degraded.
            scriptedResponses.add(Mono.just(issuePage(List.of(), false, 0, true)));
            scriptedResponses.add(Mono.just(mergeRequestPage(List.of(), false, 0, false)));
            stubLocalNumbers(List.of(), List.of());

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
            assertThat(outcome.mergeRequestsTombstoned()).isZero();
            // A feature that the owner switched off is an expected state: counted, not a warning.
            assertThat(outcome.skipped()).isFalse();
            assertThat(outcome.featureOff()).isEqualTo(1);
        }

        @Test
        void shouldDeleteNothingWhenUpstreamIssuesAreEmptyButTheMirrorStillHasLiveOnes() {
            // Both flags say the features are ON, so the flag guard is deliberately inert and only the
            // emptiness guard can save these three issues. "Every issue in the project was deleted since
            // the last sync" is a far worse bet than "this listing is wrong".
            scriptedResponses.add(Mono.just(issuePage(List.of(), false, 0, true)));
            scriptedResponses.add(Mono.just(mergeRequestPage(List.of(), false, 0, true)));
            stubLocalNumbers(List.of(1, 2, 3), List.of());

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
            assertThat(outcome.issuesTombstoned()).isZero();
            assertThat(outcome.skipped()).isTrue();
        }

        @Test
        void shouldDeleteNothingWhenUpstreamMergeRequestsAreEmptyButTheMirrorStillHasLiveOnes() {
            scriptedResponses.add(Mono.just(issuePage(List.of(), false, 0, true)));
            scriptedResponses.add(Mono.just(mergeRequestPage(List.of(), false, 0, true)));
            stubLocalNumbers(List.of(), List.of(10, 11));

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
            assertThat(outcome.mergeRequestsTombstoned()).isZero();
            assertThat(outcome.skipped()).isTrue();
        }

        @Test
        void shouldStayACleanNoOpWhenUpstreamAndMirrorAreBothEmpty() {
            // The guard must not turn every genuinely empty project into a permanent warning: with nothing
            // local at risk there is nothing to protect, so this stays a non-degraded no-op.
            scriptedResponses.add(Mono.just(issuePage(List.of(), false, 0, true)));
            scriptedResponses.add(Mono.just(mergeRequestPage(List.of(), false, 0, true)));
            stubLocalNumbers(List.of(), List.of());

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
            assertThat(outcome.total()).isZero();
            assertThat(outcome.skipped()).isFalse();
        }

        @Test
        void shouldStillTombstoneAGenuinelyAbsentIssueWhenUpstreamIsNotEmpty() {
            // The guards are scoped to the empty listing and nothing else — an ordinary sweep with a
            // non-empty, feature-enabled upstream must still retire the row that upstream really lost.
            scriptedResponses.add(Mono.just(issuePage(List.of(1, 3), false, 2, true)));
            scriptedResponses.add(Mono.just(mergeRequestPage(List.of(), false, 0, true)));
            stubLocalNumbers(List.of(1, 2, 3), List.of());
            when(issueRepository.tombstoneIssuesByRepositoryIdAndNumbers(anyLong(), anyCollection(), any()))
                    .thenReturn(1);

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            ArgumentCaptor<Collection<Integer>> captor = ArgumentCaptor.captor();
            verify(issueRepository)
                    .tombstoneIssuesByRepositoryIdAndNumbers(eq(REPO_ID), captor.capture(), any(Instant.class));
            assertThat(captor.getValue()).containsExactly(2);
            assertThat(outcome.issuesTombstoned()).isEqualTo(1);
            assertThat(outcome.skipped()).isFalse();
        }
    }

    @Nested
    class HonorsCancellation {

        @Test
        void shouldDeleteNothingWhenCancelledBeforeTheListingStarts() {
            when(handle.isCancellationRequested()).thenReturn(true);
            stubLocalNumbers(List.of(1, 2, 3), List.of());

            service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
            verify(client, never()).documentName(anyString());
            // The check skipped the sweep, so the job ends as cancelled.
            verify(handle).reportCancelled();
        }

        @Test
        void shouldDeleteNothingWhenCancelledMidListing() {
            // Cancel AFTER page one of a two-page listing, so the accumulator genuinely holds a partial
            // set {1,2} — the dangerous case that a bare cancel-before test never exercises. The
            // cancellation flag is polled at: sweepRepository entry (false), the entity loop for ISSUE
            // (false), the listing's while-loop before page one (false → page one IS fetched), then the
            // while-loop before page two (true → abort with a populated accumulator). Nothing may be
            // tombstoned.
            when(handle.isCancellationRequested()).thenReturn(false, false, false, true);
            scriptedResponses.add(Mono.just(issuePage(List.of(1, 2), true, 4)));
            scriptedResponses.add(Mono.just(issuePage(List.of(3, 4), false, 4)));
            stubLocalNumbers(List.of(1, 2, 3, 4, 5), List.of());

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            // Exactly one page was fetched before the cancel — proof the accumulator was mid-listing,
            // not empty as it would be for a cancel-before-page-one.
            verify(requestSpec, times(1)).execute();
            verifyNothingTombstoned();
            assertThat(outcome.total()).isZero();
            // The listing stopped on the cancel; the entity loop after it skips its work without reporting it again.
            verify(handle).reportCancelled();
        }

        @Test
        void shouldStopSweepingRemainingProjectsWhenCancelled() {
            Repository first = repository();
            Repository second = new Repository();
            second.setId(8L);
            second.setNameWithOwner("acme/gadgets");
            GitLabAdmissionTestFixtures.permit(projectAdmission, SCOPE_ID, second, 8L);
            when(repositoryRepository.findAllByWorkspaceMonitorsOnProvider(SCOPE_ID, PROVIDER_ID))
                    .thenReturn(List.of(first, second));
            when(handle.isCancellationRequested()).thenReturn(true);

            var outcome = service.sweepScope(SCOPE_ID, handle);

            assertThat(outcome.total()).isZero();
            verifyNothingTombstoned();
            // One cancel skips both projects and is reported once.
            verify(handle).reportCancelled();
        }
    }

    @Nested
    class WritesOnlyWithAuthority {

        @Test
        void shouldKeepIssuesWhenAnotherProjectTakesThePathBetweenPages() {
            scriptedResponses.add(Mono.just(issuePage(List.of(1), true, 2)));
            var other = issuePage(List.of(2), false, 2);
            identifyProject(other, PROJECT_ID + 1);
            scriptedResponses.add(Mono.just(other));
            scriptedResponses.add(Mono.just(mergeRequestPage(List.of(), false, 0)));
            stubLocalNumbers(List.of(1, 2, 3), List.of());

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
            assertThat(outcome.skipped()).isTrue();
        }

        @Test
        void shouldKeepMergeRequestsWhenTheListingDoesNotIdentifyTheProject() {
            scriptedResponses.add(Mono.just(issuePage(List.of(), false, 0)));
            var unidentified = mergeRequestPage(List.of(1), false, 1);
            lenient().when(unidentified.field("project.id")).thenReturn(mock(ClientResponseField.class));
            scriptedResponses.add(Mono.just(unidentified));
            stubLocalNumbers(List.of(), List.of(1, 2));

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
            assertThat(outcome.skipped()).isTrue();
        }

        /** The listing of the issues proves nothing, because the token was renewed during it. */
        @Test
        void shouldSweepTheMergeRequestsWithTheTokenThatWasRenewedDuringTheIssues() {
            var repository = repository();
            var start = GitLabAdmissionTestFixtures.permit(projectAdmission, SCOPE_ID, repository, 7L);
            var issues = issuePage(List.of(1), false, 1);
            scriptedResponses.add(Mono.fromSupplier(() -> {
                GitLabAdmissionTestFixtures.renew(projectAdmission, start);
                return issues;
            }));
            scriptedResponses.add(Mono.just(mergeRequestPage(List.of(10), false, 1)));
            stubLocalNumbers(List.of(1, 2), List.of(10, 11));
            when(issueRepository.tombstonePullRequestsByRepositoryIdAndNumbers(eq(REPO_ID), eq(List.of(11)), any()))
                    .thenReturn(1);
            Logger logger = (Logger) LoggerFactory.getLogger(GitLabDeletionSweepService.class);
            ListAppender<ILoggingEvent> appender = new ListAppender<>();
            appender.start();
            logger.addAppender(appender);
            GitLabDeletionSweepService.SweepOutcome outcome;
            try {
                outcome = service.sweepRepository(SCOPE_ID, repository, handle);
            } finally {
                logger.detachAppender(appender);
                appender.stop();
            }

            assertThat(outcome.mergeRequestsTombstoned()).isEqualTo(1);
            assertThat(outcome.skipped()).isTrue();
            verify(issueRepository, never()).tombstoneIssuesByRepositoryIdAndNumbers(anyLong(), anyCollection(), any());
            assertThat(appender.list)
                    .extracting(ILoggingEvent::getFormattedMessage)
                    .filteredOn(message -> message.contains("reason="))
                    .singleElement()
                    .asString()
                    .contains("reason=tokenRenewed", "entity=issues");
        }

        @Test
        void shouldTombstoneNothingWhenTheRepositoryStoppedBeingThisScopesDuringTheListing() {
            // A complete listing that proves #2 gone, but by the time it ends the monitor, the connection or
            // the group link it was started under has changed.
            scriptedResponses.add(Mono.just(issuePage(List.of(1, 3), false, 2)));
            scriptedResponses.add(Mono.just(mergeRequestPage(List.of(), false, 0)));
            stubLocalNumbers(List.of(1, 2, 3), List.of());
            when(organizationLinkService.mayWriteRepository(eq(SCOPE_ID), any()))
                    .thenReturn(false);

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
            assertThat(outcome.skipped()).isTrue();
            InOrder listingThenCheck = inOrder(requestSpec, organizationLinkService);
            listingThenCheck.verify(requestSpec).execute();
            listingThenCheck.verify(organizationLinkService).mayWriteRepository(eq(SCOPE_ID), any());
        }

        @Test
        void shouldSweepNothingWithoutAnActiveConnection() {
            when(repositorySources.providerId(SCOPE_ID, IntegrationKind.GITLAB.path()))
                    .thenReturn(Optional.empty());

            var outcome = service.sweepScope(SCOPE_ID, handle);

            assertThat(outcome.total()).isZero();
            verifyNoInteractions(repositoryRepository, graphQlClientProvider);
        }
    }

    @Nested
    class SweepScope {

        @Test
        void shouldReportSweepPhaseProgressPerProject() {
            Repository project = repository();
            when(repositoryRepository.findAllByWorkspaceMonitorsOnProvider(SCOPE_ID, PROVIDER_ID))
                    .thenReturn(List.of(project));
            scriptEmptyUpstream();
            stubLocalNumbers(List.of(), List.of());

            service.sweepScope(SCOPE_ID, handle);

            verify(handle, atLeastOnce())
                    .progress(any(), any(), argThat(progress -> progress.phase() == SyncPhase.SWEEP));
        }

        @Test
        void shouldRunWithoutAHandleOutsideARecordedJob() {
            Repository project = repository();
            when(repositoryRepository.findAllByWorkspaceMonitorsOnProvider(SCOPE_ID, PROVIDER_ID))
                    .thenReturn(List.of(project));
            scriptEmptyUpstream();
            stubLocalNumbers(List.of(), List.of());

            var outcome = service.sweepScope(SCOPE_ID, null);

            assertThat(outcome.total()).isZero();
        }

        @Test
        void shouldSweepNothingWhenScopeMonitorsNoProjects() {
            when(repositoryRepository.findAllByWorkspaceMonitorsOnProvider(SCOPE_ID, PROVIDER_ID))
                    .thenReturn(List.of());

            var outcome = service.sweepScope(SCOPE_ID, handle);

            assertThat(outcome.total()).isZero();
            assertThat(outcome.skipped()).isFalse();
        }
    }

    @Test
    void shouldCountProjectsWithASwitchedOffFeatureInTheSummaryWithoutCallingThemUnverified() {
        assertThat(GitLabDeletionSweepService.sweepSummary(
                        new GitLabDeletionSweepService.SweepOutcome(0, 0, 0, false, 2)))
                .isEqualTo("Checked for deleted items: none found. Skipped 2 projects with issues or merge requests"
                        + " switched off");
        assertThat(GitLabDeletionSweepService.sweepSummary(
                        new GitLabDeletionSweepService.SweepOutcome(0, 0, 0, true, 1)))
                .isEqualTo("Checked for deleted items: some projects could not be verified. Skipped 1 project with"
                        + " issues or merge requests switched off");
    }
}
