package de.tum.cit.aet.hephaestus.reviews.practices.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;

/**
 * The member route for coverage by file. Current team members read coverage. Other readers, a review of another team
 * project, and an unknown review get the same 404.
 */
class TeamReviewCoverageRouteIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private WebTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private TeamStorageData teams;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    private ReviewIntegrationData.Scenario scenario;
    private Workspace course;
    private long member;
    private UUID team;
    private UUID review;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        course = scenario.workspace();
        teams.teamMentoring(course, true);
        member = account(course, WorkspaceRole.MEMBER);
        team = teams.team(course, member);
        review = teamReview(team, member);
    }

    @Test
    void shouldShowTheCoverageToACurrentMember() {
        assertShown(member);
    }

    @Test
    void shouldShowCoverageToWorkspaceAdministratorsOnlyAsTeamMembers() {
        for (var role : List.of(WorkspaceRole.OWNER, WorkspaceRole.ADMIN)) {
            long reader = account(course, role);
            assertThat(notFound(coverage(reader, team, review))).isEqualTo(unknown());

            teams.join(course, team, reader, Instant.now());
            assertShown(reader);
        }
    }

    @Test
    void shouldAnswerAWorkspaceMemberOutsideTheTeamAsForAnUnknownReview() {
        long outsider = account(course, WorkspaceRole.MEMBER);

        assertThat(notFound(coverage(outsider, team, review))).isEqualTo(unknown());
    }

    @Test
    void shouldAnswerARemovedMemberAsForAnUnknownReview() {
        jdbc.update("DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", team, member);

        assertThat(notFound(coverage(member, team, review))).isEqualTo(unknown());
    }

    @Test
    void shouldAnswerABlockedMemberAsForAnUnknownReview() {
        long blocked = account(course, WorkspaceRole.MEMBER);
        teams.join(course, team, blocked, Instant.now());
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", blocked);

        assertThat(notFound(coverage(blocked, team, review))).isEqualTo(unknown());
    }

    @Test
    void shouldAnswerAnUnknownReviewAndAnUnknownTeamProjectAlike() {
        var unknown = unknown();

        assertThat(notFound(coverage(member, UUID.randomUUID(), review)))
                .as("an unknown team project")
                .isEqualTo(unknown);
        assertThat(notFound(coverage(member, team, UUID.randomUUID())))
                .as("an unknown review")
                .isEqualTo(unknown);
    }

    /** A member of both teams reads each review only under its own team project. */
    @Test
    void shouldAnswerAReviewOfAnotherTeamProjectAsForAnUnknownReview() {
        UUID other = teams.team(course, member);
        UUID otherReview = teamReview(other, member);

        assertShown(member, other, otherReview);
        assertThat(notFound(coverage(member, other, review)))
                .as("this team's review under the other team's project")
                .isEqualTo(unknown());
        assertThat(notFound(coverage(member, team, otherReview)))
                .as("the other team's review under this team's project")
                .isEqualTo(unknown());
    }

    @Test
    void shouldAnswerAReviewThatIsNotATeamReviewAsForAnUnknownReview() {
        long board = teams.teamItem(course, team, "team.board");
        long item = teams.item(course, "team.board", board);
        UUID version = teams.version(course, board, member);
        UUID personal =
                reviewOf(teams.result(scenario, "PERSONAL", null, "ITEM_REVISION", item, version.toString(), member));

        assertThat(notFound(coverage(member, team, personal))).isEqualTo(unknown());
    }

    @Test
    void shouldAnswerAReadThroughAnotherWorkspaceAsForAnUnknownReview() {
        var other = data.scenario();
        teams.teamMentoring(other.workspace(), true);
        long stranger = account(other.workspace(), WorkspaceRole.ADMIN);
        var foreignUnknown = notFound(coverage(other.workspace(), stranger, team, UUID.randomUUID()));

        assertThat(notFound(coverage(other.workspace(), stranger, team, review)))
                .as("an admin of another workspace")
                .isEqualTo(foreignUnknown);
        memberships.createMembership(other.workspace(), member, WorkspaceRole.MEMBER);
        assertThat(notFound(coverage(other.workspace(), member, team, review)))
                .as("the team's member, asking in another workspace")
                .isEqualTo(foreignUnknown);
    }

    private void assertShown(long reader) {
        assertShown(reader, team, review);
    }

    private void assertShown(long reader, UUID teamId, UUID reviewId) {
        var body = Objects.requireNonNull(coverage(reader, teamId, reviewId)
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
        assertThat(body.path("reviewId").asString()).isEqualTo(reviewId.toString());
        assertThat(body.path("contentState").asString()).isEqualTo("SHOWN");
        assertThat(body.path("practices").size()).isOne();
        assertThat(body.path("practices").get(0).path("level").asString()).isEqualTo("ITEM");
        assertThat(body.path("practices").get(0).path("item").isObject()).isTrue();
        assertThat(body.path("files").size()).isZero();
    }

    /** A team review of a submitted version of the team, with one ITEM-level pair. */
    private UUID teamReview(UUID teamId, long submitter) {
        long board = teams.teamItem(course, teamId, "team.board");
        long item = teams.item(course, "team.board", board);
        UUID version = teams.version(course, board, submitter);
        return reviewOf(teams.result(scenario, "TEAM", teamId, "SUBMITTED_VERSION", item, version.toString(), null));
    }

    private String unknown() {
        return notFound(coverage(member, team, UUID.randomUUID()));
    }

    private WebTestClient.ResponseSpec coverage(long reader, UUID teamId, UUID reviewId) {
        return coverage(course, reader, teamId, reviewId);
    }

    private WebTestClient.ResponseSpec coverage(Workspace workspace, long reader, UUID teamId, UUID reviewId) {
        return client.get()
                .uri(
                        "/workspaces/{slug}/team-projects/{team}/reviews/{review}/coverage",
                        workspace.getWorkspaceSlug(),
                        teamId,
                        reviewId)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + reader))
                .exchange();
    }

    /** The 404 body, which must not differ between an unknown id and one that the reader may not read. */
    private static String notFound(WebTestClient.ResponseSpec response) {
        return Objects.requireNonNull(response.expectStatus()
                        .isEqualTo(HttpStatus.NOT_FOUND)
                        .expectBody(String.class)
                        .returnResult()
                        .getResponseBody())
                .replaceAll("\"(instance|requestId)\":\"[^\"]*\"", "");
    }

    private UUID reviewOf(UUID result) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT review_id FROM result WHERE id = ?", UUID.class, result));
    }

    private long account(Workspace workspace, WorkspaceRole role) {
        long id = Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                .getId());
        memberships.createMembership(workspace, id, role);
        return id;
    }
}
