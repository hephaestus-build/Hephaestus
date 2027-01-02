package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures.WITH_CURRENT_ACCESS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardAnswerRows;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;

/** What stored feedback shows of its quotes before and after its reader loses access to the quoted pull request. */
class FeedbackQuotesIntegrationTest extends BaseIntegrationTest {
    private static final String NOTE = "The generated file is checked elsewhere.";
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
        write("""
                INSERT INTO reviews.evidence(id,workspace_id,check_id,finding_version_id,ordinal,kind,item_id,version,
                    part_type,part_key,quote,quoted,connection_id)
                SELECT gen_random_uuid(),workspace_id,check_id,finding_version_id,ordinal+1,kind,item_id,version,
                    part_type,part_key,'%s',true,connection_id
                FROM reviews.evidence WHERE workspace_id=:ws
                """.formatted(QUOTE));
    }

    @MockitoBean
    SessionComments comments;

    @Test
    void shouldHideTheCommentWhenTheReaderLosesTheWork() {
        var routes = commented();
        for (var path : routes) assertThat(read(path)).as(path).contains(PROSE, QUOTE);
        assertThat(read(own()))
                .contains(BoardAnswerRows.findingVersionOf(review.getId()).toString());
        closeTheRepository();
        assertThat(read(own())).isEqualTo("[]");
        for (var path : routes) assertThat(read(path)).as(path).doesNotContain(QUOTE);
    }

    /** The list names the comment and never asks its tool for the text, so it has no quote to hide. */
    @Test
    void shouldListTheCommentWithoutItsWords() {
        commented();
        assertThat(read("/practices/reviews/feedback"))
                .contains(review.getId().toString())
                .doesNotContain(PROSE, QUOTE);
    }

    /** A comment that Hephaestus took back has no words to hide, and the answer to it still belongs to the work. */
    @Test
    void shouldShowTheAnswerToAWithdrawnCommentOnlyWithTheWork() {
        var id = data.commentAt(review, Instant.now());
        write("""
                INSERT INTO feedback_response(id,workspace_id,account_id,finding_version_id,resolution,comment,
                    created_at)
                SELECT gen_random_uuid(),workspace_id,account_id,finding_version_id,'NOT_APPLICABLE','%s',now()
                FROM feedback_delivery WHERE workspace_id=:ws AND place='WORK'
                """.formatted(NOTE));
        write("UPDATE feedback_delivery SET took_back=true WHERE workspace_id=:ws AND place='WORK'");
        var detail = "/practices/reviews/feedback/" + id;
        assertThat(read(detail)).contains("\"withdrawn\":true", "NOT_APPLICABLE", NOTE);
        closeTheRepository();
        assertThat(read(detail)).contains("\"withdrawn\":true").doesNotContain("NOT_APPLICABLE", NOTE);
    }

    /** The reader still opens the work, through a connection that did not supply the words. */
    @Test
    void shouldHideOnlyTheQuoteWhenTheConnectionThatSuppliedItIsGone() {
        var routes = commented();
        write("UPDATE reviews.evidence SET connection_id = NULL WHERE workspace_id = :ws");
        for (var path : routes) assertThat(read(path)).as(path).contains(PROSE).doesNotContain(QUOTE);
    }

    private void write(String sql) {
        int changed = WorkFixtures.inWorkspace(
                workspace, () -> jdbc.sql(sql).param("ws", workspace).update());
        assertThat(changed).isPositive();
    }

    /** Puts a comment with a quote on the work and returns the routes that show its text. */
    private List<String> commented() {
        var id = data.commentAt(review, Instant.now());
        var text = PROSE + "\n\n```java\n" + QUOTE + "\n```\n\nCall `" + QUOTE + "` once.";
        var person = Objects.requireNonNull(scenario.account().getId());
        when(comments.delivered(workspace, review.getItemId()))
                .thenReturn(List.of(LiveComment.of(review, person, text)));
        return List.of("/practices/reviews/feedback/" + id, "/evaluation/traces/reviews/" + review.getId());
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

    /** The feedback on the item for the person whom it is about. */
    private String own() {
        return "/practices/items/" + review.getItemId() + "/feedback";
    }

    private String read(String path) {
        return Objects.requireNonNull(get(path)
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody());
    }

    private WebTestClient.ResponseSpec get(String path) {
        return http.get()
                .uri("/workspaces/" + scenario.workspace().getWorkspaceSlug() + path)
                .headers(h ->
                        h.setBearerAuth("mock-jwt-member-" + scenario.account().getId()))
                .exchange();
    }
}
