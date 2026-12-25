package de.tum.cit.aet.hephaestus.work.submission;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.spi.TeamItems;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * How a submitted version ends, and which writes the database refuses. The rows are written with SQL, because nothing
 * writes them yet.
 */
class TeamSubmissionStorageIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private TeamItems teamItems;

    private Workspace course;
    private Workspace otherCourse;
    private long student;
    private long classmate;
    private UUID team;
    private long board;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        course = workspace("course");
        otherCourse = workspace("other-course");
        student = account(Account.Status.ACTIVE);
        classmate = account(Account.Status.ACTIVE);
        team = team(course, student, classmate);
        board = item(course, team);
    }

    @Test
    void shouldNameTheTeamOfAStandingItemOfItsWorkspaceOnly() {
        long workspace = Objects.requireNonNull(course.getId());

        assertThat(teamItems.teamOf(workspace, board)).contains(team);
        assertThat(teamItems.teamOf(Objects.requireNonNull(otherCourse.getId()), board))
                .isEmpty();
        assertThat(teamItems.teamOf(workspace, Long.MAX_VALUE)).isEmpty();

        jdbc.update("UPDATE team_item SET removed_at = now() WHERE id = ?", board);

        assertThat(teamItems.teamOf(workspace, board)).isEmpty();
    }

    @Test
    void shouldEndEachVersionOnceAndNeverKeepOrRegainItsTitle() {
        UUID first = version(course, board, student);
        UUID second = version(course, board, classmate);

        assertThatThrownBy(() -> set(first, "state = 'WITHDRAWN'"))
                .as("ended, but the title kept")
                .isInstanceOf(DataIntegrityViolationException.class);
        end(first, "WITHDRAWN");

        assertThat(state(first)).isEqualTo("WITHDRAWN");
        assertThat(title(second)).isEqualTo("Cup return");
        for (String change :
                List.of("title = 'Cup return'", "state = 'AVAILABLE', title = 'Cup return'", "state = 'EXPIRED'")) {
            assertThatThrownBy(() -> set(first, change)).as(change).isInstanceOf(DataIntegrityViolationException.class);
        }
        assertThatThrownBy(() -> set(second, "title = 'Another'")).isInstanceOf(DataIntegrityViolationException.class);
    }

    /** Only an erased version must lose its submitter, and a version keeps it while its note stands (K3). */
    @Test
    void shouldKeepTheSubmitterWhileTheNoteStandsAndNeverKeepItOnAnErasedVersion() {
        UUID noted = UUID.randomUUID();
        transactions.executeWithoutResult(status -> {
            insertVersion(noted, course, board, student);
            note(noted);
        });
        UUID ended = version(course, board, student);
        end(ended, "WITHDRAWN");

        assertThatThrownBy(() -> set(noted, "submitted_by = NULL"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("loses its submitter only after its note");
        assertThatThrownBy(() -> set(ended, "state = 'ERASED'"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_team_item_version_submitter");
        assertThat(submitter(noted)).isEqualTo(student);
        assertThat(submitter(ended)).isEqualTo(student);
    }

    /** The key sets the submitter to null on an account delete. The version stays with the team (K3). */
    @Test
    void shouldKeepTheVersionWithoutItsSubmitterWhenTheAccountIsDeleted() {
        UUID mine = UUID.randomUUID();
        transactions.executeWithoutResult(status -> {
            insertVersion(mine, course, board, student);
            note(mine);
        });
        // The membership key holds the account first. Its end keeps the version and deletes the note.
        jdbc.update("DELETE FROM membership WHERE account_id = ?", student);
        assertThat(notes(mine)).isZero();
        assertThat(state(mine)).isEqualTo("AVAILABLE");

        deleteAccount(student);

        assertThat(count("SELECT count(*) FROM account WHERE id = ?", student)).isZero();
        assertThat(state(mine)).isEqualTo("AVAILABLE");
        assertThat(title(mine)).isEqualTo("Cup return");
        assertThat(submitter(mine)).isNull();
    }

    /** K3 and K4: an erasure keeps every version of the account in its state and removes only the account. */
    @Test
    void shouldKeepEveryVersionOfAnErasedAccountAndRemoveOnlyTheAccountFromIt() {
        join(otherCourse, student);
        long elsewhere = item(otherCourse, team(otherCourse, student));
        UUID withdrawn = version(course, board, student);
        end(withdrawn, "WITHDRAWN");
        UUID expired = version(course, board, student);
        end(expired, "EXPIRED");
        UUID available = version(course, board, student);
        UUID theirs = version(course, board, classmate);
        UUID abroad = version(otherCourse, elsewhere, student);

        personData.eraseForAccount(student);

        for (UUID mine : List.of(withdrawn, expired, available, abroad))
            assertThat(submitter(mine)).isNull();
        assertThat(state(withdrawn)).isEqualTo("WITHDRAWN");
        assertThat(state(expired)).isEqualTo("EXPIRED");
        for (UUID mine : List.of(available, abroad)) {
            assertThat(state(mine)).isEqualTo("AVAILABLE");
            assertThat(title(mine)).isEqualTo("Cup return");
        }
        for (UUID ended : List.of(withdrawn, expired)) assertThat(title(ended)).isNull();
        assertThat(state(theirs)).isEqualTo("AVAILABLE");
        assertThat(submitter(theirs)).isEqualTo(classmate);
    }

    /** K1 and K2: a removal from a team or the end of the workspace membership ends no version. */
    @Test
    void shouldKeepTheVersionsOfAPersonWhoIsRemovedOrLeaves() {
        join(otherCourse, student);
        long elsewhere = item(otherCourse, team(otherCourse, student));
        long other = item(course, team(course, student));
        UUID removedFromTeam = version(course, other, student);
        UUID left = version(course, board, student);
        UUID theirs = version(course, board, classmate);
        UUID abroad = version(otherCourse, elsewhere, student);

        jdbc.update(
                "DELETE FROM project_team_member WHERE workspace_id = ? AND team_id ="
                        + " (SELECT team_id FROM team_item WHERE id = ? AND workspace_id = ?) AND account_id = ?",
                id(course),
                other,
                id(course),
                student);
        memberships.leave(id(course), student);

        assertThat(count(
                        "SELECT count(*) FROM project_team_member WHERE workspace_id = " + id(course)
                                + " AND account_id = ?",
                        student))
                .isZero();
        for (UUID kept : List.of(removedFromTeam, left, theirs, abroad)) {
            assertThat(state(kept)).isEqualTo("AVAILABLE");
            assertThat(title(kept)).isEqualTo("Cup return");
        }
        assertThat(submitter(left)).isEqualTo(student);
    }

    /** K7: a person who left the team or whose account was erased submits nothing new. */
    @Test
    void shouldRefuseANewVersionOfAPersonWhoLeftTheTeamOrWasErased() {
        version(course, board, student);
        version(course, board, classmate);

        jdbc.update(
                "DELETE FROM project_team_member WHERE workspace_id = ? AND team_id = ? AND account_id = ?",
                id(course),
                team,
                student);
        personData.eraseForAccount(classmate);

        for (long refused : new long[] {student, classmate}) {
            assertThatThrownBy(() -> version(course, board, refused))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
    }

    @Test
    void shouldWithdrawTheVersionsOfARemovedItemOrTeamAndKeepItRemoved() {
        UUID onBoard = version(course, board, student);
        long second = item(course, team);
        UUID onSecond = version(course, second, student);
        long kept = item(course, team(course, classmate));
        UUID theirs = version(course, kept, classmate);

        remove(board);
        assertThat(state(onBoard)).isEqualTo("WITHDRAWN");
        assertThat(state(onSecond)).isEqualTo("AVAILABLE");

        jdbc.update("UPDATE project_team SET removed_at = now() WHERE id = ? AND workspace_id = ?", team, id(course));

        assertThat(state(onSecond)).isEqualTo("WITHDRAWN");
        assertThat(state(theirs)).isEqualTo("AVAILABLE");
        assertThat(title(onSecond)).isNull();
        assertThatThrownBy(() -> version(course, board, student)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> item(course, team)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE team_item SET removed_at = NULL WHERE id = ? AND workspace_id = ?", board, id(course)))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void shouldDeleteThePurgedWorkspacesItemsAndNoOthers() {
        join(otherCourse, student);
        long elsewhere = item(otherCourse, team(otherCourse, student));
        version(course, board, student);
        version(course, board, classmate);
        UUID abroad = version(otherCourse, elsewhere, student);

        lifecycle.purgeWorkspace(course.getWorkspaceSlug());

        assertThat(count("SELECT count(*) FROM team_item WHERE workspace_id = ?", id(course)))
                .isZero();
        assertThat(count("SELECT count(*) FROM team_item_version WHERE workspace_id = ?", id(course)))
                .isZero();
        assertThat(state(abroad)).isEqualTo("AVAILABLE");
    }

    @Test
    void shouldRefuseAVersionThatNoCurrentMemberWithAnActiveAccountSubmits() {
        long outsider = account(Account.Status.ACTIVE);
        join(course, outsider);
        long blocked = account(Account.Status.BLOCKED);
        join(course, blocked);
        addToTeam(course, team, blocked);
        long foreignItem = item(otherCourse, team(otherCourse));

        for (long refused : new long[] {outsider, blocked}) {
            assertThatThrownBy(() -> version(course, board, refused))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
        assertThatThrownBy(() -> version(course, foreignItem, student))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> item(otherCourse, team)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void shouldKeepTheIdentityOfAnItemAndAVersion() {
        UUID version = version(course, board, student);
        UUID otherTeam = team(course, student);

        for (String change : List.of(
                "submitted_by = " + classmate,
                "sequence_number = 9",
                "request_key = gen_random_uuid()",
                "submitted_at = now() + interval '1 minute'",
                "expires_at = expires_at + interval '1 day'",
                "created_in_transaction = 1",
                "extent = 'WHOLE_PAGE'")) {
            assertThatThrownBy(() -> jdbc.update(
                            "UPDATE team_item_version SET " + change + " WHERE id = ? AND workspace_id = ?",
                            version,
                            id(course)))
                    .as(change)
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE team_item SET team_id = ? WHERE id = ? AND workspace_id = ?",
                        otherTeam,
                        board,
                        id(course)))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.update(
                        "UPDATE team_item_version SET expires_at = expires_at - interval '1 day'"
                                + " WHERE id = ? AND workspace_id = ?",
                        version,
                        id(course)))
                .isOne();
    }

    @Test
    void shouldRefuseAVersionWhoseSubmitterLeavesWhileItIsInserted() throws Exception {
        var leaving = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.update(
                        "UPDATE membership SET left_at = now() WHERE workspace_id = ? AND account_id = ?",
                        id(course),
                        student));

        var insert = CompletableFuture.runAsync(() -> version(course, board, student));
        leaving.commitAfter(insert);

        assertThatThrownBy(insert::join)
                .isInstanceOf(CompletionException.class)
                .hasCauseInstanceOf(DataIntegrityViolationException.class);
    }

    /** K1: the leave waits for the submission, then deletes its note and keeps the version. */
    @Test
    void shouldKeepAVersionThatIsInsertedWhileItsSubmitterLeavesAndDeleteItsNote() throws Exception {
        UUID id = UUID.randomUUID();
        var submitting = HeldTransaction.holdIn(transactions, jdbc, () -> {
            insertVersion(id, course, board, student);
            note(id);
        });

        var leave = CompletableFuture.runAsync(() -> memberships.leave(id(course), student));
        submitting.commitAfter(leave);
        leave.join();

        assertThat(state(id)).isEqualTo("AVAILABLE");
        assertThat(notes(id)).isZero();
    }

    /** K3: the erasure waits for the submission, then deletes its note and removes the submitter. */
    @Test
    void shouldKeepAVersionThatIsInsertedWhileItsAccountIsErasedWithoutItsSubmitterOrNote() throws Exception {
        UUID id = UUID.randomUUID();
        var submitting = HeldTransaction.holdIn(transactions, jdbc, () -> {
            insertVersion(id, course, board, student);
            note(id);
        });

        var erasure = CompletableFuture.runAsync(() -> personData.eraseForAccount(student));
        submitting.commitAfter(erasure);
        erasure.join();

        assertThat(state(id)).isEqualTo("AVAILABLE");
        assertThat(submitter(id)).isNull();
        assertThat(notes(id)).isZero();
    }

    private Workspace workspace(String name) {
        return workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                name + "-" + UUID.randomUUID().toString().substring(0, 8)));
    }

    private long account(Account.Status status) {
        return Objects.requireNonNull(
                accounts.save(AccountFixtures.withStatus("Student", status)).getId());
    }

    private void join(Workspace workspace, long account) {
        memberships.createMembership(workspace, account, WorkspaceRole.MEMBER);
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }

    /** A team of these accounts, who join the workspace where they are not in it yet. */
    private UUID team(Workspace workspace, long... accountIds) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cups', now())",
                id,
                id(workspace));
        for (long account : accountIds) {
            if (count(
                            "SELECT count(*) FROM membership WHERE workspace_id = " + id(workspace)
                                    + " AND account_id = ?",
                            account)
                    == 0) join(workspace, account);
            addToTeam(workspace, id, account);
        }
        return id;
    }

    private void addToTeam(Workspace workspace, UUID teamId, long account) {
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                id(workspace),
                teamId,
                account);
    }

    private long item(Workspace workspace, UUID teamId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO team_item(workspace_id, team_id, kind, created_at)"
                        + " VALUES (?, ?, 'team.board', now()) RETURNING id",
                Long.class,
                id(workspace),
                teamId));
    }

    private UUID version(Workspace workspace, long item, long account) {
        UUID id = UUID.randomUUID();
        insertVersion(id, workspace, item, account);
        return id;
    }

    private void insertVersion(UUID id, Workspace workspace, long item, long account) {
        jdbc.update(
                "INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,"
                        + " request_key, state, expires_at, title) VALUES (?, ?, ?, (SELECT count(*) + 1 FROM"
                        + " team_item_version WHERE item_id = ? AND workspace_id = ?), ?, now(), gen_random_uuid(),"
                        + " 'AVAILABLE', now() + interval '30 days', 'Cup return')",
                id,
                id(workspace),
                item,
                item,
                id(workspace),
                account);
    }

    /** A note on a version, which the database accepts only in the transaction that inserts the version. */
    private void note(UUID version) {
        jdbc.update(
                "INSERT INTO team_context(id, workspace_id, version_id, text, shared_with_review)"
                        + " SELECT gen_random_uuid(), workspace_id, id, 'Why we chose this', false"
                        + " FROM team_item_version WHERE id = ? AND workspace_id IN (SELECT id FROM workspace)",
                version);
    }

    private long notes(UUID version) {
        return count(
                "SELECT count(*) FROM team_context WHERE version_id = ? AND workspace_id IN (SELECT id FROM workspace)",
                version);
    }

    /** Ends a version as every writer must: its title goes in the same statement. */
    private void end(UUID version, String state) {
        set(version, "state = '" + state + "', title = NULL");
    }

    private void set(UUID version, String change) {
        jdbc.update(
                "UPDATE team_item_version SET " + change
                        + " WHERE id = ? AND workspace_id IN (SELECT id FROM workspace)",
                version);
    }

    private void deleteAccount(long account) {
        jdbc.update("DELETE FROM account WHERE id = ?", account);
    }

    private void remove(long item) {
        jdbc.update("UPDATE team_item SET removed_at = now() WHERE id = ? AND workspace_id = ?", item, id(course));
    }

    private String state(UUID version) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT state FROM team_item_version WHERE id = ? AND workspace_id IN (SELECT id FROM workspace)",
                String.class,
                version));
    }

    private @Nullable Long submitter(UUID version) {
        return jdbc.queryForObject(
                "SELECT submitted_by FROM team_item_version WHERE id = ? AND workspace_id IN (SELECT id FROM workspace)",
                Long.class,
                version);
    }

    private @Nullable String title(UUID version) {
        return jdbc.queryForObject(
                "SELECT title FROM team_item_version WHERE id = ? AND workspace_id IN (SELECT id FROM workspace)",
                String.class,
                version);
    }

    private long count(String sql, Object argument) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, argument));
    }
}
