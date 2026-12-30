package de.tum.cit.aet.hephaestus.work.integrations.github.commit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.Commit;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitContributorRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitErasure;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.ErasedCommitActors;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.graphql.ResponseError;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.ClientResponseField;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.core.publisher.Mono;

class CommitMetadataEnrichmentServiceTest extends BaseUnitTest {

    @Mock
    private CommitRepository commitRepository;

    @Mock
    private CommitContributorRepository contributorRepository;

    @Mock
    private GitHubGraphQlClientProvider graphQlClientProvider;

    @Mock
    private GitHubGraphQlSyncCoordinator graphQlSyncCoordinator;

    @Mock
    private GitHubExceptionClassifier exceptionClassifier;

    @Mock
    private Removals removals;

    @Mock
    private CommitErasure erasure;

    private CommitMetadataEnrichmentService service;

    @BeforeEach
    void setUp() {
        service = new CommitMetadataEnrichmentService(
                commitRepository,
                contributorRepository,
                graphQlClientProvider,
                graphQlSyncCoordinator,
                exceptionClassifier,
                SourceWritesFixture.over(new TransactionTemplate(mock(PlatformTransactionManager.class))),
                new ErasedCommitActors(commitRepository, removals, erasure));
    }

    @Nested
    class ContributorIdentity {

        @Test
        @SuppressWarnings("unchecked")
        void shouldStoreEachActorsGitHubIdWhenAuthorCommitterAndOverflowAuthorAreEnriched() {
            String sha = "c".repeat(40);
            Long commitId = 44L;
            when(commitRepository.findShasForMetadata(1L)).thenReturn(List.of(sha));
            Commit commit = new Commit();
            commit.setId(commitId);
            when(commitRepository.findByShaAndRepositoryId(sha, 1L)).thenReturn(Optional.of(commit));
            Map<String, Object> commitData = Map.of(
                    "oid",
                    sha,
                    "authors",
                    Map.of(
                            "totalCount",
                            2,
                            "nodes",
                            List.of(actor("Author", "author@example.com", 1001L)),
                            "pageInfo",
                            Map.of("hasNextPage", true, "endCursor", "next")),
                    "committer",
                    actor("Committer", "committer@example.com", 1002L),
                    "associatedPullRequests",
                    Map.of("nodes", List.of(), "pageInfo", Map.of("hasNextPage", false)));
            Map<String, Object> remainingAuthors = Map.of(
                    "nodes",
                    List.of(actor("Overflow", "overflow@example.com", 1003L)),
                    "pageInfo",
                    Map.of("hasNextPage", false));
            ClientResponseField commitField = mock(ClientResponseField.class);
            when(commitField.getValue()).thenReturn(commitData);
            when(commitField.toEntity(any(ParameterizedTypeReference.class))).thenReturn(commitData);
            ClientResponseField authorsField = mock(ClientResponseField.class);
            when(authorsField.getValue()).thenReturn(remainingAuthors);
            when(authorsField.toEntity(any(ParameterizedTypeReference.class))).thenReturn(remainingAuthors);
            ClientGraphQlResponse response = mock(ClientGraphQlResponse.class);
            when(response.isValid()).thenReturn(true);
            when(response.field("repository.commit0")).thenReturn(commitField);
            when(response.field("repository.object.authors")).thenReturn(authorsField);
            HttpGraphQlClient client = mock(HttpGraphQlClient.class);
            GraphQlClient.RequestSpec requestSpec = mock(GraphQlClient.RequestSpec.class);
            when(client.document(anyString())).thenReturn(requestSpec);
            when(requestSpec.execute()).thenReturn(Mono.just(response));
            when(graphQlClientProvider.forScope(eq(1L), any())).thenReturn(client);

            service.enrichCommitMetadata(1L, "owner/repo", 1L);

            verify(contributorRepository)
                    .upsertContributorByNativeUserId(commitId, 1001L, "AUTHOR", "Author", "author@example.com", 0);
            verify(contributorRepository)
                    .upsertContributorByNativeUserId(
                            commitId, 1002L, "COMMITTER", "Committer", "committer@example.com", 0);
            verify(contributorRepository)
                    .upsertContributorByNativeUserId(
                            commitId, 1003L, "CO_AUTHOR", "Overflow", "overflow@example.com", 1);
            verify(contributorRepository, never())
                    .upsertContributor(anyLong(), any(), anyString(), any(), anyString(), anyInt());
        }

        private static Map<String, Object> actor(String name, String email, long databaseId) {
            // GraphQL node ids are strings, so "id" must never stand in for the database id.
            return Map.of("name", name, "email", email, "user", Map.of("id", "U_node", "databaseId", databaseId));
        }
    }

    /** An erased person gets no contributor row, and the commit loses their part (#6189, #6850). */
    @Nested
    class ErasedPeople {
        private static final String HEADLINE = "Pair on the erasure";
        private static final String BODY = "Co-authored-by: Erased <3001+erased@users.noreply.github.com>";

        @Test
        @SuppressWarnings("unchecked")
        void shouldStoreNoRowForAnErasedAuthorAndMarkTheirCommit() {
            String sha = "d".repeat(40);
            Long commitId = 45L;
            Commit commit = commitNeedingEnrichment(sha, commitId);
            when(commitRepository.nativeUserErased(commitId, 2001L)).thenReturn(true);
            when(commitRepository.providerIdOfCommit(commitId)).thenReturn(1L);
            Map<String, Object> commitData = Map.of(
                    "oid",
                    sha,
                    "messageHeadline",
                    "The erased person's headline",
                    "messageBody",
                    "Co-authored-by: Erased <erased@example.com>",
                    "authors",
                    Map.of(
                            "totalCount",
                            1,
                            "nodes",
                            List.of(actor("Erased", "erased@example.com", 2001L)),
                            "pageInfo",
                            Map.of("hasNextPage", false)),
                    "committer",
                    actor("Committer", "committer@example.com", 2002L),
                    "associatedPullRequests",
                    Map.of("nodes", List.of(), "pageInfo", Map.of("hasNextPage", false)));
            respond(Map.of("repository.commit0", commitData));

            service.enrichCommitMetadata(1L, "owner/repo", 1L);

            verify(contributorRepository, never())
                    .upsertContributorByNativeUserId(anyLong(), eq(2001L), anyString(), any(), anyString(), anyInt());
            verify(contributorRepository)
                    .upsertContributorByNativeUserId(
                            commitId, 2002L, "COMMITTER", "Committer", "committer@example.com", 0);
            verify(erasure).markActors(commitId, true, false, false);
            verify(erasure).removeEmail(1L, "erased@example.com");
            verify(commitRepository)
                    .updateEnrichmentMetadata(
                            eq(commit.getId()),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            isNull(),
                            isNull(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any());
        }

        /** A removal reads every commit of the provider, so many commits of one person must not repeat it. */
        @Test
        void shouldRemoveAnErasedPersonsEmailOnceWhenSeveralCommitsNameIt() {
            List<String> shas = List.of("1".repeat(40), "2".repeat(40));
            when(commitRepository.findShasForMetadata(1L)).thenReturn(shas);
            when(commitRepository.nativeUserErased(anyLong(), eq(2001L))).thenReturn(true);
            when(commitRepository.providerIdOfCommit(anyLong())).thenReturn(1L);
            Map<String, Map<String, Object>> answers = new HashMap<>();
            for (int i = 0; i < shas.size(); i++) {
                Commit commit = new Commit();
                commit.setId(60L + i);
                when(commitRepository.findByShaAndRepositoryId(shas.get(i), 1L)).thenReturn(Optional.of(commit));
                answers.put(
                        "repository.commit" + i,
                        Map.of(
                                "oid",
                                shas.get(i),
                                "authors",
                                Map.of(
                                        "nodes",
                                        List.of(actor("Erased", "erased@example.com", 2001L)),
                                        "pageInfo",
                                        Map.of("hasNextPage", false))));
            }
            respond(answers);

            service.enrichCommitMetadata(1L, "owner/repo", 1L);

            verify(erasure).markActors(60L, true, false, false);
            verify(erasure).markActors(61L, true, false, false);
            verify(erasure).removeEmail(1L, "erased@example.com");
        }

        static List<Arguments> actorErrors() {
            return List.of(
                    Arguments.of(List.of("repository", "commit1"), true),
                    Arguments.of(List.of("repository", "commit0", "statusCheckRollup"), true),
                    Arguments.of(List.of("repository", "commit0", "associatedPullRequests"), true),
                    Arguments.of(List.of("repository", "commit0", "authors", "nodes", 1, "user"), true),
                    Arguments.of(List.of("repository", "commit0", "authors", "nodes", 0, "user"), false),
                    Arguments.of(List.of("repository", "commit0", "authors", "nodes"), false),
                    Arguments.of(List.of("repository", "commit0", "authors"), false),
                    Arguments.of(List.of("repository", "commit0"), false),
                    Arguments.of(List.of(), false));
        }

        @ParameterizedTest
        @MethodSource("actorErrors")
        void shouldCheckAnAddressOnlyWhenTheAnswerForThatAuthorIsComplete(List<Object> path, boolean answered) {
            String sha = "9".repeat(40);
            commitNeedingEnrichment(sha, 70L);
            if (answered) {
                when(commitRepository.providerIdOfCommit(70L)).thenReturn(1L);
                when(erasure.erasedAddress(1L, "erased@example.com")).thenReturn(true);
            }
            var response = respond(Map.of(
                    "repository.commit0",
                    Map.of(
                            "authors",
                                    Map.of(
                                            "nodes",
                                            List.of(
                                                    withoutAccount("Erased", "erased@example.com"),
                                                    actor("Other", "other@example.com", 72L)),
                                            "pageInfo",
                                            Map.of("hasNextPage", false)),
                            "associatedPullRequests",
                                    Map.of("nodes", List.of(), "pageInfo", Map.of("hasNextPage", false)))));
            var error = mock(ResponseError.class);
            when(error.getParsedPath()).thenReturn(path);
            lenient().when(error.getMessage()).thenReturn("API rate limit exceeded");
            when(response.getErrors()).thenReturn(List.of(error));

            assertThat(service.enrichCommitMetadata(1L, "owner/repo", 1L)).isOne();

            verify(erasure, times(answered ? 1 : 0)).erasedAddress(anyLong(), eq("erased@example.com"));
            verify(erasure, times(answered ? 1 : 0)).markActors(70L, true, false, false);
            verify(contributorRepository, never())
                    .upsertContributorByNativeUserId(70L, null, "AUTHOR", "Erased", "erased@example.com", 0);
        }

        @ParameterizedTest
        @CsvSource({
            "statusCheckRollup, COMPLETED",
            "authors, FAILED",
            "committer, FAILED",
            "associatedPullRequests, FAILED"
        })
        void shouldStoreAnsweredActorsAndLinksAndRetryIncompleteReads(String field, Commit.MetadataState expected) {
            String sha = "a".repeat(40);
            commitNeedingEnrichment(sha, 71L);
            when(commitRepository.providerIdOfCommit(71L)).thenReturn(1L);
            var response = respond(Map.of(
                    "repository.commit0",
                    Map.of(
                            "messageHeadline",
                            HEADLINE,
                            "authors",
                            Map.of(
                                    "nodes",
                                    List.of(withoutAccount("Author", "author@example.com")),
                                    "pageInfo",
                                    Map.of("hasNextPage", false)),
                            "committer",
                            withoutAccount("Committer", "committer@example.com"),
                            "associatedPullRequests",
                            Map.of("nodes", List.of(Map.of("number", 7)), "pageInfo", Map.of("hasNextPage", false)))));
            var error = mock(ResponseError.class);
            when(error.getParsedPath()).thenReturn(List.of("repository", "commit0", field));
            when(response.getErrors()).thenReturn(List.of(error));

            assertThat(service.enrichCommitMetadata(1L, "owner/repo", 1L)).isOne();

            verify(contributorRepository, times(field.equals("authors") ? 0 : 1))
                    .upsertContributorByNativeUserId(71L, null, "AUTHOR", "Author", "author@example.com", 0);
            verify(erasure, times(field.equals("committer") ? 0 : 1)).erasedAddress(1L, "committer@example.com");
            verify(contributorRepository, times(field.equals("committer") ? 0 : 1))
                    .upsertContributorByNativeUserId(71L, null, "COMMITTER", "Committer", "committer@example.com", 0);
            verify(commitRepository).linkCommitToPullRequests(71L, 1L, List.of(7));
            verify(commitRepository).recordMetadataState(1L, List.of(sha), expected);
            verifyTextWrites(71L, field.equals("authors") || field.equals("committer") ? 0 : 1, HEADLINE, null);
        }

        private static Map<String, Object> withoutAccount(String name, String email) {
            Map<String, Object> actor = new HashMap<>();
            actor.put("name", name);
            actor.put("email", email);
            actor.put("user", null);
            return actor;
        }

        @Test
        void shouldWithholdTheTextOfACommitWhoseErasedCommitterHasNoEmail() {
            String sha = "f".repeat(40);
            Long commitId = 47L;
            commitNeedingEnrichment(sha, commitId);
            when(commitRepository.nativeUserErased(commitId, 2101L)).thenReturn(false);
            when(commitRepository.nativeUserErased(commitId, 2102L)).thenReturn(true);
            Map<String, Object> commitData = Map.of(
                    "oid",
                    sha,
                    "messageHeadline",
                    HEADLINE,
                    "messageBody",
                    BODY,
                    "authors",
                    Map.of(
                            "totalCount",
                            1,
                            "nodes",
                            List.of(actor("Author", "author@example.com", 2101L)),
                            "pageInfo",
                            Map.of("hasNextPage", false)),
                    // GitHub can omit an actor's email; the account alone names the erased person.
                    "committer",
                    Map.of("name", "Erased", "user", Map.of("id", "U_node", "databaseId", 2102L)),
                    "associatedPullRequests",
                    Map.of("nodes", List.of(), "pageInfo", Map.of("hasNextPage", false)));
            respond(Map.of("repository.commit0", commitData));

            service.enrichCommitMetadata(1L, "owner/repo", 1L);

            verify(contributorRepository)
                    .upsertContributorByNativeUserId(commitId, 2101L, "AUTHOR", "Author", "author@example.com", 0);
            verify(contributorRepository, never())
                    .upsertContributorByNativeUserId(anyLong(), eq(2102L), anyString(), any(), any(), anyInt());
            verify(erasure).markActors(commitId, false, false, true);
            verify(erasure, never()).removeEmail(anyLong(), any());
            verifyTextWrites(commitId, 1, null, null);
            verifyTextWrites(commitId, 0, HEADLINE, BODY);
        }

        /** GitHub can return a commit without its committer, who can be an erased person. */
        @Test
        void shouldKeepTheStoredTextWhenGitHubReturnsNoCommitter() {
            String sha = "7".repeat(40);
            Long commitId = 54L;
            commitNeedingEnrichment(sha, commitId);
            respond(Map.of(
                    "repository.commit0",
                    Map.of(
                            "oid",
                            sha,
                            "messageHeadline",
                            HEADLINE,
                            "authors",
                            Map.of(
                                    "totalCount",
                                    1,
                                    "nodes",
                                    List.of(actor("Author", "author@example.com", 3002L)),
                                    "pageInfo",
                                    Map.of("hasNextPage", false)),
                            "associatedPullRequests",
                            Map.of("nodes", List.of(), "pageInfo", Map.of("hasNextPage", false)))));

            service.enrichCommitMetadata(1L, "owner/repo", 1L);

            verify(contributorRepository)
                    .upsertContributorByNativeUserId(commitId, 3002L, "AUTHOR", "Author", "author@example.com", 0);
            verifyTextWrites(commitId, 1, null, null);
            verifyTextWrites(commitId, 0, HEADLINE, null);
        }

        @Test
        void shouldNeverWriteTheTextWhenALaterPageNamesAnErasedCoAuthorWithoutAnAccount() {
            Long commitId = 46L;
            when(commitRepository.nativeUserErased(commitId, 3002L)).thenReturn(false);
            when(commitRepository.nativeUserErased(commitId, 3004L)).thenReturn(false);
            when(commitRepository.nativeUserErased(commitId, 3001L)).thenReturn(true);
            when(commitRepository.providerIdOfCommit(commitId)).thenReturn(1L);
            // An actor without a GitHub account: only the noreply address names the erased person.
            Map<String, Object> remainingAuthors = Map.of(
                    "nodes",
                    List.of(Map.of("name", "Erased", "email", "3001+erased@users.noreply.github.com")),
                    "pageInfo",
                    Map.of("hasNextPage", false));
            respond(Map.of(
                    "repository.commit0",
                    overflowingCommit("e".repeat(40), commitId),
                    "repository.object.authors",
                    remainingAuthors));

            service.enrichCommitMetadata(1L, "owner/repo", 1L);

            verify(contributorRepository)
                    .upsertContributorByNativeUserId(commitId, 3002L, "AUTHOR", "Author", "author@example.com", 0);
            verify(contributorRepository, never())
                    .upsertContributorByNativeUserId(
                            anyLong(), any(), anyString(), any(), eq("3001+erased@users.noreply.github.com"), anyInt());
            verify(erasure).markActors(commitId, false, true, false);
            verify(erasure).removeEmail(1L, "3001+erased@users.noreply.github.com");
            verifyTextWrites(commitId, 1, null, null);
            verifyTextWrites(commitId, 0, HEADLINE, BODY);
        }

        @ParameterizedTest
        @ValueSource(booleans = {true, false})
        void shouldWriteTheTextOfAOnePageCommitOnlyWhileTheFenceHoldsItsLiveActors(boolean held) {
            String sha = "c".repeat(40);
            Long commitId = 49L;
            commitNeedingEnrichment(sha, commitId);
            when(commitRepository.providerIdOfCommit(commitId)).thenReturn(1L);
            when(removals.holdForWrite(any())).thenReturn(held);
            Map<String, Object> commitData = Map.of(
                    "oid",
                    sha,
                    "messageHeadline",
                    HEADLINE,
                    "messageBody",
                    BODY,
                    "authors",
                    Map.of(
                            "totalCount",
                            1,
                            "nodes",
                            List.of(actor("Author", "author@example.com", 2201L)),
                            "pageInfo",
                            Map.of("hasNextPage", false)),
                    "committer",
                    actor("Committer", "committer@example.com", 2202L),
                    "associatedPullRequests",
                    Map.of("nodes", List.of(), "pageInfo", Map.of("hasNextPage", false)));
            respond(Map.of("repository.commit0", commitData));

            int enriched = service.enrichCommitMetadata(1L, "owner/repo", 1L);

            verify(removals)
                    .holdForWrite(List.of(new PersonIdentity(1L, "2201", null), new PersonIdentity(1L, "2202", null)));
            // A refused hold means that an erasure restricted one of them after the check. The failure takes back the
            // contributor rows too, and the next run enriches the commit again.
            assertThat(enriched).isEqualTo(held ? 1 : 0);
            verifyTextWrites(commitId, held ? 1 : 0, HEADLINE, BODY);
            verifyTextWrites(commitId, 0, null, null);
        }

        @Test
        void shouldWriteTheWithheldTextOnceTheLastAuthorPageNamesNoErasedPerson() {
            Long commitId = 48L;
            when(commitRepository.providerIdOfCommit(commitId)).thenReturn(1L);
            when(removals.holdForWrite(any())).thenReturn(true);
            Map<String, Object> remainingAuthors = Map.of(
                    "nodes",
                    List.of(actor("Co-author", "co-author@example.com", 3003L)),
                    "pageInfo",
                    Map.of("hasNextPage", false));
            respond(Map.of(
                    "repository.commit0",
                    overflowingCommit("a".repeat(40), commitId),
                    "repository.object.authors",
                    remainingAuthors));

            service.enrichCommitMetadata(1L, "owner/repo", 1L);

            verify(contributorRepository)
                    .upsertContributorByNativeUserId(
                            commitId, 3003L, "CO_AUTHOR", "Co-author", "co-author@example.com", 1);
            verifyTextWrites(commitId, 1, null, null);
            verifyTextWrites(commitId, 1, HEADLINE, BODY);
            // The hold covers the first-page author, the committer and the later co-author.
            verify(removals)
                    .holdForWrite(List.of(
                            new PersonIdentity(1L, "3002", null),
                            new PersonIdentity(1L, "3003", null),
                            new PersonIdentity(1L, "3004", null)));
        }

        @Test
        void shouldKeepTheStoredTextWhenTheRemainingAuthorPagesCannotBeFetched() {
            Long commitId = 49L;
            ClientGraphQlResponse response =
                    respond(Map.of("repository.commit0", overflowingCommit("b".repeat(40), commitId)));
            // The follow-up gets no authors connection: the remaining authors are unknown.
            when(response.field("repository.object.authors")).thenReturn(mock(ClientResponseField.class));

            service.enrichCommitMetadata(1L, "owner/repo", 1L);

            verify(contributorRepository)
                    .upsertContributorByNativeUserId(commitId, 3002L, "AUTHOR", "Author", "author@example.com", 0);
            verifyTextWrites(commitId, 1, null, null);
            verifyTextWrites(commitId, 0, HEADLINE, BODY);
        }

        /** An erasure committed while the remaining pages were fetched: the hold refuses, and the text stays. */
        @Test
        void shouldKeepTheStoredTextWhenAnActorIsErasedWhileTheRemainingPagesAreFetched() {
            Long commitId = 50L;
            when(commitRepository.providerIdOfCommit(commitId)).thenReturn(1L);
            when(removals.holdForWrite(any())).thenReturn(false);
            respond(Map.of(
                    "repository.commit0",
                    overflowingCommit("c".repeat(40), commitId),
                    "repository.object.authors",
                    Map.of(
                            "nodes",
                            List.of(actor("Co-author", "co-author@example.com", 3003L)),
                            "pageInfo",
                            Map.of("hasNextPage", false))));

            service.enrichCommitMetadata(1L, "owner/repo", 1L);

            verifyTextWrites(commitId, 1, null, null);
            verifyTextWrites(commitId, 0, HEADLINE, BODY);
        }

        @Test
        void shouldKeepTheStoredTextWhenMoreAuthorsExistButNoCursorReachesThem() {
            String sha = "d".repeat(40);
            Long commitId = 51L;
            commitNeedingEnrichment(sha, commitId);
            respond(Map.of(
                    "repository.commit0",
                    Map.of(
                            "oid",
                            sha,
                            "messageHeadline",
                            HEADLINE,
                            "messageBody",
                            BODY,
                            "authors",
                            Map.of(
                                    "totalCount",
                                    11,
                                    "nodes",
                                    List.of(actor("Author", "author@example.com", 3002L)),
                                    "pageInfo",
                                    Map.of("hasNextPage", true)),
                            "associatedPullRequests",
                            Map.of("nodes", List.of(), "pageInfo", Map.of("hasNextPage", false)))));

            service.enrichCommitMetadata(1L, "owner/repo", 1L);

            verify(commitRepository).recordMetadataState(1L, List.of(sha), Commit.MetadataState.FAILED);
            verify(contributorRepository)
                    .upsertContributorByNativeUserId(commitId, 3002L, "AUTHOR", "Author", "author@example.com", 0);
            verifyTextWrites(commitId, 1, null, null);
            verifyTextWrites(commitId, 0, HEADLINE, BODY);
        }

        @Test
        void shouldKeepTheStoredTextWhenTheLastPageHasAnAuthorGitHubCouldNotReturn() {
            Long commitId = 52L;
            respond(Map.of(
                    "repository.commit0",
                    overflowingCommit("9".repeat(40), commitId),
                    "repository.object.authors",
                    Map.of(
                            "nodes",
                            Arrays.<@Nullable Object>asList(actor("Co-author", "co-author@example.com", 3003L), null),
                            "pageInfo",
                            Map.of("hasNextPage", false))));

            service.enrichCommitMetadata(1L, "owner/repo", 1L);

            verify(contributorRepository)
                    .upsertContributorByNativeUserId(
                            commitId, 3003L, "CO_AUTHOR", "Co-author", "co-author@example.com", 1);
            verifyTextWrites(commitId, 1, null, null);
            verifyTextWrites(commitId, 0, HEADLINE, BODY);
        }

        /** A failed text write keeps the stored text and still lets the pull request follow-up link its pages. */
        @Test
        void shouldStillLinkTheRemainingPullRequestsWhenTheWithheldTextCannotBeWritten() {
            String sha = "8".repeat(40);
            Long commitId = 53L;
            commitNeedingEnrichment(sha, commitId);
            when(commitRepository.providerIdOfCommit(commitId)).thenReturn(1L);
            when(removals.holdForWrite(any())).thenThrow(new IllegalStateException("hold failed"));
            Map<String, Object> commitData = Map.of(
                    "oid",
                    sha,
                    "messageHeadline",
                    HEADLINE,
                    "authors",
                    Map.of(
                            "totalCount",
                            2,
                            "nodes",
                            List.of(actor("Author", "author@example.com", 3002L)),
                            "pageInfo",
                            Map.of("hasNextPage", true, "endCursor", "next")),
                    "committer",
                    actor("Committer", "committer@example.com", 3004L),
                    "associatedPullRequests",
                    Map.of(
                            "totalCount",
                            2,
                            "nodes",
                            List.of(Map.of("number", 6)),
                            "pageInfo",
                            Map.of("hasNextPage", true, "endCursor", "more")));
            respond(Map.of(
                    "repository.commit0",
                    commitData,
                    "repository.object.authors",
                    Map.of(
                            "nodes",
                            List.of(actor("Co-author", "co-author@example.com", 3003L)),
                            "pageInfo",
                            Map.of("hasNextPage", false)),
                    "repository.object.associatedPullRequests",
                    Map.of("nodes", List.of(Map.of("number", 7)), "pageInfo", Map.of("hasNextPage", false))));

            service.enrichCommitMetadata(1L, "owner/repo", 1L);

            verifyTextWrites(commitId, 0, HEADLINE, null);
            verify(commitRepository).linkCommitToPullRequests(commitId, 1L, List.of(7));
        }

        /** A commit whose live first author page has more authors to come, with text that names a later co-author. */
        private Map<String, Object> overflowingCommit(String sha, Long commitId) {
            commitNeedingEnrichment(sha, commitId);
            return Map.of(
                    "oid",
                    sha,
                    "messageHeadline",
                    HEADLINE,
                    "messageBody",
                    BODY,
                    "authors",
                    Map.of(
                            "totalCount",
                            2,
                            "nodes",
                            List.of(actor("Author", "author@example.com", 3002L)),
                            "pageInfo",
                            Map.of("hasNextPage", true, "endCursor", "next")),
                    "committer",
                    actor("Committer", "committer@example.com", 3004L),
                    "associatedPullRequests",
                    Map.of("nodes", List.of(), "pageInfo", Map.of("hasNextPage", false)));
        }

        /** Verifies how often enrichment wrote the commit's metadata with this headline and body. */
        private void verifyTextWrites(Long commitId, int writes, @Nullable String headline, @Nullable String body) {
            verify(commitRepository, times(writes))
                    .updateEnrichmentMetadata(
                            eq(commitId),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            text(headline),
                            text(body),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any(),
                            any());
        }

        private static @Nullable String text(@Nullable String value) {
            return value == null ? isNull() : eq(value);
        }

        private Commit commitNeedingEnrichment(String sha, Long commitId) {
            when(commitRepository.findShasForMetadata(1L)).thenReturn(List.of(sha));
            Commit commit = new Commit();
            commit.setId(commitId);
            when(commitRepository.findByShaAndRepositoryId(sha, 1L)).thenReturn(Optional.of(commit));
            return commit;
        }

        @SuppressWarnings("unchecked")
        private ClientGraphQlResponse respond(Map<String, Map<String, Object>> fields) {
            ClientGraphQlResponse response = mock(ClientGraphQlResponse.class);
            when(response.isValid()).thenReturn(true);
            fields.forEach((path, value) -> {
                ClientResponseField field = mock(ClientResponseField.class);
                when(field.getValue()).thenReturn(value);
                when(field.toEntity(any(ParameterizedTypeReference.class))).thenReturn(value);
                when(response.field(path)).thenReturn(field);
            });
            HttpGraphQlClient client = mock(HttpGraphQlClient.class);
            GraphQlClient.RequestSpec requestSpec = mock(GraphQlClient.RequestSpec.class);
            when(client.document(anyString())).thenReturn(requestSpec);
            when(requestSpec.execute()).thenReturn(Mono.just(response));
            when(graphQlClientProvider.forScope(eq(1L), any())).thenReturn(client);
            return response;
        }

        private static Map<String, Object> actor(String name, String email, long databaseId) {
            return Map.of("name", name, "email", email, "user", Map.of("id", "U_node", "databaseId", databaseId));
        }
    }

    @Nested
    class SkipConditions {

        @Test
        void shouldReturnZeroWhenScopeIdNull() {
            int result = service.enrichCommitMetadata(1L, "owner/repo", null);

            assertThat(result).isEqualTo(0);
            verify(commitRepository, never()).findShasForMetadata(anyLong());
        }

        @Test
        void shouldReturnZeroWhenNoCommitsNeedEnrichment() {
            when(commitRepository.findShasForMetadata(1L)).thenReturn(List.of());

            int result = service.enrichCommitMetadata(1L, "owner/repo", 1L);

            assertThat(result).isEqualTo(0);
        }

        @Test
        void shouldReturnZeroWhenAllShasInvalid() {
            when(commitRepository.findShasForMetadata(1L)).thenReturn(List.of("not-a-sha", "also-invalid", "ABC"));

            int result = service.enrichCommitMetadata(1L, "owner/repo", 1L);

            assertThat(result).isEqualTo(0);
        }

        @Test
        void shouldReturnZeroWhenNameWithOwnerInvalid() {
            when(commitRepository.findShasForMetadata(1L)).thenReturn(List.of("a".repeat(40)));

            int result = service.enrichCommitMetadata(1L, "invalid-no-slash", 1L);

            assertThat(result).isEqualTo(0);
        }
    }

    @Nested
    class ShaFiltering {

        @Test
        void shouldFilterInvalidShas() {
            String validSha = "a".repeat(40);
            when(commitRepository.findShasForMetadata(1L)).thenReturn(List.of("invalid-sha", validSha, "too-short"));

            // GraphQL call will fail without a mocked client, returning 0 enriched
            // but the service should not crash
            int result = service.enrichCommitMetadata(1L, "owner/repo", 1L);

            assertThat(result).isGreaterThanOrEqualTo(0);
        }
    }

    @Nested
    class RateLimitHandling {

        @Test
        void shouldAbortWhenRateLimitCriticalAndWaitFails() {
            String validSha = "a".repeat(40);
            when(commitRepository.findShasForMetadata(1L)).thenReturn(List.of(validSha));

            when(graphQlClientProvider.isRateLimitCritical(1L)).thenReturn(true);
            when(graphQlSyncCoordinator.waitForRateLimitIfNeeded(eq(1L), any(), any(), any(), any()))
                    .thenReturn(false);

            int result = service.enrichCommitMetadata(1L, "owner/repo", 1L);

            assertThat(result).isEqualTo(0);
            // Should not attempt any upserts
            verify(contributorRepository, never())
                    .upsertContributorByNativeUserId(anyLong(), any(), any(), any(), any(), anyInt());
        }
    }

    @Nested
    class EnrichmentMetadata {

        @Test
        @SuppressWarnings("unchecked")
        void shouldCallUpdateEnrichmentMetadataForValidResponse() {
            String sha = "a".repeat(40);
            Long repoId = 1L;
            Long scopeId = 1L;
            Long commitId = 42L;

            when(commitRepository.findShasForMetadata(repoId)).thenReturn(List.of(sha));
            when(graphQlClientProvider.isRateLimitCritical(scopeId)).thenReturn(false);

            Commit commit = new Commit();
            commit.setId(commitId);
            when(commitRepository.findByShaAndRepositoryId(sha, repoId)).thenReturn(Optional.of(commit));

            // Build a mock response with enrichment metadata
            Map<String, Object> commitData = Map.ofEntries(
                    Map.entry("oid", sha),
                    Map.entry("additions", 10),
                    Map.entry("deletions", 5),
                    Map.entry("changedFilesIfAvailable", 3),
                    Map.entry("authoredDate", "2025-01-15T10:30:00Z"),
                    Map.entry("committedDate", "2025-01-15T11:00:00Z"),
                    Map.entry("messageHeadline", "feat: add feature"),
                    Map.entry("messageBody", "Detailed description here"),
                    Map.entry("url", "https://github.com/owner/repo/commit/" + sha),
                    Map.entry("signature", Map.of("isValid", true)),
                    Map.entry("authoredByCommitter", true),
                    Map.entry("committedViaWeb", false),
                    Map.entry("parents", Map.of("totalCount", 1)),
                    Map.entry(
                            "authors",
                            Map.of(
                                    "nodes",
                                    List.of(Map.of("name", "Test Author", "email", "test@example.com")),
                                    "pageInfo",
                                    Map.of("hasNextPage", false))),
                    Map.entry("committer", Map.of("name", "Test Author", "email", "test@example.com")),
                    Map.entry(
                            "associatedPullRequests",
                            Map.of("nodes", List.of(), "pageInfo", Map.of("hasNextPage", false))));

            // Mock GraphQL client and response
            ClientResponseField field = mock(ClientResponseField.class);
            when(field.getValue()).thenReturn(commitData);
            when(field.toEntity(any(ParameterizedTypeReference.class))).thenReturn(commitData);

            ClientGraphQlResponse graphQlResponse = mock(ClientGraphQlResponse.class);
            when(graphQlResponse.isValid()).thenReturn(true);
            when(graphQlResponse.field("repository.commit0")).thenReturn(field);

            HttpGraphQlClient client = mock(HttpGraphQlClient.class);
            GraphQlClient.RequestSpec requestSpec = mock(GraphQlClient.RequestSpec.class);
            when(client.document(anyString())).thenReturn(requestSpec);
            when(requestSpec.execute()).thenReturn(Mono.just(graphQlResponse));

            when(graphQlClientProvider.forScope(eq(scopeId), any())).thenReturn(client);

            int result = service.enrichCommitMetadata(repoId, "owner/repo", scopeId);

            assertThat(result).isEqualTo(1);

            // Verify enrichment metadata was updated
            verify(commitRepository)
                    .updateEnrichmentMetadata(
                            eq(commitId),
                            eq(10),
                            eq(5),
                            eq(3),
                            eq(Instant.parse("2025-01-15T10:30:00Z")),
                            eq(Instant.parse("2025-01-15T11:00:00Z")),
                            eq("feat: add feature"),
                            eq("Detailed description here"),
                            eq("https://github.com/owner/repo/commit/" + sha),
                            eq(true),
                            eq(true),
                            eq(false),
                            eq(1),
                            eq(null), // signatureState (not in simple Map.of("isValid", true))
                            eq(null), // signatureWasSignedByGitHub
                            eq(null), // parentShas (parents has no nodes)
                            eq(null), // statusCheckRollupState
                            eq(null) // onBehalfOfLogin
                            );

            // Verify contributor was upserted (primary author)
            verify(contributorRepository)
                    .upsertContributorByNativeUserId(
                            eq(commitId), any(), eq("AUTHOR"), eq("Test Author"), eq("test@example.com"), eq(0));
        }

        @Test
        @SuppressWarnings("unchecked")
        void shouldHandleNullSignatureGracefully() {
            String sha = "b".repeat(40);
            Long repoId = 1L;
            Long scopeId = 1L;
            Long commitId = 43L;

            when(commitRepository.findShasForMetadata(repoId)).thenReturn(List.of(sha));
            when(graphQlClientProvider.isRateLimitCritical(scopeId)).thenReturn(false);

            Commit commit = new Commit();
            commit.setId(commitId);
            when(commitRepository.findByShaAndRepositoryId(sha, repoId)).thenReturn(Optional.of(commit));

            // Response with null signature (unsigned commit)
            Map<String, Object> commitData = new HashMap<>();
            commitData.put("oid", sha);
            commitData.put("additions", 0);
            commitData.put("deletions", 0);
            commitData.put("changedFilesIfAvailable", null);
            commitData.put("authoredDate", "2025-01-15T10:30:00Z");
            commitData.put("committedDate", "2025-01-15T10:30:00Z");
            commitData.put("messageHeadline", "initial commit");
            commitData.put("messageBody", null);
            commitData.put("url", "https://github.com/owner/repo/commit/" + sha);
            commitData.put("signature", null);
            commitData.put("authoredByCommitter", true);
            commitData.put("committedViaWeb", false);
            commitData.put("parents", Map.of("totalCount", 0));
            commitData.put(
                    "authors",
                    Map.of(
                            "nodes",
                            List.of(Map.of("name", "Author", "email", "author@example.com")),
                            "pageInfo",
                            Map.of("hasNextPage", false)));
            commitData.put("committer", Map.of("name", "Author", "email", "author@example.com"));
            commitData.put(
                    "associatedPullRequests", Map.of("nodes", List.of(), "pageInfo", Map.of("hasNextPage", false)));

            // Mock GraphQL client and response
            ClientResponseField field = mock(ClientResponseField.class);
            when(field.getValue()).thenReturn(commitData);
            when(field.toEntity(any(ParameterizedTypeReference.class))).thenReturn(commitData);

            ClientGraphQlResponse graphQlResponse = mock(ClientGraphQlResponse.class);
            when(graphQlResponse.isValid()).thenReturn(true);
            when(graphQlResponse.field("repository.commit0")).thenReturn(field);

            HttpGraphQlClient client = mock(HttpGraphQlClient.class);
            GraphQlClient.RequestSpec requestSpec = mock(GraphQlClient.RequestSpec.class);
            when(client.document(anyString())).thenReturn(requestSpec);
            when(requestSpec.execute()).thenReturn(Mono.just(graphQlResponse));

            when(graphQlClientProvider.forScope(eq(scopeId), any())).thenReturn(client);

            int result = service.enrichCommitMetadata(repoId, "owner/repo", scopeId);

            assertThat(result).isEqualTo(1);

            // signatureValid should be null since signature object was null
            verify(commitRepository)
                    .updateEnrichmentMetadata(
                            eq(commitId),
                            eq(0),
                            eq(0),
                            eq(null), // changedFilesIfAvailable was null
                            eq(Instant.parse("2025-01-15T10:30:00Z")),
                            eq(Instant.parse("2025-01-15T10:30:00Z")),
                            eq("initial commit"),
                            eq(null), // no message body
                            eq("https://github.com/owner/repo/commit/" + sha),
                            eq(null), // signatureValid = null (no signature)
                            eq(true),
                            eq(false),
                            eq(0),
                            eq(null), // signatureState
                            eq(null), // signatureWasSignedByGitHub
                            eq(null), // parentShas
                            eq(null), // statusCheckRollupState
                            eq(null) // onBehalfOfLogin
                            );
        }
    }
}
