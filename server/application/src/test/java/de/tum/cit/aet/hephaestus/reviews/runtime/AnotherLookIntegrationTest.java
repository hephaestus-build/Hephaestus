package de.tum.cit.aet.hephaestus.reviews.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.ai.spi.ModelKind;
import de.tum.cit.aet.hephaestus.reviews.contract.AnotherLook;
import de.tum.cit.aet.hephaestus.reviews.contract.AnotherLook.Answer;
import de.tum.cit.aet.hephaestus.reviews.review.AbstractResultAdmissionIntegrationTest;
import de.tum.cit.aet.hephaestus.reviews.review.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.spi.FrozenModel;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCause;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** The session of a work item asks for another look, up to the recorded review. */
class AnotherLookIntegrationTest extends AbstractResultAdmissionIntegrationTest {
    private static final String QUESTION = "Is the retry safe to repeat?";

    @Autowired
    private AnotherLook looks;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private MonitoredPullRequestData monitored;

    @Autowired
    private ReviewRepository reviews;

    @Autowired
    private JdbcTemplate jdbc;

    private Scenario scenario;
    private long workspace;
    private long item;
    private long author;

    @BeforeEach
    void setUp() {
        scenario = monitored.of(data.scenario());
        workspace = scenario.workspace().getId();
        item = scenario.item().getId();
        author = Objects.requireNonNull(scenario.account().getId());
        jdbc.update("UPDATE account SET ai_choice='CLOUD', ai_choice_at=now() WHERE id=?", author);
        when(budget.canRequest(workspace)).thenReturn(true);
        when(models.models(eq(workspace), anyList()))
                .thenReturn(List.of(new BoundModelSlot(
                        "review",
                        ModelKind.CHAT,
                        new FrozenModel("instance:1", "OPENAI_COMPLETIONS", "test-model", null, Map.of()))));
    }

    @Test
    void shouldRecordOneReviewForTheQuestionOfTheItemsSession() {
        var asked = ask("call-1", null, QUESTION);

        var review =
                reviews.findByIdAndWorkspaceId(asked(asked).review(), workspace).orElseThrow();
        assertThat(review.getItemId()).isEqualTo(item);
        assertThat(review.getQuestion()).isEqualTo(QUESTION);
        assertThat(review.getRequestedById()).as("no person asked").isNull();
        assertThat(review.cause()).isEqualTo(new ReviewCause(ReviewCause.Source.SESSION, "work:" + item, "message-1"));
        assertThat(review.getStatus()).isEqualTo(ReviewStatus.QUEUED);

        assertThat(ask("call-1", null, QUESTION)).as("the same call").isEqualTo(asked);
        assertThat(ask("call-2", review.getItemVersion(), QUESTION))
                .as("the same question while the review waits")
                .isEqualTo(asked);
        assertThat(all()).hasSize(1);
    }

    @Test
    void shouldFindTheReviewOfALostAnswerAfterTheItemChanged() {
        var asked = ask("call-1", null, QUESTION);
        jdbc.update(
                "UPDATE github.pull_request SET head_sha=? WHERE id=?",
                "c".repeat(40),
                scenario.item().getSourceId());

        assertThat(ask("call-1", null, QUESTION)).isEqualTo(asked);
        assertThat(refusal(ask("call-2", all().getFirst().getItemVersion(), "Is the new helper used?")))
                .as("a question about the revision before")
                .startsWith("The item has a newer revision");
        assertThat(all()).hasSize(1);
    }

    @Test
    void shouldEndAfterTheLooksOfOneRevision() {
        for (int look = 1; look <= 3; look++) asked(ask("call-" + look, null, "Question " + look));

        assertThat(refusal(ask("call-4", null, "Question 4")))
                .startsWith("Hephaestus already took 3 looks at this revision.");
        assertThat(all()).hasSize(3);
    }

    @Test
    void shouldRefuseAnItemOfAnotherWorkspace() {
        var elsewhere = monitored.of(data.scenario());

        long other = elsewhere.item().getId();
        assertThatThrownBy(() -> ask(other, "call-1", null, QUESTION)).isInstanceOf(SecurityException.class);
        for (long place : List.of(workspace, elsewhere.workspace().getId()))
            assertThat(reviews.findByWorkspaceIdAndItemIdOrderByOrderedAtDescIdDesc(place, other))
                    .isEmpty();
    }

    @Test
    void shouldReadNothingOfAPersonWhoChoseNoAi() {
        jdbc.update("UPDATE account SET ai_choice='NO_AI', ai_choice_at=now() WHERE id=?", author);

        var asked = ask("call-1", null, QUESTION);

        // The answer to the session does not tell the choice.
        asked(asked);
        assertThat(all())
                .singleElement()
                .satisfies(review -> assertThat(review.getStatus()).isEqualTo(ReviewStatus.PARTIAL));
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForObject(
                                "SELECT count(*) FROM review_assignment WHERE workspace_id=?", Long.class, workspace))
                .as("no run reads the work")
                .isZero();
    }

    private List<Review> all() {
        return reviews.findByWorkspaceIdAndItemIdOrderByOrderedAtDescIdDesc(workspace, item);
    }

    private Answer ask(String key, @Nullable String revision, String question) {
        return ask(item, key, revision, question);
    }

    private Answer ask(long item, String key, @Nullable String revision, String question) {
        return looks.request(
                new AnotherLook.Look(workspace, item, "work:" + item, key, revision, question, "message-1"));
    }

    private static Answer.Asked asked(Answer answer) {
        assertThat(answer).isInstanceOf(Answer.Asked.class);
        return (Answer.Asked) answer;
    }

    private static String refusal(Answer answer) {
        assertThat(answer).isInstanceOf(Answer.Refused.class);
        return ((Answer.Refused) answer).reason();
    }
}
