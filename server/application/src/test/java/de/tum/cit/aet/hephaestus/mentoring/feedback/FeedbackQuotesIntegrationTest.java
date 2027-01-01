package de.tum.cit.aet.hephaestus.mentoring.feedback;

import static de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures.WITH_CURRENT_ACCESS;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.ai.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.practice.settings.PracticeSettingsFixtures;
import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.review.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;

/** What stored feedback shows of its quotes before and after its reader loses access to the quoted pull request. */
class FeedbackQuotesIntegrationTest extends BaseIntegrationTest {
    /** Without the receipt of its capture a check shows no words. */
    private static final HistoryCustody CAPTURED = new HistoryCustody(true, false, List.of(), List.of(), List.of());

    private static final String QUOTE = "changed();";
    private static final String PROSE = "Add a test for this call.";

    @Autowired
    ReviewIntegrationData data;

    @Autowired
    WebTestClient http;

    @Autowired
    @FixtureSql.Rows
    JdbcClient jdbc;

    Scenario scenario;
    long workspace;
    ReviewCheck check;

    @BeforeEach
    void aResultOnAPullRequestThatItsPersonMayOpen(@Autowired MonitoredPullRequestData monitored) {
        scenario = monitored.of(data.scenario());
        workspace = scenario.workspace().getId();
        PracticeSettingsFixtures.automaticWithWorkCopy(workspace);
        assertThat(jdbc.sql("""
                UPDATE github.connected_repository SET visibility_class = 'WORKSPACE', proof_state = 'PROVEN',
                    proof_reason = 'PUBLIC_ON_PROVIDER', repository_visibility_confirmed_at = statement_timestamp(),
                    public_observation_at = statement_timestamp(), %s
                WHERE workspace_id = :ws
                """.formatted(WITH_CURRENT_ACCESS))
                        .param("ws", workspace)
                        .update())
                .isOne();
        var at = Instant.now();
        check = data.operationalResultWithCustody(scenario, CheckOutcome.NOT_MET, at, at, "version-1", CAPTURED);
    }

    @Test
    void shouldHideTheQuotesOnThePracticePageWhenItsPersonLosesAccess() {
        feedback(FeedbackDestination.PRACTICE_PAGE);

        shouldKeepOnlyTheProseWithoutAccess("/practices/feedback/practice-page");
    }

    @Test
    void shouldHideTheQuotesOfFeedbackOnTheWorkInEachPageThatShowsItsWords() {
        var id = feedback(FeedbackDestination.ON_WORK);

        shouldKeepOnlyTheProseWithoutAccess(
                "/practices/reviews/feedback",
                "/practices/reviews/feedback/" + id,
                "/practices/reviews/" + check.getReviewId() + "/trace",
                "/practices/standings");
    }

    private void shouldKeepOnlyTheProseWithoutAccess(String... paths) {
        for (String path : paths)
            assertThat(read(path)).as(path).contains(PROSE).contains(QUOTE);
        closeTheRepository();
        for (String path : paths)
            assertThat(read(path)).as(path).contains(PROSE).doesNotContain(QUOTE);
    }

    private UUID feedback(FeedbackDestination destination) {
        var id = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,created_at,delivered_at)
            VALUES(:id,:ws,:review,:item,(SELECT kind FROM item WHERE id=:item AND workspace_id=:ws),:developer,:destination,'DELIVERED',:body,:at,:at)
            """)
                .param("id", id)
                .param("ws", workspace)
                .param("review", check.getReviewId())
                .param("item", destination == FeedbackDestination.ON_WORK ? check.getItemId() : null)
                .param("developer", check.getAboutAccountId())
                .param("destination", destination.name())
                .param("body", PROSE + "\n\n```java\n" + QUOTE + "\n```\n\nCall `" + QUOTE + "` once.")
                .param("at", Timestamp.from(check.getRecordedAt()))
                .update();
        jdbc.sql("""
            INSERT INTO text_source(id,workspace_id,feedback_id,check_id,person_account_id,ordinal)
            VALUES(:id,:ws,:feedback,:check,:developer,0)
            """)
                .param("id", UUID.randomUUID())
                .param("ws", workspace)
                .param("feedback", id)
                .param("check", check.getId())
                .param("developer", check.getAboutAccountId())
                .update();
        return id;
    }

    private void closeTheRepository() {
        assertThat(jdbc.sql(
                                "UPDATE github.connected_repository SET visibility_class = 'RESTRICTED', proof_state = 'PENDING',"
                                        + " proof_reason = 'LISTING_INCOMPLETE', repository_visibility_confirmed_at = NULL,"
                                        + " public_observation_at = NULL WHERE workspace_id = :ws")
                        .param("ws", workspace)
                        .update())
                .isOne();
    }

    private String read(String path) {
        return Objects.requireNonNull(http.get()
                .uri("/workspaces/" + scenario.workspace().getWorkspaceSlug() + path)
                .headers(h ->
                        h.setBearerAuth("mock-jwt-member-" + scenario.account().getId()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody());
    }
}
