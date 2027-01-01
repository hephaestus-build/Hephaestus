package de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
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
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncExecutionHandle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncPhase;
import de.tum.cit.aet.hephaestus.context.entities.items.conformance.ListingContract;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.metrics.ScmMetrics;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Data;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Failed;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Failure;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Wait;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing.GitHubRepositoryPagesFixture;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.DeletedIssuesFixture;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubDeletedIssues;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.StoredItem;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.PassThroughTransactionTemplate;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.slf4j.LoggerFactory;

/**
 * The centre of gravity here is {@link FailsClosed}. A phantom row is a visible, self-correcting
 * annoyance; a wrongly-deleted issue is invisible and takes its feedback with it. So the tests that
 * matter most are the ones asserting that the sweep deletes <em>nothing</em> when it cannot prove it
 * saw the whole upstream set — one per way a listing can come up short.
 */
class GitHubDeletionSweepServiceTest extends BaseUnitTest implements ListingContract {

    private static final Long SCOPE_ID = 100L;
    private static final Long REPO_ID = 7L;
    private static final Long PROVIDER_ID = 77L;
    private static final Long NATIVE_ID = 4242L;
    private static final String NAME_WITH_OWNER = "acme/widgets";

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();

    @Mock
    private IssueRepository issueRepository;

    @Mock
    private PullRequestRepository pullRequestRepository;

    @Mock
    private GitHubDeletedIssues deletedIssues;

    @Mock
    private RepositoryRepository repositoryRepository;

    @Mock
    private SyncExecutionHandle handle;

    @Mock
    private SyncTargetProvider syncTargets;

    private GitHubDeletionSweepService service;

    /** The answers of GitHub in order, so a multi-page listing can be scripted. */
    private final Deque<Supplier<GitHubContent.Answer>> scriptedResponses = new ArrayDeque<>();

    /** The documents asked for, one for each request. */
    private final List<String> asked = new ArrayList<>();

    @BeforeEach
    void setUp() {
        // The handle's checkpoint is the code under test, over the stubbed request flag.
        lenient().doCallRealMethod().when(handle).stopsHere();
        // Default: GitHub names no missing issue as deleted, so it only gets a mark.
        lenient().when(deletedIssues.erase(any(), any(), any(), any())).thenReturn(DeletedIssuesFixture.found(true));
        service = service();
    }

    private GitHubDeletionSweepService service() {
        return new GitHubDeletionSweepService(
                issueRepository,
                pullRequestRepository,
                deletedIssues,
                repositoryRepository,
                syncTargets,
                SourceWritesFixture.over(new PassThroughTransactionTemplate()),
                GitHubRepositoryPagesFixture.reads((source, document, arguments, waiter) -> {
                    asked.add(document);
                    return Objects.requireNonNull(scriptedResponses.poll()).get();
                }),
                meters);
    }

    private static Repository repository() {
        Repository repository = new Repository();
        repository.setId(REPO_ID);
        repository.setServerId(PROVIDER_ID);
        repository.setNativeId(NATIVE_ID);
        repository.setNameWithOwner(NAME_WITH_OWNER);
        return repository;
    }

    private static Data issuePage(List<Integer> numbers, boolean hasNextPage, int totalCount) {
        return page("issues", numbers, hasNextPage ? "cursor" : null, hasNextPage, totalCount);
    }

    private static Data pullRequestPage(List<Integer> numbers, boolean hasNextPage, int totalCount) {
        return page("pullRequests", numbers, hasNextPage ? "cursor" : null, hasNextPage, totalCount);
    }

    private static Data page(
            String field, List<Integer> numbers, @Nullable String cursor, boolean hasNextPage, int totalCount) {
        String nodes = numbers.stream()
                .map(number -> "{\"number\":%d}".formatted(number))
                .collect(Collectors.joining(","));
        return new Data(
                """
                {"repository":{"databaseId":%d,"%s":{"nodes":[%s],"totalCount":%d,"pageInfo":{"hasNextPage":%b,"endCursor":%s}}}}
                """.formatted(
                                NATIVE_ID,
                                field,
                                nodes,
                                totalCount,
                                hasNextPage,
                                cursor == null ? "null" : "\"" + cursor + "\""),
                List.of());
    }

    private static Data answeredBy(Data page, @Nullable Long databaseId) {
        return new Data(page.text().replace("\"databaseId\":" + NATIVE_ID, "\"databaseId\":" + databaseId), List.of());
    }

    /** Without this flag the answer does not say if the feature is on, and the sweep takes that as no evidence. */
    private static Data issuePage(List<Integer> numbers, boolean hasNextPage, int totalCount, boolean issuesEnabled) {
        String text = issuePage(numbers, hasNextPage, totalCount).text();
        return new Data(
                text.replace("{\"repository\":{", "{\"repository\":{\"hasIssuesEnabled\":" + issuesEnabled + ","),
                List.of());
    }

    /** Both entity classes report an empty, provably-complete upstream — the inert default. */
    private void scriptEmptyUpstream() {
        scriptedResponses.add(() -> issuePage(List.of(), false, 0));
        scriptedResponses.add(() -> pullRequestPage(List.of(), false, 0));
    }

    private void stubLocalNumbers(List<Integer> issues, List<Integer> pullRequests) {
        lenient().when(issueRepository.findStoredIssues(REPO_ID)).thenReturn(visible(issues));
        lenient().when(pullRequestRepository.findStoredPullRequests(REPO_ID)).thenReturn(visible(pullRequests));
    }

    private static List<StoredItem> visible(List<Integer> numbers) {
        return numbers.stream().map(number -> new StoredItem(number, null)).toList();
    }

    private static List<StoredItem> hidden(int... numbers) {
        return IntStream.of(numbers)
                .mapToObj(number -> new StoredItem(number, Instant.EPOCH))
                .toList();
    }

    /**
     * Asserts the sweep wrote no tombstone at all. The write is type-discriminated — issues and pull
     * requests are tombstoned through separate repository methods — so "deleted nothing" means neither
     * was called.
     */
    private void verifyNothingTombstoned() {
        verify(issueRepository, never()).tombstoneIssuesByRepositoryIdAndNumbers(anyLong(), anyCollection(), any());
        verify(pullRequestRepository, never())
                .tombstonePullRequestsByRepositoryIdAndNumbers(anyLong(), anyCollection(), any());
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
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
        GitHubContent.Answer second = switch (answer) {
            case COMPLETE -> issuePage(List.of(3), false, 2);
            case INCOMPLETE -> issuePage(List.of(), false, 2);
            case SLOW -> new Failed(Failure.RETRYABLE);
            case LIMITED -> new Failed(new Wait(Instant.now().plus(Duration.ofMinutes(30))));
        };
        scriptedResponses.add(() -> issuePage(List.of(1), true, 2));
        scriptedResponses.add(() -> second);
        scriptedResponses.add(() -> pullRequestPage(List.of(), false, 0));
        service.sweepRepository(SCOPE_ID, repository(), handle);
        return removed;
    }

    /** The sweep hid these items before, and nobody edits them, so no other sync stores them again. */
    @Nested
    class ShowsWhatUpstreamListsAgain {

        private void stubHidden() {
            lenient().when(issueRepository.findStoredIssues(REPO_ID)).thenReturn(hidden(2, 9));
            lenient()
                    .when(pullRequestRepository.findStoredPullRequests(REPO_ID))
                    .thenReturn(hidden(3, 9));
        }

        @Test
        void shouldShowTheHiddenItemsWhoseNumbersACompleteListNames() {
            scriptedResponses.add(() -> issuePage(List.of(2), false, 1));
            scriptedResponses.add(() -> pullRequestPage(List.of(3), false, 1));
            stubHidden();

            service.sweepRepository(SCOPE_ID, repository(), handle);

            verify(issueRepository).showIssues(eq(REPO_ID), eq(List.of(2)), any(Instant.class));
            verify(pullRequestRepository).showPullRequests(eq(REPO_ID), eq(List.of(3)), any(Instant.class));
        }

        @Test
        void shouldShowOnlyWhatWasHiddenBeforeTheListBegan() {
            AtomicReference<Instant> asked = new AtomicReference<>();
            scriptedResponses.add(() -> {
                asked.set(Instant.now());
                return issuePage(List.of(2), false, 1);
            });
            scriptedResponses.add(() -> pullRequestPage(List.of(3), false, 1));
            stubHidden();

            service.sweepRepository(SCOPE_ID, repository(), handle);

            ArgumentCaptor<Instant> before = ArgumentCaptor.captor();
            verify(issueRepository).showIssues(eq(REPO_ID), eq(List.of(2)), before.capture());
            assertThat(before.getValue()).isBeforeOrEqualTo(asked.get());
        }

        @Test
        void shouldShowNothingWhenTheListIsIncomplete() {
            scriptedResponses.add(() -> issuePage(List.of(2), false, 2));
            scriptedResponses.add(() -> pullRequestPage(List.of(), false, 0));
            stubHidden();

            service.sweepRepository(SCOPE_ID, repository(), handle);

            verify(issueRepository, never()).showIssues(anyLong(), anyCollection(), any());
            verify(pullRequestRepository, never()).showPullRequests(anyLong(), anyCollection(), any());
        }
    }

    @Nested
    class ErasesWhatGitHubCallsDeleted {

        @Test
        void shouldMarkOnlyTheMissingIssuesThatWereNotErased() {
            scriptedResponses.add(() -> issuePage(List.of(1), false, 1));
            scriptedResponses.add(() -> pullRequestPage(List.of(), false, 0));
            stubLocalNumbers(List.of(1, 2, 3), List.of());
            when(deletedIssues.erase(any(), any(), eq(Set.of(1)), any()))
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
            when(deletedIssues.erase(any(), any(), eq(Set.of()), any()))
                    .thenReturn(DeletedIssuesFixture.found(true, 2));

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
            assertThat(outcome.issuesTombstoned()).isEqualTo(1);
            assertThat(outcome.skipped()).isFalse();
        }

        @Test
        void shouldAskForNoIssueWhenTheListIsShort() {
            scriptedResponses.add(() -> issuePage(List.of(1), false, 900));
            scriptedResponses.add(() -> pullRequestPage(List.of(), false, 0));
            stubLocalNumbers(List.of(1, 2), List.of());

            service.sweepRepository(SCOPE_ID, repository(), handle);

            verify(deletedIssues, never()).erase(any(), any(), any(), any());
        }

        @Test
        void shouldReportASkippedPartWhenGitHubDidNotAnswer() {
            scriptedResponses.add(() -> issuePage(List.of(1), false, 1));
            scriptedResponses.add(() -> pullRequestPage(List.of(), false, 0));
            stubLocalNumbers(List.of(1, 2), List.of());
            when(deletedIssues.erase(any(), any(), any(), any())).thenReturn(DeletedIssuesFixture.found(false));

            assertThat(service.sweepRepository(SCOPE_ID, repository(), handle).skipped())
                    .isTrue();
        }
    }

    @Nested
    class RemovesWhatUpstreamNoLongerHas {

        @Test
        void shouldTombstoneIssuePresentLocallyButAbsentUpstream() {
            // Upstream has #1 and #3; the mirror also thinks it has #2, which was deleted upstream and
            // — absent a redelivered webhook — would otherwise live forever.
            scriptedResponses.add(() -> issuePage(List.of(1, 3), false, 2));
            scriptedResponses.add(() -> pullRequestPage(List.of(), false, 0));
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
        void shouldTombstonePullRequestPresentLocallyButAbsentUpstream() {
            // GitHub emits no pull_request.deleted event at all, so this sweep is the only thing that
            // will ever notice a vanished pull request.
            scriptedResponses.add(() -> issuePage(List.of(), false, 0));
            scriptedResponses.add(() -> pullRequestPage(List.of(10), false, 1));
            stubLocalNumbers(List.of(), List.of(10, 11));
            when(pullRequestRepository.tombstonePullRequestsByRepositoryIdAndNumbers(anyLong(), anyCollection(), any()))
                    .thenReturn(1);

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            ArgumentCaptor<Collection<Integer>> captor = ArgumentCaptor.captor();
            verify(pullRequestRepository)
                    .tombstonePullRequestsByRepositoryIdAndNumbers(eq(REPO_ID), captor.capture(), any(Instant.class));
            assertThat(captor.getValue()).containsExactly(11);
            assertThat(outcome.pullRequestsTombstoned()).isEqualTo(1);
        }

        @Test
        void shouldTombstoneNothingWhenMirrorAgreesWithUpstream() {
            scriptedResponses.add(() -> issuePage(List.of(1, 2), false, 2));
            scriptedResponses.add(() -> pullRequestPage(List.of(), false, 0));
            stubLocalNumbers(List.of(1, 2), List.of());

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
            assertThat(outcome.total()).isZero();
            assertThat(outcome.skipped()).isFalse();
        }

        @Test
        void shouldAssembleTheUpstreamSetAcrossPagesBeforeDiffing() {
            // Pagination is where a naive sweep goes wrong: page one alone says #3 does not exist.
            scriptedResponses.add(() -> issuePage(List.of(1, 2), true, 3));
            scriptedResponses.add(() -> issuePage(List.of(3), false, 3));
            scriptedResponses.add(() -> pullRequestPage(List.of(), false, 0));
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
            // The mirror starts at {1, 3}. Issue #4 is opened upstream after the listing began, so it
            // is not in the (complete, correct) upstream page — and its webhook lands locally before
            // the diff runs. Diffing a post-listing read of the mirror would make #4 look deleted and
            // tombstone a brand-new issue; it would then stay invisible until the next daily sync
            // resurrected it.
            List<Integer> mirror = new ArrayList<>(List.of(1, 3));
            lenient().when(issueRepository.findStoredIssues(REPO_ID)).thenAnswer(invocation -> visible(mirror));
            lenient()
                    .when(pullRequestRepository.findStoredPullRequests(REPO_ID))
                    .thenReturn(List.of());
            scriptedResponses.add(() -> {
                mirror.add(4); // the webhook insert, landing mid-listing
                return issuePage(List.of(1, 3), false, 2);
            });
            scriptedResponses.add(() -> pullRequestPage(List.of(), false, 0));

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
            assertThat(outcome.issuesTombstoned()).isZero();
            assertThat(outcome.skipped()).isFalse();
        }

        @Test
        void shouldStillTombstoneItemsThatPredatedTheListing() {
            // The guard must not become a blanket amnesty: #2 was already in the mirror before the
            // listing started and upstream does not have it, so it is a genuine deletion.
            List<Integer> mirror = new ArrayList<>(List.of(1, 2, 3));
            lenient().when(issueRepository.findStoredIssues(REPO_ID)).thenAnswer(invocation -> visible(mirror));
            lenient()
                    .when(pullRequestRepository.findStoredPullRequests(REPO_ID))
                    .thenReturn(List.of());
            scriptedResponses.add(() -> {
                mirror.add(4);
                return issuePage(List.of(1, 3), false, 2);
            });
            scriptedResponses.add(() -> pullRequestPage(List.of(), false, 0));
            when(issueRepository.tombstoneIssuesByRepositoryIdAndNumbers(anyLong(), anyCollection(), any()))
                    .thenReturn(1);

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            ArgumentCaptor<Collection<Integer>> captor = ArgumentCaptor.captor();
            verify(issueRepository)
                    .tombstoneIssuesByRepositoryIdAndNumbers(eq(REPO_ID), captor.capture(), any(Instant.class));
            // #2 only — never the concurrently-created #4.
            assertThat(captor.getValue()).containsExactly(2);
            assertThat(outcome.issuesTombstoned()).isEqualTo(1);
        }
    }

    /**
     * The guarantee: an upstream listing that is short for ANY reason authorizes NO deletion. Each
     * test below is one way the listing can come up short, and every one must end in zero deletes.
     */
    @Nested
    class FailsClosed {

        @Test
        void shouldDeleteNothingWhenPaginationAbortsMidListing() {
            // Page one arrives and says there is more; page two never does. The accumulator holds a
            // real-looking {1,2} — acting on it would tombstone every issue from #3 up.
            scriptedResponses.add(() -> issuePage(List.of(1, 2), true, 4000));
            scriptedResponses.add(() -> new Failed(Failure.UNAVAILABLE));
            scriptedResponses.add(() -> pullRequestPage(List.of(), false, 0));
            stubLocalNumbers(List.of(1, 2, 3, 4), List.of());

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
            assertThat(outcome.issuesTombstoned()).isZero();
            assertThat(outcome.skipped()).isTrue();
        }

        @Test
        void shouldDeleteNothingWhenUpstreamTotalCountDisagreesWithWhatWasReceived() {
            // The single most dangerous shape: pagination claims it finished (hasNextPage=false) but
            // handed over fewer nodes than the server's own totalCount. Indistinguishable from a small
            // repository except for this cross-check.
            scriptedResponses.add(() -> issuePage(List.of(1), false, 900));
            scriptedResponses.add(() -> pullRequestPage(List.of(), false, 0));
            stubLocalNumbers(List.of(1, 2, 3), List.of());

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
            assertThat(outcome.skipped()).isTrue();
        }

        @Test
        void shouldDeleteNothingWhenTheResponseCarriesGraphQlErrors() {
            scriptedResponses.add(() -> new Failed(Failure.CLIENT_ERROR));
            scriptedResponses.add(() -> pullRequestPage(List.of(), false, 0));
            stubLocalNumbers(List.of(1, 2, 3), List.of());

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
            assertThat(outcome.skipped()).isTrue();
        }

        @Test
        void shouldDeleteNothingWhenRateLimitedAndTheCoordinatorRefusesToRetry() {
            scriptedResponses.add(() -> new Failed(new Wait(Instant.now().plus(Duration.ofMinutes(30)))));
            scriptedResponses.add(() -> pullRequestPage(List.of(), false, 0));
            stubLocalNumbers(List.of(1, 2, 3), List.of());

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
            assertThat(outcome.skipped()).isTrue();
        }

        @Test
        void shouldDeleteNothingWhenUpstreamClaimsMorePagesButHandsBackNoCursor() {
            // hasNextPage=true with a null endCursor: there is more and we have no way to ask for it.
            // The page itself is perfectly valid, so only the cursor check catches this.
            scriptedResponses.add(() -> page("issues", List.of(1), null, true, 50));
            scriptedResponses.add(() -> pullRequestPage(List.of(), false, 0));
            stubLocalNumbers(List.of(1, 2, 3), List.of());

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
            assertThat(outcome.skipped()).isTrue();
        }

        @Test
        void shouldStillSweepPullRequestsWhenOnlyTheIssueListingIsIncomplete() {
            // The two connections fail independently. One being unverifiable must not indefinitely
            // suppress the other, or a single flaky listing freezes drift repair for the repository.
            scriptedResponses.add(() -> issuePage(List.of(1), false, 900));
            scriptedResponses.add(() -> pullRequestPage(List.of(10), false, 1));
            stubLocalNumbers(List.of(1, 2), List.of(10, 11));
            when(pullRequestRepository.tombstonePullRequestsByRepositoryIdAndNumbers(anyLong(), anyCollection(), any()))
                    .thenReturn(1);

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            assertThat(outcome.issuesTombstoned()).isZero();
            assertThat(outcome.pullRequestsTombstoned()).isEqualTo(1);
            assertThat(outcome.skipped()).isTrue();
            verify(issueRepository, never()).tombstoneIssuesByRepositoryIdAndNumbers(anyLong(), anyCollection(), any());
            verify(pullRequestRepository, times(1))
                    .tombstonePullRequestsByRepositoryIdAndNumbers(anyLong(), anyCollection(), any());
        }

        @Test
        void shouldDeleteNothingWhenTheRepositoryNameCannotBeParsed() {
            Repository malformed = new Repository();
            malformed.setId(REPO_ID);
            malformed.setNameWithOwner("not-a-valid-name");

            var outcome = service.sweepRepository(SCOPE_ID, malformed, handle);

            verifyNothingTombstoned();
            assertThat(outcome.total()).isZero();
        }
    }

    /**
     * The blind spot the completeness proof cannot cover. Every check in {@link FailsClosed} is a check
     * about pagination, and pagination is trivially complete for a listing that returned nothing:
     * {@code totalCount: 0} reconciles with zero received nodes perfectly. These tests pin the two guards
     * that stop that degenerate agreement from authorizing the deletion of an entire repository.
     */
    @Nested
    class RefusesUnprovableEmptiness {

        @Test
        void shouldRefuseTheIssueListingWhenIssuesAreDisabledUpstream() {
            // The isolating case for the flag guard: the mirror is empty, so the emptiness guard cannot
            // fire and the ONLY thing that can mark this degraded is reading hasIssuesEnabled. Without the
            // flag, a repository with Issues switched off reads as a clean, complete, empty no-op.
            scriptedResponses.add(() -> issuePage(List.of(), false, 0, false));
            scriptedResponses.add(() -> pullRequestPage(List.of(), false, 0));
            stubLocalNumbers(List.of(), List.of());

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
            // A feature that the owner switched off is an expected state: counted, not a warning.
            assertThat(outcome.skipped()).isFalse();
            assertThat(outcome.featureOff()).isEqualTo(1);
        }

        @Test
        void shouldLogADisabledFeatureAsAnExpectedSkipAndADoubtfulListingAsAWarning() {
            Logger logger = (Logger) LoggerFactory.getLogger(GitHubDeletionSweepService.class);
            ListAppender<ILoggingEvent> appender = new ListAppender<>();
            appender.start();
            logger.addAppender(appender);
            try {
                scriptedResponses.add(() -> issuePage(List.of(), false, 0, false));
                scriptedResponses.add(() -> pullRequestPage(List.of(), false, 0));
                stubLocalNumbers(List.of(), List.of());
                service.sweepRepository(SCOPE_ID, repository(), handle);

                scriptedResponses.add(() -> issuePage(List.of(), false, 0, true));
                scriptedResponses.add(() -> pullRequestPage(List.of(), false, 0));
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
            assertThat(meters.counter(ScmMetrics.DELETION_SWEEPS_SKIPPED, "provider", "github")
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
            // The consequential case: switching Issues off hides them. It does not delete them, and
            // switching the feature back on returns every one.
            scriptedResponses.add(() -> issuePage(List.of(), false, 0, false));
            scriptedResponses.add(() -> pullRequestPage(List.of(), false, 0));
            stubLocalNumbers(List.of(1, 2, 3), List.of());

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
            assertThat(outcome.issuesTombstoned()).isZero();
            // A feature that the owner switched off is an expected state: counted, not a warning.
            assertThat(outcome.skipped()).isFalse();
            assertThat(outcome.featureOff()).isEqualTo(1);
        }

        @Test
        void shouldDeleteNothingWhenUpstreamIssuesAreEmptyButTheMirrorStillHasLiveOnes() {
            // The flag says Issues are ON, so the flag guard is deliberately inert and only the emptiness
            // guard can save these three issues. "Every issue in the repository was deleted since the last
            // sync" is a far worse bet than "this listing is wrong".
            scriptedResponses.add(() -> issuePage(List.of(), false, 0, true));
            scriptedResponses.add(() -> pullRequestPage(List.of(), false, 0));
            stubLocalNumbers(List.of(1, 2, 3), List.of());

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
            assertThat(outcome.issuesTombstoned()).isZero();
            assertThat(outcome.skipped()).isTrue();
        }

        @Test
        void shouldDeleteNothingWhenUpstreamPullRequestsAreEmptyButTheMirrorStillHasLiveOnes() {
            // Pull requests have no toggle to interrogate, so the emptiness guard is the only cover this
            // entity class gets — and it is the class GitHub emits no deletion event for at all.
            scriptedResponses.add(() -> issuePage(List.of(), false, 0, true));
            scriptedResponses.add(() -> pullRequestPage(List.of(), false, 0));
            stubLocalNumbers(List.of(), List.of(10, 11));

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
            assertThat(outcome.pullRequestsTombstoned()).isZero();
            assertThat(outcome.skipped()).isTrue();
        }

        @Test
        void shouldStayACleanNoOpWhenUpstreamAndMirrorAreBothEmpty() {
            // The guard must not turn every genuinely empty repository into a permanent warning: with
            // nothing local at risk there is nothing to protect, so this stays a non-degraded no-op.
            scriptedResponses.add(() -> issuePage(List.of(), false, 0, true));
            scriptedResponses.add(() -> pullRequestPage(List.of(), false, 0));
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
            scriptedResponses.add(() -> issuePage(List.of(1, 3), false, 2, true));
            scriptedResponses.add(() -> pullRequestPage(List.of(), false, 0));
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
            assertThat(asked).isEmpty();
        }

        @Test
        void shouldDeleteNothingWhenCancelledMidListing() {
            // The flag is polled at the entry, before the issues and after each page. The cancel comes after page one
            // of two, so the set {1,2} is a part of the list, and acting on it would hide the rest.
            when(handle.isCancellationRequested()).thenReturn(false, false, true);
            scriptedResponses.add(() -> issuePage(List.of(1, 2), true, 4));
            scriptedResponses.add(() -> issuePage(List.of(3, 4), false, 4));
            stubLocalNumbers(List.of(1, 2, 3, 4, 5), List.of());

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            // Exactly one page was fetched before the cancel — proof the accumulator was mid-listing,
            // not empty as it would be for a cancel-before-page-one.
            assertThat(asked).hasSize(1);
            verifyNothingTombstoned();
            assertThat(outcome.total()).isZero();
        }

        @Test
        void shouldStopSweepingRemainingRepositoriesWhenCancelled() {
            Repository first = repository();
            Repository second = new Repository();
            second.setId(8L);
            second.setNativeId(NATIVE_ID + 1);
            second.setNameWithOwner("acme/gadgets");
            when(repositoryRepository.findMonitoredOnConnection(SCOPE_ID, 1L)).thenReturn(List.of(first, second));
            stubSynced(NATIVE_ID, NATIVE_ID + 1);
            when(handle.isCancellationRequested()).thenReturn(true);

            var outcome = service.sweepScope(SCOPE_ID, handle);

            assertThat(outcome.total()).isZero();
            verifyNothingTombstoned();
        }
    }

    /** The query asks by name, and a name can pass to another repository. */
    @Nested
    class ComparesOnlyTheMirroredRepository {

        @Test
        void shouldDeleteNothingWhenTheNameBelongsToAnotherRepository() {
            scriptedResponses.add(() -> answeredBy(issuePage(List.of(1), false, 1), 9999L));
            scriptedResponses.add(() -> answeredBy(pullRequestPage(List.of(2), false, 1), 9999L));
            stubLocalNumbers(List.of(1, 40), List.of(2, 41));

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
            assertThat(outcome.skipped()).isTrue();
        }

        @Test
        void shouldDeleteNothingWhenTheNamePassesOnBetweenTwoPages() {
            scriptedResponses.add(() -> issuePage(List.of(1), true, 2));
            scriptedResponses.add(() -> answeredBy(issuePage(List.of(2), false, 2), 9999L));
            scriptedResponses.add(() -> pullRequestPage(List.of(), false, 0));
            stubLocalNumbers(List.of(1, 2, 40), List.of());

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
            assertThat(outcome.skipped()).isTrue();
        }

        @Test
        void shouldDeleteNothingWhenTheAnswerDoesNotSayWhichRepositoryItIs() {
            scriptedResponses.add(() -> answeredBy(issuePage(List.of(1), false, 1), null));
            scriptedResponses.add(() -> pullRequestPage(List.of(), false, 0));
            stubLocalNumbers(List.of(1, 40), List.of());

            var outcome = service.sweepRepository(SCOPE_ID, repository(), handle);

            verifyNothingTombstoned();
            assertThat(outcome.skipped()).isTrue();
        }

        @Test
        void shouldNotReadARepositoryThatGitHubNoLongerFinds() {
            var target = mock(SyncTargetProvider.SyncTarget.class);
            when(target.id()).thenReturn(5L);
            when(target.nativeId()).thenReturn(NATIVE_ID);
            when(syncTargets.getSyncTargetsForScope(SCOPE_ID, IntegrationKind.GITHUB))
                    .thenReturn(List.of(target));
            when(syncTargets.isRepositoryUnavailable(SCOPE_ID, 5L)).thenReturn(true);
            when(repositoryRepository.findMonitoredOnConnection(SCOPE_ID, 1L)).thenReturn(List.of(repository()));

            var outcome = service.sweepScope(SCOPE_ID, handle);

            assertThat(asked).isEmpty();
            verifyNothingTombstoned();
            assertThat(outcome.skipped()).isTrue();
        }
    }

    @Nested
    class SweepScope {

        @Test
        void shouldReportSweepPhaseProgressPerRepository() {
            when(repositoryRepository.findMonitoredOnConnection(SCOPE_ID, 1L)).thenReturn(List.of(repository()));
            stubSynced(NATIVE_ID);
            scriptEmptyUpstream();
            stubLocalNumbers(List.of(), List.of());

            service.sweepScope(SCOPE_ID, handle);

            verify(handle, atLeastOnce())
                    .progress(any(), any(), argThat(progress -> progress.phase() == SyncPhase.SWEEP));
        }

        @Test
        void shouldRunWithoutAHandleOutsideARecordedJob() {
            when(repositoryRepository.findMonitoredOnConnection(SCOPE_ID, 1L)).thenReturn(List.of(repository()));
            stubSynced(NATIVE_ID);
            scriptEmptyUpstream();
            stubLocalNumbers(List.of(), List.of());

            var outcome = service.sweepScope(SCOPE_ID, null);

            assertThat(outcome.total()).isZero();
        }

        @Test
        void shouldNotReadAMonitoredRepositoryThatTheSyncLeavesOut() {
            when(repositoryRepository.findMonitoredOnConnection(SCOPE_ID, 1L)).thenReturn(List.of(repository()));
            stubSynced(NATIVE_ID + 1);

            var outcome = service.sweepScope(SCOPE_ID, handle);

            assertThat(asked).isEmpty();
            verifyNothingTombstoned();
            assertThat(outcome.skipped()).isFalse();
        }

        @Test
        void shouldSweepNothingWhenScopeMonitorsNoRepositories() {
            when(repositoryRepository.findMonitoredOnConnection(SCOPE_ID, 1L)).thenReturn(List.of());

            var outcome = service.sweepScope(SCOPE_ID, handle);

            assertThat(outcome.total()).isZero();
            assertThat(outcome.skipped()).isFalse();
        }
    }

    private void stubSynced(long... nativeIds) {
        List<SyncTargetProvider.SyncTarget> targets = LongStream.of(nativeIds)
                .mapToObj(nativeId -> {
                    var target = mock(SyncTargetProvider.SyncTarget.class);
                    when(target.nativeId()).thenReturn(nativeId);
                    return target;
                })
                .toList();
        when(syncTargets.getSyncTargetsForScope(SCOPE_ID, IntegrationKind.GITHUB))
                .thenReturn(targets);
    }

    @Test
    void shouldCountRepositoriesWithASwitchedOffFeatureInTheSummaryWithoutCallingThemUnverified() {
        assertThat(GitHubDeletionSweepService.sweepSummary(new GitHubDeletionSweepService.SweepOutcome(0, 0, false, 2)))
                .isEqualTo("Checked for deleted items: none found. Skipped 2 repositories with issues or pull requests"
                        + " switched off");
        assertThat(GitHubDeletionSweepService.sweepSummary(new GitHubDeletionSweepService.SweepOutcome(1, 0, false, 1)))
                .isEqualTo("Retired 1 item deleted upstream. Skipped 1 repository with issues or pull requests switched"
                        + " off");
        assertThat(GitHubDeletionSweepService.sweepSummary(new GitHubDeletionSweepService.SweepOutcome(0, 0, false, 0)))
                .isEqualTo("Checked for deleted items: none found");
    }
}
