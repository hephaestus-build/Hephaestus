package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowable;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Feedback rests only on results that its readers may read (ADR 0167 decision 3). Feedback of a team's review rests on
 * results of that team. Feedback that others read rests on no result of a team and of no private review. The rule is
 * the database's, so it holds for every writer. The rows are written with SQL, because nothing writes team feedback
 * with a basis yet.
 */
class FeedbackBasisAudienceIntegrationTest extends BaseIntegrationTest {
    private static final Instant AT = Instant.parse("2026-11-01T10:00:00Z");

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
    private long person;
    private UUID team;
    private UUID otherTeam;
    private long item;
    private UUID version;

    @BeforeEach
    void setUp() {
        scenario = data.scenario();
        course = scenario.workspace();
        person = Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                .getId());
        memberships.createMembership(course, person, WorkspaceRole.MEMBER);
        team = teams.team(course, person);
        otherTeam = teams.team(course);
        long board = teams.teamItem(course, team, "team.board");
        item = teams.item(course, "team.board", board);
        version = teams.version(course, board, person);
    }

    @Test
    void shouldLetATeamsFeedbackRestOnTheTeamsObservations() {
        UUID feedback = feedback(reviewOf(result("TEAM", team)));
        basis(feedback, result("TEAM", team));

        assertThatCode(() -> basis(feedback, result("TEAM", team))).doesNotThrowAnyException();
    }

    @Test
    void shouldLetFeedbackThatOthersReadRestOnObservationsThatOthersRead() {
        UUID feedback = feedback(reviewOf(result("PERSONAL", null)));

        assertThatCode(() -> basis(feedback, result("PERSONAL", null))).doesNotThrowAnyException();
    }

    @Test
    void shouldRefuseATeamsFeedbackOnAnotherTeamsObservation() {
        UUID feedback = feedback(reviewOf(result("TEAM", team)));

        assertRefused(feedback, result("TEAM", otherTeam));
    }

    @Test
    void shouldRefuseATeamsFeedbackOnAnObservationThatOthersRead() {
        UUID feedback = feedback(reviewOf(result("TEAM", team)));

        assertRefused(feedback, result("PERSONAL", null));
    }

    @Test
    void shouldRefuseFeedbackThatOthersReadOnATeamObservation() {
        UUID feedback = feedback(reviewOf(result("PERSONAL", null)));

        assertRefused(feedback, result("TEAM", team));
    }

    @Test
    void shouldRefuseMovingABasisOntoAnObservationOfAnotherTeam() {
        UUID feedback = feedback(reviewOf(result("TEAM", team)));
        basis(feedback, result("TEAM", team));
        UUID moved = result("TEAM", team);
        basis(feedback, moved);
        UUID foreign = result("TEAM", otherTeam);

        assertCheckViolation(catchThrowable(() -> jdbc.update(
                "UPDATE text_source SET result_id = ? WHERE feedback_id = ? AND result_id = ?",
                foreign,
                feedback,
                moved)));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM text_source WHERE feedback_id = ? AND result_id = ?",
                        Long.class,
                        feedback,
                        moved))
                .isOne();
    }

    private void assertRefused(UUID feedback, UUID observation) {
        assertCheckViolation(catchThrowable(() -> basis(feedback, observation)));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM text_source WHERE feedback_id = ? AND result_id = ?",
                        Long.class,
                        feedback,
                        observation))
                .isZero();
    }

    private static void assertCheckViolation(@Nullable Throwable failure) {
        assertThat(NestedExceptionUtils.getMostSpecificCause(Objects.requireNonNull(failure)))
                .isInstanceOfSatisfying(
                        SQLException.class, sql -> assertThat(sql.getSQLState()).isEqualTo("23514"));
    }

    /** An observation about the person, from a review with this audience. */
    private UUID result(String audience, @Nullable UUID audienceTeam) {
        return teams.result(
                scenario,
                audience,
                audienceTeam,
                "TEAM".equals(audience) ? "SUBMITTED_VERSION" : "ITEM_REVISION",
                item,
                version.toString(),
                person,
                AT);
    }

    private UUID reviewOf(UUID result) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT review_id FROM result WHERE id = ?", UUID.class, result));
    }

    /** One piece of feedback from the review to the person. */
    private UUID feedback(UUID review) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO feedback(id, workspace_id, review_id, person_account_id, destination, state)"
                        + " VALUES (?, ?, ?, ?, 'PRACTICE_PAGE', 'READY')",
                id,
                Objects.requireNonNull(course.getId()),
                review,
                person);
        return id;
    }

    private void basis(UUID feedback, UUID result) {
        jdbc.update(
                "INSERT INTO text_source(id, workspace_id, feedback_id, result_id, person_account_id, ordinal)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, ?, 0)",
                Objects.requireNonNull(course.getId()),
                feedback,
                result,
                person);
    }
}
