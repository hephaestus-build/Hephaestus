package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentoring.privacy.adapter.PracticesPersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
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
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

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
        var cancellation = WorkFixtures.inWorkspace(
                scenario.workspace().getId(),
                () -> HeldTransaction.holdIn(
                        transactions,
                        jdbc,
                        () -> fixtureRows.update("UPDATE review SET cancel_requested=true WHERE id=?", review.getId()),
                        () -> fixtureRows.update(
                                "UPDATE review_item SET state='WITHHELD', reason='CANCELLED' WHERE review_id=?",
                                review.getId())));

        var erasure = erase(listed);
        cancellation.commitAfter(
                erasure,
                () -> assertThat(erasure)
                        .as("the erasure waits for the review before it deletes an item")
                        .isNotDone());

        assertThat(erasure.get(20, TimeUnit.SECONDS)).isEqualTo(2);
    }

    private PersonDataSelection itemsOf(UUID id) {
        return new PersonDataSelection(fixtureRows.query(
                "SELECT workspace_id, review_id, practice_id, item_id FROM review_item WHERE review_id=?",
                (row, number) -> new PersonDataSelection.RowKey(Map.of(
                        "workspace_id", row.getString(1),
                        "review_id", row.getString(2),
                        "practice_id", row.getString(3),
                        "item_id", row.getString(4))),
                id));
    }

    private CompletableFuture<Long> erase(PersonDataSelection items) {
        var store = personDataSteps.of(personData).stream()
                .filter(step -> step.store().equals("review_item"))
                .findFirst()
                .orElseThrow();
        return CompletableFuture.supplyAsync(() -> store.erase(items, new PersonScope(person, List.of(), List.of())));
    }
}
