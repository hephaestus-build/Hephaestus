package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.commit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.auth.PeopleRegistryService;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.RepositoryRef;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitErasure;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitObservation;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitRepository;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.GitActorRows;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.GitActors;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationRefusedException;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.sync.scm.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasedAddresses;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.graphql.ResponseError;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.ClientResponseField;
import org.springframework.graphql.client.GraphQlClient.RequestSpec;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.core.publisher.Mono;

/**
 * Commit enrichment on PostgreSQL, with only GitHub scripted: GitHub is asked with no transaction open, and each
 * commit's first page commits together with its metadata.
 */
class CommitEnrichmentOutsideTransactionsIntegrationTest extends BaseIntegrationTest {
    private static final long SCOPE_ID = 1L;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private CommitRepository commits;

    @Autowired
    private CommitErasure commitErasure;

    @Autowired
    private GitHubCommitMetadata githubMetadata;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private PeopleRegistryService people;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private ErasedAddresses erasedAddresses;

    // A plain mock, not a @MockitoBean: the service below is built over it, so the shared context stays unchanged.
    private final GitHubGraphQlClientProvider clients = mock(GitHubGraphQlClientProvider.class);
    private final HttpGraphQlClient client = mock(HttpGraphQlClient.class);
    private final ClientGraphQlResponse response = mock(ClientGraphQlResponse.class);
    // Whether a transaction was open each time GitHub was asked.
    private final List<Boolean> askedInTransaction = new ArrayList<>();
    // GitHub's answer for each commit, by its SHA: the service asks for commits in the order the database returns them.
    private final Map<String, ClientResponseField> answers = new HashMap<>();
    private final Map<String, ClientResponseField> pages = new HashMap<>();
    private String request = "";
    private long credentialGeneration;
    // An erasure keeps what recognizes the address, and the other tests share the database and the provider.
    private final String author = "author-" + UUID.randomUUID() + "@example.com";
    private CommitMetadataEnrichmentService service;
    private Repository repository;

    @BeforeEach
    void repositoryAndScriptedGitHub() {
        repository = newRepository();

        when(clients.forScope(eq(SCOPE_ID), any())).thenReturn(client);
        var spec = mock(RequestSpec.class);
        when(client.document(anyString())).thenAnswer(invocation -> {
            request = invocation.getArgument(0);
            return spec;
        });
        when(spec.execute()).thenAnswer(invocation -> {
            askedInTransaction.add(TransactionSynchronizationManager.isActualTransactionActive());
            return Mono.just(response);
        });
        when(response.isValid()).thenReturn(true);
        when(response.field(anyString())).thenAnswer(invocation -> {
            String path = invocation.getArgument(0);
            if (path.startsWith("repository.object.")) {
                var cursor = Pattern.compile("after: \"([^\"]+)\"").matcher(request);
                assertThat(cursor.find()).as("cursor in %s", request).isTrue();
                return pages.get(path + "/" + cursor.group(1));
            }
            return answers.get(requestedSha(path));
        });
        service = service(context.getBean(ErasedCommitActors.class));
    }

    private CommitMetadataEnrichmentService service(ErasedCommitActors erasedActors) {
        return new CommitMetadataEnrichmentService(
                commits,
                githubMetadata,
                context.getBean(PullRequestRepository.class),
                context.getBean(GitActors.class),
                clients,
                context.getBean(GitHubGraphQlSyncCoordinator.class),
                context.getBean(GitHubExceptionClassifier.class),
                SourceWritesFixture.over(
                        new TransactionTemplate(transactionManager),
                        () -> new ConnectionFencingToken(1L, IntegrationKind.GITHUB, 0L, credentialGeneration)),
                erasedActors);
    }

    private Repository newRepository() {
        IdentityProvider provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(
                        () -> providers.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        String name = "enrichment-" + UUID.randomUUID();
        var created = new Repository();
        created.setNativeId(ThreadLocalRandom.current().nextLong(1_000_000_000L, Long.MAX_VALUE));
        created.setName(name);
        created.setNameWithOwner("enrichment/" + name);
        created.setHtmlUrl("https://github.com/enrichment/" + name);
        created.setVisibility(Repository.Visibility.PRIVATE);
        created.setServerId(Objects.requireNonNull(provider.getId()));
        return repositories.save(created);
    }

    @Test
    void shouldRefuseMetadataWhenTheCommitBelongsToAnotherRepository() {
        var other = newRepository();
        long id = commit(sha());

        assertThatThrownBy(() -> jdbc.update(
                        "INSERT INTO github.commit(commit_id, repository_id, metadata_state) VALUES (?, ?, 'FAILED')",
                        id,
                        other.getId()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("sfk_commit_git_commit");
    }

    @Test
    void shouldReadAndFinishOnlyTheRequestedRepositoryEvenWhenAnotherHasTheSameSha() {
        var other = newRepository();
        String sha = sha();
        long local = commit(sha);
        long foreign = commit(other, sha);
        String otherOnly = sha();
        commit(other, otherOnly);
        answer(sha, commitData(sha));

        sync();

        assertThat(state(local)).isEqualTo("COMPLETED");
        assertThat(state(foreign)).isEqualTo("PENDING");
        assertThat(githubMetadata.findShasForMetadata(repository.getId())).isEmpty();
        assertThat(githubMetadata.findShasForMetadata(other.getId())).containsExactly(otherOnly, sha);
    }

    @UnboundEntryPoint
    @Test
    void shouldSelectEveryPushedCommitAgainAfterTheInstallationRefusesTheBatch() {
        var first = sha();
        var second = sha();
        long firstId = storePush(first);
        long secondId = storePush(second);
        when(clients.forScope(eq(SCOPE_ID), any()))
                .thenThrow(new InstallationRefusedException(17L, new IllegalStateException("fixture")))
                .thenReturn(client);

        deliver(pushed(firstId, first));

        verify(clients).forScope(eq(SCOPE_ID), any());
        assertThat(state(firstId)).isEqualTo("PENDING");
        assertThat(state(secondId)).isEqualTo("PENDING");
        assertThat(pending()).containsExactlyInAnyOrder(first, second);
        answer(first, commitData(first));
        answer(second, commitData(second));
        sync();
        assertThat(state(firstId)).isEqualTo("COMPLETED");
        assertThat(state(secondId)).isEqualTo("COMPLETED");
    }

    @UnboundEntryPoint
    @Test
    void shouldKeepAPushedCommitPendingWhenTheInstallationRefusesTheNextAuthorPage() {
        String sha = sha();
        long id = storePush(sha);
        var data = new HashMap<>(commitData(sha));
        data.put("authors", more(Map.of("email", author), "first"));
        answer(sha, data);
        when(clients.forScope(eq(SCOPE_ID), any()))
                .thenReturn(client)
                .thenThrow(new InstallationRefusedException(17L, new IllegalStateException("fixture")))
                .thenReturn(client);

        deliver(pushed(id, sha));

        verify(clients, times(2)).forScope(eq(SCOPE_ID), any());
        assertThat(contributors(id)).containsExactly(author);
        assertThat(state(id)).isEqualTo("PENDING");
        assertThat(pending()).containsExactly(sha);
        pages.put("repository.object.authors/first", field(lastPage(List.of(Map.of("email", "next@example.com")))));
        sync();
        assertThat(state(id)).isEqualTo("COMPLETED");
        assertThat(contributors(id)).containsExactly(author, "next@example.com");
    }

    private long storePush(String sha) {
        return fixtureSql.first().bind().call(() -> storedPush(sha));
    }

    private long storedPush(String sha) {
        var actor = new CommitObservation.Actor(null, author);
        var now = Instant.now();
        new CommitObservation(repository.getId(), sha, "Work", null, now, now, actor, actor)
                .storePush(commits, false, 1);
        return Objects.requireNonNull(commits.findByShaAndRepositoryId(sha, repository.getId())
                .orElseThrow()
                .getId());
    }

    /** A pushed commit is enriched with no transaction open while GitHub answers, and its rows are stored. */
    @UnboundEntryPoint
    @Test
    void shouldAskGitHubWithNoTransactionOpenWhenAPushedCommitIsEnriched() {
        String sha = sha();
        long commitId = commit(sha);
        answer(sha, commitData(sha));

        deliver(pushed(commitId, sha));

        assertThat(askedInTransaction).containsExactly(false);
        assertThat(authors(commitId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT additions FROM git.commit WHERE id = ?", Integer.class, commitId))
                .isEqualTo(10);
    }

    /**
     * The next run retries a commit whose write failed. The other commit
     * of the same batch is stored whole.
     */
    @Test
    void shouldLeaveACommitForTheNextRunWhenItsWriteFails() {
        String stored = sha();
        String refused = sha();
        long storedId = commit(stored);
        long refusedId = commit(refused);
        // A missing committer would keep the stored text without attempting to write the headline.
        var committer = Map.of("name", "Test Committer", "email", "committer@example.com");
        var complete = new HashMap<>(commitData(stored));
        complete.put("committer", committer);
        answer(stored, complete);
        // PostgreSQL rejects the NUL character in the second headline.
        var unstorable = new HashMap<>(commitData(refused));
        unstorable.put("committer", committer);
        unstorable.put("messageHeadline", "invalid\u0000subject");
        // Without a committer the text stays as it is stored, and nothing of it is written.
        unstorable.put("committer", Map.of("name", "Committer", "email", "committer@example.com"));
        answer(refused, unstorable);

        service.enrichCommitMetadata(repository.getId(), repository.getNameWithOwner(), SCOPE_ID);

        assertThat(authors(storedId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT message FROM git.commit WHERE id = ?", String.class, storedId))
                .isEqualTo("feat: add feature");
        assertThat(jdbc.queryForObject("SELECT message FROM git.commit WHERE id = ?", String.class, refusedId))
                .isEqualTo("Work");
        assertThat(state(refusedId)).isEqualTo("FAILED");
        assertThat(authors(refusedId))
                .as("the author row rolled back with the failed metadata update")
                .isZero();
        assertThat(githubMetadata.findShasForMetadata(repository.getId())).containsExactly(refused);
    }

    /** GitHub names an erased author on a commit without a link: their part goes, and the committer's row is stored. */
    @Test
    void shouldRemoveTheErasedAuthorsPartAndStoreTheCommitterWhenGitHubNamesTheAuthor() {
        String sha = sha();
        long commitId = commit(sha);
        jdbc.update(
                "INSERT INTO git.commit_file(commit_id,filename,change_type,additions,deletions,changes)"
                        + " VALUES (?,'secret-plan.md','ADDED',1,0,1)",
                commitId);
        long erased = ThreadLocalRandom.current().nextLong(1_000_000_000L, Long.MAX_VALUE);
        databaseTestUtils.erase(Objects.requireNonNull(repository.getServerId()), Long.toString(erased), null);
        var answer = new HashMap<>(commitData(sha));
        answer.put(
                "authors",
                lastPage(List.of(Map.of("name", "Gone", "email", author, "user", Map.of("databaseId", erased)))));
        answer.put("committer", Map.of("name", "Committer", "email", "committer@example.com"));
        answer(sha, answer);

        service.enrichCommitMetadata(repository.getId(), repository.getNameWithOwner(), SCOPE_ID);

        assertThat(jdbc.queryForMap("""
                        SELECT c.message, a.email AS author_email, b.email AS committer_email, c.additions,
                            a.erased AS author_erased, b.erased AS committer_erased
                        FROM git.commit c
                        JOIN git.commit_actor ca ON ca.commit_id=c.id AND ca.role='AUTHOR'
                        JOIN git.actor a ON a.id=ca.actor_id
                        JOIN git.commit_actor cb ON cb.commit_id=c.id AND cb.role='COMMITTER'
                        JOIN git.actor b ON b.id=cb.actor_id WHERE c.id=?
                        """, commitId))
                .containsEntry("message", "")
                .containsEntry("author_email", null)
                .containsEntry("additions", 10)
                .containsEntry("author_erased", true)
                .containsEntry("committer_erased", false);
        assertThat(jdbc.queryForList(
                        "SELECT role || ' ' || email FROM git.commit_actor ca JOIN git.actor a ON a.id=ca.actor_id WHERE ca.commit_id = ? AND NOT a.erased",
                        String.class,
                        commitId))
                .containsExactly("COMMITTER committer@example.com");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM git.commit_file WHERE commit_id = ?", Long.class, commitId))
                .isZero();
    }

    /** The person closed their GitHub account too, and the repository is read again from the start. */
    @Test
    void shouldKeepAnErasedPersonOffCommitsThatAreReadAgainWhenGitHubNamesNoAccountForTheirEmail() {
        long provider = Objects.requireNonNull(repository.getServerId());
        long nativeId = ThreadLocalRandom.current().nextLong(1_000_000_000L, Long.MAX_VALUE);
        long account = people.ensureHuman(new PersonIdentity(provider, Long.toString(nativeId), null), "Gone")
                .requireAccountId();
        long user = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO provider_user(provider_user_key,server_id,login,type) VALUES (?,?,?,'USER') RETURNING id",
                Long.class,
                nativeId,
                provider,
                "gone-" + nativeId));
        // The person wrote with a second address too, which a colleague has on their profile.
        String shared = "shared-" + nativeId + "@example.com";
        var actors = new GitActorRows(jdbc);
        actors.link(commit(sha()), "AUTHOR", user);
        long sharedCommit = commit(sha());
        jdbc.update("""
                INSERT INTO git.actor(repository_id,server_id,name,email)
                SELECT id, server_id, '', ? FROM git.repository WHERE id=?
                """, shared, repository.getId());
        jdbc.update("""
                UPDATE git.commit_actor SET actor_id=(SELECT id FROM git.actor WHERE repository_id=? AND email=?)
                WHERE commit_id=? AND role='AUTHOR'
                """, repository.getId(), shared, sharedCommit);
        actors.link(sharedCommit, "AUTHOR", user);
        jdbc.update(
                "INSERT INTO provider_user(provider_user_key,server_id,login,type,email) VALUES (?,?,?,'USER',?)",
                nativeId - 1,
                provider,
                "colleague-" + nativeId,
                shared);

        personData.eraseForAccount(account);
        assertThat(erasedAddresses.isErased(provider, author)).isTrue();
        assertThat(erasedAddresses.isErased(provider, shared))
                .as("the address of the colleague")
                .isFalse();
        jdbc.update("DELETE FROM git.commit WHERE repository_id = ?", repository.getId());
        String sha = sha();
        long again = commit(sha);
        var answer = new HashMap<>(commitData(sha));
        answer.put("committer", Map.of("name", "Committer", "email", "committer@example.com"));
        answer(sha, answer);
        service.enrichCommitMetadata(repository.getId(), repository.getNameWithOwner(), SCOPE_ID);

        assertThat(jdbc.queryForMap("""
                        SELECT c.message, a.email AS author_email, b.email AS committer_email, c.additions,
                            a.erased AS author_erased, b.erased AS committer_erased
                        FROM git.commit c
                        JOIN git.commit_actor ca ON ca.commit_id=c.id AND ca.role='AUTHOR'
                        JOIN git.actor a ON a.id=ca.actor_id
                        JOIN git.commit_actor cb ON cb.commit_id=c.id AND cb.role='COMMITTER'
                        JOIN git.actor b ON b.id=cb.actor_id WHERE c.id=?
                        """, again))
                .containsEntry("message", "")
                .containsEntry("author_email", null)
                .containsEntry("committer_email", "committer@example.com")
                .containsEntry("author_erased", true);
        assertThat(jdbc.queryForList(
                        "SELECT role || ' ' || name || ' ' || email FROM git.commit_actor ca JOIN git.actor a ON a.id=ca.actor_id WHERE ca.commit_id = ? AND NOT a.erased",
                        String.class,
                        again))
                .containsExactly("COMMITTER Committer committer@example.com");
        assertThat(jdbc.queryForObject("SELECT c::text FROM git.commit c WHERE id = ?", String.class, again))
                .as("the whole row")
                .doesNotContain(author);
    }

    /**
     * No contributor row can ever be stored for a commit whose only person is erased, so a missing row must not make
     * each push and each sync ask GitHub again. The first question stays: its answer brings the pull request links.
     */
    @Test
    void shouldAskGitHubOnlyOnceAboutACommitWhoseOnlyPersonIsErased() {
        String sha = sha();
        long commitId = commit(sha);
        commitErasure.markActors(commitId, true, false, true);
        long erased = ThreadLocalRandom.current().nextLong(1_000_000_000L, Long.MAX_VALUE);
        databaseTestUtils.erase(Objects.requireNonNull(repository.getServerId()), Long.toString(erased), null);
        Map<String, Object> person =
                Map.of("name", "Gone", "email", "gone@example.com", "user", Map.of("databaseId", erased));
        var answer = new HashMap<>(commitData(sha));
        answer.put("authors", lastPage(List.of(person)));
        answer.put("committer", person);
        answer.put("parents", Map.of("totalCount", 0, "nodes", List.of()));
        answer(sha, answer);

        service.enrichCommitMetadata(repository.getId(), repository.getNameWithOwner(), SCOPE_ID);
        assertThat(askedInTransaction).as("the first question").hasSize(1);
        service.enrichCommitMetadata(repository.getId(), repository.getNameWithOwner(), SCOPE_ID);

        assertThat(askedInTransaction).as("no second question").hasSize(1);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM git.commit_actor ca JOIN git.actor a ON a.id=ca.actor_id WHERE ca.commit_id = ? AND NOT a.erased",
                        Long.class,
                        commitId))
                .isZero();
    }

    @Test
    void shouldRetryFromTheStartWhenAnAuthorPageFailsAfterAnotherPageCommitted() {
        String sha = sha();
        long id = commit(sha);
        var data = new HashMap<>(commitData(sha));
        data.put("authors", more(Map.of("email", author), "first"));
        answer(sha, data);
        pages.put("repository.object.authors/first", field(more(Map.of("email", "second@example.com"), "second")));
        pages.put("repository.object.authors/second", mock(ClientResponseField.class));

        sync();
        assertThat(state(id)).isEqualTo("FAILED");
        assertThat(contributors(id)).containsExactly(author, "second@example.com");

        pages.put("repository.object.authors/second", field(lastPage(List.of(Map.of("email", "third@example.com")))));
        sync();
        assertThat(state(id)).isEqualTo("COMPLETED");
        assertThat(contributors(id)).containsExactly(author, "second@example.com", "third@example.com");
        sync();
        assertThat(askedInTransaction).hasSize(6).containsOnly(false);
    }

    @Test
    void shouldSkipAnUnansweredCoAuthorAndKeepTheNextOrdinalUntilACleanRead() {
        String sha = sha();
        long id = commit(sha);
        var data = new HashMap<>(commitData(sha));
        data.put("authors", more(Map.of("email", author), "more"));
        answer(sha, data);
        Map<String, Object> second = new HashMap<>();
        second.put("email", "second@example.com");
        second.put("user", null);
        pages.put(
                "repository.object.authors/more",
                field(lastPage(List.of(second, Map.of("email", "third@example.com")))));
        var error = mock(ResponseError.class);
        when(error.getParsedPath()).thenReturn(List.of("repository", "object", "authors", "nodes", 0, "user"));
        when(response.getErrors()).thenReturn(List.of(error));

        sync();
        assertThat(state(id)).isEqualTo("FAILED");
        assertThat(contributors(id)).containsExactly(author, "third@example.com");
        assertThat(jdbc.queryForList(
                        "SELECT ordinal FROM git.commit_actor ca JOIN git.actor a ON a.id=ca.actor_id WHERE ca.commit_id = ? AND NOT a.erased AND role<>'COMMITTER' AND email<>'' ORDER BY ordinal",
                        Integer.class,
                        id))
                .containsExactly(0, 2);

        when(response.getErrors()).thenReturn(List.of());
        sync();
        assertThat(state(id)).isEqualTo("COMPLETED");
        assertThat(contributors(id)).containsExactly(author, "second@example.com", "third@example.com");
    }

    @Test
    void shouldStoreLaterPagesAfterACredentialChangeAndConfirmBothListsOnTheNextSync() {
        String sha = sha();
        long id = commit(sha);
        var data = new HashMap<>(commitData(sha));
        data.put("authors", more(Map.of("email", author), "more"));
        data.put("associatedPullRequests", more(Map.of("number", 1), "links"));
        answer(sha, data);
        pages.put("repository.object.authors/more", field(lastPage(List.of(Map.of("email", "second@example.com")))));
        pages.put("repository.object.associatedPullRequests/links", field(lastPage(List.of(Map.of("number", 2)))));
        when(clients.isRateLimitCritical(SCOPE_ID)).thenAnswer(call -> {
            // Replace the credential before each follow-up request of the first batch.
            if (askedInTransaction.size() == 1 || askedInTransaction.size() == 2) credentialGeneration++;
            return false;
        });

        sync();
        assertThat(askedInTransaction).hasSize(3);
        assertThat(contributors(id)).containsExactly(author, "second@example.com");
        assertThat(state(id)).isEqualTo("PENDING");
        sync();
        assertThat(state(id)).isEqualTo("COMPLETED");
        assertThat(contributors(id)).containsExactly(author, "second@example.com");
    }

    @Test
    void shouldRetryWhenOnlyThePullRequestPageHasNoCursor() {
        String sha = sha();
        long id = commit(sha);
        var data = new HashMap<>(commitData(sha));
        data.put("associatedPullRequests", more(Map.of("number", 1), "first"));
        answer(sha, data);
        pages.put(
                "repository.object.associatedPullRequests/first",
                field(Map.of("nodes", List.of(Map.of("number", 2)), "pageInfo", Map.of("hasNextPage", true))));
        sync();
        assertThat(state(id)).isEqualTo("FAILED");
        pages.put("repository.object.associatedPullRequests/first", field(lastPage(List.of(Map.of("number", 2)))));
        sync();
        assertThat(state(id)).isEqualTo("COMPLETED");
        assertThat(askedInTransaction).hasSize(4);
    }

    @Test
    void shouldStopAtThePageLimitWhenMorePullRequestsRemain() {
        String sha = sha();
        long id = commit(sha);
        var data = new HashMap<>(commitData(sha));
        data.put("authors", lastPage(List.of()));
        data.put("associatedPullRequests", more(Map.of("number", 1), "1"));
        answer(sha, data);
        for (int page = 1; page <= 10; page++) {
            pages.put(
                    "repository.object.associatedPullRequests/" + page,
                    field(more(Map.of("number", page + 1), Integer.toString(page + 1))));
        }
        sync();
        assertThat(state(id)).isEqualTo("PAGE_LIMIT");
        sync();
        assertThat(askedInTransaction).hasSize(11);
    }

    @UnboundEntryPoint
    @Test
    void shouldKeepTheStoredAuthorEvenWhenALateFailureArrives() {
        String sha = sha();
        long id = commit(sha);
        var data = new HashMap<>(commitData(sha));
        data.put("authors", lastPage(List.of(Map.of("name", "No email"))));
        answer(sha, data);
        sync();
        fixtureSql
                .first()
                .bind()
                .run(() -> githubMetadata.recordMetadataState(
                        repository.getId(), List.of(sha), GitHubCommitMetadata.State.FAILED));
        sync();
        deliver(pushed(id, sha));
        assertThat(state(id)).isEqualTo("COMPLETED");
        assertThat(contributors(id)).containsExactly(author);
        assertThat(askedInTransaction).hasSize(1);
    }

    @Test
    void shouldLeaveCompletedMetadataAloneWhenAnErasureRemovesTheOnlyContributor() {
        long provider = Objects.requireNonNull(repository.getServerId());
        long nativeId = ThreadLocalRandom.current().nextLong(1_000_000_000L, Long.MAX_VALUE);
        long account = people.ensureHuman(new PersonIdentity(provider, Long.toString(nativeId), null), "Gone")
                .requireAccountId();
        jdbc.update(
                "INSERT INTO provider_user(provider_user_key,server_id,login,type) VALUES (?,?,?,'USER')",
                nativeId,
                provider,
                "gone-" + nativeId);
        String sha = sha();
        long id = commit(sha);
        var data = new HashMap<>(commitData(sha));
        data.put("authors", lastPage(List.of(Map.of("email", author, "user", Map.of("databaseId", nativeId)))));
        answer(sha, data);
        sync();
        assertThat(contributors(id)).containsExactly(author);
        personData.eraseForAccount(account);
        assertThat(contributors(id)).isEmpty();
        sync();
        assertThat(askedInTransaction).hasSize(1);
        assertThat(state(id)).isEqualTo("COMPLETED");
        assertThat(contributors(id)).isEmpty();
    }

    @Test
    void shouldKeepAnErasedAddressOffARetriedAuthorPage() {
        String sha = sha();
        long id = commit(sha);
        var data = new HashMap<>(commitData(sha));
        data.put("authors", more(Map.of("email", author), "more"));
        data.put("committer", Map.of("name", "Committer"));
        answer(sha, data);
        pages.put("repository.object.authors/more", mock(ClientResponseField.class));
        sync();
        assertThat(state(id)).isEqualTo("FAILED");

        String erased = "gone-" + UUID.randomUUID() + "@example.com";
        erasedAddresses.keep(Objects.requireNonNull(repository.getServerId()), erased);
        pages.put("repository.object.authors/more", field(lastPage(List.of(Map.of("email", erased)))));
        sync();
        assertThat(state(id)).isEqualTo("COMPLETED");
        assertThat(contributors(id)).containsExactly(author);
        assertThat(jdbc.queryForObject("SELECT message FROM git.commit WHERE id = ?", String.class, id))
                .isEmpty();
    }

    /** An erasure waits for the writes that are open when it starts, so only a check inside the write cannot miss it. */
    @Test
    void shouldCheckTheAuthorsOfEachPageInTheTransactionThatStoresThem() {
        String sha = sha();
        long id = commit(sha);
        var data = new HashMap<>(commitData(sha));
        data.put("authors", more(Map.of("email", author), "more"));
        data.put("committer", Map.of("name", "Committer"));
        answer(sha, data);
        pages.put("repository.object.authors/more", field(lastPage(List.of(Map.of("email", "second@example.com")))));
        var actors = context.getBean(ErasedCommitActors.class);
        var checks = new ArrayList<String>();
        service = service(mock(ErasedCommitActors.class, call -> {
            if (call.getMethod().getName().equals("erased")) {
                checks.add(call.getArgument(2) + " " + TransactionSynchronizationManager.isActualTransactionActive());
            }
            return call.getMethod().invoke(actors, call.getArguments());
        }));

        sync();

        assertThat(checks).contains(author + " true", "second@example.com true").noneMatch(it -> it.endsWith("false"));
        assertThat(contributors(id)).containsExactly(author, "second@example.com");
    }

    @Test
    void shouldReadNewCommitsBeforeFailedCommits() {
        String fresh = sha();
        commit(fresh);
        String failed = sha();
        commit(failed);
        githubMetadata.recordMetadataState(repository.getId(), List.of(failed), GitHubCommitMetadata.State.FAILED);
        assertThat(githubMetadata.findShasForMetadata(repository.getId())).containsExactly(fresh, failed);
    }

    private void sync() {
        fixtureSql
                .first()
                .bind()
                .run(() -> service.enrichCommitMetadata(repository.getId(), repository.getNameWithOwner(), SCOPE_ID));
    }

    private List<String> pending() {
        return fixtureSql.read(rows -> githubMetadata.findShasForMetadata(repository.getId()));
    }

    /** The publisher delivers the event in its organization, after the commit. */
    private void deliver(ScmDomainEvent.CommitCreated event) {
        var listener = transactional(new CommitEnrichmentEventListener(service));
        fixtureSql.first().bind().run(() -> listener.onCommitCreated(event));
    }

    private @Nullable String state(long id) {
        return jdbc.queryForObject(
                "SELECT coalesce(g.metadata_state, 'PENDING') FROM git.commit c LEFT JOIN github.commit g ON g.commit_id = c.id WHERE c.id = ?",
                String.class,
                id);
    }

    private List<@Nullable String> contributors(long id) {
        return jdbc.queryForList(
                "SELECT email FROM git.commit_actor ca JOIN git.actor a ON a.id=ca.actor_id WHERE ca.commit_id = ? AND NOT a.erased AND role<>'COMMITTER' AND email<>'' ORDER BY ordinal",
                String.class,
                id);
    }

    private static Map<String, Object> lastPage(List<?> nodes) {
        return Map.of("nodes", nodes, "pageInfo", Map.of("hasNextPage", false));
    }

    private static Map<String, Object> more(Map<String, ?> node, String cursor) {
        return Map.of("nodes", List.of(node), "pageInfo", Map.of("hasNextPage", true, "endCursor", cursor));
    }

    /** Applies the listener's own {@code @Transactional}, as its Spring proxy does. */
    private CommitEnrichmentEventListener transactional(CommitEnrichmentEventListener listener) {
        TransactionManager manager = transactionManager;
        var factory = new ProxyFactory(listener);
        factory.setProxyTargetClass(true);
        factory.addAdvice(new TransactionInterceptor(manager, new AnnotationTransactionAttributeSource()));
        return (CommitEnrichmentEventListener) factory.getProxy();
    }

    private ScmDomainEvent.CommitCreated pushed(long commitId, String sha) {
        var ref = new RepositoryRef(repository.getId(), repository.getNameWithOwner(), "main");
        var eventContext = new EventContext(
                UUID.randomUUID(),
                Instant.now(),
                SCOPE_ID,
                ref,
                DataSource.WEBHOOK,
                "push",
                UUID.randomUUID().toString(),
                IdentityProviderType.GITHUB,
                null);
        var data = new ScmEventPayload.CommitData(commitId, sha, "Work", Instant.now(), 0, 0, 0, repository.getId());
        return new ScmDomainEvent.CommitCreated(data, eventContext);
    }

    private void answer(String sha, Map<String, Object> commitData) {
        answers.put(sha, field(commitData));
    }

    @SuppressWarnings("unchecked")
    private static ClientResponseField field(Map<String, Object> commitData) {
        var field = mock(ClientResponseField.class);
        when(field.getValue()).thenReturn(commitData);
        when(field.toEntity(any(ParameterizedTypeReference.class))).thenReturn(commitData);
        return field;
    }

    /** The SHA that the request names under the alias of {@code path}, such as {@code repository.commit0}. */
    private String requestedSha(String path) {
        String alias = path.substring(path.lastIndexOf('.') + 1);
        var named =
                Pattern.compile("\\b" + alias + ": object\\(oid: \"(\\w+)\"").matcher(request);
        assertThat(named.find()).as("%s in the request", alias).isTrue();
        return named.group(1);
    }

    private Map<String, Object> commitData(String sha) {
        return Map.ofEntries(
                Map.entry("oid", sha),
                Map.entry("additions", 10),
                Map.entry("deletions", 5),
                Map.entry("messageHeadline", "feat: add feature"),
                Map.entry("authors", lastPage(List.of(Map.of("name", "Test Author", "email", author)))),
                Map.entry("associatedPullRequests", lastPage(List.of())));
    }

    private long commit(String sha) {
        return commit(repository, sha);
    }

    private long commit(Repository repository, String sha) {
        return fixtureSql.first().bind().call(() -> storedCommit(repository, sha));
    }

    private long storedCommit(Repository repository, String sha) {
        Instant now = Instant.now();
        commits.upsertCommit(
                new CommitObservation(
                        repository.getId(),
                        sha,
                        "Work",
                        null,
                        now,
                        now,
                        new CommitObservation.Actor(null, author),
                        new CommitObservation.Actor(null, "committer@example.com")),
                0,
                0,
                0,
                now,
                false,
                false);
        return Objects.requireNonNull(commits.findByShaAndRepositoryId(sha, repository.getId())
                .orElseThrow()
                .getId());
    }

    private int authors(long commitId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM git.commit_actor ca JOIN git.actor a ON a.id=ca.actor_id WHERE ca.commit_id = ? AND NOT a.erased AND role = 'AUTHOR' AND name='Test Author'",
                Integer.class,
                commitId));
    }

    private static String sha() {
        byte[] bytes = new byte[20];
        ThreadLocalRandom.current().nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}
