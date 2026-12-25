package de.tum.cit.aet.hephaestus.work.scm.github.commit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.PeopleRegistryService;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasedAddresses;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitContributorRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.ErasedCommitActors;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.EventContext;
import de.tum.cit.aet.hephaestus.work.scm.events.RepositoryRef;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventPayload;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlSyncCoordinator;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.core.ParameterizedTypeReference;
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
 * commit's rows commit together or not at all.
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
    private RepositoryRepository repositories;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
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
    private String request = "";
    // An erasure keeps what recognizes the address, and the other tests share the database and the provider.
    private final String author = "author-" + UUID.randomUUID() + "@example.com";
    private CommitMetadataEnrichmentService service;
    private Repository repository;

    @BeforeEach
    void repositoryAndScriptedGitHub() {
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
        created.setProviderId(Objects.requireNonNull(provider.getId()));
        repository = repositories.save(created);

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
        when(response.field(anyString()))
                .thenAnswer(invocation -> answers.get(requestedSha(invocation.getArgument(0))));
        service = new CommitMetadataEnrichmentService(
                commits,
                context.getBean(CommitContributorRepository.class),
                clients,
                context.getBean(GitHubGraphQlSyncCoordinator.class),
                context.getBean(GitHubExceptionClassifier.class),
                SourceWritesFixture.over(new TransactionTemplate(transactionManager)),
                context.getBean(ErasedCommitActors.class));
    }

    /** A pushed commit is enriched with no transaction open while GitHub answers, and its rows are stored. */
    @Test
    void shouldAskGitHubWithNoTransactionOpenWhenAPushedCommitIsEnriched() {
        String sha = sha();
        long commitId = commit(sha);
        answer(sha, commitData(sha, "VALID"));
        var listener = transactional(new CommitEnrichmentEventListener(service));

        listener.onCommitCreated(pushed(commitId, sha));

        assertThat(askedInTransaction).containsExactly(false);
        assertThat(authors(commitId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT additions FROM git_commit WHERE id = ?", Integer.class, commitId))
                .isEqualTo(10);
    }

    /**
     * A commit whose write fails keeps no contributor row, so the next run enriches it again. The other commit
     * of the same batch is stored whole.
     */
    @Test
    void shouldLeaveACommitForTheNextRunWhenItsWriteFails() {
        String stored = sha();
        String refused = sha();
        long storedId = commit(stored);
        long refusedId = commit(refused);
        answer(stored, commitData(stored, "VALID"));
        // A signature state longer than its column: the metadata update of this commit fails.
        answer(refused, commitData(refused, "X".repeat(40)));

        service.enrichCommitMetadata(repository.getId(), repository.getNameWithOwner(), SCOPE_ID);

        assertThat(authors(storedId)).isEqualTo(1);
        assertThat(authors(refusedId))
                .as("the author row rolled back with the failed metadata update")
                .isZero();
        assertThat(commits.findShasWithoutContributorsByRepositoryId(repository.getId()))
                .containsExactly(refused);
    }

    /** GitHub names an erased author on a commit without a link: their part goes, and the committer's row is stored. */
    @Test
    void shouldRemoveTheErasedAuthorsPartAndStoreTheCommitterWhenGitHubNamesTheAuthor() {
        String sha = sha();
        long commitId = commit(sha);
        jdbc.update(
                "INSERT INTO commit_file_change(commit_id,filename,change_type,additions,deletions,changes)"
                        + " VALUES (?,'secret-plan.md','ADDED',1,0,1)",
                commitId);
        long erased = ThreadLocalRandom.current().nextLong(1_000_000_000L, Long.MAX_VALUE);
        databaseTestUtils.erase(Objects.requireNonNull(repository.getProviderId()), Long.toString(erased), null);
        var answer = new HashMap<>(commitData(sha, "VALID"));
        answer.put(
                "authors",
                Map.of(
                        "nodes",
                        List.of(Map.of("name", "Gone", "email", author, "user", Map.of("databaseId", erased)))));
        answer.put("committer", Map.of("name", "Committer", "email", "committer@example.com"));
        answer(sha, answer);

        service.enrichCommitMetadata(repository.getId(), repository.getNameWithOwner(), SCOPE_ID);

        assertThat(jdbc.queryForMap(
                        "SELECT message, author_email, additions, author_erased, committer_erased FROM git_commit WHERE id = ?",
                        commitId))
                .containsEntry("message", "")
                .containsEntry("author_email", null)
                .containsEntry("additions", 10)
                .containsEntry("author_erased", true)
                .containsEntry("committer_erased", false);
        assertThat(jdbc.queryForList(
                        "SELECT role || ' ' || email FROM commit_contributor WHERE commit_id = ?",
                        String.class,
                        commitId))
                .containsExactly("COMMITTER committer@example.com");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM commit_file_change WHERE commit_id = ?", Long.class, commitId))
                .isZero();
    }

    /** The person closed their GitHub account too, and the repository is read again from the start. */
    @Test
    void shouldKeepAnErasedPersonOffCommitsThatAreReadAgainWhenGitHubNamesNoAccountForTheirEmail() {
        long provider = Objects.requireNonNull(repository.getProviderId());
        long nativeId = ThreadLocalRandom.current().nextLong(1_000_000_000L, Long.MAX_VALUE);
        long account = people.ensureHuman(new PersonIdentity(provider, Long.toString(nativeId), null), "Gone")
                .requireAccountId();
        long user = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO \"user\"(native_id,provider_id,login,type) VALUES (?,?,?,'USER') RETURNING id",
                Long.class,
                nativeId,
                provider,
                "gone-" + nativeId));
        // The person wrote with a second address too, which a colleague has on their profile.
        String shared = "shared-" + nativeId + "@example.com";
        jdbc.update("UPDATE git_commit SET author_id = ? WHERE id = ?", user, commit(sha()));
        jdbc.update("UPDATE git_commit SET author_id = ?, author_email = ? WHERE id = ?", user, shared, commit(sha()));
        jdbc.update(
                "INSERT INTO \"user\"(native_id,provider_id,login,type,email) VALUES (?,?,?,'USER',?)",
                nativeId - 1,
                provider,
                "colleague-" + nativeId,
                shared);

        personData.eraseForAccount(account);
        assertThat(erasedAddresses.isErased(provider, author)).isTrue();
        assertThat(erasedAddresses.isErased(provider, shared))
                .as("the address of the colleague")
                .isFalse();
        jdbc.update("DELETE FROM git_commit WHERE repository_id = ?", repository.getId());
        String sha = sha();
        long again = commit(sha);
        var answer = new HashMap<>(commitData(sha, "VALID"));
        answer.put("committer", Map.of("name", "Committer", "email", "committer@example.com"));
        answer(sha, answer);
        service.enrichCommitMetadata(repository.getId(), repository.getNameWithOwner(), SCOPE_ID);

        assertThat(jdbc.queryForMap(
                        "SELECT message, author_email, committer_email, author_erased FROM git_commit WHERE id = ?",
                        again))
                .containsEntry("message", "")
                .containsEntry("author_email", null)
                .containsEntry("committer_email", "committer@example.com")
                .containsEntry("author_erased", true);
        assertThat(jdbc.queryForList(
                        "SELECT role || ' ' || name || ' ' || email FROM commit_contributor WHERE commit_id = ?",
                        String.class,
                        again))
                .containsExactly("COMMITTER Committer committer@example.com");
        assertThat(jdbc.queryForObject("SELECT c::text FROM git_commit c WHERE id = ?", String.class, again))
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
        commits.markErased(commitId, true, false, true);
        long erased = ThreadLocalRandom.current().nextLong(1_000_000_000L, Long.MAX_VALUE);
        databaseTestUtils.erase(Objects.requireNonNull(repository.getProviderId()), Long.toString(erased), null);
        Map<String, Object> person =
                Map.of("name", "Gone", "email", "gone@example.com", "user", Map.of("databaseId", erased));
        var answer = new HashMap<>(commitData(sha, "VALID"));
        answer.put("authors", Map.of("nodes", List.of(person)));
        answer.put("committer", person);
        answer.put("parents", Map.of("totalCount", 0, "nodes", List.of()));
        answer(sha, answer);

        service.enrichCommitMetadata(repository.getId(), repository.getNameWithOwner(), SCOPE_ID);
        assertThat(askedInTransaction).as("the first question").hasSize(1);
        service.enrichCommitMetadata(repository.getId(), repository.getNameWithOwner(), SCOPE_ID);

        assertThat(askedInTransaction).as("no second question").hasSize(1);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM commit_contributor WHERE commit_id = ?", Long.class, commitId))
                .isZero();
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
        var data = new ScmEventPayload.CommitData(
                commitId, sha, "Work", Instant.now(), 0, 0, 0, null, null, null, repository.getId());
        return new ScmDomainEvent.CommitCreated(data, eventContext);
    }

    @SuppressWarnings("unchecked")
    private void answer(String sha, Map<String, Object> commitData) {
        var field = mock(ClientResponseField.class);
        when(field.getValue()).thenReturn(commitData);
        when(field.toEntity(any(ParameterizedTypeReference.class))).thenReturn(commitData);
        answers.put(sha, field);
    }

    /** The SHA that the request names under the alias of {@code path}, such as {@code repository.commit0}. */
    private String requestedSha(String path) {
        String alias = path.substring(path.lastIndexOf('.') + 1);
        var named =
                Pattern.compile("\\b" + alias + ": object\\(oid: \"(\\w+)\"").matcher(request);
        assertThat(named.find()).as("%s in the request", alias).isTrue();
        return named.group(1);
    }

    private Map<String, Object> commitData(String sha, String signatureState) {
        return Map.ofEntries(
                Map.entry("oid", sha),
                Map.entry("additions", 10),
                Map.entry("deletions", 5),
                Map.entry("messageHeadline", "feat: add feature"),
                Map.entry("signature", Map.of("isValid", true, "state", signatureState)),
                Map.entry("authors", Map.of("nodes", List.of(Map.of("name", "Test Author", "email", author)))),
                Map.entry("associatedPullRequests", Map.of("nodes", List.of())));
    }

    private long commit(String sha) {
        Instant now = Instant.now();
        commits.upsertCommit(
                sha,
                "Work",
                null,
                repository.getHtmlUrl() + "/commit/" + sha,
                now,
                now,
                0,
                0,
                0,
                now,
                repository.getId(),
                null,
                null,
                author,
                "committer@example.com",
                null,
                false);
        return Objects.requireNonNull(commits.findByShaAndRepositoryId(sha, repository.getId())
                .orElseThrow()
                .getId());
    }

    private int authors(long commitId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM commit_contributor WHERE commit_id = ? AND role = 'AUTHOR'",
                Integer.class,
                commitId));
    }

    private static String sha() {
        byte[] bytes = new byte[20];
        ThreadLocalRandom.current().nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }
}
