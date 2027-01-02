package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;

import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventService;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.FoundBy;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventInput;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewCompletion;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.OccasionHistory;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

@DisplayName("The last review of a version asks once for the Workflows that no review answered")
class ReviewFollowUpIntegrationTest extends AbstractCheckAdmissionIntegrationTest {
    private static final Instant FIRST = Instant.parse("2026-05-04T08:00:00Z");

    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewService reviews;

    @Autowired
    ItemEventService itemEvents;

    @Autowired
    @FixtureSql.Rows
    JdbcTemplate jdbc;

    private ReviewIntegrationData.Scenario scenario;
    private long workspace;
    private long person;
    private String version;
    private UUID occasion;

    @BeforeEach
    void workWithAnOccasion() {
        reviews = fixtureSql.asWorkspaceCaller(reviews);
        scenario = data.scenario();
        workspace = scenario.workspace().getId();
        person = Objects.requireNonNull(scenario.account().getId());
        version = "item-version-" + UUID.randomUUID();
        doReturn(new ProductItemQuery.CurrentWorkVersion.Known(version))
                .when(productItems)
                .currentWorkVersion(workspace, scenario.item().getId());
        occasion = occasion("opened", "{\"retained\":\"the record of the occasion\"}");
        OccasionHistory.decide(occasion, "STARTED", null, null);
    }

    @Test
    void shouldAskOnceWithTheRecordOfTheOccasionWhenReviewsEndWithoutAnAnswer() {
        unanswered(ofEvent(0));
        unanswered(ofEvent(1));

        assertThat(followUps())
                .singleElement()
                .satisfies(asked -> assertThat(itemEvents
                                .evidence(workspace, scenario.item().getId(), asked)
                                .record())
                        .contains("the record of the occasion"));
    }

    @Test
    void shouldWaitForEachOpenReviewOfTheVersion() {
        var first = ofEvent(0);
        var second = requested(1);

        unanswered(first);
        assertThat(followUps()).as("the second review can still answer").isEmpty();
        unanswered(second);

        assertThat(followUps()).hasSize(1);
    }

    @Test
    void shouldAskForNothingWhenANewerReviewAnswered() {
        var first = ofEvent(0);
        var second = requested(1);
        jdbc.update(
                "UPDATE reviews.review_workflow SET state='ANSWERED' WHERE workspace_id=? AND review_id=?",
                workspace,
                second.getId());

        end(second, ReviewStatus.COMPLETE, null);
        unanswered(first);

        assertThat(followUps()).isEmpty();
    }

    @Test
    void shouldLeaveItToAnOccasionOfTheVersionThatStillWaits() {
        var review = ofEvent(0);
        occasion("comment_added", null);

        unanswered(review);

        assertThat(followUps()).isEmpty();
    }

    /** An event review left its Workflow to a requested review, which ends without an answer. */
    @ParameterizedTest
    @CsvSource({
        "PARTIAL, DEADLINE, 1",
        "PARTIAL, EXECUTION_FAILED, 1",
        "PARTIAL, STALE_ROLLOUT_REVISION, 1",
        "FAILED, PREPARATION_FAILED, 1",
        "CANCELLED, NO_SANDBOX_ROOM, 1",
        "CANCELLED, CANCELLED, 1",
        "CANCELLED, CANCELLED_BY_ADMIN, 0",
        "CANCELLED, PERSON_DATA_ERASED, 0"
    })
    void shouldAskForAWorkflowThatTheReviewWhichTookItOverDidNotAnswer(
            ReviewStatus status, ReviewStopReason reason, int expected) {
        var replaced = ofEvent(0);
        var requested = requested(1);
        end(replaced, ReviewStatus.CANCELLED, ReviewStopReason.REPLACED);

        end(requested, status, reason);

        assertThat(followUps()).hasSize(expected);
    }

    @Test
    void shouldAskForNothingWhenAnEventReviewThatTookNothingOverFails() {
        end(ofEvent(0), ReviewStatus.FAILED, ReviewStopReason.PREPARATION_FAILED);

        assertThat(followUps()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldAskForNoWorkflowThatWasTurnedOffAfterTheReviewWasAskedFor(boolean onAgain) {
        var review = ofEvent(0);
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        onAgain
                                ? "UPDATE workflow_head SET turned_off_at=now() WHERE workspace_id=? AND workflow_key=?"
                                : "UPDATE workflow_head SET turned_off_at=now(),off_version_id=active_version_id,"
                                        + "active_version_id=NULL WHERE workspace_id=? AND workflow_key=?",
                        workspace,
                        ReviewIntegrationData.WORKFLOW);

        unanswered(review);

        assertThat(followUps()).isEmpty();
    }

    private UUID occasion(String name, @Nullable String record) {
        return itemEvents.record(new ItemEventInput(
                workspace,
                scenario.item().getId(),
                EventType.of(name),
                version,
                null,
                Instant.now(),
                FoundBy.WEBHOOK,
                null,
                null,
                record,
                null,
                null));
    }

    private Review ofEvent(int minutes) {
        var review = data.activeReview(scenario, person, ReviewStatus.QUEUED, FIRST.plusSeconds(60L * minutes), null);
        jdbc.update("UPDATE review SET event_id=? WHERE workspace_id=? AND id=?", occasion, workspace, review.getId());
        return review;
    }

    private Review requested(int minutes) {
        return data.activeReview(scenario, person, ReviewStatus.QUEUED, FIRST.plusSeconds(60L * minutes), person);
    }

    private void unanswered(Review review) {
        end(review, ReviewStatus.PARTIAL, ReviewStopReason.DEADLINE);
    }

    private void end(Review review, ReviewStatus status, @Nullable ReviewStopReason reason) {
        reviews.complete(
                workspace, review.getId(), new ReviewCompletion(status, reason, Instant.now(), review.getOrderedAt()));
    }

    private List<UUID> followUps() {
        return jdbc.query(
                "SELECT id FROM item_event WHERE workspace_id=? AND item_id=? AND name=? AND item_version=?",
                (row, _) -> row.getObject(1, UUID.class),
                workspace,
                scenario.item().getId(),
                EventType.CARRIED.wire(),
                version);
    }
}
