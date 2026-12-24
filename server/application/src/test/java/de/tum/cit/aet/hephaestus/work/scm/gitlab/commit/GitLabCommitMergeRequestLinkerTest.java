package de.tum.cit.aet.hephaestus.work.scm.gitlab.commit;

import static de.tum.cit.aet.hephaestus.work.scm.GraphQlResponseStubValidator.Vendor.GITLAB;
import static de.tum.cit.aet.hephaestus.work.scm.GraphQlResponseStubValidator.assertVendorCouldReturn;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.inbox.RejectedInboxWrite;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.PassThroughTransactionTemplate;
import de.tum.cit.aet.hephaestus.work.itemevent.ItemEventLedgerProperties;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitContributorRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlResponseHandler;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlResponseHandler.HandleResult;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabSyncException;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.graphql.GitLabPageInfo;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabAdmissionTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.spi.SyncResult;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.graphql.GraphQlRequest;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.ClientResponseField;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.GraphQlTransportException;
import org.springframework.graphql.client.HttpGraphQlClient;
import reactor.core.publisher.Mono;

@Tag("unit")
class GitLabCommitMergeRequestLinkerTest extends BaseUnitTest {

    private final GitLabProjectAdmission projectAdmission = mock(GitLabProjectAdmission.class);

    private static final Long SCOPE_ID = 7L;
    private static final Long REPO_ID = 42L;
    private static final String PROJECT_PATH = "org/proj";
    private static final OffsetDateTime UPDATED_AFTER = OffsetDateTime.of(2026, 4, 1, 0, 0, 0, 0, ZoneOffset.UTC);

    @Mock
    private CommitRepository commitRepository;

    @Mock
    private CommitContributorRepository commitContributorRepository;

    @Mock
    private UserRepository userRepository;

    @Mock
    private GitLabUserService userService;

    @Mock
    private ErasedScmPeople erased;

    @Mock
    private GitLabGraphQlClientProvider graphQlClientProvider;

    @Mock
    private GitLabGraphQlResponseHandler responseHandler;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    private final GitLabSyncProperties gitLabProperties = new GitLabSyncProperties(
            Duration.ofSeconds(30), Duration.ofSeconds(60), Duration.ofMillis(1)); // fast throttle for tests

    private GitLabCommitMergeRequestLinker linker;
    private Repository repository;

    @BeforeEach
    void setUp() {
        lenient()
                .when(responseHandler.handle(any(), anyString(), any()))
                .thenReturn(new HandleResult(HandleResult.Action.CONTINUE, null));
        lenient().when(graphQlClientProvider.getRateLimitRemaining(anyLong())).thenReturn(100);

        linker = new GitLabCommitMergeRequestLinker(
                commitRepository,
                commitContributorRepository,
                userRepository,
                userService,
                erased,
                graphQlClientProvider,
                responseHandler,
                gitLabProperties,
                eventPublisher,
                mock(),
                new PassThroughTransactionTemplate(),
                new ItemEventLedgerProperties(
                        Duration.ofHours(1),
                        Duration.ofDays(9),
                        1,
                        Duration.ofDays(30),
                        Duration.ZERO,
                        Duration.ofMinutes(10),
                        Duration.ZERO,
                        Duration.ofMinutes(60)),
                Clock.fixed(Instant.EPOCH, ZoneOffset.UTC),
                projectAdmission);

        repository = new Repository();
        repository.setId(REPO_ID);
        repository.setNameWithOwner(PROJECT_PATH);
        IdentityProvider provider = new IdentityProvider();
        provider.setId(2L);
        provider.setType(IdentityProviderType.GITLAB);
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        GitLabAdmissionTestFixtures.permit(projectAdmission, SCOPE_ID, repository, 7L);
    }

    @Test
    void singlePage_linksCommitsToMergeRequests() {
        ClientGraphQlResponse page = mockMrsPage(
                List.of(
                        mrNode(101, List.of("sha-a1", "sha-a2"), false, null),
                        mrNode(102, List.of("sha-b1"), false, null)),
                new GitLabPageInfo(false, null));
        HttpGraphQlClient client = mockClient();
        mockSequentialExecute(client, page);
        when(commitRepository.linkPullRequestToCommits(
                        eq(REPO_ID), eq(mergeRequestId(101)), eq(List.of("sha-a1", "sha-a2"))))
                .thenReturn(2);
        when(commitRepository.linkPullRequestToCommits(eq(REPO_ID), eq(mergeRequestId(102)), eq(List.of("sha-b1"))))
                .thenReturn(1);

        SyncResult result = linker.linkCommits(SCOPE_ID, repository, UPDATED_AFTER);

        assertThat(result.status()).isEqualTo(SyncResult.Status.COMPLETED);
        assertThat(result.count()).isEqualTo(3);
        verify(commitRepository).linkPullRequestToCommits(REPO_ID, mergeRequestId(101), List.of("sha-a1", "sha-a2"));
        verify(commitRepository).linkPullRequestToCommits(REPO_ID, mergeRequestId(102), List.of("sha-b1"));
    }

    @Test
    void mrWithNoCommits_isSkipped() {
        ClientGraphQlResponse page =
                mockMrsPage(List.of(mrNode(55, List.of(), false, null)), new GitLabPageInfo(false, null));
        HttpGraphQlClient client = mockClient();
        mockSequentialExecute(client, page);

        SyncResult result = linker.linkCommits(SCOPE_ID, repository, UPDATED_AFTER);

        assertThat(result.status()).isEqualTo(SyncResult.Status.COMPLETED);
        assertThat(result.count()).isZero();
        verify(commitRepository, never()).linkPullRequestToCommits(anyLong(), anyLong(), any());
    }

    @Test
    void multiPagePagination_visitsAllPages() {
        ClientGraphQlResponse page1 =
                mockMrsPage(List.of(mrNode(1, List.of("sha-1"), false, null)), new GitLabPageInfo(true, "cursor-1"));
        ClientGraphQlResponse page2 =
                mockMrsPage(List.of(mrNode(2, List.of("sha-2"), false, null)), new GitLabPageInfo(false, null));
        HttpGraphQlClient client = mockClient();
        mockSequentialExecute(client, page1, page2);
        when(commitRepository.linkPullRequestToCommits(eq(REPO_ID), anyLong(), any()))
                .thenReturn(1);

        SyncResult result = linker.linkCommits(SCOPE_ID, repository, UPDATED_AFTER);

        assertThat(result.status()).isEqualTo(SyncResult.Status.COMPLETED);
        assertThat(result.count()).isEqualTo(2);
        verify(commitRepository).linkPullRequestToCommits(REPO_ID, mergeRequestId(1), List.of("sha-1"));
        verify(commitRepository).linkPullRequestToCommits(REPO_ID, mergeRequestId(2), List.of("sha-2"));
    }

    @Test
    void shouldAbortWithErrorWhenTheResponseHandlerAborts() {
        ClientGraphQlResponse invalid = mock(ClientGraphQlResponse.class);
        HttpGraphQlClient client = mockClient();
        mockSequentialExecute(client, invalid);
        when(responseHandler.handle(eq(invalid), anyString(), any()))
                .thenReturn(new HandleResult(HandleResult.Action.ABORT, null));

        SyncResult result = linker.linkCommits(SCOPE_ID, repository, UPDATED_AFTER);

        assertThat(result.status()).isEqualTo(SyncResult.Status.ABORTED_ERROR);
        assertThat(result.count()).isZero();
        verify(commitRepository, never()).linkPullRequestToCommits(anyLong(), anyLong(), any());
    }

    @Test
    void paginationLoop_abortsWithError() {
        ClientGraphQlResponse page1 = mockMrsPage(
                List.of(mrNode(1, List.of("sha-1"), false, null)), new GitLabPageInfo(true, "stuck-cursor"));
        ClientGraphQlResponse page2 = mockMrsPage(
                List.of(mrNode(2, List.of("sha-2"), false, null)), new GitLabPageInfo(true, "stuck-cursor"));
        HttpGraphQlClient client = mockClient();
        mockSequentialExecute(client, page1, page2);
        when(commitRepository.linkPullRequestToCommits(eq(REPO_ID), anyLong(), any()))
                .thenReturn(1);
        // Loop detector fires on second page (same cursor returned).
        // Lenient because strict stubbing otherwise throws PotentialStubbingProblem
        // on iteration 1 where previousCursor is null (non-matching args).
        lenient()
                .when(responseHandler.isPaginationLoop(eq("stuck-cursor"), eq("stuck-cursor"), anyString(), any()))
                .thenReturn(true);

        SyncResult result = linker.linkCommits(SCOPE_ID, repository, UPDATED_AFTER);

        assertThat(result.status()).isEqualTo(SyncResult.Status.ABORTED_ERROR);
        // Both pages' MRs were persisted before the loop was detected on the second pageInfo.
        assertThat(result.count()).isEqualTo(2);
    }

    @Test
    void shouldDiscardAllLinksWhenANestedPageNamesAnotherMergeRequest() {
        var first = mockMrsPage(List.of(mrNode(9, List.of("head"), true, "next")), new GitLabPageInfo(false, null));
        var replacement = mockNestedMrCommitsPage(10, List.of("tail"), new GitLabPageInfo(false, null));
        mockSequentialExecute(mockClient(), first, replacement);

        linker.linkCommits(SCOPE_ID, repository, UPDATED_AFTER);

        verify(commitRepository, never()).linkPullRequestToCommits(anyLong(), anyLong(), any());
    }

    @Test
    void mrWithMoreCommits_followUpPaginationMerges() {
        ClientGraphQlResponse outerPage = mockMrsPage(
                List.of(mrNode(9, List.of("head-1", "head-2"), true, "nested-cursor-1")),
                new GitLabPageInfo(false, null));
        ClientGraphQlResponse nestedPage =
                mockNestedMrCommitsPage(9, List.of("tail-1", "tail-2"), new GitLabPageInfo(false, null));
        HttpGraphQlClient client = mockClient();
        mockSequentialExecute(client, outerPage, nestedPage);
        when(commitRepository.linkPullRequestToCommits(eq(REPO_ID), eq(mergeRequestId(9)), any()))
                .thenReturn(4);

        SyncResult result = linker.linkCommits(SCOPE_ID, repository, UPDATED_AFTER);

        assertThat(result.status()).isEqualTo(SyncResult.Status.COMPLETED);
        assertThat(result.count()).isEqualTo(4);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<String>> shasCaptor = ArgumentCaptor.forClass(List.class);
        verify(commitRepository).linkPullRequestToCommits(eq(REPO_ID), eq(mergeRequestId(9)), shasCaptor.capture());
        assertThat(shasCaptor.getValue()).containsExactly("head-1", "head-2", "tail-1", "tail-2");
    }

    @Test
    void nestedPaginationAbort_skipsMrWithoutPartialLinks() {
        ClientGraphQlResponse outerPage = mockMrsPage(
                List.of(mrNode(11, List.of("head-1"), true, "nested-cursor-1")), new GitLabPageInfo(false, null));
        ClientGraphQlResponse nestedInvalid = mock(ClientGraphQlResponse.class);
        HttpGraphQlClient client = mockClient();
        mockSequentialExecute(client, outerPage, nestedInvalid);
        // Outer page handled as CONTINUE; nested page handled as ABORT.
        when(responseHandler.handle(any(), anyString(), any()))
                .thenReturn(
                        new HandleResult(HandleResult.Action.CONTINUE, null),
                        new HandleResult(HandleResult.Action.ABORT, null));

        SyncResult result = linker.linkCommits(SCOPE_ID, repository, UPDATED_AFTER);

        // The skipped merge request is read again, because a warning holds the watermark.
        assertThat(result.status()).isEqualTo(SyncResult.Status.COMPLETED_WITH_WARNINGS);
        assertThat(result.count()).isZero();
        verify(commitRepository, never()).linkPullRequestToCommits(anyLong(), anyLong(), any());
    }

    @Test
    void shouldAbortWithErrorWhenTheRequestThrows() {
        HttpGraphQlClient client = mockClient();
        GraphQlClient.RequestSpec requestSpec = mock(GraphQlClient.RequestSpec.class);
        when(client.documentName(anyString())).thenReturn(requestSpec);
        when(requestSpec.variable(anyString(), any())).thenReturn(requestSpec);
        when(requestSpec.execute()).thenReturn(Mono.error(transportFailure()));

        SyncResult result = linker.linkCommits(SCOPE_ID, repository, UPDATED_AFTER);

        assertThat(result.status()).isEqualTo(SyncResult.Status.ABORTED_ERROR);
        assertThat(result.count()).isZero();
    }

    @Test
    void shouldLinkTheNextMergeRequestWhenGitLabFailsOnOne() {
        var page = mockMrsPage(
                List.of(mrNode(9, List.of("head"), true, "next"), mrNode(10, List.of("other"), false, null)),
                new GitLabPageInfo(false, null));
        var request = mockSequentialExecute(mockClient(), page);
        when(request.execute()).thenReturn(Mono.just(page)).thenReturn(Mono.error(transportFailure()));
        when(commitRepository.linkPullRequestToCommits(REPO_ID, mergeRequestId(10), List.of("other")))
                .thenReturn(1);

        SyncResult result = linker.linkCommits(SCOPE_ID, repository, UPDATED_AFTER);

        assertThat(result.status()).isEqualTo(SyncResult.Status.COMPLETED_WITH_WARNINGS);
        assertThat(result.count()).isEqualTo(1);
        verify(commitRepository, never()).linkPullRequestToCommits(anyLong(), eq(mergeRequestId(9)), any());
    }

    @Test
    void shouldLinkTheNextMergeRequestWhenTheDatabaseRefusesOne() {
        mockSequentialExecute(
                mockClient(),
                mockMrsPage(
                        List.of(mrNode(9, List.of("first"), false, null), mrNode(10, List.of("other"), false, null)),
                        new GitLabPageInfo(false, null)));
        when(commitRepository.linkPullRequestToCommits(REPO_ID, mergeRequestId(9), List.of("first")))
                .thenThrow(new DataIntegrityViolationException("fixture link refused"));
        when(commitRepository.linkPullRequestToCommits(REPO_ID, mergeRequestId(10), List.of("other")))
                .thenReturn(1);

        SyncResult result = linker.linkCommits(SCOPE_ID, repository, UPDATED_AFTER);

        assertThat(result.status()).isEqualTo(SyncResult.Status.COMPLETED_WITH_WARNINGS);
        assertThat(result.count()).isEqualTo(1);
    }

    @ParameterizedTest
    @MethodSource(RejectedInboxWrite.REFUSALS)
    void shouldAskGitLabNothingMoreWhenTheInboxRefusesALink(RuntimeException refused) {
        // A merged request with no link would ask GitLab for all of its commits, and more pages follow.
        var merged = mrNode(9, List.of("first"), false, null);
        merged.put("state", "merged");
        var page = mockMrsPage(
                List.of(merged, mrNode(10, List.of("other"), true, "next")), new GitLabPageInfo(true, "page-2"));
        var request = mockSequentialExecute(mockClient(), page);

        assertThatThrownBy(() -> RejectedInboxWrite.during(refused, attempt -> {
                    when(commitRepository.linkPullRequestToCommits(anyLong(), anyLong(), any()))
                            .thenAnswer(call -> {
                                attempt.claim("link");
                                return 0;
                            });
                    linker.linkCommits(SCOPE_ID, repository, UPDATED_AFTER);
                }))
                .isSameAs(refused);

        verify(request).execute();
        verify(commitRepository).linkPullRequestToCommits(anyLong(), anyLong(), any());
    }

    @Test
    void shouldLinkOnlyTheEmailGitLabResolvedWhenAnotherCommitHasNoAuthor() {
        Map<String, Object> resolved = commitNode("sha-1", "z.resolved@tum.de", "00000000014C41E0");
        Map<String, Object> unresolved = commitNode("sha-2", "a.unresolved@tum.de", null);
        Map<String, Object> mr = mrNodeWithCommits(42, List.of(resolved, unresolved));
        ClientGraphQlResponse page = mockMrsPage(List.of(mr), new GitLabPageInfo(false, null));
        HttpGraphQlClient client = mockClient();
        mockSequentialExecute(client, page);
        when(commitRepository.linkPullRequestToCommits(eq(REPO_ID), eq(mergeRequestId(42)), any()))
                .thenReturn(2);
        User user = new User();
        user.setId(901L);
        when(userRepository.findByNativeIdAndProviderId(eq(1L), eq(2L))).thenReturn(Optional.of(user));
        when(commitContributorRepository.backfillUserIdByEmail(anyString(), anyLong(), eq(901L)))
                .thenReturn(1);

        SyncResult result = linker.linkCommits(SCOPE_ID, repository, UPDATED_AFTER);

        assertThat(result.status()).isEqualTo(SyncResult.Status.COMPLETED);
        verify(commitContributorRepository).backfillUserIdByEmail(eq("z.resolved@tum.de"), eq(REPO_ID), eq(901L));
        verify(commitContributorRepository, never())
                .backfillUserIdByEmail(eq("a.unresolved@tum.de"), anyLong(), anyLong());
        verify(commitRepository, never()).bulkUpdateAuthorIdByEmail(eq("a.unresolved@tum.de"), anyLong(), anyLong());
        verify(userRepository).backfillEmailIfNull(1L, 2L, "z.resolved@tum.de");
        verify(userRepository, never()).backfillEmailIfNull(1L, 2L, "a.unresolved@tum.de");
    }

    @Test
    void shouldBackfillTheEmailOfTheAuthorGitLabNamesByIdAndNeverOfAnErasedOne() {
        Map<String, Object> named = commitNode("sha-1", "named@tum.de", "someone-elses-login");
        Map<String, Object> erasedAuthor = new LinkedHashMap<>();
        erasedAuthor.put("sha", "sha-2");
        erasedAuthor.put("authorEmail", "erased@tum.de");
        erasedAuthor.put("author", Map.of("id", "gid://gitlab/User/7", "username", "erased-login"));
        Map<String, Object> mr = mrNodeWithCommits(42, List.of(named, erasedAuthor));
        ClientGraphQlResponse page = mockMrsPage(List.of(mr), new GitLabPageInfo(false, null));
        HttpGraphQlClient client = mockClient();
        mockSequentialExecute(client, page);
        when(commitRepository.linkPullRequestToCommits(eq(REPO_ID), eq(mergeRequestId(42)), any()))
                .thenReturn(2);
        User author = new User();
        author.setId(901L);
        when(userRepository.findByNativeIdAndProviderId(eq(1L), eq(2L))).thenReturn(Optional.of(author));
        lenient().when(erased.erased(2L, 7L)).thenReturn(true);

        linker.linkCommits(SCOPE_ID, repository, UPDATED_AFTER);

        verify(userRepository, never()).findByLoginAndProviderId(anyString(), anyLong());
        // The erased check runs before the lookup, so the erased author's row is never read.
        verify(userRepository, never()).findByNativeIdAndProviderId(7L, 2L);
        verify(userRepository).backfillEmailIfNull(1L, 2L, "named@tum.de");
        verify(userRepository, never()).backfillEmailIfNull(eq(7L), anyLong(), anyString());
        // The erased author is linked to no commit or contributor row again (#6189).
        verify(commitContributorRepository, never()).backfillUserIdByEmail(anyString(), anyLong(), eq(907L));
        verify(commitRepository, never()).bulkUpdateAuthorIdByEmail(anyString(), anyLong(), eq(907L));
        verify(commitRepository, never()).bulkUpdateCommitterIdByEmail(anyString(), anyLong(), eq(907L));
        verify(commitRepository).bulkUpdateAuthorIdByEmail("named@tum.de", REPO_ID, 901L);
    }

    @Test
    void shouldFallBackToMergeRequestCommitsWhenLinkRowsEmpty() {
        Map<String, Object> mergedMr = mrNode(500, List.of(), false, null);
        mergedMr.put("state", "merged");
        ClientGraphQlResponse outerPage = mockMrsPage(List.of(mergedMr), new GitLabPageInfo(false, null));
        ClientGraphQlResponse fallbackPage = mockFallbackMrCommitsPage(
                500, List.of("merge-commit-1", "merge-commit-2"), new GitLabPageInfo(false, null));
        HttpGraphQlClient client = mockClient();
        mockSequentialExecute(client, outerPage, fallbackPage);
        // Primary link path is skipped when shas is empty; only the fallback call fires.
        when(commitRepository.linkPullRequestToCommits(
                        eq(REPO_ID), eq(mergeRequestId(500)), eq(List.of("merge-commit-1", "merge-commit-2"))))
                .thenReturn(2);

        SyncResult result = linker.linkCommits(SCOPE_ID, repository, UPDATED_AFTER);

        assertThat(result.status()).isEqualTo(SyncResult.Status.COMPLETED);
        assertThat(result.count()).isEqualTo(2);
        verify(commitRepository)
                .linkPullRequestToCommits(REPO_ID, mergeRequestId(500), List.of("merge-commit-1", "merge-commit-2"));
    }

    @Test
    void shouldReportTheMergedRequestWhoseCommitsGitLabDoesNotAnswerFor() {
        Map<String, Object> merged = mrNode(9, List.of("squashed"), false, null);
        merged.put("state", "merged");
        var page = mockMrsPage(List.of(merged), new GitLabPageInfo(false, null));
        var request = mockSequentialExecute(mockClient(), page);
        when(request.execute()).thenReturn(Mono.just(page)).thenReturn(Mono.error(transportFailure()));

        SyncResult result = linker.linkCommits(SCOPE_ID, repository, UPDATED_AFTER);

        assertThat(result.status()).isEqualTo(SyncResult.Status.COMPLETED_WITH_WARNINGS);
    }

    @Test
    void shouldSkipMissingCommitShasWhenNotInGitCommit() {
        Map<String, Object> closedMr = mrNode(501, List.of(), false, null);
        closedMr.put("state", "closed");
        ClientGraphQlResponse outerPage = mockMrsPage(List.of(closedMr), new GitLabPageInfo(false, null));
        ClientGraphQlResponse fallbackPage =
                mockFallbackMrCommitsPage(501, List.of("unknown-sha-1"), new GitLabPageInfo(false, null));
        HttpGraphQlClient client = mockClient();
        mockSequentialExecute(client, outerPage, fallbackPage);
        // Primary returns 0 (empty shas); fallback also returns 0 (SHAs not yet in git_commit).
        when(commitRepository.linkPullRequestToCommits(eq(REPO_ID), eq(mergeRequestId(501)), any()))
                .thenReturn(0);

        SyncResult result = linker.linkCommits(SCOPE_ID, repository, UPDATED_AFTER);

        // Loop completes without error; caller logs debug but does not abort.
        assertThat(result.status()).isEqualTo(SyncResult.Status.COMPLETED);
        assertThat(result.count()).isZero();
        verify(commitRepository).linkPullRequestToCommits(REPO_ID, mergeRequestId(501), List.of("unknown-sha-1"));
    }

    @Test
    void shouldNotInvokeFallbackWhenMrIsOpen() {
        Map<String, Object> openMr = mrNode(502, List.of(), false, null);
        openMr.put("state", "opened");
        ClientGraphQlResponse outerPage = mockMrsPage(List.of(openMr), new GitLabPageInfo(false, null));
        HttpGraphQlClient client = mockClient();
        mockSequentialExecute(client, outerPage);

        SyncResult result = linker.linkCommits(SCOPE_ID, repository, UPDATED_AFTER);

        assertThat(result.status()).isEqualTo(SyncResult.Status.COMPLETED);
        assertThat(result.count()).isZero();
        verify(commitRepository, never()).linkPullRequestToCommits(anyLong(), anyLong(), any());
    }

    @Test
    void shouldPublishReconciledEventWhenCommitAuthorsUpdated() {
        Map<String, Object> commit = commitNode("sha-1", "dev@example.com", "devlogin");
        Map<String, Object> mr = mrNodeWithCommits(42, List.of(commit));

        ClientGraphQlResponse page = mockMrsPage(List.of(mr), new GitLabPageInfo(false, null));
        HttpGraphQlClient client = mockClient();
        mockSequentialExecute(client, page);
        when(commitRepository.linkPullRequestToCommits(eq(REPO_ID), eq(mergeRequestId(42)), any()))
                .thenReturn(1);

        User user = new User();
        user.setId(901L);
        when(userRepository.findByNativeIdAndProviderId(eq(1L), eq(2L))).thenReturn(Optional.of(user));
        when(commitContributorRepository.backfillUserIdByEmail(anyString(), anyLong(), eq(901L)))
                .thenReturn(1);
        when(commitRepository.bulkUpdateAuthorIdByEmail(eq("dev@example.com"), eq(REPO_ID), eq(901L)))
                .thenReturn(1);

        SyncResult result = linker.linkCommits(SCOPE_ID, repository, UPDATED_AFTER);

        assertThat(result.status()).isEqualTo(SyncResult.Status.COMPLETED);

        ArgumentCaptor<ScmDomainEvent.CommitAuthorsReconciled> captor =
                ArgumentCaptor.forClass(ScmDomainEvent.CommitAuthorsReconciled.class);
        verify(eventPublisher).publishEvent(captor.capture());

        ScmDomainEvent.CommitAuthorsReconciled event = captor.getValue();
        assertThat(event.repositoryId()).isEqualTo(REPO_ID);
        assertThat(event.context().scopeId()).isEqualTo(SCOPE_ID);
        assertThat(event.context().providerType()).isEqualTo(IdentityProviderType.GITLAB);
        assertThat(event.context().repository()).isNotNull();
        assertThat(event.context().repository().id()).isEqualTo(REPO_ID);
        assertThat(event.context().repository().nameWithOwner()).isEqualTo(PROJECT_PATH);
    }

    @Test
    void shouldStoreTheAuthorWhenGitLabNamesSomebodyWithoutARow() {
        Map<String, Object> mr = mrNodeWithCommits(42, List.of(commitNode("sha-1", "former@example.com", "former")));
        HttpGraphQlClient client = mockClient();
        mockSequentialExecute(client, mockMrsPage(List.of(mr), new GitLabPageInfo(false, null)));
        var reported = new GitLabUserLookup("gid://gitlab/User/1", "former", "Former", null, null, null, false);
        when(userService.fetchCanonicalUsers(SCOPE_ID, List.of(1L))).thenReturn(Map.of(1L, reported));
        User stored = new User();
        stored.setId(901L);
        when(userService.findOrCreateUser(reported, 2L)).thenReturn(stored);

        linker.linkCommits(SCOPE_ID, repository, UPDATED_AFTER);

        verify(commitRepository).bulkUpdateAuthorIdByEmail("former@example.com", REPO_ID, 901L);
    }

    @Test
    void shouldReportAnErrorWhenGitLabDoesNotAnswerForAnAuthorWithoutARow() {
        Map<String, Object> mr = mrNodeWithCommits(42, List.of(commitNode("sha-1", "former@example.com", "former")));
        HttpGraphQlClient client = mockClient();
        mockSequentialExecute(client, mockMrsPage(List.of(mr), new GitLabPageInfo(false, null)));
        when(userService.fetchCanonicalUsers(SCOPE_ID, List.of(1L))).thenThrow(new GitLabSyncException("no answer"));

        SyncResult result = linker.linkCommits(SCOPE_ID, repository, UPDATED_AFTER);

        assertThat(result.status()).isEqualTo(SyncResult.Status.ABORTED_ERROR);
    }

    @Test
    void shouldStoreTheCommitAuthorsWhenTheTokenIsRenewedDuringTheListing() {
        Map<String, Object> mr = mrNodeWithCommits(42, List.of(commitNode("sha-1", "dev@example.com", "devlogin")));
        HttpGraphQlClient client = mockClient();
        mockSequentialExecute(client, mockMrsPage(List.of(mr), new GitLabPageInfo(false, null)));
        var start = GitLabAdmissionTestFixtures.permit(projectAdmission, SCOPE_ID, repository, 7L);
        when(commitRepository.linkPullRequestToCommits(eq(REPO_ID), eq(mergeRequestId(42)), any()))
                .thenAnswer(call -> {
                    GitLabAdmissionTestFixtures.renew(projectAdmission, start);
                    return 1;
                });
        User user = new User();
        user.setId(901L);
        when(userRepository.findByNativeIdAndProviderId(1L, 2L)).thenReturn(Optional.of(user));

        linker.linkCommits(SCOPE_ID, repository, UPDATED_AFTER);

        verify(commitRepository).bulkUpdateAuthorIdByEmail("dev@example.com", REPO_ID, 901L);
    }

    @Test
    void shouldNotPublishWhenNoCommitAuthorsUpdated() {
        Map<String, Object> commit = commitNode("sha-1", "dev@example.com", "devlogin");
        Map<String, Object> mr = mrNodeWithCommits(42, List.of(commit));

        ClientGraphQlResponse page = mockMrsPage(List.of(mr), new GitLabPageInfo(false, null));
        HttpGraphQlClient client = mockClient();
        mockSequentialExecute(client, page);
        when(commitRepository.linkPullRequestToCommits(eq(REPO_ID), eq(mergeRequestId(42)), any()))
                .thenReturn(1);

        User user = new User();
        user.setId(901L);
        when(userRepository.findByNativeIdAndProviderId(eq(1L), eq(2L))).thenReturn(Optional.of(user));
        // Contributor row is backfilled but no commit_author row is actually updated
        // (e.g. git_commit.author_id was already populated). Event must NOT be published.
        when(commitContributorRepository.backfillUserIdByEmail(anyString(), anyLong(), eq(901L)))
                .thenReturn(1);
        when(commitRepository.bulkUpdateAuthorIdByEmail(anyString(), anyLong(), anyLong()))
                .thenReturn(0);

        SyncResult result = linker.linkCommits(SCOPE_ID, repository, UPDATED_AFTER);

        assertThat(result.status()).isEqualTo(SyncResult.Status.COMPLETED);
        verify(eventPublisher, never()).publishEvent(any(ScmDomainEvent.CommitAuthorsReconciled.class));
    }

    @Test
    void shouldAskOnlyForTheMergeRequestsWhoseCommitsNeedAnAuthor() {
        when(commitRepository.findMergeRequestsWithUnlinkedAuthors(
                        REPO_ID, Instant.EPOCH.minus(Duration.ofDays(9)), UPDATED_AFTER.toInstant()))
                .thenReturn(List.of("500"));
        // A merged one without a new link, whose commits a full read would ask for once more.
        Map<String, Object> merged = mrNode(500, List.of("sha-1"), false, null);
        merged.put("state", "merged");
        HttpGraphQlClient client = mockClient();
        GraphQlClient.RequestSpec requestSpec =
                mockSequentialExecute(client, mockMrsPage(List.of(merged), new GitLabPageInfo(false, null)));

        SyncResult result = linker.linkUnlinkedAuthors(
                SCOPE_ID,
                repository,
                UPDATED_AFTER,
                projectAdmission.capture(SCOPE_ID, repository).orElseThrow());

        assertThat(result.status()).isEqualTo(SyncResult.Status.COMPLETED);
        verify(requestSpec).variable("iids", List.of("500"));
        verify(requestSpec, times(1)).execute();
    }

    @Test
    void shouldAskForAtMostAHundredMergeRequestsInOneQuery() {
        var iids = IntStream.rangeClosed(1, 101).mapToObj(Integer::toString).toList();
        when(commitRepository.findMergeRequestsWithUnlinkedAuthors(eq(REPO_ID), any(), any()))
                .thenReturn(iids);
        HttpGraphQlClient client = mockClient();
        var empty = new GitLabPageInfo(false, null);
        GraphQlClient.RequestSpec requestSpec =
                mockSequentialExecute(client, mockMrsPage(List.of(), empty), mockMrsPage(List.of(), empty));

        linker.linkUnlinkedAuthors(
                SCOPE_ID,
                repository,
                UPDATED_AFTER,
                projectAdmission.capture(SCOPE_ID, repository).orElseThrow());

        verify(requestSpec).variable("iids", iids.subList(0, 100));
        verify(requestSpec).variable("iids", List.of("101"));
    }

    @Test
    void shouldAskForTheNextHundredAndReportTheMergeRequestThatItSkipped() {
        var iids = IntStream.rangeClosed(1, 101).mapToObj(Integer::toString).toList();
        when(commitRepository.findMergeRequestsWithUnlinkedAuthors(eq(REPO_ID), any(), any()))
                .thenReturn(iids);
        when(commitRepository.linkPullRequestToCommits(REPO_ID, mergeRequestId(9), List.of("first")))
                .thenThrow(new DataIntegrityViolationException("fixture link refused"));
        var last = new GitLabPageInfo(false, null);
        GraphQlClient.RequestSpec requestSpec = mockSequentialExecute(
                mockClient(),
                mockMrsPage(List.of(mrNode(9, List.of("first"), false, null)), last),
                mockMrsPage(List.of(), last));

        SyncResult result = linker.linkUnlinkedAuthors(
                SCOPE_ID,
                repository,
                UPDATED_AFTER,
                projectAdmission.capture(SCOPE_ID, repository).orElseThrow());

        assertThat(result.status()).isEqualTo(SyncResult.Status.COMPLETED_WITH_WARNINGS);
        verify(requestSpec).variable("iids", List.of("101"));
    }

    @Test
    void shouldAskNothingWhenEachCommitHasItsAuthor() {
        when(commitRepository.findMergeRequestsWithUnlinkedAuthors(eq(REPO_ID), any(), any()))
                .thenReturn(List.of());

        linker.linkUnlinkedAuthors(
                SCOPE_ID,
                repository,
                UPDATED_AFTER,
                projectAdmission.capture(SCOPE_ID, repository).orElseThrow());

        verifyNoInteractions(graphQlClientProvider);
    }

    @Test
    void shouldStoreNoAuthorWhenTheTokenIsRenewedWhileGitLabNamesThem() {
        Map<String, Object> mr = mrNodeWithCommits(42, List.of(commitNode("sha-1", "former@example.com", "former")));
        HttpGraphQlClient client = mockClient();
        mockSequentialExecute(client, mockMrsPage(List.of(mr), new GitLabPageInfo(false, null)));
        var start = GitLabAdmissionTestFixtures.permit(projectAdmission, SCOPE_ID, repository, 7L);
        when(userService.fetchCanonicalUsers(SCOPE_ID, List.of(1L))).thenAnswer(call -> {
            GitLabAdmissionTestFixtures.renew(projectAdmission, start);
            return Map.of(1L, new GitLabUserLookup("gid://gitlab/User/1", "former", "Former", null, null, null, false));
        });

        linker.linkCommits(SCOPE_ID, repository, UPDATED_AFTER);

        verify(userService, never()).findOrCreateUser(any(GitLabUserLookup.class), any());
    }

    @Test
    void nullUpdatedAfter_passesNullVariable() {
        ClientGraphQlResponse page = mockMrsPage(List.of(), new GitLabPageInfo(false, null));
        HttpGraphQlClient client = mockClient();
        GraphQlClient.RequestSpec requestSpec = mockSequentialExecute(client, page);

        SyncResult result = linker.linkCommits(SCOPE_ID, repository, null);

        assertThat(result.status()).isEqualTo(SyncResult.Status.COMPLETED);
        verify(requestSpec).variable(eq("updatedAfter"), eq(null));
    }

    // Helpers

    private static GraphQlTransportException transportFailure() {
        return new GraphQlTransportException(
                "fixture transport failure", new IOException(), mock(GraphQlRequest.class));
    }

    private HttpGraphQlClient mockClient() {
        HttpGraphQlClient client = mock(HttpGraphQlClient.class);
        when(graphQlClientProvider.forScope(any(), any())).thenReturn(client);
        return client;
    }

    private GraphQlClient.RequestSpec mockSequentialExecute(
            HttpGraphQlClient client, ClientGraphQlResponse first, ClientGraphQlResponse... rest) {
        GraphQlClient.RequestSpec requestSpec = mock(GraphQlClient.RequestSpec.class);
        when(client.documentName(anyString())).thenReturn(requestSpec);
        when(requestSpec.variable(anyString(), any())).thenReturn(requestSpec);

        var stubbing = when(requestSpec.execute()).thenReturn(Mono.just(first));
        for (ClientGraphQlResponse response : rest) {
            stubbing = stubbing.thenReturn(Mono.just(response));
        }
        return requestSpec;
    }

    @SuppressWarnings("unchecked")
    private ClientGraphQlResponse mockMrsPage(List<Map<String, Object>> nodes, @Nullable GitLabPageInfo pageInfo) {
        assertVendorCouldReturn(GITLAB, "LinkCommitsToMergeRequests", "project.mergeRequests.nodes", nodes);
        ClientGraphQlResponse resp = mock(ClientGraphQlResponse.class);
        lenient().when(resp.isValid()).thenReturn(true);

        ClientResponseField nodesField = mock(ClientResponseField.class);
        lenient().doReturn(nodes).when(nodesField).toEntityList(Map.class);
        lenient().when(resp.field("project.mergeRequests.nodes")).thenReturn(nodesField);

        ClientResponseField pageInfoField = mock(ClientResponseField.class);
        lenient().when(pageInfoField.<GitLabPageInfo>toEntity(any(Class.class))).thenReturn(pageInfo);
        lenient().when(resp.field("project.mergeRequests.pageInfo")).thenReturn(pageInfoField);

        return resp;
    }

    @SuppressWarnings("unchecked")
    private ClientGraphQlResponse mockFallbackMrCommitsPage(int iid, List<String> shas, GitLabPageInfo pageInfo) {
        ClientGraphQlResponse resp = mock(ClientGraphQlResponse.class);
        lenient().when(resp.isValid()).thenReturn(true);

        Map<String, Object> pageInfoMap = new LinkedHashMap<>();
        pageInfoMap.put("hasNextPage", pageInfo.hasNextPage());
        pageInfoMap.put("endCursor", pageInfo.endCursor());

        Map<String, Object> commitsMap = new LinkedHashMap<>();
        commitsMap.put(
                "nodes",
                shas.stream().map(sha -> Map.<String, Object>of("sha", sha)).toList());
        commitsMap.put("pageInfo", pageInfoMap);

        Map<String, Object> mrNode = new LinkedHashMap<>();
        mrNode.put("id", "gid://gitlab/MergeRequest/" + mergeRequestId(iid));
        mrNode.put("commits", commitsMap);
        assertVendorCouldReturn(GITLAB, "GetMergeRequestAllCommits", "project.mergeRequests.nodes", List.of(mrNode));

        ClientResponseField nodesField = mock(ClientResponseField.class);
        doReturn(List.of(mrNode)).when(nodesField).toEntityList(Map.class);
        when(resp.field("project.mergeRequests.nodes")).thenReturn(nodesField);

        return resp;
    }

    @SuppressWarnings("unchecked")
    private ClientGraphQlResponse mockNestedMrCommitsPage(int iid, List<String> shas, GitLabPageInfo pageInfo) {
        ClientGraphQlResponse resp = mock(ClientGraphQlResponse.class);
        lenient().when(resp.isValid()).thenReturn(true);

        Map<String, Object> pageInfoMap = new LinkedHashMap<>();
        pageInfoMap.put("hasNextPage", pageInfo.hasNextPage());
        pageInfoMap.put("endCursor", pageInfo.endCursor());

        Map<String, Object> commitsMap = new LinkedHashMap<>();
        commitsMap.put(
                "nodes",
                shas.stream().map(sha -> Map.<String, Object>of("sha", sha)).toList());
        commitsMap.put("pageInfo", pageInfoMap);

        Map<String, Object> mrNode = new LinkedHashMap<>();
        mrNode.put("id", "gid://gitlab/MergeRequest/" + mergeRequestId(iid));
        mrNode.put("commitsWithoutMergeCommits", commitsMap);
        assertVendorCouldReturn(GITLAB, "GetMergeRequestCommits", "project.mergeRequests.nodes", List.of(mrNode));

        ClientResponseField nodesField = mock(ClientResponseField.class);
        doReturn(List.of(mrNode)).when(nodesField).toEntityList(Map.class);
        when(resp.field("project.mergeRequests.nodes")).thenReturn(nodesField);

        return resp;
    }

    private static long mergeRequestId(int iid) {
        return 3_000_000_000L + iid;
    }

    // GitLab MergeRequest.iid is String!; numeric fixtures would test a shape the provider never sends.
    private static Map<String, Object> mrNode(
            int iid, List<String> shas, boolean nestedHasNextPage, @Nullable String nestedEndCursor) {
        Map<String, Object> pageInfoMap = new LinkedHashMap<>();
        pageInfoMap.put("hasNextPage", nestedHasNextPage);
        pageInfoMap.put("endCursor", nestedEndCursor);

        Map<String, Object> commitsMap = new LinkedHashMap<>();
        commitsMap.put(
                "nodes",
                shas.stream().map(sha -> Map.<String, Object>of("sha", sha)).toList());
        commitsMap.put("pageInfo", pageInfoMap);

        Map<String, Object> node = new LinkedHashMap<>();
        node.put("iid", String.valueOf(iid));
        node.put("id", "gid://gitlab/MergeRequest/" + mergeRequestId(iid));
        node.put("commitsWithoutMergeCommits", commitsMap);
        return node;
    }

    private static Map<String, Object> mrNodeWithCommits(int iid, List<Map<String, Object>> commitNodes) {
        Map<String, Object> pageInfoMap = new LinkedHashMap<>();
        pageInfoMap.put("hasNextPage", false);
        pageInfoMap.put("endCursor", null);

        Map<String, Object> commitsMap = new LinkedHashMap<>();
        commitsMap.put("nodes", commitNodes);
        commitsMap.put("pageInfo", pageInfoMap);

        Map<String, Object> node = new LinkedHashMap<>();
        node.put("iid", String.valueOf(iid));
        node.put("id", "gid://gitlab/MergeRequest/" + mergeRequestId(iid));
        node.put("commitsWithoutMergeCommits", commitsMap);
        return node;
    }

    private static Map<String, Object> commitNode(String sha, String authorEmail, @Nullable String authorUsername) {
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("sha", sha);
        node.put("authorEmail", authorEmail);
        if (authorUsername != null) {
            Map<String, Object> author = new LinkedHashMap<>();
            author.put("id", "gid://gitlab/User/1");
            author.put("username", authorUsername);
            node.put("author", author);
        } else {
            node.put("author", null);
        }
        return node;
    }
}
