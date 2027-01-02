package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.actions.outbox.CommentPlacements;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.PlannedWords;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyUnresolved;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckErasureCause;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.privacy.spi.FeedbackErasure;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Reviews erase checks through {@link FeedbackErasure}, so the feedback rows in Mentoring go through its own port, in
 * the caller's transaction. Each case asserts on rows.
 */
class FeedbackErasureIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private FeedbackErasure erasure;

    @Autowired
    private FeedbackText text;

    @Autowired
    private CommentPlacements.Writes writes;

    private static final FeedbackErasure.Sighted NOTHING_PLANNED = new FeedbackErasure.Sighted(List.of(), List.of());

    @Autowired
    private ItemPlans plans;

    private Scenario scenario;
    private Scenario other;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        other = data.scenario();
    }

    @Autowired
    private OwnerScope owners;

    @Test
    void shouldDenyAllPlacementAccessOutsideTheBoundWorkspace() {
        long local = scenario.workspace().getId();
        long foreign = other.workspace().getId();
        UUID owner = feedback(other, check(other));
        UUID id = copy(other, owner, "PLANNED", null);
        String read = "SELECT count(*) FROM public.comment_receipts(?,ARRAY[?]::uuid[])";
        assertThat(fixtureRows.queryForObject(read, Long.class, foreign, id)).isOne();
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
                    owners.ofWorkspaceJob(local);
                    assertThat(fixtureRows.queryForObject("SELECT current_user", String.class))
                            .isEqualTo("hephaestus_app");
                    assertThat(fixtureRows.queryForObject(read, Long.class, foreign, id))
                            .isZero();
                    assertThat(fixtureRows.update(
                                    "UPDATE comment_placement SET wanted='GONE' WHERE workspace_id=? AND copy_id=?",
                                    foreign,
                                    id))
                            .isZero();
                    assertThat(fixtureRows.update(
                                    "DELETE FROM comment_placement WHERE workspace_id=? AND copy_id=?", foreign, id))
                            .isZero();
                    fixtureRows.update(
                            "INSERT INTO comment_placement(copy_id,workspace_id,owner_id,wanted,seen,state) VALUES(gen_random_uuid(),?,?,'PRESENT','NOTHING','PLANNED')",
                            foreign,
                            owner);
                }))
                .hasStackTraceContaining("row-level security");
    }

    @Test
    void shouldDeleteOnlyTheFeedbackThatCitesTheErasedChecks() {
        UUID erased = check(scenario);
        UUID kept = check(data.onOtherWork(scenario));
        UUID otherWorkspace = check(other);
        UUID citing = feedback(scenario, erased);
        UUID copy = copy(scenario, citing, "PLANNED", null);
        UUID remaining = feedback(scenario, kept);
        UUID foreign = feedback(other, otherWorkspace);

        int deleted = transactions.execute(status -> erasure.eraseBasedOn(
                scenario.workspace().getId(), List.of(erased), NOTHING_PLANNED, CheckErasureCause.RETENTION));

        assertThat(deleted).isOne();
        assertThat(count("SELECT count(*) FROM feedback WHERE id=?", citing)).isZero();
        assertThat(count("SELECT count(*) FROM text_source WHERE feedback_id=?", citing))
                .isZero();
        assertThat(count("SELECT count(*) FROM feedback_copy WHERE id=?", copy)).isZero();
        assertPlacementGone(copy);
        assertThat(count("SELECT count(*) FROM feedback WHERE id=?", remaining))
                .as("feedback of another check stays")
                .isOne();
        assertThat(count("SELECT count(*) FROM feedback WHERE id=?", foreign))
                .as("feedback of another workspace stays")
                .isOne();
        assertThat(count("SELECT count(*) FROM review_check WHERE id=?", erased))
                .as("Reviews delete their own checks")
                .isOne();
    }

    /** The check holds no quote, so only the words of the feedback name it. */
    @Test
    void shouldDeleteTheFeedbackThatQuotesAnErasedPersonOnlyInTheSearchedWorkspace() {
        String quote = "The first retry hides the real failure.";
        UUID quoting = feedback(scenario, check(scenario));
        UUID quotingInACopy = feedback(scenario, check(data.onOtherWork(scenario)));
        UUID remaining = feedback(scenario, check(data.onOtherWork(scenario)));
        UUID foreign = feedback(other, check(other));
        fixtureRows.update("UPDATE feedback SET body=? WHERE id IN (?,?)", "You wrote: " + quote, quoting, foreign);
        fixtureRows.update(
                "INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,path,body) VALUES(?,?,?,'FILE_NOTE',0,'Retry.java',?)",
                UUID.randomUUID(),
                scenario.workspace().getId(),
                quotingInACopy,
                quote);
        var request = new TextErasure.Request(
                UUID.randomUUID(),
                scenario.workspace().getId(),
                new PersonScope(scenario.account().getId(), List.of(), List.of()));

        assertThat(text.replace(request, words -> words.replace(quote, "[erased]")))
                .isEqualTo(2);
        assertThat(text.replace(request, words -> words.replace(quote, "[erased]")))
                .as("a pass after an interruption")
                .isZero();

        assertThat(count("SELECT count(*) FROM feedback WHERE id IN (?,?)", quoting, quotingInACopy))
                .isZero();
        assertThat(count("SELECT count(*) FROM feedback WHERE id=?", remaining)).isOne();
        assertThat(count("SELECT count(*) FROM feedback WHERE id=?", foreign))
                .as("the person wrote these words in the other workspace only if that workspace has them")
                .isOne();
    }

    @Test
    void shouldDeleteNothingWhenNoFeedbackCitesTheChecks() {
        UUID erased = check(scenario);
        UUID kept = check(data.onOtherWork(scenario));
        UUID remaining = feedback(scenario, kept);

        int deleted = transactions.execute(status -> erasure.eraseBasedOn(
                scenario.workspace().getId(), List.of(erased), NOTHING_PLANNED, CheckErasureCause.WITHDRAWAL));

        assertThat(deleted).isZero();
        assertThat(count("SELECT count(*) FROM feedback WHERE id=?", remaining)).isOne();
    }

    @Test
    void shouldForgetTheWordsOfTheSightedProblemsAlsoWhenNoFeedbackCitesTheCheck() {
        UUID erased = check(scenario);
        var told = PlannedWords.of(erased);
        var elsewhere = PlannedWords.of(check(data.onOtherWork(scenario)));
        var foreign = PlannedWords.of(check(other));

        // The ids of another workspace open nothing there.
        transactions.executeWithoutResult(status -> erasure.eraseBasedOn(
                scenario.workspace().getId(),
                List.of(erased),
                new FeedbackErasure.Sighted(
                        List.of(told.itemId(), foreign.itemId()), List.of(told.problemId(), foreign.problemId())),
                CheckErasureCause.WITHDRAWAL));

        assertThat(told.forgotten()).isTrue();
        assertThat(elsewhere.forgotten()).isFalse();
        assertThat(foreign.forgotten()).isFalse();
    }

    /** A step on the plan that came first can write the words again. The erasure waits for it, so none stay. */
    @Test
    void shouldForgetTheWordsThatAStepOnThePlanWritesMeanwhile() throws Exception {
        long workspace = scenario.workspace().getId();
        UUID erased = check(scenario);
        var told = PlannedWords.of(erased);
        var step = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> plans.hold(workspace, told.itemId()),
                () -> fixtureRows.update(
                        "UPDATE feedback_plan_problem SET names = '{people-jonas}' WHERE item_id = ?", told.itemId()));
        var late = CompletableFuture.runAsync(OrganizationJobs.capture(() ->
                transactions.executeWithoutResult(status -> erasure.forgetWords(
                        workspace, new FeedbackErasure.Sighted(List.of(told.itemId()), List.of(told.problemId()))))));
        step.commitAfter(
                late,
                () -> assertThat(step.blockedStatements())
                        .anySatisfy(statement -> assertThat(statement).containsIgnoringCase("item_news_head")));
        late.get(30, TimeUnit.SECONDS);

        assertThat(told.forgotten()).isTrue();
    }

    @Test
    void shouldRefuseAndKeepTheFeedbackWhenACopyMayBeOutsideHephaestus() {
        UUID erased = check(scenario);
        UUID citing = feedback(scenario, erased);
        copy(scenario, citing, "WRITE_STARTED", Instant.now());

        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> erasure.eraseBasedOn(
                        scenario.workspace().getId(), List.of(erased), NOTHING_PLANNED, CheckErasureCause.WITHDRAWAL)))
                .isInstanceOf(PersonDataCopyUnresolved.class)
                .hasMessageContaining("unresolved provider write");

        assertThat(count("SELECT count(*) FROM feedback WHERE id=?", citing)).isOne();
    }

    @Test
    void shouldRefuseToEraseOutsideTheCallersTransaction() {
        UUID erased = check(scenario);
        UUID citing = feedback(scenario, erased);

        assertThatThrownBy(() -> erasure.eraseBasedOn(
                        scenario.workspace().getId(), List.of(erased), NOTHING_PLANNED, CheckErasureCause.WITHDRAWAL))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> erasure.requireWorkspaceAcknowledged(
                        scenario.workspace().getId()))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() ->
                        erasure.deleteWorkspaceFeedback(scenario.workspace().getId()))
                .isInstanceOf(IllegalTransactionStateException.class);

        assertThat(count("SELECT count(*) FROM feedback WHERE id=?", citing)).isOne();
    }

    @Test
    void shouldDeleteAllFeedbackOfTheWorkspaceOnly() {
        UUID mine = feedback(scenario, check(scenario));
        UUID second = feedback(scenario, check(data.onOtherWork(scenario)));
        UUID foreign = feedback(other, check(other));
        // Nobody knows whether this comment is on the work, and the purge does not wait for it.
        UUID copy = copy(scenario, mine, "WRITE_STARTED", Instant.now());

        int deleted = Objects.requireNonNull(transactions.execute(status -> {
            erasure.requireWorkspaceAcknowledged(scenario.workspace().getId());
            return erasure.deleteWorkspaceFeedback(scenario.workspace().getId());
        }));

        assertThat(deleted).isEqualTo(2);
        assertThat(count("SELECT count(*) FROM feedback WHERE id IN (?, ?)", mine, second))
                .isZero();
        assertThat(count(
                        "SELECT count(*) FROM text_source WHERE workspace_id=?",
                        scenario.workspace().getId()))
                .isZero();
        assertThat(count("SELECT count(*) FROM feedback_copy WHERE id=?", copy)).isZero();
        assertPlacementGone(copy);
        assertThat(count("SELECT count(*) FROM feedback WHERE id=?", foreign)).isOne();
    }

    @Test
    void shouldDiscardAReceiptWaitingForDeletion() throws Exception {
        long workspace = scenario.workspace().getId();
        UUID check = check(scenario);
        UUID text = feedback(scenario, check);
        UUID copy = copy(scenario, text, "WRITE_STARTED", Instant.now());
        // An edit already names the outside comment. Erasure keeps its location while the receipt is in flight.
        PostgreSQLTestContainer.ownerJdbc()
                .update("UPDATE comment_placement SET edited_ref='edited-note' WHERE copy_id=?", copy);
        var deletion = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> assertThat(erasure.eraseBasedOn(
                                workspace, List.of(check), NOTHING_PLANNED, CheckErasureCause.WITHDRAWAL))
                        .isOne());
        var late = CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(
                () -> transactions.execute(status -> writes.confirmPosted(
                        workspace,
                        text,
                        copy,
                        Instant.now(),
                        new CommentPlacements.Location("edited-note", null, null)))));
        deletion.commitAfter(
                late,
                () -> assertThat(deletion.blockedStatements())
                        .anySatisfy(
                                statement -> assertThat(statement).containsIgnoringCase("update comment_placement")));
        assertThat(late.get(30, TimeUnit.SECONDS)).isZero();
        assertThat(count("SELECT count(*) FROM feedback_copy WHERE id=?", copy)).isZero();
        assertPlacementGone(copy);
    }

    private static void assertPlacementGone(UUID copy) {
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForObject("SELECT count(*) FROM comment_placement WHERE copy_id=?", Long.class, copy))
                .isZero();
    }

    private UUID check(Scenario in) {
        return data.check(in, CheckOutcome.NOT_MET, Instant.now().minus(Duration.ofHours(1)))
                .getId();
    }

    private UUID feedback(Scenario in, UUID checkId) {
        UUID id = UUID.randomUUID();
        var check = fixtureRows.queryForMap(
                "SELECT review_id, item_id, about_account_id FROM review_check WHERE id = ?", checkId);
        fixtureRows.update(
                "INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,"
                        + "created_at) VALUES(?,?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),?,'PRACTICE_PAGE','READY','erasure-canary',?)",
                id,
                in.workspace().getId(),
                check.get("review_id"),
                check.get("item_id"),
                check.get("item_id"),
                in.workspace().getId(),
                check.get("about_account_id"),
                Timestamp.from(Instant.now()));
        fixtureRows.update(
                "INSERT INTO text_source(id,workspace_id,feedback_id,check_id,person_account_id,ordinal)"
                        + " VALUES(?,?,?,?,?,0)",
                UUID.randomUUID(),
                in.workspace().getId(),
                id,
                checkId,
                check.get("about_account_id"));
        return id;
    }

    private UUID copy(Scenario in, UUID feedback, String state, @Nullable Instant writeStartedAt) {
        UUID id = UUID.randomUUID();
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        """
                WITH sample (id,workspace_id,feedback_id,kind,position,state,write_started_at) AS (
                 VALUES (CAST(? AS uuid),?,CAST(? AS uuid),'SUMMARY',0,?,CAST(? AS timestamptz))
                ), stored AS (
                 INSERT INTO feedback_copy (id,workspace_id,feedback_id,kind,position)
                 SELECT id,workspace_id,feedback_id,kind,position FROM sample RETURNING id
                )
                INSERT INTO comment_placement (copy_id,workspace_id,owner_id,wanted,seen,state,write_started_at)
                SELECT id,workspace_id,feedback_id,'PRESENT',CASE state WHEN 'POSTED' THEN 'PRESENT' WHEN 'RETRACTED' THEN 'GONE' WHEN 'WRITE_STARTED' THEN 'UNKNOWN' ELSE 'NOTHING' END,
                       state,write_started_at FROM sample JOIN stored USING(id)
                """,
                        id,
                        in.workspace().getId(),
                        feedback,
                        state,
                        writeStartedAt == null ? null : Timestamp.from(writeStartedAt));
        return id;
    }

    private long count(String sql, Object... arguments) {
        return Objects.requireNonNull(fixtureRows.queryForObject(sql, Long.class, arguments));
    }
}
