package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.SharedWorkAiPermission;
import de.tum.cit.aet.hephaestus.reviews.requests.spi.SharedWorkAiCheck;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** Which reviews the shared work AI rule covers, and what it answers for them. */
class SharedWorkAiCheckIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewRepository reviews;

    /** The check as the server wires it: it reads the workspace's board reviews setting, which is off by default. */
    @Autowired
    private SharedWorkAiCheck byDefault;

    @Autowired
    private SharedWorkAiPermission rule;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private ReviewIntegrationData.Scenario course;
    private long workspace;
    private final List<Long> asked = new ArrayList<>();

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        course = data.scenario();
        workspace = Objects.requireNonNull(course.workspace().getId());
        byDefault = fixtureSql.asWorkspaceCaller(byDefault);
    }

    /**
     * A board review may reach a model exactly while its workspace takes board reviews. The rule reads the setting at
     * each question, so a change applies to the next one. Another workspace's setting permits nothing here, and a
     * workspace that does not exist permits nothing.
     */
    @Test
    void shouldPermitABoardReviewOnlyWhileItsWorkspaceTakesBoardReviews() {
        UUID review = boardReview();
        long other = Objects.requireNonNull(
                data.inAnotherWorkspace(course).workspace().getId());
        assertThat(byDefault.permits(workspace, review)).isFalse();

        boardReviews(other, true);
        assertThat(byDefault.permits(workspace, review)).isFalse();

        boardReviews(workspace, true);
        assertThat(byDefault.permits(workspace, review)).isTrue();

        boardReviews(workspace, false);
        assertThat(byDefault.permits(workspace, review)).isFalse();
        assertThat(rule.permitsSharedWork(Long.MAX_VALUE)).isFalse();
    }

    @Test
    void shouldNotAskTheRuleAboutPersonalOrOperationalReviews() {
        UUID personal = running(course).getId();
        UUID operational = review(item("github.pull_request"), "ITEM", "ITEM_REVISION", "OPERATIONAL");

        for (UUID review : List.of(personal, operational)) {
            assertThat(listing().permits(workspace, review)).isTrue();
        }
        assertThat(asked).isEmpty();
    }

    @Test
    void shouldRefuseAReviewThatTheWorkspaceDoesNotHold() {
        var other = data.inAnotherWorkspace(course);
        UUID elsewhere = running(other).getId();

        assertThat(listing(workspace).permits(workspace, elsewhere)).isFalse();
        assertThat(listing(workspace).permits(workspace, UUID.randomUUID())).isFalse();
        assertThat(asked).isEmpty();
    }

    @Test
    void shouldPassOnAFailureOfTheRuleInsteadOfAnswering() {
        UUID review = boardReview();
        var check = fixtureSql.asWorkspaceCaller(new SharedWorkAiCheckService(reviews, id -> {
            throw new IllegalStateException("The rule cannot be read");
        }));

        assertThatThrownBy(() -> check.permits(workspace, review)).hasMessage("The rule cannot be read");
    }

    /** A running review of the scenario's own pull request, about its developer. */
    private Review running(ReviewIntegrationData.Scenario scenario) {
        long developer = Objects.requireNonNull(scenario.account().getId());
        return data.activeReview(scenario, developer, ReviewStatus.RUNNING, Instant.now(), null);
    }

    /** The check with a rule that permits the listed workspaces and records each question. */
    private SharedWorkAiCheck listing(Long... permitted) {
        SharedWorkAiPermission rule = id -> {
            asked.add(id);
            return List.of(permitted).contains(id);
        };
        return fixtureSql.asWorkspaceCaller(new SharedWorkAiCheckService(reviews, rule));
    }

    private void boardReviews(long workspaceId, boolean on) {
        jdbc.update("UPDATE workspace SET board_reviews_enabled = ? WHERE id = ?", on, workspaceId);
    }

    private UUID boardReview() {
        return review(item("figma.board"), "ITEM", "SUBMITTED_VERSION", "BOARD");
    }

    private long item(String kind) {
        var selected = new ItemKind(kind);
        if (selected.isCapturedWork()) {
            return Objects.requireNonNull(jdbc.queryForObject("""
                    INSERT INTO item(workspace_id,kind,submission_id,created_at)
                    VALUES (?, 'figma.board', ?, now()) RETURNING id
                    """, Long.class, workspace, BoardRows.board(workspace)));
        }
        return WorkFixtures.supply(
                        workspace,
                        WorkFixtures.active(workspace, selected),
                        selected,
                        Long.toString(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE)),
                        null)
                .itemId();
    }

    private UUID review(long item, String kind, String versionKind, String audience) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO review(id, workspace_id, item_id,item_kind, kind, item_version, origin, ordered_at, version_kind,"
                        + " audience)"
                        + " VALUES (?, ?, ?,(SELECT kind FROM item WHERE id=? AND workspace_id=?), ?, 'v1', 'REQUEST', now(), ?, ?)",
                id,
                workspace,
                item,
                item,
                workspace,
                kind,
                versionKind,
                audience);
        return id;
    }
}
