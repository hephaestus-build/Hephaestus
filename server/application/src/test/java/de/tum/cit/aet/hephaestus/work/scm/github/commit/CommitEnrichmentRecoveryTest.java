package de.tum.cit.aet.hephaestus.work.scm.github.commit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubInstallationTokens;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.PassThroughTransactionTemplate;
import de.tum.cit.aet.hephaestus.work.scm.common.ProviderGraphQlClientFactory;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.Commit;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitAuthorResolver;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitContributorRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.ErasedCommitActors;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.identity.CommitIdentityResolutionRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier.Category;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier.ClassificationResult;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubRestRateLimitSeeder;
import de.tum.cit.aet.hephaestus.work.scm.github.common.RateLimitTracker;
import de.tum.cit.aet.hephaestus.work.scm.github.user.GitHubUserProcessor;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.ClientResponseField;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.core.publisher.Mono;

class CommitEnrichmentRecoveryTest extends BaseUnitTest {

    private static final long REPO_ID = 1L;
    private static final long SCOPE_ID = 1L;
    private static final String SHA = "a".repeat(40);

    @Mock
    private CommitRepository commitRepository;

    @Mock
    private CommitContributorRepository contributorRepository;

    @Mock
    private CommitIdentityResolutionRepository identityResolutions;

    @Mock
    private CommitAuthorResolver authorResolver;

    @Mock
    private GitHubUserProcessor userProcessor;

    @Mock
    private ApplicationEventPublisher eventPublisher;

    @Mock
    private GitHubGraphQlSyncCoordinator coordinator;

    @Mock
    private GitHubExceptionClassifier exceptionClassifier;

    @Mock
    private RateLimitTracker rateLimitTracker;

    private GraphQlClient.RequestSpec requestSpec;
    private GitHubGraphQlClientProvider provider;

    @BeforeEach
    void setUp() {
        HttpGraphQlClient client = mock(HttpGraphQlClient.class);
        requestSpec = mock(GraphQlClient.RequestSpec.class);
        lenient().when(client.document(anyString())).thenReturn(requestSpec);
        provider = spy(new GitHubGraphQlClientProvider(
                mock(HttpGraphQlClient.class),
                mock(SourceCredentials.class),
                mock(GitHubInstallationTokens.class),
                rateLimitTracker,
                mock(GitHubRestRateLimitSeeder.class),
                mock(ProviderGraphQlClientFactory.class)));
        lenient().doReturn(client).when(provider).forScope(SCOPE_ID);
    }

    @Test
    void shouldRecoverAfterRefusedMetadataBatches() {
        var service = metadataService();
        when(commitRepository.findShasWithoutContributorsByRepositoryId(REPO_ID))
                .thenReturn(List.of(SHA));
        Commit commit = new Commit();
        commit.setId(42L);
        when(commitRepository.findByShaAndRepositoryId(SHA, REPO_ID)).thenReturn(Optional.of(commit));
        ClientGraphQlResponse unavailable = unavailableAndRetried();
        ClientGraphQlResponse answered = answered(commitData(Map.of("nodes", List.of(author("one@example.com")))));
        when(requestSpec.execute())
                .thenReturn(Mono.just(unavailable))
                .thenReturn(Mono.empty())
                .thenReturn(Mono.empty())
                .thenReturn(Mono.just(answered));

        // An unavailable answer that is retried, then no answer; then no answer again.
        assertThat(service.enrichCommitMetadata(REPO_ID, "owner/repo", SCOPE_ID))
                .isZero();
        assertThat(service.enrichCommitMetadata(REPO_ID, "owner/repo", SCOPE_ID))
                .isZero();
        verify(contributorRepository, never())
                .upsertContributorByNativeUserId(anyLong(), any(), any(), any(), any(), anyInt());

        assertThat(service.enrichCommitMetadata(REPO_ID, "owner/repo", SCOPE_ID))
                .isEqualTo(1);
        assertThat(service.enrichCommitMetadata(REPO_ID, "owner/repo", SCOPE_ID))
                .isEqualTo(1);
        assertThat(service.enrichCommitMetadata(REPO_ID, "owner/repo", SCOPE_ID))
                .isEqualTo(1);

        verify(contributorRepository, times(3))
                .upsertContributorByNativeUserId(eq(42L), any(), eq("AUTHOR"), any(), eq("one@example.com"), eq(0));
    }

    @Test
    void shouldRecoverAfterARefusedAuthorFollowUp() {
        var service = metadataService();
        when(commitRepository.findShasWithoutContributorsByRepositoryId(REPO_ID))
                .thenReturn(List.of(SHA));
        Commit commit = new Commit();
        commit.setId(42L);
        when(commitRepository.findByShaAndRepositoryId(SHA, REPO_ID)).thenReturn(Optional.of(commit));
        ClientGraphQlResponse overflowed = overflowed();
        ClientGraphQlResponse unavailable = unavailableAndRetried();
        ClientGraphQlResponse answered = answered(commitData(Map.of("nodes", List.of(author("one@example.com")))));
        when(requestSpec.execute())
                // The batch is answered with a truncated author list; its follow-up is unavailable and retried,
                // then unanswered. The next batch is unanswered too.
                .thenReturn(Mono.just(overflowed))
                .thenReturn(Mono.just(unavailable))
                .thenReturn(Mono.empty())
                .thenReturn(Mono.empty())
                .thenReturn(Mono.just(answered));

        assertThat(service.enrichCommitMetadata(REPO_ID, "owner/repo", SCOPE_ID))
                .isEqualTo(1);
        verify(contributorRepository)
                .upsertContributorByNativeUserId(eq(42L), any(), eq("AUTHOR"), any(), eq("author1@example.com"), eq(0));
        verify(contributorRepository, times(CommitMetadataEnrichmentService.AUTHORS_PAGE_SIZE - 1))
                .upsertContributorByNativeUserId(eq(42L), any(), eq("CO_AUTHOR"), any(), any(), anyInt());
        verify(contributorRepository, never())
                .upsertContributorByNativeUserId(anyLong(), any(), any(), any(), eq("author11@example.com"), anyInt());
        assertThat(service.enrichCommitMetadata(REPO_ID, "owner/repo", SCOPE_ID))
                .isZero();

        assertThat(service.enrichCommitMetadata(REPO_ID, "owner/repo", SCOPE_ID))
                .isEqualTo(1);
        assertThat(service.enrichCommitMetadata(REPO_ID, "owner/repo", SCOPE_ID))
                .isEqualTo(1);
    }

    @Test
    void shouldRecoverAfterRefusedAuthorBatches() {
        var service = new CommitAuthorEnrichmentService(
                commitRepository,
                identityResolutions,
                authorResolver,
                provider,
                coordinator,
                exceptionClassifier,
                userProcessor,
                SourceWritesFixture.over(new PassThroughTransactionTemplate()),
                eventPublisher,
                Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
        when(commitRepository.findDistinctUnresolvedAuthorEmailsByRepositoryId(REPO_ID))
                .thenReturn(List.of("dev@example.com"));
        when(authorResolver.resolveByEmail(eq("dev@example.com"), any(), any())).thenReturn(null);
        when(commitRepository.findDistinctUnresolvedCommitterEmailsByRepositoryId(REPO_ID))
                .thenReturn(List.of());
        when(commitRepository.findRepresentativeShasByUnresolvedEmail(REPO_ID))
                .thenReturn(List.<Object[]>of(new Object[] {"dev@example.com", SHA}));
        ClientGraphQlResponse unavailable = unavailableAndRetried();
        // The commit is answered, with no GitHub account matched to its author.
        ClientGraphQlResponse answered = mock(ClientGraphQlResponse.class);
        when(answered.isValid()).thenReturn(true);
        when(answered.field("repository.commit0")).thenReturn(mock(ClientResponseField.class));
        when(requestSpec.execute())
                .thenReturn(Mono.just(unavailable))
                .thenReturn(Mono.empty())
                .thenReturn(Mono.empty())
                .thenReturn(Mono.just(answered));

        service.enrichCommitAuthors(REPO_ID, "owner/repo", SCOPE_ID, 1L, null);
        service.enrichCommitAuthors(REPO_ID, "owner/repo", SCOPE_ID, 1L, null);
        verify(authorResolver, never()).resolveByLogin(any(), any());

        service.enrichCommitAuthors(REPO_ID, "owner/repo", SCOPE_ID, 1L, null);
        service.enrichCommitAuthors(REPO_ID, "owner/repo", SCOPE_ID, 1L, null);
        service.enrichCommitAuthors(REPO_ID, "owner/repo", SCOPE_ID, 1L, null);

        verify(commitRepository, never()).bulkUpdateAuthorIdByEmail(any(), any(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void shouldKeepFirstPageWhenTheFollowUpIsUnreadable() {
        abortsUnclassifiedFailures();
        var service = metadataServiceWithCommit();
        ClientResponseField authors = mock(ClientResponseField.class);
        when(authors.getValue()).thenReturn(Map.of("nodes", List.of(author("author11@example.com"))));
        when(authors.toEntity(any(ParameterizedTypeReference.class)))
                .thenThrow(new RuntimeException("Unsupported connection shape"));
        ClientGraphQlResponse followUp = mock(ClientGraphQlResponse.class);
        when(followUp.isValid()).thenReturn(true);
        when(followUp.field("repository.object.authors")).thenReturn(authors);
        ClientGraphQlResponse firstPage = overflowed();
        ClientGraphQlResponse nextBatch = answered(commitData(Map.of("nodes", List.of(author("one@example.com")))));
        when(requestSpec.execute())
                .thenReturn(Mono.just(firstPage))
                .thenReturn(Mono.just(followUp))
                .thenReturn(Mono.just(nextBatch));

        assertThat(service.enrichCommitMetadata(REPO_ID, "owner/repo", SCOPE_ID))
                .isEqualTo(1);
        assertOnlyFirstAuthorPageStored();

        assertThat(service.enrichCommitMetadata(REPO_ID, "owner/repo", SCOPE_ID))
                .isEqualTo(1);
    }

    private CommitMetadataEnrichmentService metadataServiceWithCommit() {
        when(commitRepository.findShasWithoutContributorsByRepositoryId(REPO_ID))
                .thenReturn(List.of(SHA));
        Commit commit = new Commit();
        commit.setId(42L);
        when(commitRepository.findByShaAndRepositoryId(SHA, REPO_ID)).thenReturn(Optional.of(commit));
        return metadataService();
    }

    private void abortsUnclassifiedFailures() {
        when(exceptionClassifier.classifyWithDetails(any()))
                .thenReturn(ClassificationResult.of(Category.UNKNOWN, "Unclassified failure"));
    }

    private void assertOnlyFirstAuthorPageStored() {
        verify(contributorRepository)
                .upsertContributorByNativeUserId(eq(42L), any(), eq("AUTHOR"), any(), eq("author1@example.com"), eq(0));
        verify(contributorRepository, times(CommitMetadataEnrichmentService.AUTHORS_PAGE_SIZE - 1))
                .upsertContributorByNativeUserId(eq(42L), any(), eq("CO_AUTHOR"), any(), any(), anyInt());
        verify(contributorRepository, never())
                .upsertContributorByNativeUserId(anyLong(), any(), any(), any(), eq("author11@example.com"), anyInt());
    }

    private static ClientGraphQlResponse overflowed() {
        return answered(commitData(Map.of(
                "totalCount",
                CommitMetadataEnrichmentService.AUTHORS_PAGE_SIZE + 1,
                "nodes",
                IntStream.rangeClosed(1, CommitMetadataEnrichmentService.AUTHORS_PAGE_SIZE)
                        .mapToObj(i -> author("author" + i + "@example.com"))
                        .toList(),
                "pageInfo",
                Map.of("hasNextPage", true, "endCursor", "cursor-1"))));
    }

    private CommitMetadataEnrichmentService metadataService() {
        return new CommitMetadataEnrichmentService(
                commitRepository,
                contributorRepository,
                provider,
                coordinator,
                exceptionClassifier,
                SourceWritesFixture.over(new TransactionTemplate(mock(PlatformTransactionManager.class))),
                new ErasedCommitActors(commitRepository, mock(PersonDataWriteFence.class)));
    }

    /** A semantic error the coordinator classifies as worth another attempt, retried without waiting. */
    private ClientGraphQlResponse unavailableAndRetried() {
        ClientGraphQlResponse unavailable = mock(ClientGraphQlResponse.class);
        when(unavailable.isValid()).thenReturn(false);
        when(coordinator.classifyGraphQlErrors(unavailable))
                .thenReturn(ClassificationResult.of(Category.RETRYABLE, "Service unavailable"));
        when(coordinator.handleGraphQlClassification(any())).thenReturn(true);
        return unavailable;
    }

    @SuppressWarnings("unchecked")
    private static ClientGraphQlResponse answered(Map<String, Object> commitData) {
        ClientResponseField field = mock(ClientResponseField.class);
        when(field.getValue()).thenReturn(commitData);
        when(field.toEntity(any(ParameterizedTypeReference.class))).thenReturn(commitData);
        ClientGraphQlResponse response = mock(ClientGraphQlResponse.class);
        when(response.isValid()).thenReturn(true);
        when(response.field("repository.commit0")).thenReturn(field);
        return response;
    }

    private static Map<String, Object> commitData(Map<String, Object> authors) {
        Map<String, Object> data = new HashMap<>();
        data.put("oid", SHA);
        data.put("additions", 1);
        data.put("deletions", 0);
        data.put("authoredDate", "2025-01-15T10:30:00Z");
        data.put("committedDate", "2025-01-15T10:30:00Z");
        data.put("messageHeadline", "Add a feature");
        data.put("url", "https://github.com/owner/repo/commit/" + SHA);
        data.put("authoredByCommitter", true);
        data.put("committedViaWeb", false);
        data.put("parents", Map.of("totalCount", 1));
        data.put("authors", authors);
        data.put("committer", Map.of("name", "One", "email", "one@example.com"));
        data.put("associatedPullRequests", Map.of("nodes", List.of()));
        return data;
    }

    private static Map<String, Object> author(String email) {
        return Map.of("name", "One", "email", email);
    }
}
