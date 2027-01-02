package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.WorkspaceRepositoryMonitorService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHRepositoryPermission;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.OwnChecks;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.runs.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardAnswerRows;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;

/** What stored feedback shows of its quotes before and after its reader loses access to the quoted pull request. */
class FeedbackQuotesIntegrationTest extends BaseIntegrationTest {
    private static final String NOTE = "The generated file is checked elsewhere.";
    private static final String QUOTE = "changed();";
    private static final String LIST = "/practices/reviews/feedback";
    private static final String PROSE = "Add a test for this call.";
    private static final String STATEMENT = "A recorded problem";

    @Autowired
    ReviewIntegrationData data;

    @Autowired
    WebTestClient http;

    @Autowired
    @FixtureSql.Rows
    JdbcClient jdbc;

    @Autowired
    @FixtureSql.Rows
    JdbcTemplate rows;

    Scenario scenario;
    long workspace;
    Review review;

    @BeforeEach
    void aReviewOfAPullRequestThatItsAuthorMayOpen(@Autowired MonitoredPullRequestData monitored) {
        databaseTestUtils.cleanDatabase();
        scenario = monitored.of(data.scenario());
        workspace = scenario.workspace().getId();
        monitored.openToEverybody(scenario);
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
        assertThat(read(LIST)).contains(review.getId().toString());
        assertThat(read(LIST + "/destinations")).contains("\"count\":1");
        assertThat(read("/practices/reviews/tab-counts")).contains("\"feedback\":1");
        assertThat(read(own()))
                .contains(BoardAnswerRows.findingVersionOf(review.getId()).toString());
        closeTheRepository();
        assertThat(read(own())).isEqualTo("[]");
        get(routes.getFirst()).expectStatus().isNotFound().expectBody(Void.class);
        assertThat(read(routes.getLast())).doesNotContain(QUOTE);
        assertThat(read(LIST)).contains("\"content\":[]", "\"totalElements\":0");
        assertThat(read(LIST + "/destinations")).isEqualTo("[]");
        assertThat(read("/practices/reviews/tab-counts")).contains("\"feedback\":0");
    }

    /** The list names the comment and never asks its tool for the text, so it has no quote to hide. */
    @Test
    void shouldListTheCommentWithoutItsWords() {
        commented();
        assertThat(read(LIST)).contains(review.getId().toString()).doesNotContain(PROSE, QUOTE);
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
        var detail = LIST + "/" + id;
        assertThat(read(detail)).contains("\"withdrawn\":true", "NOT_APPLICABLE", NOTE);
        closeTheRepository();
        get(detail).expectStatus().isNotFound().expectBody(Void.class);
    }

    /** The reader still opens the work, through a connection that did not supply the words. */
    @Test
    void shouldHideOnlyTheQuoteWhenTheConnectionThatSuppliedItIsGone() {
        var routes = commented();
        write("UPDATE reviews.evidence SET connection_id = NULL WHERE workspace_id = :ws");
        for (var path : routes) assertThat(read(path)).as(path).contains(PROSE).doesNotContain(QUOTE);
    }

    private enum Leaves {
        BY_THE_TOOL,
        BY_AN_ADMIN
    }

    /**
     * The second person is on the last list of readers and is an admin, so only the repository that left closes the work
     * to them. What an admin removes is erased, also for the person whom it is about.
     */
    @ParameterizedTest
    @EnumSource(Leaves.class)
    void shouldOpenNothingForASecondReaderWhenTheRepositoryLeaves(
            Leaves leaves, @Autowired WorkspaceRepositoryMonitorService monitoring, @Autowired OwnChecks ownChecks) {
        var person = Objects.requireNonNull(scenario.account().getId());
        long second = secondReaderOnTheList();
        var routes = commented();
        var detail = routes.getFirst();
        var answers = "/practices/reviews/" + review.getId() + "/answers";
        var findings = "/reviews/findings?work=EVERYONE";
        assertThat(read(second, detail)).contains(PROSE, QUOTE, STATEMENT);
        assertThat(read(second, answers)).contains(QUOTE, STATEMENT);
        assertThat(read(second, findings)).contains(STATEMENT);
        var check = BoardAnswerRows.answerOf(review.getId());
        var own = fixtureSql.asWorkspaceCaller(ownChecks);
        assertThat(own.one(workspace, person, check).orElseThrow().quotes()).isNotEmpty();

        leave(leaves, fixtureSql.asWorkspaceCaller(monitoring));

        get(second, answers).expectStatus().isNotFound().expectBody(Void.class);
        assertThat(read(second, findings)).doesNotContain(STATEMENT, QUOTE);
        assertThat(own.one(workspace, second, check)).isEmpty();
        switch (leaves) {
            case BY_THE_TOOL -> {
                // Whether the route refuses the whole piece or hides its words belongs to the access of admins.
                assertThat(new String(
                                Objects.requireNonNull(get(second, detail)
                                        .expectBody()
                                        .returnResult()
                                        .getResponseBodyContent()),
                                StandardCharsets.UTF_8))
                        .doesNotContain(PROSE, QUOTE, STATEMENT);
                var kept = own.one(workspace, person, check).orElseThrow();
                assertThat(kept.check().work()).isNull();
                assertThat(kept.quotes()).isEmpty();
            }
            case BY_AN_ADMIN -> {
                get(second, detail).expectStatus().isNotFound().expectBody(Void.class);
                assertThat(own.one(workspace, person, check)).isEmpty();
            }
        }
    }

    private void leave(Leaves leaves, WorkspaceRepositoryMonitorService monitoring) {
        var connected = rows.queryForMap(
                "SELECT connection_id, server_id, native_id, name_with_owner FROM github.connected_repository"
                        + " WHERE workspace_id = ?",
                workspace);
        long connection = (Long) connected.get("connection_id");
        switch (leaves) {
            case BY_THE_TOOL ->
                monitoring.removeDeletedRepository(
                        workspace, connection, (Long) connected.get("server_id"), (Long) connected.get("native_id"));
            case BY_AN_ADMIN ->
                monitoring.removeRepositoryFromMonitor(
                        scenario.workspace().getWorkspaceSlug(), connection, (String) connected.get("name_with_owner"));
        }
    }

    /** A private repository whose list of readers names the author and one more admin of the workspace. */
    private long secondReaderOnTheList() {
        long second = Objects.requireNonNull(data.member(workspace).getId());
        String subject = "9" + second;
        rows.update(
                "UPDATE membership SET role = 'ADMIN' WHERE workspace_id = ? AND account_id = ?", workspace, second);
        var pull = rows.queryForMap(
                """
                SELECT p.repository_id, p.author_id, p.server_id FROM github.pull_request p
                WHERE p.server_id = ? AND CAST(p.native_id AS text) = ?
                """, scenario.item().getServerId(), scenario.item().getNativeId());
        long user = Objects.requireNonNull(rows.queryForObject("""
                INSERT INTO provider_user(server_id, provider_user_key, provider_team_id, login)
                VALUES (?, ?, '', 'second-reader') RETURNING id
                """, Long.class, pull.get("server_id"), subject));
        rows.update("""
                INSERT INTO identity(organization_id, account_id, server_id, provider_user_key, provider_team_id, linked_via)
                SELECT organization_id, ?, server_id, ?, provider_team_id, 'MANUAL' FROM identity WHERE account_id = ?
                """, second, subject, scenario.account().getId());
        long repository = (Long) pull.get("repository_id");
        rows.update("UPDATE github.repository SET visibility = 'PRIVATE', is_private = true WHERE id = ?", repository);
        WorkspaceTestFixtures.completeListing(
                rows,
                repository,
                Duration.ZERO,
                Map.of((Long) pull.get("author_id"), GHRepositoryPermission.WRITE, user, GHRepositoryPermission.READ));
        return second;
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
        return List.of(LIST + "/" + id, "/evaluation/traces/reviews/" + review.getId());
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
        return read(Objects.requireNonNull(scenario.account().getId()), path);
    }

    private String read(long reader, String path) {
        return Objects.requireNonNull(get(reader, path)
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody());
    }

    private WebTestClient.ResponseSpec get(long reader, String path) {
        return http.get()
                .uri("/workspaces/" + scenario.workspace().getWorkspaceSlug() + path)
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + reader))
                .exchange();
    }
}
