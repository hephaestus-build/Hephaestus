package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.mentor.adapter.privacy.PracticesPersonDataCatalog;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** The erasure of a person locks the reviews of the items that it deletes before the first item. */
class ReviewItemErasureLocksIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private PracticesPersonDataCatalog personData;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    private Scenario scenario;
    private long person;
    private Review review;

    @BeforeEach
    void createReview() {
        scenario = data.scenario();
        person = Objects.requireNonNull(scenario.account().getId());
        review = data.continuingReview(scenario, person, 0, 2);
    }

    /** The erasure of a person deletes items without a result too, and a cancellation closes the same items. */
    @Test
    void shouldEraseTheItemsOfAReviewThatIsCancelledMeanwhile() throws Exception {
        var listed = itemsOf(review.getId());
        assertThat(listed.rows()).hasSize(2);
        var cancellation = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.update("UPDATE review SET cancel_requested=true WHERE id=?", review.getId()),
                () -> jdbc.update(
                        "UPDATE review_item SET state='WITHHELD', reason='CANCELLED' WHERE review_id=?",
                        review.getId()));

        var erasure = erase(listed);
        cancellation.commitAfter(
                erasure,
                () -> assertThat(erasure)
                        .as("the erasure waits for the review before it deletes an item")
                        .isNotDone());

        assertThat(erasure.get(20, TimeUnit.SECONDS)).isEqualTo(2);
    }

    /** Each review with a deleted item, also one that only reuses a result, is locked in ID order. */
    @Test
    void shouldLockAReviewThatReusesAnErasedResultBeforeTheLaterReviewOfTheErasure() throws Exception {
        var result = data.result(scenario, ResultOutcome.MET, Instant.now());
        assertThat(jdbc.update(
                        "UPDATE review_item SET state='REUSED', result_id=? WHERE review_id=? AND practice_id=?",
                        result.getId(),
                        review.getId(),
                        result.getPracticeId()))
                .isOne();
        var inOrder = Stream.of(result.getReviewId(), review.getId())
                .sorted(Comparator.comparing(UUID::toString))
                .toList();
        var unselected = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.queryForList("SELECT id FROM review WHERE id=? FOR UPDATE", inOrder.getFirst()));

        var erasure = erase(itemsOf(inOrder.getLast()));
        unselected.commitAfter(
                erasure,
                () -> assertThat(jdbc.queryForList(
                                "SELECT id FROM review WHERE id=? FOR UPDATE SKIP LOCKED", inOrder.getLast()))
                        .as("the erasure waits for the first review and does not hold the second yet")
                        .hasSize(1));

        assertThat(erasure.get(20, TimeUnit.SECONDS)).isGreaterThanOrEqualTo(2);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM review_item WHERE result_id=?", Integer.class, result.getId()))
                .isZero();
    }

    private PersonDataSelection itemsOf(UUID id) {
        return new PersonDataSelection(jdbc.query(
                "SELECT workspace_id, review_id, practice_id, item_id FROM review_item WHERE review_id=?",
                (row, number) -> new PersonDataSelection.RowKey(Map.of(
                        "workspace_id", row.getString(1),
                        "review_id", row.getString(2),
                        "practice_id", row.getString(3),
                        "item_id", row.getString(4))),
                id));
    }

    private CompletableFuture<Long> erase(PersonDataSelection items) {
        var store = personData.contributors().stream()
                .filter(step -> step.store().equals("review_item"))
                .findFirst()
                .orElseThrow();
        return CompletableFuture.supplyAsync(() -> Objects.requireNonNull(
                transactions.execute(tx -> store.erase(items, new PersonScope(person, List.of(), List.of())))));
    }
}
