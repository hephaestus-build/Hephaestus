package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentor.adapter.MentorWorkspaceCleanup;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The mentor's owner key: a person or a captured board owns each row, the row policies show a board's rows only to that
 * board, and the board's deletion or its workspace's purge removes them.
 */
class MentorBoardOwnerIntegrationTest extends BaseIntegrationTest {
    /** The tables whose rows a board may own. A source is always a person's. */
    private static final List<String> TABLES = List.of("mentor_request", "mentor_event", "mentor_attempt");

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private MentorBoardOwnerRepository boardOwners;

    @Autowired
    private MentorWorkspaceCleanup cleanup;

    /** The table owner, which row-level security does not limit. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    private final long member = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);

    @ParameterizedTest
    @ValueSource(strings = {"mentor_request", "mentor_event", "mentor_attempt"})
    void shouldAdmitOnlyAnOwnerThatNamesItsBoardInItsWorkspace(String table) {
        long workspace = workspace();
        long other = workspace();
        long board = BoardRows.board(workspace);

        refused(table, () -> insert(table, "BOARD", null, workspace), "ck_" + table + "_board");
        refused(table, () -> insert(table, "PERSONAL", null, workspace), "ck_" + table + "_owner_kind");
        refused(table, () -> insert(table, "OTHER", null, workspace), "ck_" + table + "_owner_kind");
        // A child row in another workspace also misses its parent's board key, and either refusal can report first.
        assertThatThrownBy(() -> insert(table, "BOARD", board, other))
                .as("%s refuses a board of another workspace", table)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageMatching("(?s).*\"sfk_" + table + "_(?:request_)?board\".*");
        refused(table, () -> insert(table, "BOARD", board, null), "ck_" + table + "_board_workspace");
        assertThat(count(table, insert(table, "BOARD", board, workspace)))
                .as(table)
                .isOne();
    }

    /**
     * A foreign key ignores row-level security, so each reference names its parent's owner. No row points to a parent
     * of another person or board, and no delete or cascade crosses owners.
     */
    @Test
    void shouldRefuseARowWhoseParentBelongsToAnotherOwner() {
        long workspace = workspace();
        long board = BoardRows.board(workspace);
        long otherBoard = BoardRows.board(workspace);
        // Every parent is new, so a row's own unique keys cannot refuse it before its owner keys do.
        UUID otherBoardRequest = boardRequest(otherBoard, workspace);
        UUID otherBoardEventRequest = boardRequest(otherBoard, workspace);

        crossesOwners(
                "a board attempt of another board's request",
                () -> attempt(otherBoardRequest, "BOARD", board, workspace));
        crossesOwners(
                "a board event of another board's request",
                () -> openedEvent(workspace, board, otherBoardEventRequest));
    }

    @Test
    void shouldEraseEveryOwnersMentorRowsOfOnlyThePurgedWorkspace() {
        long purged = workspace();
        long kept = workspace();
        Rows boardRows = rows(purged, BoardRows.board(purged));
        Rows keptRows = rows(kept, BoardRows.board(kept));

        new TransactionTemplate(transactions).executeWithoutResult(status -> cleanup.deleteWorkspaceData(purged));

        for (String table : TABLES) {
            assertThat(count(table, boardRows.get(table))).as("board " + table).isZero();
            assertThat(count(table, keptRows.get(table))).as("kept " + table).isOne();
        }
    }

    @Test
    void shouldEraseABoardsMentorRowsWhenTheBoardIsDeleted() {
        long workspace = workspace();
        long deleted = BoardRows.board(workspace);
        long kept = BoardRows.board(workspace);
        Rows deletedRows = rows(workspace, deleted);
        Rows keptRows = rows(workspace, kept);
        as(() -> owners.ofBoardJob(workspace, deleted), () -> boardOwners.upsert(workspace, deleted));

        owner.update("DELETE FROM captured_work WHERE id = ?", deleted);

        for (String table : TABLES) {
            assertThat(count(table, deletedRows.get(table)))
                    .as("deleted board " + table)
                    .isZero();
            assertThat(count(table, keptRows.get(table)))
                    .as("kept board " + table)
                    .isOne();
        }
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM mentor_board_owner WHERE board_id = ?", Integer.class, deleted))
                .isZero();
    }

    /**
     * Each predicate of the board policy counts. The member's own binding fails the owner kind, another board of the
     * workspace fails the board, and the board's id under another workspace fails the workspace.
     */
    @ParameterizedTest
    @ValueSource(strings = {"mentor_request", "mentor_event", "mentor_attempt"})
    void shouldShowABoardsRowOnlyToItsOwnBoardBinding(String table) {
        long workspace = workspace();
        long elsewhere = workspace();
        long board = BoardRows.board(workspace);
        long other = BoardRows.board(workspace);
        UUID row = rows(workspace, board).get(table);

        assertThat(visible(() -> owners.ofJob(member), table, row))
                .as("the member")
                .isZero();
        assertThat(visible(() -> owners.ofWorkspaceJob(workspace), table, row))
                .as("the workspace without a board")
                .isZero();
        assertThat(visible(() -> owners.ofBoardJob(workspace, other), table, row))
                .as("another board")
                .isZero();
        assertThat(visible(() -> owners.ofBoardJob(elsewhere, board), table, row))
                .as("another workspace")
                .isZero();
        assertThat(visible(() -> owners.ofBoardJob(workspace, board), table, row))
                .as("the board")
                .isOne();
    }

    @Test
    void shouldLetABoardBindingWriteOnlyItsOwnBoardsRows() {
        long workspace = workspace();
        long board = BoardRows.board(workspace);
        long other = BoardRows.board(workspace);
        UUID review = review(workspace);
        UUID otherReview = review(workspace);

        assertThat(as(() -> owners.ofBoardJob(workspace, board), () -> boardRequest(jdbc, board, workspace, review)))
                .isNotNull();
        assertThatThrownBy(() -> as(
                        () -> owners.ofBoardJob(workspace, board),
                        () -> boardRequest(jdbc, other, workspace, otherReview)))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining("row-level security");
        assertThatThrownBy(
                        () -> as(() -> owners.ofJob(member), () -> boardRequest(jdbc, board, workspace, otherReview)))
                .as("the member's own binding")
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining("row-level security");
    }

    @Test
    void shouldLockOnlyTheBoundBoardsOrderingRow() {
        long workspace = workspace();
        long board = BoardRows.board(workspace);
        long other = BoardRows.board(workspace);

        assertThat(as(() -> owners.ofBoardJob(workspace, board), () -> boardOwners.upsert(workspace, board)))
                .isOne();
        assertThat(as(() -> owners.ofBoardJob(workspace, board), () -> boardOwners.upsert(workspace, board)))
                .as("the row stands")
                .isZero();
        assertThatThrownBy(
                        () -> as(() -> owners.ofBoardJob(workspace, board), () -> boardOwners.upsert(workspace, other)))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining("row-level security");
        assertThat(as(
                        () -> owners.ofJob(member),
                        () -> jdbc.queryForObject(
                                "SELECT count(*) FROM mentor_board_owner WHERE board_id = ?", Integer.class, board)))
                .isZero();
        assertThat(as(
                        () -> owners.ofBoardJob(workspace, other),
                        () -> jdbc.queryForObject(
                                "SELECT count(*) FROM mentor_board_owner WHERE board_id = ?", Integer.class, board)))
                .isZero();
    }

    @Test
    void shouldRefuseABoardAndAnAccountBindingInOneTransaction() {
        long workspace = workspace();
        long board = BoardRows.board(workspace);
        long other = BoardRows.board(workspace);
        var transaction = new TransactionTemplate(transactions);

        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
                    owners.ofJob(member);
                    owners.ofBoardJob(workspace, board);
                }))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
                    owners.ofBoardJob(workspace, board);
                    owners.ofJob(member);
                }))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
                    owners.ofBoardJob(workspace, board);
                    owners.ofBoardJob(workspace, other);
                }))
                .isInstanceOf(IllegalStateException.class);
    }

    private void refused(String table, Runnable write, String constraint) {
        assertThatThrownBy(write::run)
                .as("%s refuses through %s", table, constraint)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("\"" + constraint + "\"");
    }

    /** One row of each table for one owner: a request with one attempt, and an event. */
    private record Rows(UUID request, UUID attempt, UUID event) {
        UUID get(String table) {
            return switch (table) {
                case "mentor_request" -> request;
                case "mentor_attempt" -> attempt;
                case "mentor_event" -> event;
                default -> throw new IllegalArgumentException(table);
            };
        }
    }

    /** The rows of one board review. */
    private Rows rows(long workspace, long board) {
        UUID request = boardRequest(board, workspace);
        return new Rows(request, attempt(request, "BOARD", board, workspace), event(workspace, "BOARD", board));
    }

    /**
     * One row of the table, with the given owner columns; every other column is valid. A board row's parent is the
     * board's, and every other row's parent is a person's, so only the row's own owner columns can refuse it.
     */
    private UUID insert(String table, String ownerKind, @Nullable Long board, @Nullable Long workspace) {
        long home = workspace == null ? workspace() : workspace;
        boolean asBoard = ownerKind.equals("BOARD");
        return switch (table) {
            case "mentor_request" -> request(owner, ownerKind, board, workspace, review(home));
            case "mentor_attempt" -> {
                UUID parent = asBoard && board != null
                        ? boardRequest(board, boardWorkspace(board))
                        : boardRequest(BoardRows.board(home), home);
                yield attempt(parent, ownerKind, board, workspace);
            }
            case "mentor_event" -> event(home, workspace, ownerKind, board);
            default -> throw new IllegalArgumentException(table);
        };
    }

    private long boardWorkspace(long board) {
        return Objects.requireNonNull(
                owner.queryForObject("SELECT workspace_id FROM captured_work WHERE id = ?", Long.class, board));
    }

    private UUID boardRequest(long board, long workspace) {
        return boardRequest(owner, board, workspace, review(workspace));
    }

    private UUID boardRequest(JdbcTemplate as, long board, long workspace, UUID review) {
        return request(as, "BOARD", board, workspace, review);
    }

    private UUID request(
            JdbcTemplate as, String ownerKind, @Nullable Long board, @Nullable Long workspace, UUID review) {
        var request = UUID.randomUUID();
        as.update("""
                INSERT INTO mentor_request(id, kind, event_id, review_id, workspace_id, version, state,
                    opened_at, deadline, owner_kind, board_id)
                VALUES (?, 'REVIEW', ?, ?, ?, 1, 'OPEN', now(), now() + interval '1 hour', ?, ?)
                """, request, UUID.randomUUID(), review, workspace, ownerKind, board);
        return request;
    }

    private UUID attempt(UUID request, String ownerKind, @Nullable Long board, @Nullable Long workspace) {
        UUID attempt = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_attempt(id, request_id, request_version, work_class, state, claims,
                    lease_epoch, due_at, deadline, created_at, owner_kind, board_id, workspace_id)
                SELECT ?, id, 1, 'BACKGROUND', 'QUEUED', 0, 0, now(), now() + interval '1 hour', now(),
                    ?, ?, ? FROM mentor_request WHERE id = ?
                """, attempt, ownerKind, board, workspace, request);
        return attempt;
    }

    /** A sealed review's event, the only event that a board owns. A board's event names no person. */
    private UUID event(long workspace, String ownerKind, @Nullable Long board) {
        return event(workspace, workspace, ownerKind, board);
    }

    private UUID event(long home, @Nullable Long workspace, String ownerKind, @Nullable Long board) {
        UUID event = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_event(id, kind, disposition, workspace_id, review_id, job_id,
                    admission_digest, occurred_at, received_at, owner_kind, board_id)
                VALUES (?, 'REVIEW_SEALED', 'PENDING', ?, ?, ?, ?, now(), now(), ?, ?)
                """, event, workspace, review(home), UUID.randomUUID(), "a".repeat(64), ownerKind, board);
        return event;
    }

    /** A board's sealed event that opened the request. */
    private UUID openedEvent(long workspace, long board, UUID request) {
        UUID event = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_event(id, kind, disposition, workspace_id, review_id, job_id,
                    admission_digest, occurred_at, received_at, owner_kind, board_id, request_id)
                VALUES (?, 'REVIEW_SEALED', 'OPENED', ?, ?, ?, ?, now(), now(), 'BOARD', ?, ?)
                """, event, workspace, review(workspace), UUID.randomUUID(), "a".repeat(64), board, request);
        return event;
    }

    private void crossesOwners(String row, Supplier<UUID> write) {
        assertThatThrownBy(write::get)
                .as("%s refers to a parent of another owner", row)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("\"sfk_mentor_");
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

    private int visible(Runnable bind, String table, UUID row) {
        return as(
                bind, () -> jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE id = ?", Integer.class, row));
    }

    private <T> T as(Runnable bind, Supplier<T> work) {
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
            bind.run();
            return work.get();
        }));
    }

    private long workspace() {
        return Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("mentor-board-" + UUID.randomUUID()))
                .getId());
    }

    private int count(String table, UUID id) {
        return Objects.requireNonNull(
                owner.queryForObject("SELECT count(*) FROM " + table + " WHERE id = ?", Integer.class, id));
    }
}
