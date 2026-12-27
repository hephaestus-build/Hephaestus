package de.tum.cit.aet.hephaestus.mentor.feedback.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyUnresolved;
import de.tum.cit.aet.hephaestus.delivery.action.CommentPlacements;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackErasure;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultErasureCause;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Reviews erase results through {@link FeedbackErasure}, so the mentor's feedback rows go through its own port, in
 * the caller's transaction. Each case asserts on rows.
 */
class FeedbackErasureIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private FeedbackErasure erasure;

    @Autowired
    private CommentPlacements.Writes writes;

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

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldDenyAllPlacementAccessOutsideTheBoundWorkspace(boolean workPlace) {
        long local = scenario.workspace().getId();
        long foreign = other.workspace().getId();
        UUID owner = feedback(other, result(other));
        UUID id = copy(other, owner, "PLANNED", null);
        String read = "SELECT count(*) FROM public.comment_receipts(?,ARRAY[?]::uuid[])";
        assertThat(jdbc.queryForObject(read, Long.class, foreign, id)).isOne();
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
                    if (workPlace) owners.ofWorkPlaceJob(local, 1L);
                    else owners.ofWorkspaceJob(local);
                    assertThat(jdbc.queryForObject("SELECT current_user", String.class))
                            .isEqualTo("hephaestus_app");
                    assertThat(jdbc.queryForObject(read, Long.class, foreign, id))
                            .isZero();
                    assertThat(jdbc.update(
                                    "UPDATE comment_placement SET wanted='GONE' WHERE workspace_id=? AND copy_id=?",
                                    foreign,
                                    id))
                            .isZero();
                    assertThat(jdbc.update(
                                    "DELETE FROM comment_placement WHERE workspace_id=? AND copy_id=?", foreign, id))
                            .isZero();
                    jdbc.update(
                            "INSERT INTO comment_placement(copy_id,workspace_id,owner_id,wanted,seen,state) VALUES(gen_random_uuid(),?,?,'PRESENT','NOTHING','PLANNED')",
                            foreign,
                            owner);
                }))
                .hasStackTraceContaining("row-level security");
    }

    @Test
    void shouldDeleteOnlyTheFeedbackThatCitesTheErasedResults() {
        UUID erased = result(scenario);
        UUID kept = result(data.onOtherWork(scenario));
        UUID otherWorkspace = result(other);
        UUID citing = feedback(scenario, erased);
        UUID copy = copy(scenario, citing, "PLANNED", null);
        UUID remaining = feedback(scenario, kept);
        UUID foreign = feedback(other, otherWorkspace);

        int deleted = transactions.execute(status ->
                erasure.eraseBasedOn(scenario.workspace().getId(), List.of(erased), ResultErasureCause.RETENTION));

        assertThat(deleted).isOne();
        assertThat(count("SELECT count(*) FROM feedback WHERE id=?", citing)).isZero();
        assertThat(count("SELECT count(*) FROM text_source WHERE feedback_id=?", citing))
                .isZero();
        assertThat(count("SELECT count(*) FROM feedback_copy WHERE id=?", copy)).isZero();
        assertPlacementGone(copy);
        assertThat(count("SELECT count(*) FROM feedback WHERE id=?", remaining))
                .as("feedback of another result stays")
                .isOne();
        assertThat(count("SELECT count(*) FROM feedback WHERE id=?", foreign))
                .as("feedback of another workspace stays")
                .isOne();
        assertThat(count("SELECT count(*) FROM result WHERE id=?", erased))
                .as("Reviews delete their own results")
                .isOne();
    }

    @Test
    void shouldDeleteNothingWhenNoFeedbackCitesTheResults() {
        UUID erased = result(scenario);
        UUID kept = result(data.onOtherWork(scenario));
        UUID remaining = feedback(scenario, kept);

        int deleted = transactions.execute(status ->
                erasure.eraseBasedOn(scenario.workspace().getId(), List.of(erased), ResultErasureCause.WITHDRAWAL));

        assertThat(deleted).isZero();
        assertThat(count("SELECT count(*) FROM feedback WHERE id=?", remaining)).isOne();
    }

    @Test
    void shouldRefuseAndKeepTheFeedbackWhenACopyMayBeOutsideHephaestus() {
        UUID erased = result(scenario);
        UUID citing = feedback(scenario, erased);
        copy(scenario, citing, "WRITE_STARTED", Instant.now());

        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> erasure.eraseBasedOn(
                        scenario.workspace().getId(), List.of(erased), ResultErasureCause.WITHDRAWAL)))
                .isInstanceOf(PersonDataCopyUnresolved.class)
                .hasMessageContaining("unresolved provider write");

        assertThat(count("SELECT count(*) FROM feedback WHERE id=?", citing)).isOne();
    }

    @Test
    void shouldRefuseToEraseOutsideTheCallersTransaction() {
        UUID erased = result(scenario);
        UUID citing = feedback(scenario, erased);

        assertThatThrownBy(() -> erasure.eraseBasedOn(
                        scenario.workspace().getId(), List.of(erased), ResultErasureCause.WITHDRAWAL))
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
        UUID mine = feedback(scenario, result(scenario));
        UUID second = feedback(scenario, result(data.onOtherWork(scenario)));
        UUID foreign = feedback(other, result(other));
        UUID copy = copy(scenario, mine, "PLANNED", null);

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
    void shouldRefuseTheWorkspaceCheckWhenACopyMayBeOutsideHephaestus() {
        UUID mine = feedback(scenario, result(scenario));
        copy(scenario, mine, "WRITE_STARTED", Instant.now());

        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> erasure.requireWorkspaceAcknowledged(
                        scenario.workspace().getId())))
                .isInstanceOf(PersonDataCopyUnresolved.class)
                .hasMessageContaining("unresolved provider write");

        assertThat(count("SELECT count(*) FROM feedback WHERE id=?", mine)).isOne();
    }

    @Test
    void shouldDiscardAReceiptWaitingForDeletion() throws Exception {
        long workspace = scenario.workspace().getId();
        UUID result = result(scenario);
        UUID text = feedback(scenario, result);
        UUID copy = copy(scenario, text, "WRITE_STARTED", Instant.now());
        // An edit already names the outside comment. Erasure keeps its location while the receipt is in flight.
        PostgreSQLTestContainer.ownerJdbc()
                .update("UPDATE comment_placement SET edited_ref='edited-note' WHERE copy_id=?", copy);
        var deletion = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> assertThat(erasure.eraseBasedOn(workspace, List.of(result), ResultErasureCause.WITHDRAWAL))
                        .isOne());
        var late = CompletableFuture.supplyAsync(() -> transactions.execute(status -> writes.confirmPosted(
                workspace, text, copy, Instant.now(), new CommentPlacements.Location("edited-note", null, null))));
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

    private UUID result(Scenario in) {
        return data.result(in, ResultOutcome.NOT_MET, Instant.now().minus(Duration.ofHours(1)))
                .getId();
    }

    private UUID feedback(Scenario in, UUID resultId) {
        UUID id = UUID.randomUUID();
        var result =
                jdbc.queryForMap("SELECT review_id, item_id, person_account_id FROM result WHERE id = ?", resultId);
        jdbc.update(
                "INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,"
                        + "created_at) VALUES(?,?,?,?,(SELECT kind FROM item WHERE id=? AND workspace_id=?),?,'PRACTICE_PAGE','READY','erasure-canary',?)",
                id,
                in.workspace().getId(),
                result.get("review_id"),
                result.get("item_id"),
                result.get("item_id"),
                in.workspace().getId(),
                result.get("person_account_id"),
                Timestamp.from(Instant.now()));
        jdbc.update(
                "INSERT INTO text_source(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)"
                        + " VALUES(?,?,?,?,?,0)",
                UUID.randomUUID(),
                in.workspace().getId(),
                id,
                resultId,
                result.get("person_account_id"));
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
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, arguments));
    }
}
