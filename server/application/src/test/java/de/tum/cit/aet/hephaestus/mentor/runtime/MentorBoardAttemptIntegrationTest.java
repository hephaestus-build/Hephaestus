package de.tum.cit.aet.hephaestus.mentor.runtime;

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

    /** The owner columns of a row: a person's account, or a board with its workspace and no account. */
    private record Owner(
            @Nullable Long account,
            String kind,
            @Nullable Long board,
            @Nullable Long workspace) {}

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
    void shouldLeaveOnlyABoardsAttemptWithoutAnAccount() {
        long workspace = workspace();
        Owner board = board(workspace);
        UUID boardRequest = request(workspace, board, review(workspace));
        UUID personalRequest = request(workspace, person(), review(workspace));

        refused(() -> attempt(personalRequest, new Owner(null, "PERSONAL", null, null)), "ck_mentor_attempt_owner");
        assertThat(count("mentor_attempt", attempt(boardRequest, board))).isOne();
        refused(() -> attempt(boardRequest, board), "uk_mentor_attempt_board_version");
        // A board's request has no account, so an attempt that names a person finds no request of that person.
        assertThatThrownBy(() -> attempt(request(workspace, board, review(workspace)), withAccount(board)))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("\"sfk_mentor_attempt_request\"");
    }

    @ParameterizedTest
    @ValueSource(strings = {"mentor_attempt_basis", "mentor_attempt_basis_edge"})
    void shouldAdmitOnlyABasisThatNamesItsOwner(String table) {
        long workspace = workspace();
        Owner board = board(workspace);
        UUID attempt = opened(workspace, board).attempt();

        refused(() -> basisRow(table, attempt, new Owner(null, "PERSONAL", null, null)), "ck_" + table + "_owner");
        refused(() -> basisRow(table, attempt, new Owner(null, "BOARD", null, workspace)), "ck_" + table + "_board");
        refused(
                () -> basisRow(table, attempt, new Owner(member, "PERSONAL", board.board(), null)),
                "ck_" + table + "_board");
        refused(() -> basisRow(table, attempt, new Owner(member, "OTHER", null, null)), "ck_" + table + "_owner_kind");
        refused(
                () -> basisRow(table, attempt, new Owner(null, "BOARD", board.board(), null)),
                "ck_" + table + "_board_workspace");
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
        Owner person = person();
        UUID otherBoardsRequest = request(workspace, otherBoard, review(workspace));
        UUID boardsRequest = request(workspace, board, review(workspace));
        UUID otherBoardsAttempt = attempt(request(workspace, otherBoard, review(workspace)), otherBoard);
        UUID boardsAttempt = attempt(request(workspace, board, review(workspace)), board);
        UUID personsAttempt = attempt(request(workspace, person, review(workspace)), person);
        UUID otherBoardsBasis = attempt(request(workspace, otherBoard, review(workspace)), otherBoard);
        basis(otherBoardsBasis, otherBoard);
        UUID boardsBasis = attempt(request(workspace, board, review(workspace)), board);
        basis(boardsBasis, board);
        Owner boardElsewhere = new Owner(null, "BOARD", board.board(), elsewhere);

        crossesOwners("a board attempt of another board's request", () -> attempt(otherBoardsRequest, board));
        crossesOwners("a person's attempt of a board request", () -> attempt(boardsRequest, person));
        crossesOwners("a board basis of another board's attempt", () -> basis(otherBoardsAttempt, board));
        crossesOwners("a board basis of a person's attempt", () -> basis(personsAttempt, board));
        crossesOwners("a board basis named in another workspace", () -> basis(boardsAttempt, boardElsewhere));
        crossesOwners("a person's basis of a board attempt", () -> basis(boardsAttempt, person));
        crossesOwners("a board edge of another board's basis", () -> edge(otherBoardsBasis, 1, board, "RESULT"));
        crossesOwners("a person's edge of a board basis", () -> edge(boardsBasis, 1, person, "RESULT"));
    }

    /** A board's hard deletion, while its review is opened, removes the review's rows of that board and no other. */
    @Test
    void shouldEraseAnOpenedBoardReviewWithItsBoardAndKeepEveryOtherOwnersRows() {
        long workspace = workspace();
        Owner deleted = board(workspace);
        Review deletedRows = opened(workspace, deleted);
        Review otherBoardRows = opened(workspace, board(workspace));
        Review personalRows = opened(workspace, person());

        owner.update("DELETE FROM captured_work WHERE id = ?", deleted.board());

        for (String table : TABLES) {
            assertThat(count(table, deletedRows.get(table)))
                    .as("deleted board " + table)
                    .isZero();
            assertThat(count(table, otherBoardRows.get(table)))
                    .as("other board " + table)
                    .isOne();
            assertThat(count(table, personalRows.get(table)))
                    .as("personal " + table)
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
        UUID persons = opened(workspace, person()).attempt();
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
        assertThat(visible(() -> owners.ofJob(member), table, persons))
                .as("the person")
                .isOne();
        assertThat(visible(() -> owners.ofBoardJob(workspace, id), table, persons))
                .as("the board, for a person's basis")
                .isZero();
    }

    /** An opened review: the event names its request, whose attempt has a basis with one edge. */
    private Review opened(long workspace, Owner who) {
        UUID review = review(workspace);
        UUID event = UUID.randomUUID();
        owner.update(
                """
                INSERT INTO mentor_event(id, account_id, kind, disposition, workspace_id, review_id, job_id,
                    admission_digest, occurred_at, received_at, owner_kind, board_id)
                VALUES (?, ?, 'REVIEW_SEALED', 'PENDING', ?, ?, ?, ?, now(), now(), ?, ?)
                """,
                event,
                who.account(),
                workspace,
                review,
                UUID.randomUUID(),
                "a".repeat(64),
                who.kind(),
                who.board());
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
                INSERT INTO mentor_request(id, account_id, kind, event_id, review_id, workspace_id, version, state,
                    opened_at, deadline, owner_kind, board_id)
                VALUES (?, ?, 'REVIEW', ?, ?, ?, 1, 'OPEN', now(), now() + interval '2 hours', ?, ?)
                """, request, who.account(), event, review, workspace, who.kind(), who.board());
        return request;
    }

    private UUID attempt(UUID request, Owner who) {
        UUID attempt = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_attempt(id, account_id, request_id, request_version, work_class, state, claims,
                    lease_epoch, due_at, deadline, created_at, owner_kind, board_id, workspace_id)
                VALUES (?, ?, ?, 1, 'BACKGROUND', 'QUEUED', 0, 0, now(), now() + interval '2 hours', now(), ?, ?, ?)
                """, attempt, who.account(), request, who.kind(), who.board(), who.workspace());
        return attempt;
    }

    private UUID basis(UUID attempt, Owner who) {
        owner.update("""
                INSERT INTO mentor_attempt_basis(attempt_id, account_id, owner_kind, board_id, workspace_id,
                    oldest_edge_at, recorded_at)
                VALUES (?, ?, ?, ?, ?, now(), now())
                """, attempt, who.account(), who.kind(), who.board(), who.workspace());
        return attempt;
    }

    private UUID edge(UUID attempt, int ordinal, Owner who, String kind) {
        owner.update(
                """
                INSERT INTO mentor_attempt_basis_edge(attempt_id, ordinal, account_id, owner_kind, board_id,
                    workspace_id, kind, ref_id, ref_revision, ref_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, '1', now())
                """,
                attempt,
                ordinal,
                who.account(),
                who.kind(),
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
        return new Owner(null, "BOARD", BoardRows.board(workspace), workspace);
    }

    private Owner person() {
        return new Owner(member, "PERSONAL", null, null);
    }

    private Owner withAccount(Owner board) {
        return new Owner(member, board.kind(), board.board(), board.workspace());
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
