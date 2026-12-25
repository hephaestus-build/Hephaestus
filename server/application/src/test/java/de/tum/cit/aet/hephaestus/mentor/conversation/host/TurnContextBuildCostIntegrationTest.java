package de.tum.cit.aet.hephaestus.mentor.conversation.host;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.sandbox.TurnAttempt;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnStarts;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackHistoryQuery;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.practices.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Building one turn's context reads a fixed number of statements, whatever the length of the developer's history. The
 * developer has 12 authored pull requests in a monitored repository, reviews with results and marks, and delivered and
 * prepared feedback. Every result carries complete custody that names the developer's identity, the repository and its
 * producing job, so each custody, source and suppression fence does its real work.
 *
 * <p>The build runs as a turn's worker runs it, with no outer transaction, at N and 2N results and pieces of feedback.
 * The work items they are about stay the same, so each work item's source is checked equally often at both sizes. A
 * build that reads once per result or per piece of feedback grows with N, so the test bounds the growth, not the count.
 */
class TurnContextBuildCostIntegrationTest extends AbstractWorkspaceIntegrationTest {

    /**
     * The most statements by which one context build may grow when its results and feedback double. The 2N rows add a
     * second practice, whose version a part that lists it reads once. One more read per result or per delivered
     * piece of feedback adds 12.
     */
    static final long GROWTH_STATEMENTS = 10;

    /** The work items that delivered feedback, and that prepared feedback, is about at both sizes. */
    private static final int DELIVERED_WORK = 12;

    private static final int PREPARED_WORK = 3;

    private static final ItemKind PULL_REQUEST = new ItemKind("scm.pull_request");

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private MeterRegistry metrics;

    @Autowired
    private ResultHistoryQuery resultHistory;

    @Autowired
    private FeedbackHistoryQuery feedbackHistory;

    @Autowired
    private SqlStatementCounter statements;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private PracticeVersionService practices;

    @Autowired
    private ItemIndexService itemIndex;

    @Autowired
    private ItemRepository items;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private PullRequestRepository pullRequests;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private JsonMapper json;

    private final Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);

    private IdentityProvider github;
    private User developer;
    private Account account;
    private long accountId;
    private Workspace workspace;
    private PersonCopyIdentity developerCopy;
    private Repository repository;
    private long repositoryItem;
    private final List<Practice> practiceList = new ArrayList<>();
    private final List<Seeded> work = new ArrayList<>();
    private final List<Result> resultList = new ArrayList<>();
    private final Map<String, Result> current = new LinkedHashMap<>();
    private int delivered;
    private int prepared;
    private @Nullable TurnAttempt turn;

    private record Seeded(PullRequest pullRequest, Item item) {}

    @BeforeEach
    void seedDeveloper() {
        github = ensureGitHubProvider();
        developer = persistUser("cost-developer");
        workspace = createWorkspace("turn-cost", "Turn cost", "turn-cost-org", AccountType.ORG, developer);
        workspace.getFeatures().setPracticesEnabled(true);
        workspace = workspaces.saveAndFlush(workspace);
        connectActivitySource(workspace, github);
        accountId = accountId(developer);
        account = accountRepository.findById(accountId).orElseThrow();
        String subject = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT provider_user_key FROM identity WHERE account_id=? AND provider_id=?",
                String.class,
                accountId,
                github.getId()));
        developerCopy = new PersonCopyIdentity("GITHUB", github.getServerUrl(), subject, null);
        for (int index = 0; index < 3; index++)
            practiceList.add(practices.create(new PracticeVersionService.NewPractice(
                    workspace.getId(),
                    "turn-cost-" + index,
                    PULL_REQUEST,
                    DefinitionTestFixtures.definition(),
                    null,
                    0,
                    accountId)));
        monitorRepository();
    }

    @Test
    void shouldNotGrowAContextBuildWithItsResultsAndFeedback() {
        // N: 12 results, 12 delivered and 3 prepared pieces. Both sizes have 12 pull requests: the 2N results and
        // feedback rest on the same work under a second practice.
        while (work.size() < DELIVERED_WORK) pullRequest();
        grow(12, 12, 3);
        var attempt = attempt();
        // The first build of the turn may read or write what later ones reuse, so the smaller size measures the second.
        ConversationTurnFixtures.contexts(beans).context(attempt);
        var small = build(attempt, 12, 15);
        grow(24, 24, 6);
        var large = build(attempt, 24, 30);

        assertThat(large.statements() - small.statements())
                .as(() -> "statements one context build adds when its results and feedback double (%s, then %s);"
                                .formatted(small.statements(), large.statements())
                        + " the statements that grew:\n" + grown(small.sql(), large.sql()))
                .isLessThanOrEqualTo(GROWTH_STATEMENTS);
    }

    /** Adds rows until the workspace holds the given numbers of each. */
    private void grow(int resultCount, int deliveredCount, int preparedCount) {
        while (resultList.size() < resultCount) result();
        for (; delivered < deliveredCount; delivered++)
            feedback(support(delivered, DELIVERED_WORK, false), delivered % 3 == 0 ? "ON_WORK" : "PRACTICE_PAGE", true);
        for (; prepared < preparedCount; prepared++)
            feedback(support(prepared, PREPARED_WORK, true), "CONVERSATION", false);
    }

    /**
     * The result that the {@code piece}th piece of feedback is about: one of the first, or the newest, {@code works}
     * work items, under the next practice for each further round of them. More pieces thus rest on more results, not
     * on more work items.
     */
    private Result support(int piece, int works, boolean newest) {
        int index = piece % works;
        return resultList.get((piece / works) * work.size() + (newest ? work.size() - 1 - index : index));
    }

    private void monitorRepository() {
        repository = new Repository();
        repository.setNativeId(Unique.id());
        repository.setProviderId(Objects.requireNonNull(github.getId()));
        String path = "turn-cost-org/service";
        repository.setName(path.substring(path.indexOf('/') + 1));
        repository.setNameWithOwner(path);
        repository.setHtmlUrl(github.getServerUrl() + "/" + path);
        repository.setVisibility(Repository.Visibility.PRIVATE);
        repository.setDefaultBranch("main");
        repository.setCreatedAt(now.minus(Duration.ofDays(200)));
        repository.setUpdatedAt(now);
        repository.setPushedAt(now);
        repository = repositories.saveAndFlush(repository);
        RepositoryToMonitor monitor = new RepositoryToMonitor();
        monitor.setWorkspace(workspace);
        monitor.setNameWithOwner(repository.getNameWithOwner());
        monitor.setNativeId(repository.getNativeId());
        monitors.saveAndFlush(monitor);
        repositoryItem = itemIndex
                .upsert(new ItemRegistration(
                        workspace.getId(), ScmItemEvents.REPOSITORY, repository.getId(), null, null))
                .itemId();
    }

    private void pullRequest() {
        int number = work.size() + 1;
        Instant at = now.minus(Duration.ofDays(number % 80)).minus(Duration.ofHours(1));
        PullRequest pr = new PullRequest();
        pr.setNativeId(Unique.id());
        pr.setProviderId(Objects.requireNonNull(github.getId()));
        pr.setRepository(repository);
        pr.setNumber(number);
        pr.setTitle("Change " + number);
        pr.setBody("Implements change " + number + ".");
        pr.setState(number % 4 == 0 ? Issue.State.CLOSED : Issue.State.OPEN);
        pr.setHtmlUrl(repository.getHtmlUrl() + "/pull/" + number);
        pr.setAuthor(developer);
        pr.setHeadRefName("feature-" + number);
        pr.setBaseRefName("main");
        pr.setCommits(1);
        pr.setCreatedAt(at);
        pr.setUpdatedAt(at.plus(Duration.ofMinutes(30)));
        pr = pullRequests.saveAndFlush(pr);
        var item = itemIndex.upsert(
                new ItemRegistration(workspace.getId(), ScmItemEvents.PULL_REQUEST, pr.getId(), repositoryItem, null));
        work.add(new Seeded(
                pr,
                items.findByIdAndWorkspaceId(item.itemId(), workspace.getId()).orElseThrow()));
    }

    /**
     * One review of a pull request with its result, recorded within the last 85 days: every third one not met with a
     * problem, its producing job, complete custody and, now and then, a mark.
     */
    private void result() {
        int index = resultList.size();
        var seeded = work.get(index % work.size());
        var practice = practiceList.get((index / work.size()) % practiceList.size());
        // Results arrive in time order; a newer review of the same work and practice replaces the current result.
        Instant at = now.minus(Duration.ofDays(85)).plus(Duration.ofHours(20L * index));
        var replaced = current.remove(seeded.item().getId() + ":" + practice.getId());
        if (replaced != null) data.end(replaced, at);
        var result = data.result(
                new Scenario(workspace, account, practice, seeded.item()),
                index % 3 == 0 ? ResultOutcome.NOT_MET : ResultOutcome.MET,
                at);
        UUID job = data.job(result);
        var custody = json.createObjectNode();
        custody.set(
                "custody",
                json.valueToTree(new HistoryCustody(
                        true,
                        false,
                        List.of(developerCopy),
                        List.of(Objects.requireNonNull(repository.getId())),
                        List.of(job))));
        // Only capture writes custody receipts; the guard that refuses other writers stays on.
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role=replica");
            jdbc.update(
                    "UPDATE review_item SET job_id=?,detail=detail||CAST(? AS jsonb) WHERE workspace_id=? AND result_id=?",
                    job,
                    custody.toString(),
                    result.getWorkspaceId(),
                    result.getId());
        });
        if (index % 10 == 0) data.mark(result, ResultMarkKind.ACCEPTED, accountId);
        resultList.add(result);
        current.put(seeded.item().getId() + ":" + practice.getId(), result);
    }

    private void feedback(Result bound, String destination, boolean delivered) {
        var id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO feedback(id,workspace_id,review_id,item_id,person_account_id,destination,state,body,created_at,"
                        + "delivered_at) VALUES(?,?,?,?,?,?,?,'Keep each change focused.',?,?)",
                id,
                bound.getWorkspaceId(),
                bound.getReviewId(),
                bound.getItemId(),
                bound.getDeveloperId(),
                destination,
                delivered ? "DELIVERED" : "READY",
                Timestamp.from(bound.getRecordedAt()),
                delivered ? Timestamp.from(bound.getRecordedAt()) : null);
        jdbc.update(
                "INSERT INTO feedback_basis(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)"
                        + " VALUES(?,?,?,?,?,0)",
                FeedbackIds.basis(id, bound.getId(), null),
                bound.getWorkspaceId(),
                id,
                bound.getId(),
                bound.getDeveloperId());
    }

    /** The developer's started turn, asked once for the workspace. */
    private TurnAttempt attempt() {
        var known = turn;
        if (known != null) return known;
        var conversation = conversations.findOrCreateMain(workspace.getId(), accountId);
        ConversationTurn started = ConversationTurnStarts.askAndStart(
                beans, metrics, workspace.getId(), conversation.getId(), "What should I work on next?");
        known = new TurnAttempt(
                started.getId(),
                workspace.getId(),
                accountId,
                conversation.getId(),
                started.getAttempt(),
                Objects.requireNonNull(started.getRunId()));
        turn = known;
        return known;
    }

    /**
     * The statements of one context build. First checks that every result and piece of feedback passes its
     * custody and source fences, so the build reads each fence for real.
     */
    private SqlStatementCounter.Measurement<ConversationTurnContexts.Context> build(
            TurnAttempt attempt, int results, int pieces) {
        var since = now.minus(Duration.ofDays(90));
        assertThat(resultHistory.forDeveloper(workspace.getId(), accountId, since, 1000))
                .hasSize(results)
                .allSatisfy(entry -> assertThat(entry.summary()).isNotNull());
        assertThat(feedbackHistory.forDeveloper(workspace.getId(), accountId, since, 1000))
                .hasSize(pieces)
                .allSatisfy(entry -> assertThat(entry.copyAuthorityComplete()).isTrue());
        ConversationTurnContexts contexts = ConversationTurnFixtures.contexts(beans);
        return statements.measure(() -> contexts.context(attempt).context());
    }

    /** Each statement that the larger build prepared more often, with how many more times. */
    private static String grown(List<String> small, List<String> large) {
        var before = small.stream().collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));
        return large.stream()
                .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()))
                .entrySet()
                .stream()
                .filter(entry -> entry.getValue() > before.getOrDefault(entry.getKey(), 0L))
                .map(entry -> "%5d more: %s"
                        .formatted(
                                entry.getValue() - before.getOrDefault(entry.getKey(), 0L),
                                entry.getKey().replaceAll("\\s+", " ")))
                .collect(Collectors.joining("\n"));
    }
}
