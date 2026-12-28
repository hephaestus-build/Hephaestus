package de.tum.cit.aet.hephaestus.work.scm.github.pullrequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonRemovals;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasedAddresses;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.OccasionHistory;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitAuthorResolver;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitContributorRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitDetails;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitDetailsPersister;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitErasure;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.CommitRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.ErasedCommitActors;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.identity.CommitIdentityResolutionRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.DataSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.commit.CommitAuthorEnrichmentService;
import de.tum.cit.aet.hephaestus.work.scm.github.commit.CommitMetadataEnrichmentService;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.GitHubGraphQlConfig;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequest.dto.GitHubBranchRefDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequest.dto.GitHubPullRequestDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.user.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.SourceReadAudience;
import de.tum.cit.aet.hephaestus.work.spi.StartedReviews;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.json.JacksonJsonDecoder;
import org.springframework.http.codec.json.JacksonJsonEncoder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** The commits that GitHub lists for a pull request, and the enrichment that follows them in the same sync. */
class GitHubPullRequestCommitsIntegrationTest extends BaseIntegrationTest {
    /** As exact as the dates of GitHub, so a date reads back from the database as it was written. */
    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.SECONDS);

    private static final Instant LONG_AGO = NOW.minus(Duration.ofDays(500));
    private static final Pattern LIST = Pattern.compile(
            "pr(\\d+): pullRequest\\(number: \\d+\\) \\{ headRefOid baseRefName commits\\(first: 100(?:, after: \"(\\d+)\")?");
    private static final Pattern COMMIT = Pattern.compile("(commit\\d+): object\\(oid: \"(\\w+)\"");
    /** Each test has its own rows. */
    private static final AtomicLong NEXT = new AtomicLong(961_940_000L);

    private record Person(long id, String login) {
        private String email() {
            return login + "@example.com";
        }
    }

    /** What GitHub knows of one commit. */
    private record OnGitHub(
            String sha, Person author, @Nullable Person coAuthor, Person committer) {}

    /** What GitHub answers for one pull request. */
    private record Listed(String head, String base, int total, List<OnGitHub> commits) {}

    /** Where a commit names a person. */
    private enum Place {
        AUTHOR,
        CO_AUTHOR,
        COMMITTER
    }

    @Autowired
    private ApplicationContext context;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private PullRequestRepository pullRequests;

    @Autowired
    private CommitRepository commits;

    @Autowired
    private UserRepository users;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private ScmItemSourceAccess access;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private GitHubPullRequestProcessor processor;

    @Autowired
    private CommitDetailsPersister captures;

    @Autowired
    private PersonRemovals removals;

    @Autowired
    private ErasedAddresses erasedAddresses;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    private final Map<Integer, Listed> lists = new HashMap<>();
    private final Map<String, OnGitHub> onGitHub = new HashMap<>();
    /** The pull requests that each list request named. */
    private final List<List<Integer>> asked = new ArrayList<>();

    private Runnable whileGitHubAnswers = () -> {};
    /** GitHub answers that no account owns the email of this person. */
    private @Nullable Person withoutAccount;

    private int neverAnswered = -1;
    private int mostInOneCall = Integer.MAX_VALUE;
    private boolean accountsFail;
    private String document = "";

    private final long id = NEXT.getAndAdd(1_000);
    private final String fullName = "commits/listed-" + id;
    private int observations;
    private final Person ada = new Person(id + 1, "ada-" + id);
    private final Person grace = new Person(id + 2, "grace-" + id);

    private JsonMapper json = JsonMapper.builder().build();
    private GitHubGraphQlClientProvider clients;
    private ErasedCommitActors erased;
    private GitHubPullRequestCommitSyncService service;
    private CommitAuthorEnrichmentService people;
    private CommitMetadataEnrichmentService metadata;
    private IdentityProvider provider;
    private Repository repository;
    private long workspaceId;

    @BeforeEach
    void aConnectedRepository() {
        provider = IdentityProviderFixtures.gitHub(providers);
        Workspace workspace = workspace(id);
        workspaceId = Objects.requireNonNull(workspace.getId());
        repository = new Repository();
        repository.setNativeId(id + 3);
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setName("listed-" + id);
        repository.setNameWithOwner(fullName);
        repository.setHtmlUrl("https://github.com/" + fullName);
        repository.setVisibility(Repository.Visibility.PRIVATE);
        repository = repositories.save(repository);
        monitors.save(WorkspaceTestFixtures.repositoryMonitor(workspace, fullName, repository.getNativeId()));

        HttpGraphQlClient gitHub = gitHub();
        HttpGraphQlClient client = mock(HttpGraphQlClient.class);
        when(client.document(anyString())).thenAnswer(call -> {
            document = call.getArgument(0);
            return gitHub.document(document);
        });
        clients = mock(GitHubGraphQlClientProvider.class);
        when(clients.forScope(eq(workspaceId), any())).thenReturn(client);
        var sourceWrites = context.getBean(SourceWrites.class);
        erased = context.getBean(ErasedCommitActors.class);
        var contributors = context.getBean(CommitContributorRepository.class);
        var coordinator = context.getBean(GitHubGraphQlSyncCoordinator.class);
        var classifier = context.getBean(GitHubExceptionClassifier.class);
        service = service();
        people = new CommitAuthorEnrichmentService(
                commits,
                contributors,
                context.getBean(CommitIdentityResolutionRepository.class),
                context.getBean(CommitAuthorResolver.class),
                context.getBean(CommitErasure.class),
                clients,
                coordinator,
                classifier,
                context.getBean(GitHubUserProcessor.class),
                sourceWrites,
                context,
                Clock.systemUTC());
        metadata = new CommitMetadataEnrichmentService(
                commits, contributors, clients, coordinator, classifier, sourceWrites, erased);
    }

    private Workspace workspace(long installationId) {
        return WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.installationWorkspace(installationId, "all-commits-" + installationId),
                installationId);
    }

    private GitHubPullRequestCommitSyncService service() {
        return new GitHubPullRequestCommitSyncService(
                pullRequests,
                commits,
                users,
                erased,
                clients,
                context.getBean(SourceWrites.class),
                context.getBean(GitHubSyncProperties.class),
                new SyncSchedulerProperties(true, 7, "0 0 3 * * *", 15, null, null),
                context.getBean(StartedReviews.class));
    }

    /** A fork or a deleted branch keeps the commits out of the clone, and no commit names such a pull request. */
    @Test
    void shouldStoreAndLinkTheCommitsOfAPullRequestThatWasClosedWithoutAMerge() {
        users.save(TestUserFactory.createUser(ada.id(), ada.login(), provider));
        users.save(TestUserFactory.createUser(grace.id(), grace.login(), provider));
        PullRequest closed = pullRequest(1, Issue.State.CLOSED, NOW);
        lists(closed, commit("a"), commit("b"));

        sync();

        assertThat(linked(closed)).containsExactly(sha("a"), sha("b"));
        assertThat(sign(closed)).isEqualTo(sha("b"));
        assertThat(jdbc.queryForMap(
                        "SELECT message, message_body, html_url, additions FROM git_commit WHERE sha = ? AND repository_id = ?",
                        sha("a"),
                        repository.getId()))
                .containsEntry("message", "Headline")
                .containsEntry("message_body", "Body")
                .containsEntry("html_url", "https://github.com/" + fullName + "/commit/" + sha("a"))
                .containsEntry("additions", 7);
        assertThat(contributors(sha("a")))
                .containsExactlyInAnyOrder("AUTHOR " + ada.login(), "COMMITTER " + grace.login());
        assertThat(jdbc.queryForList(
                        "SELECT u.login FROM git_commit c JOIN \"user\" u ON u.id = c.author_id WHERE c.repository_id = ?"
                                + " AND c.sha = ?",
                        String.class,
                        repository.getId(),
                        sha("a")))
                .containsExactly(ada.login());
        assertThat(ofTheWorkspace("activity_event")).isZero();
    }

    @Test
    void shouldLinkCommitsThatWereReadBeforeThePullRequestOpened() {
        lists(pullRequest(1, Issue.State.OPEN, NOW), commit("a"));
        sync();
        var stored = jdbc.queryForMap("SELECT * FROM git_commit WHERE repository_id = ?", repository.getId());
        PullRequest later = pullRequest(2, Issue.State.OPEN, NOW);
        lists(later, commit("a"));

        service.readCommits(workspaceId, repository, null);

        assertThat(linked(later)).containsExactly(sha("a"));
        assertThat(jdbc.queryForMap("SELECT * FROM git_commit WHERE repository_id = ?", repository.getId()))
                .isEqualTo(stored);
    }

    @Test
    void shouldReadAListOfSeveralPagesToItsEnd() {
        PullRequest long_ = pullRequest(1, Issue.State.OPEN, NOW);
        lists(long_, commits("c", 230));

        service.readCommits(workspaceId, repository, null);

        assertThat(asked).hasSize(3);
        assertThat(linked(long_)).hasSize(230);
        assertThat(sign(long_)).isEqualTo(sha("c229"));
    }

    /** The second list is as long as the first one and holds its head, but its second page starts one commit later. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldStoreNothingWhenTheListChangesBetweenTwoPages(boolean byAPush) {
        PullRequest changing = pullRequest(1, Issue.State.OPEN, NOW);
        lists(changing, commits("c", 150));
        List<OnGitHub> second = new ArrayList<>(List.of(commits("c", 150)));
        second.removeFirst();
        if (byAPush) second.add(commit("pushed"));
        else second.add(120, commit("not-in-the-new-target"));
        whileGitHubAnswers = () -> lists.put(
                1, new Listed(second.getLast().sha(), byAPush ? "main" : "release", 150, List.copyOf(second)));

        service.readCommits(workspaceId, repository, null);

        assertThat(asked).hasSize(2);
        assertThat(sign(changing)).isNull();
        assertThat(storedCommits()).isZero();
    }

    @Test
    void shouldStoreNothingOfAListThatHoldsFewerCommitsThanGitHubCounts() {
        PullRequest partial = pullRequest(1, Issue.State.OPEN, NOW);
        lists(partial, commit("a"), commit("b"));
        lists.put(1, new Listed(sha("b"), "main", 3, List.of(commit("a"), commit("b"))));

        sync();

        assertThat(sign(partial)).isNull();
        assertThat(storedCommits()).isZero();
        assertThat(unread()).containsExactly(1);
    }

    @Test
    void shouldStoreNothingOfAListWithoutTheHead() {
        PullRequest odd = pullRequest(1, Issue.State.OPEN, NOW);
        lists.put(1, new Listed(head(odd), "main", 1, List.of(commit("a"))));

        sync();

        assertThat(sign(odd)).isNull();
        assertThat(storedCommits()).isZero();
    }

    /** GitHub counts 416 commits and lists 250 of them. The stored count is unknown here, so it cannot say so. */
    @Test
    void shouldAskOnlyOnceForAListThatGitHubDoesNotGiveWhole() {
        PullRequest huge = pullRequest(1, Issue.State.OPEN, NOW);
        assertThat(huge.countsKnown()).isFalse();
        lists.put(1, new Listed(head(huge), "main", 416, List.of(commit("a"))));

        sync();
        sync();

        assertThat(asked).containsExactly(List.of(1));
        assertThat(sign(huge)).isNull();
        assertThat(storedCommits()).isZero();

        push(huge, "shorter");
        lists.put(1, new Listed(sha("shorter"), "main", 1, List.of(commit("shorter"))));
        sync();

        assertThat(sign(huge)).isEqualTo(sha("shorter"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "head_ref_oid = 'newer'",
                "base_ref_name = 'release'",
                "deleted_at = now()",
                "deleted_at = now(), retired = true"
            })
    void shouldStoreNothingWhenThePullRequestIsAnotherOneByThen(String change) {
        PullRequest changing = pullRequest(1, Issue.State.OPEN, NOW);
        lists(changing, commit("a"));
        whileGitHubAnswers = () -> jdbc.update("UPDATE issue SET " + change + " WHERE id = ?", changing.getId());

        sync();

        assertThat(asked).containsExactly(List.of(1));
        assertThat(sign(changing)).isNull();
        assertThat(storedCommits()).isZero();
    }

    /** With another target the list is another one, and the head is the same. */
    @ParameterizedTest
    @ValueSource(ints = {2, 416})
    void shouldReadTheListAgainForAnotherTarget(int total) {
        PullRequest stacked = pullRequest(1, Issue.State.OPEN, NOW);
        lists(stacked, commit("a"), commit("b"));
        lists.put(1, new Listed(sha("b"), "main", total, List.of(commit("a"), commit("b"))));
        service.readCommits(workspaceId, repository, null);
        assertThat(sign(stacked)).isEqualTo(total == 2 ? sha("b") : null);

        observe(stacked, "main", null);
        assertThat(unread()).as("the same target").isEmpty();
        observe(stacked, "release", null);

        assertThat(sign(stacked)).isNull();
        assertThat(unread()).containsExactly(1);
    }

    @Test
    void shouldKnowThatAPullRequestHasNoCommits() {
        PullRequest empty = pullRequest(1, Issue.State.CLOSED, NOW);
        lists(empty);

        sync();
        sync();

        assertThat(asked).containsExactly(List.of(1));
        assertThat(sign(empty)).isEqualTo(empty.getHeadRefOid());
    }

    @Test
    void shouldReadTheListAgainAfterAPush() {
        PullRequest pushed = pullRequest(1, Issue.State.OPEN, NOW);
        lists(pushed, commit("a"));
        sync();
        push(pushed, "b");
        assertThat(sign(pushed)).as("the sign names the old head").isNotEqualTo(sha("b"));
        lists.put(1, new Listed(sha("b"), "main", 2, List.of(commit("a"), commit("b"))));

        sync();

        assertThat(linked(pushed)).containsExactly(sha("a"), sha("b"));
        assertThat(sign(pushed)).isEqualTo(sha("b"));
    }

    /** An old pull request gets its commits when an event started a review of it here, and nothing else happens. */
    @Test
    void shouldReadOldPullRequestsOnlyWhenAnEventStartedTheirReview() {
        PullRequest reviewed = pullRequest(1, Issue.State.CLOSED, LONG_AGO);
        PullRequest withheld = pullRequest(2, Issue.State.CLOSED, LONG_AGO);
        PullRequest untouched = pullRequest(3, Issue.State.CLOSED, LONG_AGO);
        PullRequest reviewedElsewhere = pullRequest(4, Issue.State.CLOSED, LONG_AGO);
        PullRequest deleted = pullRequest(5, Issue.State.CLOSED, LONG_AGO);
        for (PullRequest each : List.of(reviewed, withheld, untouched, reviewedElsewhere, deleted))
            lists(each, commit("of-" + each.getNumber()));
        event(item(reviewed), "STARTED");
        event(item(withheld), "WITHHELD");
        long elsewhere = Objects.requireNonNull(workspace(id + 4).getId());
        event(item(elsewhere, reviewedElsewhere), "STARTED");
        event(item(deleted), "STARTED");
        jdbc.update("UPDATE issue SET deleted_at = now() WHERE id = ?", deleted.getId());
        long events = ofTheWorkspace("item_event");

        sync();

        assertThat(asked).containsExactly(List.of(1));
        assertThat(linked(reviewed)).containsExactly(sha("of-1"));
        assertThat(ofTheWorkspace("item_event")).isEqualTo(events);
        assertThat(ofTheWorkspace("review")).isZero();
        assertThat(ofTheWorkspace("activity_event")).isZero();
    }

    /** The window reaches back to the last whole pass when that is longer ago than the first window. */
    @Test
    void shouldReadWhatChangedSinceTheLastSyncAlsoWhenThatIsLongAgo() {
        PullRequest missed = pullRequest(1, Issue.State.CLOSED, NOW.minus(Duration.ofDays(20)));
        lists(missed, commit("a"));

        service.readCommits(workspaceId, repository, NOW.minus(Duration.ofDays(1)));
        assertThat(asked).isEmpty();
        service.readCommits(workspaceId, repository, NOW.minus(Duration.ofDays(30)));

        assertThat(linked(missed)).containsExactly(sha("a"));
    }

    /** GitHub fails each call that names the second pull request. */
    @Test
    void shouldReadTheOthersWhenOnePullRequestAlwaysFails() {
        for (int number = 1; number <= 3; number++)
            lists(pullRequest(number, Issue.State.OPEN, NOW), commit("of-" + number));
        neverAnswered = 2;

        sync();

        assertThat(linked(stored(1))).containsExactly(sha("of-1"));
        assertThat(linked(stored(3))).containsExactly(sha("of-3"));
        assertThat(sign(stored(2))).isNull();
    }

    /** Six common calls fail one after the other, and each is followed by the calls of its own pull requests. */
    @Test
    void shouldReadEachPullRequestInOneRunAlsoWhenTheCommonCallsFail() {
        for (int number = 1; number <= 101; number++) lists(pullRequest(number, Issue.State.OPEN, NOW));
        mostInOneCall = 1;

        service.readCommits(workspaceId, repository, null);

        assertThat(asked).hasSize(6 + 101 - 1);
        assertThat(unread()).isEmpty();
    }

    @Test
    void shouldStopAfterAFewFailedCalls() {
        for (int number = 1; number <= 10; number++) pullRequest(number, Issue.State.OPEN, NOW);
        neverAnswered = 0;

        service.readCommits(workspaceId, repository, null);

        assertThat(asked).hasSize(3);
    }

    @Test
    void shouldAskNothingWhenTheRateLimitIsCritical() {
        lists(pullRequest(1, Issue.State.OPEN, NOW), commit("a"));
        when(clients.isRateLimitCritical(workspaceId)).thenReturn(true);

        service.readCommits(workspaceId, repository, null);

        assertThat(asked).isEmpty();
    }

    /** What GitHub answered to a connection that ended by then. */
    @Test
    void shouldStoreNothingWhenTheConnectionWasReplacedWhileGitHubAnswered() {
        PullRequest pullRequest = pullRequest(1, Issue.State.OPEN, NOW);
        lists(pullRequest, commit("a"));
        whileGitHubAnswers = () -> assertThat(jdbc.update(
                        "UPDATE connection SET lifecycle_generation = lifecycle_generation + 1 WHERE workspace_id = ?",
                        workspaceId))
                .isOne();

        assertThatThrownBy(() -> service.readCommits(workspaceId, repository, null))
                .isInstanceOf(ConnectionEndedException.class);

        assertThat(sign(pullRequest)).isNull();
        assertThat(storedCommits()).isZero();
    }

    /** An erased person whose account GitHub cannot name just then looks like a person without an account. */
    @Test
    void shouldStoreNothingOfAnAnswerWithErrors() {
        PullRequest pullRequest = pullRequest(1, Issue.State.OPEN, NOW);
        databaseTestUtils.erase(Objects.requireNonNull(provider.getId()), Long.toString(ada.id()), null);
        lists(pullRequest, commit("a"));
        accountsFail = true;

        service.readCommits(workspaceId, repository, null);

        assertThat(asked).isNotEmpty();
        assertThat(sign(pullRequest)).isNull();
        assertThat(storedCommits()).isZero();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepOneCommitAndRecordNoActivityWhenAListedCommitIsCaptured(boolean mergeFirst) {
        lists(pullRequest(1, Issue.State.OPEN, NOW), commit("a"));
        PullRequest merged = pullRequest(2, Issue.State.OPEN, LONG_AGO);
        service.readCommits(workspaceId, repository, null);
        assertThat(storedCommits()).isOne();
        assertThat(commitActs()).isZero();
        Runnable merge = () -> observe(merged, "main", commit("a"));
        Runnable clone = () -> capture(commit("a"));

        (mergeFirst ? merge : clone).run();
        assertThat(storedCommits()).isOne();
        assertThat(commitActs()).isZero();
        (mergeFirst ? clone : merge).run();
        merge.run();

        assertThat(storedCommits()).isOne();
        assertThat(commitActs()).isZero();
    }

    /** Git and GitHub keep an erased person, so the list and the enrichment both bring them again. */
    @ParameterizedTest
    @EnumSource(Place.class)
    void shouldNotBringAnErasedPersonBack(Place place) {
        PullRequest pullRequest = pullRequest(1, Issue.State.CLOSED, NOW);
        databaseTestUtils.erase(Objects.requireNonNull(provider.getId()), Long.toString(ada.id()), null);
        lists(pullRequest, commitWith(ada, place));

        service.readCommits(workspaceId, repository, null);
        assertThat(traces(ada)).as("after the list").isEmpty();
        assertThat(linked(pullRequest)).containsExactly(sha("a"));
        enrich();

        assertThat(traces(ada)).as("after the enrichment").isEmpty();
        assertThat(traces(grace)).as("the other person keeps their part").isNotEmpty();
        boolean wrote = place == Place.AUTHOR || place == Place.CO_AUTHOR;
        assertThat(jdbc.queryForObject(
                        "SELECT authored_text_erased FROM git_commit WHERE repository_id = ?",
                        Boolean.class,
                        repository.getId()))
                .isEqualTo(wrote);
        // The enrichment brings no text to a commit that names an erased person.
        assertThat(jdbc.queryForObject(
                        "SELECT message FROM git_commit WHERE repository_id = ?", String.class, repository.getId()))
                .isEmpty();
        assertThat(!access.partlyErased(List.of(item(pullRequest))).isEmpty()).isEqualTo(wrote);
    }

    /** The list can be the first answer that names the person beside the email, and no later step asks about it again. */
    @Test
    void shouldRemoveAnErasedPersonFromTheCommitsThatWereStoredBefore() {
        User other = users.save(TestUserFactory.createUser(grace.id(), grace.login(), provider));
        PullRequest pullRequest = pullRequest(1, Issue.State.CLOSED, NOW);
        lists(pullRequest, commit("a"));
        storeAsAClone(commit("a"));
        storeAsAClone(commit("b"));
        jdbc.update(
                "UPDATE git_commit SET author_id = ? WHERE repository_id = ? AND sha = ?",
                other.getId(),
                repository.getId(),
                sha("a"));
        databaseTestUtils.erase(Objects.requireNonNull(provider.getId()), Long.toString(ada.id()), null);

        service.readCommits(workspaceId, repository, null);

        assertThat(linked(pullRequest)).containsExactly(sha("a"));
        assertThat(traces(ada)).as("on the listed commit and on another one").isEmpty();
        assertThat(jdbc.queryForList(
                        "SELECT author_id FROM git_commit WHERE repository_id = ?", Long.class, repository.getId()))
                .containsOnlyNulls();
        assertThat(jdbc.queryForList(
                        "SELECT committer_email FROM git_commit WHERE repository_id = ?",
                        String.class,
                        repository.getId()))
                .containsOnly(grace.email());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRemoveAnErasedPersonWhomAListNamesThatGitHubDoesNotGiveWhole(boolean account) {
        PullRequest huge = pullRequest(1, Issue.State.OPEN, NOW);
        lists.put(1, new Listed(head(huge), "main", 416, List.of(commit("a"))));
        storeAsAClone(commit("a"));
        if (account) databaseTestUtils.erase(Objects.requireNonNull(provider.getId()), Long.toString(ada.id()), null);
        else {
            erasedAddresses.keep(Objects.requireNonNull(provider.getId()), ada.email());
            withoutAccount = ada;
        }

        service.readCommits(workspaceId, repository, null);

        assertThat(traces(ada)).isEmpty();
        assertThat(linked(huge)).as("the list stays unread").isEmpty();
    }

    @ParameterizedTest
    @EnumSource(Place.class)
    void shouldNotBringAnErasedPersonBackWhenGitHubNamesNoAccountForTheirEmail(Place gone) {
        PullRequest pullRequest = pullRequest(1, Issue.State.CLOSED, NOW);
        erasedAddresses.keep(Objects.requireNonNull(provider.getId()), ada.email());
        withoutAccount = ada;
        lists(pullRequest, commitWith(ada, gone));

        service.readCommits(workspaceId, repository, null);
        assertThat(linked(pullRequest)).containsExactly(sha("a"));
        assertThat(traces(ada)).as("after the list").isEmpty();
        enrich();

        assertThat(traces(ada)).as("after the enrichment").isEmpty();
        assertThat(traces(grace)).as("the other person keeps their part").isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRemoveAnErasedPersonWithoutAnAccountFromAStoredCommit(boolean author) {
        PullRequest pullRequest = pullRequest(1, Issue.State.CLOSED, NOW);
        OnGitHub listed = commitWith(ada, author ? Place.AUTHOR : Place.COMMITTER);
        storeAsAClone(listed);
        erasedAddresses.keep(Objects.requireNonNull(provider.getId()), ada.email());
        withoutAccount = ada;
        lists(pullRequest, listed);

        service.readCommits(workspaceId, repository, null);

        assertThat(linked(pullRequest)).containsExactly(sha("a"));
        assertThat(traces(ada)).isEmpty();
        assertThat(traces(grace)).as("the other person keeps their part").isNotEmpty();
    }

    @Test
    void shouldNotStoreAPersonWhoIsErasedWhileGitHubAnswers() {
        PullRequest pullRequest = pullRequest(1, Issue.State.CLOSED, NOW);
        lists(pullRequest, commit("a"));
        whileGitHubAnswers =
                () -> databaseTestUtils.erase(Objects.requireNonNull(provider.getId()), Long.toString(ada.id()), null);

        service.readCommits(workspaceId, repository, null);

        assertThat(linked(pullRequest)).containsExactly(sha("a"));
        assertThat(traces(ada)).isEmpty();
    }

    /** An erasure that starts while the list is stored waits, and then finds the commits. */
    @Test
    void shouldHoldThePeopleOfTheListWhileItIsStored() {
        PullRequest pullRequest = pullRequest(1, Issue.State.CLOSED, NOW);
        lists(pullRequest, commit("a"));
        var refusals = new AtomicInteger();
        erased = new ErasedCommitActors(commits, removals, context.getBean(CommitErasure.class)) {
            @Override
            public Set<Long> holdAndFindErased(long providerId, Collection<Long> accounts) {
                Set<Long> found = super.holdAndFindErased(providerId, accounts);
                for (Person person : List.of(ada, grace))
                    CompletableFuture.runAsync(() -> admitAnErasure(providerId, person))
                            .exceptionally(failure -> {
                                if (NestedExceptionUtils.getMostSpecificCause(failure) instanceof SQLException refused
                                        && "55P03".equals(refused.getSQLState())) refusals.incrementAndGet();
                                return null;
                            })
                            .join();
                return found;
            }
        };

        service().readCommits(workspaceId, repository, null);

        assertThat(refusals).hasValue(2);
        assertThat(linked(pullRequest)).containsExactly(sha("a"));
    }

    private void admitAnErasure(long providerId, Person person) {
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL lock_timeout = '50ms'");
            removals.holdForErasure(List.of(new PersonIdentity(providerId, Long.toString(person.id()), null)));
        });
    }

    /** The signature of GitHub names the login of the signer, and the sync does not even ask for it. */
    @Test
    void shouldNotAskGitHubWhoSignedACommit() {
        lists(pullRequest(1, Issue.State.CLOSED, NOW), commit("a"));

        service.readCommits(workspaceId, repository, null);
        assertThat(document).doesNotContain("sign");
        metadata.enrichCommitMetadata(repository.getId(), fullName, workspaceId);

        assertThat(document).contains("signature").doesNotContain("signer");
    }

    /** A commit of the list holds before any enrichment what a commit of the clone holds after it. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepTheChangeOfAPersonWithNoAiOrABlockFromAiReads(boolean fromTheList) {
        Account account = account(ada);
        PullRequest pullRequest = pullRequest(1, Issue.State.CLOSED, NOW);
        lists(pullRequest, commit("a"));
        ItemRef item = item(pullRequest);
        if (fromTheList) {
            service.readCommits(workspaceId, repository, null);
        } else {
            storeAsAClone(commit("a"));
            commits.linkPullRequestToCommits(repository.getId(), pullRequest.getNativeId(), List.of(sha("a")));
            enrich();
        }
        assertThat(withheld(item)).isFalse();

        jdbc.update("UPDATE account SET ai_choice = 'NO_AI', ai_choice_at = now() WHERE id = ?", account.getId());
        assertThat(withheld(item)).isTrue();
        jdbc.update("UPDATE account SET ai_choice = 'CLOUD', ai_choice_at = now() WHERE id = ?", account.getId());
        assertThat(withheld(item)).isFalse();
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", account.getId());
        assertThat(withheld(item)).isTrue();
    }

    private boolean withheld(ItemRef item) {
        return !access.partlyWithheld(List.of(item), SourceReadAudience.PROCESSING)
                .isEmpty();
    }

    private void sync() {
        service.readCommits(workspaceId, repository, null);
        enrich();
    }

    /** What the sync runs after the lists. */
    private void enrich() {
        people.enrichCommitAuthors(
                repository.getId(), fullName, workspaceId, Objects.requireNonNull(provider.getId()), repository);
        metadata.enrichCommitMetadata(repository.getId(), fullName, workspaceId);
    }

    private PullRequest pullRequest(int number, Issue.State state, Instant updatedAt) {
        PullRequest pullRequest = new PullRequest();
        pullRequest.setNativeId(id + 100 + number);
        pullRequest.setProviderId(Objects.requireNonNull(provider.getId()));
        pullRequest.setNumber(number);
        pullRequest.setTitle("Pull request " + number);
        pullRequest.setState(state);
        pullRequest.setHtmlUrl("https://github.com/" + fullName + "/pull/" + number);
        pullRequest.setHeadRefOid(sha("head-" + number));
        pullRequest.setBaseRefName("main");
        pullRequest.setCreatedAt(updatedAt);
        pullRequest.setUpdatedAt(updatedAt);
        pullRequest.setRepository(repository);
        return pullRequests.saveAndFlush(pullRequest);
    }

    private PullRequest stored(int number) {
        return pullRequests
                .findByRepositoryIdAndNumber(repository.getId(), number)
                .orElseThrow();
    }

    private void push(PullRequest pullRequest, String head) {
        pullRequest.setHeadRefOid(sha(head));
        jdbc.update("UPDATE issue SET head_ref_oid = ? WHERE id = ?", sha(head), pullRequest.getId());
    }

    /** What the sync stores of the pull request itself, with a merge commit if it has one. */
    private void observe(PullRequest pullRequest, String target, @Nullable OnGitHub mergeCommit) {
        Instant now = NOW.plusSeconds(++observations);
        var info = mergeCommit == null
                ? null
                : new GitHubPullRequestDTO.MergeCommitInfo(
                        mergeCommit.sha(), "Headline", null, null, NOW, NOW, 1, 1, 1, null, null, null, null);
        processor.process(
                new GitHubPullRequestDTO(
                        pullRequest.getNativeId(),
                        null,
                        "node",
                        pullRequest.getNumber(),
                        pullRequest.getTitle(),
                        null,
                        mergeCommit == null ? "open" : "closed",
                        pullRequest.getHtmlUrl(),
                        pullRequest.getCreatedAt(),
                        now,
                        mergeCommit == null ? null : now,
                        mergeCommit == null ? null : now,
                        null, // mergedBy
                        mergeCommit == null ? null : mergeCommit.sha(),
                        false,
                        mergeCommit != null,
                        null, // mergeable
                        false,
                        null, // additions
                        null, // deletions
                        null, // changedFiles
                        null, // commits
                        null, // commentsCount
                        0,
                        null, // author
                        null, // assignees
                        null, // requestedReviewers
                        null, // labels
                        null, // milestone
                        new GitHubBranchRefDTO("feature", head(pullRequest), null),
                        new GitHubBranchRefDTO(target, sha(target), null),
                        null, // repository
                        null, // reviewDecision
                        null, // mergeStateStatus
                        null, // isMergeable
                        false,
                        info,
                        null, // headChecks
                        null, // closingIssueNumbers
                        null // requestedTeams
                        ),
                ProcessingContext.forSync(workspaceId, repository, IdentityProviderType.GITHUB));
    }

    private void capture(OnGitHub commit) {
        captures.persist(
                new CommitDetails(
                        commit.sha(),
                        "Headline",
                        null,
                        commit.author().login(),
                        commit.author().email(),
                        NOW,
                        commit.committer().login(),
                        commit.committer().email(),
                        NOW,
                        1,
                        1,
                        1,
                        List.of(),
                        List.of(),
                        "Headline"),
                repository,
                new CommitDetailsPersister.Origin(
                        workspaceId, DataSource.GRAPHQL_SYNC, IdentityProviderType.GITHUB, sha -> sha, email -> null),
                EventSteps.untracked());
    }

    private long commitActs() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM activity_event WHERE workspace_id = ? AND event_type = 'COMMIT_CREATED'",
                Long.class,
                workspaceId));
    }

    private static String head(PullRequest pullRequest) {
        return Objects.requireNonNull(pullRequest.getHeadRefOid());
    }

    /** GitHub lists the commits, and the last one is the head. */
    private void lists(PullRequest pullRequest, OnGitHub... commits) {
        if (commits.length > 0) {
            String head = commits[commits.length - 1].sha();
            pullRequest.setHeadRefOid(head);
            jdbc.update("UPDATE issue SET head_ref_oid = ? WHERE id = ?", head, pullRequest.getId());
        }
        lists.put(pullRequest.getNumber(), new Listed(head(pullRequest), "main", commits.length, List.of(commits)));
    }

    private OnGitHub commit(String name) {
        return known(new OnGitHub(sha(name), ada, null, grace));
    }

    private OnGitHub[] commits(String name, int count) {
        return IntStream.range(0, count).mapToObj(i -> commit(name + i)).toArray(OnGitHub[]::new);
    }

    /** A commit that names {@code person} at one place, and Grace at the others. */
    private OnGitHub commitWith(Person person, Place place) {
        return known(new OnGitHub(
                sha("a"),
                place == Place.AUTHOR ? person : grace,
                place == Place.CO_AUTHOR ? person : null,
                place == Place.COMMITTER ? person : grace));
    }

    private OnGitHub known(OnGitHub commit) {
        onGitHub.put(commit.sha(), commit);
        return commit;
    }

    private static String sha(String name) {
        return HexFormat.of()
                .formatHex(name.getBytes(StandardCharsets.UTF_8))
                .concat("0".repeat(40))
                .substring(0, 40);
    }

    private void storeAsAClone(OnGitHub commit) {
        commits.upsertCommit(
                commit.sha(),
                "Headline",
                "Body",
                null,
                NOW,
                NOW,
                1,
                1,
                1,
                NOW,
                repository.getId(),
                null,
                null,
                commit.author().email(),
                commit.committer().email(),
                NOW,
                true);
    }

    private Account account(Person person) {
        User user = TestUserFactory.createUser(person.id(), person.login(), provider);
        TestUserFactory.ensureAccountForUser(accounts, identities, users.saveAndFlush(user));
        return identities
                .findActiveByProviderSubject(Objects.requireNonNull(provider.getId()), Long.toString(person.id()), null)
                .orElseThrow()
                .getAccount();
    }

    private ItemRef item(PullRequest pullRequest) {
        return item(workspaceId, pullRequest);
    }

    private ItemRef item(long workspaceId, PullRequest pullRequest) {
        long id = Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO item(workspace_id, kind, source_id, created_at) VALUES (?, 'scm.pull_request', ?, now())
                RETURNING id
                """, Long.class, workspaceId, pullRequest.getId()));
        return new ItemRef(workspaceId, id, ScmItemEvents.PULL_REQUEST, pullRequest.getId(), null, null);
    }

    private void event(ItemRef item, String state) {
        var event = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO item_event(id,workspace_id,item_id,name,item_version,occurred_at,found_by)
            VALUES(?,?,?,'scm.pull_request.opened','v1',now(),'WEBHOOK')
            """, event, item.workspaceId(), item.itemId());
        OccasionHistory.decide(event, state, state.equals("WITHHELD") ? "COALESCED" : null, null);
    }

    private List<Integer> unread() {
        return service.unread(workspaceId, repository.getId(), NOW.minus(Duration.ofDays(7)));
    }

    private List<@Nullable String> linked(PullRequest pullRequest) {
        return jdbc.queryForList("""
                SELECT c.sha FROM commit_pull_request cp JOIN git_commit c ON c.id = cp.commit_id
                WHERE cp.pull_request_id = ? ORDER BY c.sha
                """, String.class, pullRequest.getId());
    }

    private @Nullable String sign(PullRequest pullRequest) {
        return jdbc.queryForObject(
                "SELECT commits_read_head FROM issue WHERE id = ?", String.class, pullRequest.getId());
    }

    private List<@Nullable String> contributors(String sha) {
        return jdbc.queryForList("""
                SELECT cc.role || ' ' || u.login FROM commit_contributor cc JOIN git_commit c ON c.id = cc.commit_id
                JOIN "user" u ON u.id = cc.user_id WHERE c.sha = ? AND c.repository_id = ?
                """, String.class, sha, repository.getId());
    }

    /** Each place of the stored commits that names the person, by email, name, login or link. */
    private List<@Nullable String> traces(Person person) {
        return jdbc.queryForList(
                """
                SELECT 'author' FROM git_commit WHERE author_email = :email
                UNION ALL SELECT 'committer' FROM git_commit WHERE committer_email = :email
                UNION ALL SELECT 'contributor' FROM commit_contributor WHERE email = :email OR name = :login
                UNION ALL SELECT 'link' FROM git_commit c JOIN "user" u ON u.id IN (c.author_id, c.committer_id)
                    WHERE u.native_id = :id
                UNION ALL SELECT 'contributor link' FROM commit_contributor c JOIN "user" u ON u.id = c.user_id
                    WHERE u.native_id = :id
                """.replace(":email", "'" + person.email() + "'")
                        .replace(":login", "'" + person.login() + "'")
                        .replace(":id", Long.toString(person.id())),
                String.class);
    }

    private long ofTheWorkspace(String table) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM %s WHERE workspace_id = ?".formatted(table), Long.class, workspaceId));
    }

    private long storedCommits() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM git_commit WHERE repository_id = ?", Long.class, repository.getId()));
    }

    /** GitHub's side: it answers what the request asks for, through the mapper of the application. */
    private HttpGraphQlClient gitHub() {
        json = GitHubGraphQlConfig.gitHubGraphQlObjectMapper(context.getBean(JsonMapper.class));
        var codecs = ExchangeStrategies.builder()
                .codecs(configurer -> configurer.customCodecs().register(new JacksonJsonDecoder(json)))
                .build();
        WebClient web = WebClient.builder()
                .baseUrl("https://api.github.com/graphql")
                .filter((request, next) -> {
                    String body = answer();
                    return Mono.just(
                            ClientResponse.create(body == null ? HttpStatus.BAD_GATEWAY : HttpStatus.OK, codecs)
                                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                                    .body(body == null ? "{}" : body)
                                    .build());
                })
                .build();
        return HttpGraphQlClient.builder(web)
                .codecConfigurer(configurer -> {
                    configurer.customCodecs().register(new JacksonJsonEncoder(json));
                    configurer.customCodecs().register(new JacksonJsonDecoder(json));
                })
                .build();
    }

    /** The body of the answer, or null when the call fails. */
    private @Nullable String answer() {
        ObjectNode answer = json.createObjectNode();
        ObjectNode data = answer.putObject("data");
        var list = LIST.matcher(document);
        List<Integer> numbers = new ArrayList<>();
        ObjectNode repositoryNode = json.createObjectNode();
        while (list.find()) {
            int number = Integer.parseInt(list.group(1));
            numbers.add(number);
            Listed listed = lists.get(number);
            if (listed != null) page(repositoryNode.putObject("pr" + number), listed, list.group(2));
        }
        if (!numbers.isEmpty()) {
            asked.add(numbers);
            if (neverAnswered == 0 || numbers.contains(neverAnswered) || numbers.size() > mostInOneCall) return null;
            whileGitHubAnswers.run();
        }
        var object = COMMIT.matcher(document);
        if (accountsFail) {
            ObjectNode error = answer.putArray("errors").addObject();
            error.put("type", "SERVICE_UNAVAILABLE").put("message", "Something went wrong");
            error.putArray("path").add("repository").add("pr1").add("commits");
        }
        while (object.find()) whole(repositoryNode.putObject(object.group(1)), known(object.group(2)));
        data.set("repository", repositoryNode);
        return answer.toString();
    }

    private OnGitHub known(String sha) {
        return Objects.requireNonNull(onGitHub.get(sha));
    }

    private void page(ObjectNode pullRequest, Listed listed, @Nullable String after) {
        int from = after == null ? 0 : Integer.parseInt(after);
        int to = Math.min(from + 100, listed.commits().size());
        pullRequest.put("headRefOid", listed.head()).put("baseRefName", listed.base());
        ObjectNode page = pullRequest.putObject("commits").put("totalCount", listed.total());
        page.putObject("pageInfo")
                .put("hasNextPage", to < listed.commits().size())
                .put("endCursor", Integer.toString(to));
        var nodes = page.putArray("nodes");
        for (OnGitHub commit : listed.commits().subList(from, to))
            facts(nodes.addObject().putObject("commit"), commit);
    }

    private void facts(ObjectNode node, OnGitHub commit) {
        node.put("oid", commit.sha())
                .put("url", "https://github.com/" + fullName + "/commit/" + commit.sha())
                .put("authoredDate", "2026-01-03T10:11:12Z")
                .put("committedDate", "2026-01-03T10:11:12Z");
        actor(node.putObject("author"), commit.author());
        actor(node.putObject("committer"), commit.committer());
    }

    private void whole(ObjectNode node, OnGitHub commit) {
        facts(node, commit);
        node.put("messageHeadline", "Headline").put("messageBody", "Body").put("additions", 7);
        node.putObject("signature").put("isValid", true).put("state", "VALID");
        node.putObject("parents").put("totalCount", 0).putArray("nodes");
        ObjectNode authors = node.putObject("authors").put("totalCount", commit.coAuthor() == null ? 1 : 2);
        authors.putObject("pageInfo").put("hasNextPage", false);
        var nodes = authors.putArray("nodes");
        actor(nodes.addObject(), commit.author());
        if (commit.coAuthor() != null) actor(nodes.addObject(), commit.coAuthor());
        // GitHub names no pull request that was closed without a merge.
        ObjectNode associated = node.putObject("associatedPullRequests").put("totalCount", 0);
        associated.putObject("pageInfo").put("hasNextPage", false);
        associated.putArray("nodes");
    }

    private void actor(ObjectNode node, Person person) {
        node.put("name", person.login()).put("email", person.email());
        if (accountsFail || person.equals(withoutAccount)) {
            node.putNull("user");
            return;
        }
        node.putObject("user")
                .put("databaseId", person.id())
                .put("login", person.login())
                .put("name", person.login())
                .put("email", person.email())
                .put("avatarUrl", "https://github.com/" + person.login() + ".png")
                .put("url", "https://github.com/" + person.login())
                .put("createdAt", "2020-01-01T00:00:00Z")
                .put("updatedAt", "2026-01-01T00:00:00Z");
    }
}
