package de.tum.cit.aet.hephaestus.operations.productfeedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataBundles;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionResult;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionState;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.context.commands.action.IssueActions;
import de.tum.cit.aet.hephaestus.context.commands.action.IssueActions.IssueAction;
import de.tum.cit.aet.hephaestus.context.commands.action.Wanted;
import de.tum.cit.aet.hephaestus.context.commands.spi.ProductFeedbackIssues;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FeedbackDTOs.FeedbackRequestDTO;
import de.tum.cit.aet.hephaestus.operations.productfeedback.adapter.ReportDeletion;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** What retention, export, erasure and a new wish do with the outbox rows that say where the issues of a report are. */
class ReportIssuesIntegrationTest extends AbstractProductFeedbackFilingIntegrationTest {
    private static final ProductFeedbackIssues.Repository REPOSITORY =
            new ProductFeedbackIssues.Repository(41, "R_private", "acme/feedback-private", 7, true);
    private static final String ERASURE_HOLDS_THE_REPORT = "FOR UPDATE OF f";
    private static final String ERASURE_HOLDS_THE_ACTIONS = "OR a.subject_account_id = CAST(";
    private static final String END_HOLDS_THE_ACTION = "AND state = 'EXECUTING' FOR UPDATE";
    private static final String WRITE_IS_MARKED = "UPDATE agent_action SET write_started_at";

    @Autowired
    private IssueActions actions;

    @Autowired
    private ReportIssues reportIssues;

    @Autowired
    private FileIssueQueue queue;

    @Autowired
    private FeedbackService feedbackService;

    @Autowired
    private ProductFeedbackFilingRepository filings;

    @Autowired
    private ReportDeletion erasure;

    @Autowired
    private List<PersonDataCatalog> personData;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private ApplicationContext context;

    private final Set<UUID> created = new HashSet<>();
    private IssueRows rows;
    private long reporter;

    @BeforeEach
    void setUp() {
        rows = new IssueRows(jdbc, actions, reportIssues, transactions);
        reporter = Objects.requireNonNull(
                accounts.save(new Account("Reporter " + UUID.randomUUID())).getId());
    }

    @AfterEach
    void tearDown() {
        rows.delete(created);
        erasure.eraseAccount(reporter);
        rows.delete(created);
    }

    @Test
    void shouldKeepTheIssuesOfAReportAndTheStepsOfAnAdminPastTheRetentionOfTheOutbox() {
        UUID report = report();
        UUID issue = ended(report, "DONE", "COMPLETED", Wanted.PRESENT);
        UUID editHistory = ended(report, "DONE", "COMPLETED", Wanted.GONE);
        UUID unfinished = ended(report, "FAILED", "ATTEMPTS_EXHAUSTED", Wanted.GONE);
        ended(report, "CANCELLED", "ABSENT", Wanted.GONE);

        ActionTestSupport.pruneEnded(context, Duration.ofDays(30));

        assertThat(rows.of(report))
                .extracting(IssueAction::id)
                .containsExactlyInAnyOrder(issue, editHistory, unfinished);
    }

    @Test
    void shouldExportAnIssueOfAReportWhoseActionNamesNoAccount() {
        UUID report = report();
        rows.filed(report, IssueActionKeys.key(report), place().at(issue(12)), null);

        var filing = export("product_feedback_filing");

        assertThat(filing)
                .singleElement()
                .satisfies(row -> assertThat(row.path("issues")).singleElement().satisfies(issue -> {
                    assertThat(issue.path("repository").asString()).isEqualTo(REPOSITORY.fullName());
                    assertThat(issue.path("number").asLong()).isEqualTo(12);
                }));
        assertThat(export("agent_action")).isEmpty();
    }

    /** Each store commits alone, so a server can stop between the erasure of the outbox and that of the filings. */
    @Test
    void shouldRemoveTheIssuesWhenAnErasureGoesOnAfterItsFirstStore() {
        UUID report = report();
        UUID issue = rows.filed(report, IssueActionKeys.key(report), place().at(issue(12)), reporter);
        var before = rows.get(report, issue);

        erase("agent_action");
        assertThat(rows.of(report)).containsExactly(before);

        erase("product_feedback_filing");
        assertThat(filings.findById(report)).isEmpty();
        assertRemoval(report, issue, 12L);
    }

    @Test
    void shouldRemoveTheIssueThatAnAttemptReportsWhenItsEndIsFirst() {
        UUID report = report();
        var attempt = startedAttempt(report);

        var met = meetings.meet(Tx.stopping(end(attempt), END_HOLDS_THE_ACTION), Tx.running(this::eraseReporter));

        assertThat(met.secondWaited()).isTrue();
        assertRemoval(report, attempt.id(), 12L);
    }

    @Test
    void shouldLookForTheIssueOfAnAttemptWhoseEndComesAfterTheErasure() {
        UUID report = report();
        var attempt = startedAttempt(report);
        Instant leasedUntil = Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT leased_until FROM agent_action WHERE id = ?", Instant.class, attempt.id()));

        var met = meetings.meet(Tx.stopping(this::eraseReporter, ERASURE_HOLDS_THE_REPORT), Tx.running(end(attempt)));

        assertThat(met.secondWaited()).isTrue();
        assertRemoval(report, attempt.id(), null);
        assertThat(fixtureRows.queryForMap(
                        "SELECT seen, next_attempt_at > ? AS after_the_lease FROM agent_action WHERE id = ?",
                        Timestamp.from(leasedUntil),
                        attempt.id()))
                .containsEntry("seen", "UNKNOWN")
                .containsEntry("after_the_lease", true);
    }

    @Test
    void shouldRemoveAnIssueWhoseWriteStartsBeforeTheErasure() {
        UUID report = report();
        var attempt = attempt(report);

        var met = meetings.meet(Tx.stopping(start(attempt), WRITE_IS_MARKED), Tx.running(this::eraseReporter));

        assertThat(met.secondWaited()).isTrue();
        assertThat(met.first()).isTrue();
        assertRemoval(report, attempt.id(), null);
    }

    @Test
    void shouldStartNoWriteAfterTheErasure() {
        UUID report = report();
        var attempt = attempt(report);

        var met =
                meetings.meet(Tx.stopping(this::eraseReporter, ERASURE_HOLDS_THE_ACTIONS), Tx.running(start(attempt)));

        assertThat(met.secondWaited()).isTrue();
        assertThat(met.second()).isFalse();
        // The backup of a restore can hold this state although the issue exists, so a search takes the action's place.
        assertThat(rows.of(report)).singleElement().satisfies(search -> {
            assertThat(search.id()).isNotEqualTo(attempt.id());
            assertThat(search.wanted()).isEqualTo(Wanted.GONE);
            assertThat(rows.place(search).number()).isNull();
        });
    }

    /** The move takes the lease from the attempt, and its request can still be on the way when the erasure comes. */
    @Test
    void shouldStartARemovalAfterTheWriteThatMayRunWhenAMoveCameBetween() {
        UUID report = report();
        var attempt = startedAttempt(report);
        assertThat(replace(report, attempt.id())).isTrue();
        var move = stored(attempt.id());

        eraseReporter();

        assertRemoval(report, attempt.id(), null);
        assertThat(stored(attempt.id())).containsEntry("next_attempt_at", move.get("next_attempt_at"));
    }

    /** A restore check found the issue, and the action has not run since. */
    @Test
    void shouldRemoveTheIssueThatARestoreCheckFound() {
        UUID report = report();
        String key = IssueActionKeys.key(UUID.randomUUID());
        UUID located = rows.heldByRestore(report, key, place().at(issue(12)), reporter);
        fixtureRows.update("UPDATE agent_action SET restore_outcome = 'LOCATED' WHERE id = ?", located);

        eraseReporter();

        var removal = rows.get(report, located);
        assertThat(removal.wanted()).isEqualTo(Wanted.GONE);
        assertThat(rows.place(removal).number()).isEqualTo(12L);
        assertThat(stored(located)).containsEntry("seen", "UNKNOWN");
    }

    /** A refusal drops the place, because its read found no issue. Another end says nothing against the restore check. */
    @Test
    void shouldRemoveAnEndedPublicationThatARestoreCheckFoundOnlyIfItKeepsItsPlace() {
        UUID report = report();
        UUID refused = endedAfterARestoreCheckFoundIt(report, null);
        UUID kept = endedAfterARestoreCheckFoundIt(report, place());

        assertThat(rows.get(report, refused).mayExist()).isFalse();
        assertThat(rows.get(report, kept).mayExist()).isTrue();

        eraseReporter();

        assertThat(rows.of(report)).extracting(IssueAction::id).doesNotContain(refused);
        assertThat(rows.get(report, kept).wanted()).isEqualTo(Wanted.GONE);
        assertThat(stored(kept)).containsEntry("seen", "UNKNOWN");
    }

    private UUID endedAfterARestoreCheckFoundIt(UUID report, @Nullable IssuePlace place) {
        UUID id = rows.heldByRestore(report, IssueActionKeys.key(UUID.randomUUID()), place, reporter);
        fixtureRows.update("UPDATE agent_action SET restore_outcome = 'LOCATED' WHERE id = ?", id);
        fixtureRows.update("""
                UPDATE agent_action SET state = 'CANCELLED', stop_reason = 'WITHDRAWN', payload = NULL, ended_at = now()
                 WHERE id = ?
                """, id);
        return id;
    }

    @Test
    void shouldStartANewWishAfterTheWriteThatMayStillRun() {
        UUID report = report();
        var attempt = startedAttempt(report);
        Instant leasedUntil = Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT leased_until FROM agent_action WHERE id = ?", Instant.class, attempt.id()));

        assertThat(replace(report, attempt.id())).isTrue();

        var replaced = stored(attempt.id());
        assertThat(replaced)
                .containsEntry("state", "ADMITTED")
                .containsEntry("wish", "MOVE")
                .containsEntry("seen", "UNKNOWN")
                .containsEntry("attempts", 0)
                .containsEntry("lane_key", IssueActionKeys.lane(report))
                .containsEntry("subject_account_id", reporter);
        assertThat(replaced.get("next_attempt_at"))
                .asInstanceOf(InstanceOfAssertFactories.type(Timestamp.class))
                .satisfies(next -> assertThat(next.toInstant()).isAfter(leasedUntil));
        assertThat(rows.place(rows.get(report, attempt.id())).repository()).isEqualTo(REPOSITORY.fullName());

        // The attempt before it can neither write nor end the action.
        assertThat(start(attempt).get()).isFalse();
        assertThat(end(attempt).get()).isTrue();
        assertThat(stored(attempt.id())).isEqualTo(replaced);
    }

    @Test
    void shouldStartANewWishAtOnceWhenNothingRuns() {
        UUID report = report();
        enqueue(report);
        UUID id = rows.id(IssueActionKeys.key(report));

        assertThat(replace(report, id)).isTrue();

        assertThat(stored(id)).containsEntry("wish", "MOVE").containsEntry("seen", "NOTHING");
        assertThat(ActionTestSupport.claimLane(jdbc, mapper, IssueActionKeys.lane(report), context))
                .isPresent();
    }

    /** What the restore check finds decides, an ended action has its result, and a removal is never taken back. */
    @Test
    void shouldKeepTheWishOfAnActionThatIsHeldOrEndedOrRemovesItsIssue() {
        UUID report = report();
        UUID held = rows.heldByRestore(report, "issue:" + UUID.randomUUID(), place(), reporter);
        UUID done = rows.filed(report, IssueActionKeys.key(report), place().at(issue(12)), reporter);
        UUID removal = rows.removal(report, UUID.randomUUID(), place());

        for (UUID id : List.of(held, done, removal)) {
            var before = stored(id);
            assertThat(replace(report, id)).isFalse();
            assertThat(stored(id)).isEqualTo(before);
        }
    }

    private boolean replace(UUID report, UUID id) {
        var action = rows.get(report, id);
        return Boolean.TRUE.equals(transactions.execute(
                status -> reportIssues.replace(action, new FileIssueAdapter.Move(report, REPOSITORY, Instant.now()))));
    }

    private Map<String, @Nullable Object> stored(UUID id) {
        return fixtureRows.queryForMap("""
                SELECT state, payload ->> 'wish' AS wish, seen, attempts, lane_key, subject_account_id, next_attempt_at,
                       wanted_revision, lease_epoch, write_started_at, readback_ref, stop_reason
                  FROM agent_action WHERE id = ?
                """, id);
    }

    private void assertRemoval(UUID report, UUID id, @Nullable Long number) {
        assertThat(rows.of(report)).singleElement().satisfies(removal -> {
            assertThat(removal.id()).isEqualTo(id);
            assertThat(removal.wanted()).isEqualTo(Wanted.GONE);
            assertThat(removal.state()).isEqualTo(ActionState.ADMITTED);
            assertThat(rows.place(removal).repository()).isEqualTo(REPOSITORY.fullName());
            assertThat(rows.place(removal).number()).isEqualTo(number);
        });
        assertThat(fixtureRows.queryForMap(
                        "SELECT subject_account_id, payload::text LIKE '%erased-report%' AS text FROM agent_action WHERE id = ?",
                        id))
                .containsEntry("subject_account_id", null)
                .containsEntry("text", false);
    }

    private Boolean eraseReporter() {
        erasure.eraseAccount(reporter);
        return true;
    }

    private Supplier<Boolean> start(ActionAttempt attempt) {
        return () -> attempt.fence().beginWrite(() -> reportIssues.keep(attempt, place()));
    }

    private Supplier<Boolean> end(ActionAttempt attempt) {
        return () -> {
            ActionTestSupport.record(
                    context, attempt, new ActionResult.Done(reportIssues.stored(place().at(issue(12)))));
            return true;
        };
    }

    private ActionAttempt startedAttempt(UUID report) {
        var attempt = attempt(report);
        assertThat(start(attempt).get()).isTrue();
        return attempt;
    }

    /** An attempt that files the report's first issue and wrote nothing yet. */
    private ActionAttempt attempt(UUID report) {
        enqueue(report);
        return ActionTestSupport.claimLane(jdbc, mapper, IssueActionKeys.lane(report), context)
                .orElseThrow();
    }

    private void enqueue(UUID report) {
        transactions.executeWithoutResult(status -> queue.enqueue(
                new FileIssueAdapter.File(
                        report,
                        1,
                        REPOSITORY,
                        Instant.now(),
                        new FileIssueAdapter.IssueText("erased-report", "erased-report", null)),
                reporter,
                Instant.now()));
    }

    private UUID report() {
        UUID report = feedbackService
                .add(
                        new FeedbackRequestDTO(ProductFeedback.Kind.BUG, "erased-report", null, null),
                        reporter,
                        null,
                        false)
                .id();
        created.add(report);
        ProductFeedbackFiling filing = filings.findById(report).orElseThrow();
        filing.setRoute(FilingRoute.PRIVATE);
        filing.setRepository(REPOSITORY.fullName());
        filing.setRepositoryId(REPOSITORY.id());
        filing.setInstallationId(REPOSITORY.installationId());
        ReflectionTestUtils.setField(filing, "state", FilingState.HANDED_OVER);
        filings.save(filing);
        return report;
    }

    /** An issue row that ended 31 days ago. */
    private UUID ended(UUID report, String state, String reason, Wanted wanted) {
        UUID id = UUID.randomUUID();
        String key = IssueActionKeys.key(id);
        fixtureRows.update(
                """
                INSERT INTO agent_action (id, kind, lane_key, idempotency_key, delivery_key, readback_ref, attempts,
                    max_attempts, next_attempt_at, created_at, updated_at, wanted, state, ended_at, stop_reason, seen)
                SELECT ?, 'FILE_ISSUE', ?, ?, ?, ?, 1, 5, old, old, old, ?, ?, old, ?, ?
                  FROM (SELECT now() - interval '31 days' AS old) AS age
                """,
                id,
                IssueActionKeys.removalLane(report, key),
                key,
                "v0:" + key,
                reportIssues.stored(place().at(issue(12))),
                wanted.name(),
                state,
                reason,
                state.equals("DONE") ? wanted.name() : "UNKNOWN");
        return id;
    }

    private List<JsonNode> export(String store) {
        var scope = new PersonScope(reporter, List.of(), List.of());
        return PersonDataBundles.records(
                transactions, store(store), PersonDataBundles.select(transactions, store(store), scope), scope);
    }

    private void erase(String store) {
        var scope = new PersonScope(reporter, List.of(), List.of());
        transactions.executeWithoutResult(
                status -> PersonDataBundles.erase(store(store), PersonDataBundles.select(store(store), scope), scope));
    }

    private PersonDataContributor store(String name) {
        return personData.stream()
                .flatMap(catalog -> catalog.contributors().stream())
                .filter(contributor -> contributor.store().equals(name))
                .findFirst()
                .orElseThrow();
    }

    private static IssuePlace place() {
        return IssuePlace.in(REPOSITORY, Instant.now().minusSeconds(60));
    }

    private static ProductFeedbackIssues.Issue issue(long number) {
        return new ProductFeedbackIssues.Issue(
                number, "I_" + number, "https://github.com/" + REPOSITORY.fullName() + "/issues/" + number);
    }
}
