package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.TeamReviewRows;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The database copies who may read a review, and the work it is about, to each feedback of the review. */
class FeedbackAudienceIntegrationTest extends BaseIntegrationTest {
    private static final Instant AT = Instant.parse("2026-11-01T10:00:00Z");

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private FeedbackRepository feedback;

    private TeamReviewRows rows;
    private UUID team;
    private long workspace;
    private long developer;
    private Result open;
    private Result ofTeam;
    private Result ofPrivate;

    @BeforeEach
    void setUp() {
        var scenario = data.scenario();
        workspace = Objects.requireNonNull(scenario.workspace().getId());
        developer = Objects.requireNonNull(scenario.account().getId());
        rows = new TeamReviewRows(jdbc);
        team = rows.team(workspace, developer);
        open = data.result(scenario, ResultOutcome.NOT_MET, AT);
        ofTeam = data.result(data.onOtherWork(scenario), ResultOutcome.NOT_MET, AT);
        rows.readBy(ofTeam.getReviewId(), team);
        ofPrivate = data.result(data.onOtherWork(scenario), ResultOutcome.NOT_MET, AT);
        rows.audience(ofPrivate.getReviewId(), "SUBMITTED_VERSION", ReviewAudience.PERSONAL, null);
    }

    @Test
    void shouldShowOnlyTheFeedbackOfAReviewThatOthersMayRead() {
        var shown = page(open);
        var teams = page(ofTeam);
        var kept = page(ofPrivate);

        assertThat(List.of(shown, teams, kept))
                .extracting(Feedback::getAudience, Feedback::getAudienceTeamId, Feedback::getReviewedItemId)
                .containsExactly(
                        tuple(FeedbackAudience.OPEN, null, open.getItemId()),
                        tuple(FeedbackAudience.TEAM, team, ofTeam.getItemId()),
                        tuple(FeedbackAudience.PRIVATE, null, ofPrivate.getItemId()));
        assertThat(feedback.findReadablePracticePage(workspace, List.of(developer)))
                .extracting(Feedback::getId)
                .containsExactly(shown.getId());
    }

    @Test
    void shouldTakeTheAudienceFromTheReviewAndNotFromTheWriter() {
        UUID id = UUID.randomUUID();
        jdbc.sql(
                        "INSERT INTO feedback(id, workspace_id, review_id, person_account_id, destination, state, audience,"
                                + " reviewed_item_id) VALUES (:id, :ws, :review, :person, 'PRACTICE_PAGE', 'READY', 'OPEN', :item)")
                .param("id", id)
                .param("ws", workspace)
                .param("review", ofTeam.getReviewId())
                .param("person", developer)
                .param("item", open.getItemId())
                .update();

        var stored = feedback.findById(id).orElseThrow();
        assertThat(stored.getAudience()).isEqualTo(FeedbackAudience.TEAM);
        assertThat(stored.getAudienceTeamId()).isEqualTo(team);
        assertThat(stored.getReviewedItemId()).isEqualTo(ofTeam.getItemId());
    }

    /** The copy is made once, so no later source may be closed to the readers of open feedback. */
    @Test
    void shouldRefuseThatOpenFeedbackRestsOnAPrivateResult() {
        assertThatThrownBy(() -> rows.feedback(open.getReviewId(), ofPrivate, "PRACTICE_PAGE", "READY", null, false))
                .rootCause()
                .isInstanceOfSatisfying(
                        SQLException.class, sql -> assertThat(sql.getSQLState()).isEqualTo("23514"));
        rows.feedback(ofPrivate.getReviewId(), ofPrivate, "PRACTICE_PAGE", "READY", null, false);
    }

    private Feedback page(Result result) {
        return feedback.saveAndFlush(Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspace)
                .reviewId(result.getReviewId())
                .developerId(developer)
                .destination(FeedbackDestination.PRACTICE_PAGE)
                .state(FeedbackState.READY)
                .body("Add a focused regression test.")
                .createdAt(AT)
                .build());
    }
}
