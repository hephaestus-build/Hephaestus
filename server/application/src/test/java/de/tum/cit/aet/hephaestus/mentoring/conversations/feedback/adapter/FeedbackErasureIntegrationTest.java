package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.PlannedWords;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.privacy.spi.FeedbackErasure;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Reviews erase checks through {@link FeedbackErasure}, so the words that the feedback plans in Mentoring copied from
 * them go through its port, in the caller's transaction. Each case asserts on rows.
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
    private ItemPlans plans;

    private Scenario scenario;
    private Scenario other;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        other = data.scenario();
    }

    @Test
    void shouldForgetTheWordsOfTheSightedProblemsInItsWorkspaceOnly() {
        UUID erased = check(scenario);
        var told = PlannedWords.of(erased);
        var elsewhere = PlannedWords.of(check(data.onOtherWork(scenario)));
        var foreign = PlannedWords.of(check(other));

        // The ids of another workspace open nothing there.
        transactions.executeWithoutResult(status -> erasure.forgetWords(
                scenario.workspace().getId(),
                new FeedbackErasure.Sighted(
                        List.of(told.itemId(), foreign.itemId()), List.of(told.problemId(), foreign.problemId()))));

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
                        "UPDATE feedback_delivery_problem SET names = '{people-jonas}' WHERE item_id = ?",
                        told.itemId()));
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
    void shouldRefuseToForgetOutsideTheCallersTransaction() {
        var told = PlannedWords.of(check(scenario));

        assertThatThrownBy(() -> erasure.forgetWords(
                        scenario.workspace().getId(),
                        new FeedbackErasure.Sighted(List.of(told.itemId()), List.of(told.problemId()))))
                .isInstanceOf(IllegalTransactionStateException.class);

        assertThat(told.forgotten()).isFalse();
    }

    private UUID check(Scenario in) {
        return data.check(in, CheckOutcome.NOT_MET, Instant.now().minus(Duration.ofHours(1)))
                .getId();
    }
}
