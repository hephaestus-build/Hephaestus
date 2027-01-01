package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowable;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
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
 * Feedback for one person rests only on checks that its readers may read, and a board review has none. The rule is the
 * database's, so it holds for every writer.
 */
class FeedbackBasisAudienceIntegrationTest extends BaseIntegrationTest {
    private static final Instant AT = Instant.parse("2026-11-01T10:00:00Z");

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private BoardStorageData boards;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    private ReviewIntegrationData.Scenario scenario;
    private Workspace course;
    private long person;
    private long item;
    private UUID version;

    @BeforeEach
    void setUp() {
        scenario = data.scenario();
        course = scenario.workspace();
        person = Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                .getId());
        memberships.createMembership(course, person, WorkspaceRole.MEMBER);
        long board = BoardRows.board(Objects.requireNonNull(course.getId()));
        item = boards.item(course, board);
        version = boards.version(course, board, person);
    }

    @Test
    void shouldLetFeedbackForOnePersonRestOnResultsThatTheyMayRead() {
        UUID feedback = feedback(reviewOf(check(ReviewAudience.PERSONAL)));

        assertThatCode(() -> basis(feedback, check(ReviewAudience.PERSONAL))).doesNotThrowAnyException();
    }

    @Test
    void shouldRefuseFeedbackForOnePersonAboutABoardReview() {
        UUID review = reviewOf(check(ReviewAudience.BOARD));

        assertCheckViolation(catchThrowable(() -> feedback(review)));
    }

    @Test
    void shouldRefuseFeedbackForOnePersonOnABoardCheck() {
        UUID feedback = feedback(reviewOf(check(ReviewAudience.PERSONAL)));

        assertRefused(feedback, check(ReviewAudience.BOARD));
    }

    @Test
    void shouldRefuseMovingABasisOntoABoardCheck() {
        UUID feedback = feedback(reviewOf(check(ReviewAudience.PERSONAL)));
        UUID moved = check(ReviewAudience.PERSONAL);
        basis(feedback, moved);
        UUID ofBoard = check(ReviewAudience.BOARD);

        assertCheckViolation(catchThrowable(() -> jdbc.update(
                "UPDATE text_source SET check_id = ? WHERE feedback_id = ? AND check_id = ?",
                ofBoard,
                feedback,
                moved)));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM text_source WHERE feedback_id = ? AND check_id = ?",
                        Long.class,
                        feedback,
                        moved))
                .isOne();
    }

    private void assertRefused(UUID feedback, UUID check) {
        assertCheckViolation(catchThrowable(() -> basis(feedback, check)));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM text_source WHERE feedback_id = ? AND check_id = ?",
                        Long.class,
                        feedback,
                        check))
                .isZero();
    }

    private static void assertCheckViolation(@Nullable Throwable failure) {
        assertThat(NestedExceptionUtils.getMostSpecificCause(Objects.requireNonNull(failure)))
                .isInstanceOfSatisfying(
                        SQLException.class, sql -> assertThat(sql.getSQLState()).isEqualTo("23514"));
    }

    /** A check about the person, from a review with this audience. */
    private UUID check(ReviewAudience audience) {
        return boards.check(
                scenario,
                audience,
                audience == ReviewAudience.BOARD ? "SUBMITTED_VERSION" : "ITEM_REVISION",
                item,
                version.toString(),
                person,
                AT);
    }

    private UUID reviewOf(UUID check) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT review_id FROM review_check WHERE id = ?", UUID.class, check));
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

    private void basis(UUID feedback, UUID check) {
        jdbc.update(
                "INSERT INTO text_source(id, workspace_id, feedback_id, check_id, person_account_id, ordinal)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, ?, 0)",
                Objects.requireNonNull(course.getId()),
                feedback,
                check,
                person);
    }
}
