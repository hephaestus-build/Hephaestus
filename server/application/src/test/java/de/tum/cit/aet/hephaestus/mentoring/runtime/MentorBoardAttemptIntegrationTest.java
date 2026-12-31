package de.tum.cit.aet.hephaestus.mentoring.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A board's review attempt names no person, and an attempt's basis records what it read. Each row names its parent's
 * owner, so no reference, delete or cascade crosses owners, and a board's deletion removes only its own rows.
 */
class MentorBoardAttemptIntegrationTest extends BaseIntegrationTest {
    private static final List<String> TABLES = List.of(
            "mentor_event", "mentor_request", "mentor_attempt", "mentor_attempt_basis", "mentor_attempt_basis_edge");

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    /** The table owner, which row-level security does not limit. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    private final long member = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);

    private record Owner(@Nullable Long board, @Nullable Long workspace) {}

    /** One opened review of an owner: its event, request, attempt, and the attempt's basis with one edge. */
    private record Review(UUID event, UUID request, UUID attempt) {
        UUID get(String table) {
            return switch (table) {
                case "mentor_event" -> event;
                case "mentor_request" -> request;
                default -> attempt;
            };
        }
    }

    @Test
    void shouldKeepOneAttemptPerVersionForABoardRequest() {
        long workspace = workspace();
        Owner board = board(workspace);
        UUID boardRequest = request(workspace, board, review(workspace));
        assertThat(count("mentor_attempt", attempt(boardRequest, board))).isOne();
        refused(() -> attempt(boardRequest, board), "uk_mentor_attempt_board_version");
    }

    @ParameterizedTest
    @ValueSource(strings = {"mentor_attempt_basis", "mentor_attempt_basis_edge"})
    void shouldAdmitOnlyABasisThatNamesItsOwner(String table) {
        long workspace = workspace();
        Owner board = board(workspace);
        UUID attempt = opened(workspace, board).attempt();

        refused(() -> basisRow(table, attempt, new Owner(null, workspace)), "board_id");
        refused(() -> basisRow(table, attempt, new Owner(board.board(), null)), "workspace_id");
        if (table.equals("mentor_attempt_basis_edge")) {
            refused(() -> edge(attempt, 2, board, "TEXT"), "ck_mentor_attempt_basis_edge_kind");
        }
    }

    /**
     * A foreign key ignores row-level security, so each reference names its parent's owner. No board row names another
     * board's parent, and no person's row names a board's.
     */
    @Test
    void shouldRefuseARowWhoseParentBelongsToAnotherOwner() {
        long workspace = workspace();
        long elsewhere = workspace();
        Owner board = board(workspace);
        Owner otherBoard = board(workspace);
        UUID otherBoardsRequest = request(workspace, otherBoard, review(workspace));
        UUID otherBoardsAttempt = attempt(request(workspace, otherBoard, review(workspace)), otherBoard);
        UUID boardsAttempt = attempt(request(workspace, board, review(workspace)), board);
        UUID otherBoardsBasis = attempt(request(workspace, otherBoard, review(workspace)), otherBoard);
        basis(otherBoardsBasis, otherBoard);
        UUID boardsBasis = attempt(request(workspace, board, review(workspace)), board);
        basis(boardsBasis, board);
        Owner boardElsewhere = new Owner(board.board(), elsewhere);

        crossesOwners("a board attempt of another board's request", () -> attempt(otherBoardsRequest, board));
        crossesOwners("a board basis of another board's attempt", () -> basis(otherBoardsAttempt, board));
        crossesOwners("a board basis named in another workspace", () -> basis(boardsAttempt, boardElsewhere));
        crossesOwners("a board edge of another board's basis", () -> edge(otherBoardsBasis, 1, board, "RESULT"));
    }

    /** A board's hard deletion, while its review is opened, removes the review's rows of that board and no other. */
    @Test
    void shouldEraseAnOpenedBoardReviewWithItsBoardAndKeepEveryOtherOwnersRows() {
        long workspace = workspace();
        Owner deleted = board(workspace);
        Review deletedRows = opened(workspace, deleted);
        Review otherBoardRows = opened(workspace, board(workspace));

        owner.update("DELETE FROM captured_work WHERE id = ?", deleted.board());

        for (String table : TABLES) {
            assertThat(count(table, deletedRows.get(table)))
                    .as("deleted board " + table)
                    .isZero();
            assertThat(count(table, otherBoardRows.get(table)))
                    .as("other board " + table)
                    .isOne();
        }
    }

    /** The basis answers to its owner's binding, as its attempt does: the board's own, or the person's. */
    @ParameterizedTest
    @ValueSource(strings = {"mentor_attempt_basis", "mentor_attempt_basis_edge"})
    void shouldShowABasisOnlyToItsOwnersBinding(String table) {
        long workspace = workspace();
        long elsewhere = workspace();
        Owner board = board(workspace);
        Long other = board(workspace).board();
        UUID boards = opened(workspace, board).attempt();
        long id = Objects.requireNonNull(board.board());

        assertThat(visible(() -> owners.ofBoardJob(workspace, id), table, boards))
                .as("the board")
                .isOne();
        assertThat(visible(() -> owners.ofBoardJob(workspace, Objects.requireNonNull(other)), table, boards))
                .as("another board")
                .isZero();
        assertThat(visible(() -> owners.ofBoardJob(elsewhere, id), table, boards))
                .as("another workspace")
                .isZero();
        assertThat(visible(() -> owners.ofJob(member), table, boards))
                .as("a member")
                .isZero();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "mentor_event",
                "mentor_request",
                "mentor_attempt",
                "mentor_attempt_basis",
                "mentor_attempt_basis_edge"
            })
    void shouldDenyReadsAndWritesOutsideTheBoundBoard(String table) {
        long workspace = workspace();
        Owner target = board(workspace);
        UUID id = opened(workspace, target).get(table);
        String key = table.startsWith("mentor_attempt_basis") ? "attempt_id" : "id";
        String row = Objects.requireNonNull(owner.queryForObject(
                "SELECT to_jsonb(entry)::text FROM " + table + " AS entry WHERE " + key + " = ?", String.class, id));
        long boardId = Objects.requireNonNull(target.board());
        long otherBoard = Objects.requireNonNull(board(workspace).board());
        long otherWorkspace = workspace();

        refusesForeignRow(table, key, id, row, workspace, otherBoard);
        refusesForeignRow(table, key, id, row, otherWorkspace, boardId);
    }

    private void refusesForeignRow(String table, String key, UUID id, String row, long workspace, long board) {
        var transaction = new TransactionTemplate(transactions);
        transaction.executeWithoutResult(status -> {
            status.setRollbackOnly();
            owners.ofBoardJob(workspace, board);
            assertThat(jdbc.queryForObject("SELECT current_user", String.class)).isEqualTo("hephaestus_app");
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM " + table + " WHERE " + key + " = ?", Integer.class, id))
                    .isZero();
            assertThat(jdbc.update("UPDATE " + table + " SET " + key + " = " + key + " WHERE " + key + " = ?", id))
                    .isZero();
            assertThat(jdbc.update("DELETE FROM " + table + " WHERE " + key + " = ?", id))
                    .isZero();
        });
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
                    status.setRollbackOnly();
                    owners.ofBoardJob(workspace, board);
                    jdbc.update(
                            "INSERT INTO " + table + " SELECT * FROM jsonb_populate_record(NULL::" + table
                                    + ", CAST(? AS jsonb))",
                            row);
                }))
                .rootCause()
                .hasMessageContaining("row-level security");
    }

    /** An opened review: the event names its request, whose attempt has a basis with one edge. */
    private Review opened(long workspace, Owner who) {
        UUID review = review(workspace);
        UUID event = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_event(id, kind, disposition, workspace_id, review_id, job_id,
                    admission_digest, occurred_at, received_at, board_id)
                VALUES (?, 'REVIEW_SEALED', 'PENDING', ?, ?, ?, ?, now(), now(), ?)
                """, event, workspace, review, UUID.randomUUID(), "a".repeat(64), who.board());
        UUID request = request(workspace, who, review, event);
        owner.update("UPDATE mentor_event SET disposition = 'OPENED', request_id = ? WHERE id = ?", request, event);
        UUID attempt = attempt(request, who);
        basis(attempt, who);
        edge(attempt, 1, who, "RESULT");
        return new Review(event, request, attempt);
    }

    private UUID request(long workspace, Owner who, UUID review) {
        return request(workspace, who, review, UUID.randomUUID());
    }

    private UUID request(long workspace, Owner who, UUID review, UUID event) {
        UUID request = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_request(id, kind, event_id, review_id, workspace_id, version, state,
                    opened_at, deadline, board_id)
                VALUES (?, 'REVIEW', ?, ?, ?, 1, 'OPEN', now(), now() + interval '2 hours', ?)
                """, request, event, review, workspace, who.board());
        return request;
    }

    private UUID attempt(UUID request, Owner who) {
        UUID attempt = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_attempt(id, request_id, request_version, work_class, state, claims,
                    lease_epoch, due_at, deadline, created_at, board_id, workspace_id)
                VALUES (?, ?, 1, 'BACKGROUND', 'QUEUED', 0, 0, now(), now() + interval '2 hours', now(), ?, ?)
                """, attempt, request, who.board(), who.workspace());
        return attempt;
    }

    private UUID basis(UUID attempt, Owner who) {
        owner.update("""
                INSERT INTO mentor_attempt_basis(attempt_id, board_id, workspace_id,
                    oldest_edge_at, recorded_at)
                VALUES (?, ?, ?, now(), now())
                """, attempt, who.board(), who.workspace());
        return attempt;
    }

    private UUID edge(UUID attempt, int ordinal, Owner who, String kind) {
        owner.update(
                """
                INSERT INTO mentor_attempt_basis_edge(attempt_id, ordinal, board_id,
                    workspace_id, kind, ref_id, ref_revision, ref_at)
                VALUES (?, ?, ?, ?, ?, ?, '1', now())
                """,
                attempt,
                ordinal,
                who.board(),
                who.workspace(),
                kind,
                UUID.randomUUID().toString());
        return attempt;
    }

    private UUID basisRow(String table, UUID attempt, Owner who) {
        return table.equals("mentor_attempt_basis") ? basis(attempt, who) : edge(attempt, 2, who, "RESULT");
    }

    private Owner board(long workspace) {
        return new Owner(BoardRows.board(workspace), workspace);
    }

    private UUID review(long workspace) {
        Long item = owner.queryForObject(
                """
                INSERT INTO item(workspace_id, kind, source_id, created_at) VALUES (?, 'test.item', ?, now())
                RETURNING id
                """, Long.class, workspace, ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        UUID review = UUID.randomUUID();
        owner.update("""
                INSERT INTO review(id, workspace_id, item_id,item_kind, kind, item_version, origin, ordered_at, version_kind, audience)
                VALUES (?, ?, ?,(SELECT kind FROM item WHERE id=? AND workspace_id=?), 'ITEM', 'test:1', 'REQUEST', now(), 'ITEM_REVISION', 'PERSONAL')
                """, review, workspace, item, item, workspace);
        return review;
    }

    private long workspace() {
        return Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("mentor-attempt-" + UUID.randomUUID()))
                .getId());
    }

    private void refused(Runnable write, String constraint) {
        assertThatThrownBy(write::run)
                .as("refused through %s", constraint)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("\"" + constraint + "\"");
    }

    private void crossesOwners(String row, Runnable write) {
        assertThatThrownBy(write::run)
                .as("%s refers to a parent of another owner", row)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("\"sfk_mentor_");
    }

    private int visible(Runnable bind, String table, UUID attempt) {
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
            bind.run();
            return jdbc.queryForObject(
                    "SELECT count(*) FROM " + table + " WHERE attempt_id = ?", Integer.class, attempt);
        }));
    }

    private int count(String table, UUID id) {
        String key = table.startsWith("mentor_attempt_basis") ? "attempt_id" : "id";
        return Objects.requireNonNull(
                owner.queryForObject("SELECT count(*) FROM " + table + " WHERE " + key + " = ?", Integer.class, id));
    }
}
