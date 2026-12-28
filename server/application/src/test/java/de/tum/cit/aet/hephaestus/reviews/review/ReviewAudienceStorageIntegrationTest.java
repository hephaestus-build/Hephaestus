package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * What the database keeps of a review's audience, kind of version and first seal. SQL writes test the constraints on
 * the stored values.
 */
class ReviewAudienceStorageIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ReviewRepository reviews;

    private Workspace course;
    private Workspace otherCourse;
    private long repository;
    private long boardItem;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        course = workspace("course");
        otherCourse = workspace("other-course");
        repository = item(course, "scm.repository");
        boardItem = boardItem(course);
    }

    @Test
    void shouldKeepABoardAudienceForAReviewOfASubmittedVersion() {
        UUID boardReview = review(course, boardItem, "ITEM", "SUBMITTED_VERSION", "BOARD");

        assertThat(load(boardReview).getAudience()).isEqualTo(ReviewAudience.BOARD);
        assertThat(load(boardReview).getVersionKind()).isEqualTo(ReviewVersionKind.SUBMITTED_VERSION);
    }

    @Test
    void shouldRefuseAnAudienceThatDoesNotPairWithItsKindOfVersion() {
        long pullRequest = item(course, "scm.pull_request");
        record Row(
                String why,
                String constraint,
                long item,
                String kind,
                @Nullable String versionKind,
                @Nullable String audience) {}
        for (var row : List.of(
                new Row(
                        "a board audience for another kind of version",
                        "ck_review_audience_board",
                        boardItem,
                        "ITEM",
                        "ITEM_REVISION",
                        "BOARD"),
                new Row(
                        "a submitted version for another audience",
                        "ck_review_audience_board",
                        boardItem,
                        "ITEM",
                        "SUBMITTED_VERSION",
                        "PERSONAL"),
                new Row(
                        "a version without an audience",
                        "ck_review_audience_required",
                        pullRequest,
                        "ITEM",
                        "ITEM_REVISION",
                        null),
                new Row(
                        "an audience without a kind of version",
                        "ck_review_audience_required",
                        repository,
                        "SCAN",
                        null,
                        "OPERATIONAL"),
                new Row(
                        "a scan of something else",
                        "ck_review_version_kind_scan",
                        repository,
                        "SCAN",
                        "SUBMITTED_VERSION",
                        "BOARD"),
                new Row(
                        "a repository commit outside a scan",
                        "ck_review_version_kind_scan",
                        pullRequest,
                        "ITEM",
                        "REPOSITORY_COMMIT",
                        "PERSONAL"),
                new Row("an unknown audience", "ck_review_audience", pullRequest, "ITEM", "ITEM_REVISION", "STAFF"),
                new Row(
                        "an unknown kind of version",
                        "ck_review_version_kind",
                        pullRequest,
                        "ITEM",
                        "DRAFT",
                        "PERSONAL"))) {
            assertThatThrownBy(() -> review(course, row.item(), row.kind(), row.versionKind(), row.audience()))
                    .as(row.why())
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining(row.constraint());
        }
    }

    @Test
    void shouldKeepTheAudienceAndTheKindOfVersionThatAReviewWasCreatedWith() {
        UUID boardReview = review(course, boardItem, "ITEM", "SUBMITTED_VERSION", "BOARD");
        UUID personal = review(course, item(course, "scm.pull_request"), "ITEM", "ITEM_REVISION", "PERSONAL");
        record Change(UUID review, String change, String refusal) {}
        for (var row : List.of(
                new Change(
                        boardReview,
                        "audience = 'OPERATIONAL', version_kind = 'ITEM_REVISION'",
                        "a review keeps its audience"),
                // The foreign key of the review's progress refuses this before the guard does.
                new Change(
                        boardReview,
                        "workspace_id = " + id(otherCourse) + ", item_id = " + boardItem(otherCourse),
                        "sfk_review_progress_review"),
                new Change(boardReview, "audience = NULL, version_kind = NULL", "ck_review_audience_required"),
                // No review is without an audience, so none gets one later: a person's review never becomes a board's.
                new Change(
                        personal,
                        "audience = 'BOARD', version_kind = 'SUBMITTED_VERSION'",
                        "a review keeps its audience"),
                new Change(personal, "audience = 'OPERATIONAL'", "a review keeps its audience"))) {
            assertThatThrownBy(() -> jdbc.update("UPDATE review SET " + row.change() + " WHERE id = ?", row.review()))
                    .as(row.change())
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining(row.refusal());
        }
        assertThat(load(boardReview).getAudience()).isEqualTo(ReviewAudience.BOARD);
        assertThat(load(personal).getAudience()).isEqualTo(ReviewAudience.PERSONAL);
    }

    @Test
    void shouldKeepTheFirstSealOnceSetAlsoThroughASaveOfAReviewLoadedBeforeIt() {
        UUID sealed = review(course, item(course, "scm.pull_request"), "ITEM", "ITEM_REVISION", "PERSONAL");
        var loaded = load(sealed);
        Instant seal = Instant.parse("2026-11-01T10:00:00Z");
        jdbc.update("UPDATE review SET sealed_at = ? WHERE id = ?", Timestamp.from(seal), sealed);

        for (String change : List.of("sealed_at = NULL", "sealed_at = sealed_at + interval '1 hour'")) {
            assertThatThrownBy(() -> jdbc.update("UPDATE review SET " + change + " WHERE id = ?", sealed))
                    .as(change)
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("its first seal");
        }
        assertThat(loaded.requestCancel()).isTrue();
        reviews.saveAndFlush(loaded);

        assertThat(load(sealed).getSealedAt()).isEqualTo(seal);
    }

    private Review load(UUID review) {
        return reviews.findById(review).orElseThrow();
    }

    private Workspace workspace(String name) {
        return workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                name + "-" + UUID.randomUUID().toString().substring(0, 8)));
    }

    private long item(Workspace workspace, String kind) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id, kind, source_id, created_at) VALUES (?, ?, ?, now()) RETURNING id",
                Long.class,
                id(workspace),
                kind,
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE)));
    }

    private long boardItem(Workspace workspace) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id, kind, source_id) VALUES (?, 'design.board', ?) RETURNING id",
                Long.class,
                id(workspace),
                BoardRows.board(id(workspace))));
    }

    private UUID review(
            Workspace workspace, long item, String kind, @Nullable String versionKind, @Nullable String audience) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO review(id, workspace_id, item_id,item_kind, kind, item_version, origin, ordered_at, version_kind,"
                        + " audience, budget_usd)"
                        + " VALUES (?, ?, ?,(SELECT kind FROM item WHERE id=? AND workspace_id=?), ?, 'v1', 'REQUEST', now(), ?, ?, ?)",
                id,
                id(workspace),
                item,
                item,
                id(workspace),
                kind,
                versionKind,
                audience,
                // The database requires a budget of every scan.
                "SCAN".equals(kind) ? BigDecimal.TEN : null);
        return id;
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }
}
