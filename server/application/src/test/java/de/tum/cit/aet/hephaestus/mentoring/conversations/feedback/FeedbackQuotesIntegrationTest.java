package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures.WITH_CURRENT_ACCESS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.actions.spi.IntegrationActions;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter.Finding;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Cause;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Intent;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Place;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardAnswerRows;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;

/** What stored feedback shows of its quotes before and after its reader loses access to the quoted pull request. */
class FeedbackQuotesIntegrationTest extends BaseIntegrationTest {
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
    Review review;

    @BeforeEach
    void aReviewOfAPullRequestThatItsAuthorMayOpen(@Autowired MonitoredPullRequestData monitored) {
        databaseTestUtils.cleanDatabase();
        scenario = monitored.of(data.scenario());
        workspace = scenario.workspace().getId();
        assertThat(jdbc.sql("""
            UPDATE github.connected_repository SET visibility_class = 'WORKSPACE', proof_state = 'PROVEN',
                proof_reason = 'PUBLIC_ON_PROVIDER', repository_visibility_confirmed_at = statement_timestamp(),
                public_observation_at = statement_timestamp(), %s
            WHERE workspace_id = :ws
            """.formatted(WITH_CURRENT_ACCESS))
                        .param("ws", workspace)
                        .update())
                .isOne();
        review = data.answered(scenario, Instant.now(), ReviewAudience.OPERATIONAL);
    }

    @MockitoBean
    SessionComments comments;

    @Test
    void shouldHideTheCommentWhenTheReaderLosesTheWork() {
        var routes = commented();
        for (var path : routes) assertThat(read(path)).as(path).contains(PROSE, QUOTE);
        closeTheRepository();
        for (var path : routes) assertThat(read(path)).as(path).doesNotContain(QUOTE);
    }

    /** The reader still opens the work, through a connection that did not supply the words. */
    @Test
    void shouldHideOnlyTheQuoteWhenTheConnectionThatSuppliedItIsGone() {
        var routes = commented();
        assertThat(jdbc.sql("UPDATE reviews.evidence SET connection_id = NULL WHERE workspace_id = :ws")
                        .param("ws", workspace)
                        .update())
                .isPositive();
        for (var path : routes) assertThat(read(path)).as(path).contains(PROSE).doesNotContain(QUOTE);
    }

    /** Puts a comment with a quote on the work and returns the routes that show its text. */
    private List<String> commented() {
        var id = data.commentAt(review, Instant.now());
        var found = Set.of(
                new Finding(id.toString(), new ProviderVersion(Objects.requireNonNull(review.getItemVersion()))));
        var receipt = "comment:" + id;
        var entry = new EntryKey(
                BoardAnswerRows.findingOf(review.getId()),
                Objects.requireNonNull(scenario.account().getId()).toString(),
                Place.WORK);
        var intent = new Intent(
                "comment",
                "shared:" + review.getItemId(),
                Intent.Kind.TELL,
                List.of(entry),
                List.of(List.of("summary")),
                List.of(),
                1,
                Intent.State.CONFIRMED,
                null,
                receipt);
        var original = new IntegrationActions.Original(
                new IntegrationActions.Source(
                        new Principal(workspace, 3, 4, "github", "team", "bot"),
                        new Cause(new Receiver(workspace, 3), Optional.empty(), "review", Instant.EPOCH),
                        "session",
                        "comment",
                        Long.toString(review.getItemId()),
                        Optional.empty(),
                        new Integration.State(new ProviderVersion(review.getItemVersion()), "readers", "last", "open"),
                        "comment",
                        "comment",
                        false,
                        List.of(found)),
                new Location(receipt, "summary"),
                found);
        var text = PROSE + "\n\n```java\n" + QUOTE + "\n```\n\nCall `" + QUOTE + "` once.";
        when(comments.delivered(workspace, review.getItemId()))
                .thenReturn(List.of(new SessionComments.Comment(receipt, text, original, intent, false)));
        return List.of(
                "/practices/reviews/feedback",
                "/practices/reviews/feedback/" + id,
                "/evaluation/traces/reviews/" + review.getId(),
                "/practices/feedback/practice-page");
    }

    private void closeTheRepository() {
        assertThat(jdbc.sql("UPDATE github.connected_repository SET visibility_class = 'RESTRICTED', proof_state ="
                                + " 'PENDING', proof_reason = 'LISTING_INCOMPLETE',"
                                + " repository_visibility_confirmed_at = NULL, public_observation_at = NULL WHERE"
                                + " workspace_id = :ws")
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
