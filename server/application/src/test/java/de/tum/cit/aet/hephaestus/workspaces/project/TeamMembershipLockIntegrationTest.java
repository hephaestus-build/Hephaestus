package de.tum.cit.aet.hephaestus.workspaces.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.ProjectTeams;
import de.tum.cit.aet.hephaestus.workspaces.spi.ProjectTeamMembership;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The lock order of a project team's writers: account, the team's key, the member rows, the team. The rows are written
 * with SQL, because nothing writes them yet.
 */
class TeamMembershipLockIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ProjectTeams teams;

    @Autowired
    private ProjectTeamMembership membership;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    private final long rows = Unique.id();
    private Workspace course;
    private long practice;
    private long workspace;
    private long student;
    private long classmate;
    private UUID team;

    @BeforeEach
    void setUp() {
        var scenario = data.scenario();
        course = scenario.workspace();
        practice = Objects.requireNonNull(scenario.practice().getId());
        workspace = Objects.requireNonNull(course.getId());
        student = member();
        classmate = member();
        team = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cups', now())",
                team,
                workspace);
        // The row ids order the list: the classmate's comes first.
        add(new UUID(rows, 1), classmate, "2026-11-02T00:00:00Z");
        add(new UUID(rows, 2), student, "2026-11-01T00:00:00Z");
    }

    @Test
    void shouldListTheCurrentMembersByTheirRowsWithWhenEachJoined() {
        assertThat(locked(team))
                .containsExactly(
                        new ProjectTeams.Member(classmate, Instant.parse("2026-11-02T00:00:00Z")),
                        new ProjectTeams.Member(student, Instant.parse("2026-11-01T00:00:00Z")));
        // By account id, not by row id.
        assertThat(teams.currentMemberAccounts(workspace, team)).containsExactly(student, classmate);
        assertThat(membership.isCurrentMember(workspace, team, student)).isTrue();

        assertThat(locked(UUID.randomUUID())).isEmpty();
        assertThat(teams.currentMemberAccounts(workspace, UUID.randomUUID())).isEmpty();
        List<ProjectTeams.Member> elsewhere =
                Objects.requireNonNull(transactions.execute(status -> teams.lockCurrentMembers(workspace + 1, team)));
        assertThat(elsewhere).isEmpty();
        assertThat(teams.currentMemberAccounts(workspace + 1, team)).isEmpty();
        jdbc.update("UPDATE project_team SET removed_at = now() WHERE id = ? AND workspace_id = ?", team, workspace);
        assertThat(locked(team)).isEmpty();
        assertThat(teams.currentMemberAccounts(workspace, team)).isEmpty();
        assertThat(membership.isCurrentMember(workspace, team, student)).isFalse();
        assertThatThrownBy(() -> teams.lockCurrentMembers(workspace, team))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    /** A seal reads the member accounts and then locks the list in one transaction. */
    @Test
    void shouldListAMemberWhoRejoinsBetweenTheTwoReadsOfOneTransaction() {
        memberships.leave(workspace, student);

        transactions.executeWithoutResult(status -> {
            assertThat(membership.isCurrentMember(workspace, team, student)).isFalse();
            CompletableFuture.runAsync(
                            () -> {
                                memberships.createMembership(course, student, WorkspaceRole.MEMBER);
                                add(new UUID(rows, 3), student, "2026-11-03T00:00:00Z");
                            },
                            Thread::startVirtualThread)
                    .orTimeout(20, TimeUnit.SECONDS)
                    .join();

            assertThat(teams.currentMemberAccounts(workspace, team)).containsExactly(student, classmate);
            assertThat(teams.lockCurrentMembers(workspace, team))
                    .extracting(ProjectTeams.Member::accountId)
                    .containsExactly(classmate, student);
        });
    }

    @Test
    void shouldMakeALeaveWaitForTheTransactionThatHoldsTheList() throws Exception {
        var holding = HeldTransaction.holdIn(transactions, jdbc, () -> teams.lockCurrentMembers(workspace, team));
        var leaving =
                CompletableFuture.runAsync(() -> memberships.leave(workspace, student), Thread::startVirtualThread);

        holding.commitAfter(leaving, () -> assertThat(leaving).isNotDone());
        leaving.get(20, TimeUnit.SECONDS);

        assertThat(locked(team)).extracting(ProjectTeams.Member::accountId).containsExactly(classmate);
        assertThat(teams.currentMemberAccounts(workspace, team)).containsExactly(classmate);
    }

    @Test
    void shouldTakeTheTeamAgainWhileADeleteOfItWaitsForTheKey() throws Exception {
        var delete = new AtomicReference<CompletableFuture<Void>>();

        transactions.executeWithoutResult(status -> {
            jdbc.queryForList(
                    "SELECT id FROM project_team WHERE id = ? AND workspace_id = ? FOR KEY SHARE", team, workspace);
            int holder = Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
            delete.set(CompletableFuture.runAsync(() -> deleteTeam(), Thread::startVirtualThread));
            awaitBlockedBy(holder);

            // The stronger lock on a row that the transaction already holds does not queue behind the delete.
            assertThat(teams.lockCurrentMembers(workspace, team)).hasSize(2);
            assertThat(delete.get()).isNotDone();
        });
        Objects.requireNonNull(delete.get()).get(20, TimeUnit.SECONDS);

        assertThat(locked(team)).isEmpty();
    }

    @Test
    void shouldHoldNoMemberRowWhileTheListOrAnAdmissionWaitsForTheTeam() throws Exception {
        long item = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO team_item(workspace_id, team_id, kind, created_at)"
                        + " VALUES (?, ?, 'team.board', now()) RETURNING id",
                Long.class,
                workspace,
                team));
        UUID version = UUID.randomUUID();
        // The decision names a version that exists.
        insertVersion(version, item, 1);
        List<Runnable> work = List.of(
                () -> insertDecision(version),
                () -> jdbc.update(
                        "INSERT INTO team_message(id, workspace_id, team_id, thread_id, seq, kind, author_account_id,"
                                + " body, created_at) VALUES (gen_random_uuid(), ?, ?, gen_random_uuid(), 1, 'MEMBER',"
                                + " ?, 'Hello', now())",
                        workspace,
                        team,
                        student),
                () -> insertVersion(UUID.randomUUID(), item, 2),
                () -> locked(team));
        for (Runnable task : work) assertHoldsNoMemberAtTheTeam(task);
    }

    /**
     * Holds the team as a delete of it does, starts the work, and while the work waits takes every member row, as the
     * delete's cascade does. Work that held a member row there would deadlock with it. Whether it then succeeds is not
     * the subject.
     */
    private void assertHoldsNoMemberAtTheTeam(Runnable task) throws Exception {
        var deleting = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.queryForList(
                        "SELECT id FROM project_team WHERE id = ? AND workspace_id = ? FOR UPDATE", team, workspace));
        var running =
                CompletableFuture.runAsync(task, Thread::startVirtualThread).exceptionally(refused -> null);

        deleting.commitAfter(running, () -> {
            assertThat(running).as("the work waits for the team").isNotDone();
            transactions.executeWithoutResult(status -> jdbc.queryForList(
                    "SELECT id FROM project_team_member WHERE team_id = ? AND workspace_id = ? FOR UPDATE NOWAIT",
                    team,
                    workspace));
        });
        running.get(20, TimeUnit.SECONDS);
    }

    private void awaitBlockedBy(int holder) {
        Awaitility.await().atMost(20, TimeUnit.SECONDS).until(() -> {
            jdbc.execute("SELECT pg_stat_clear_snapshot()");
            return Boolean.TRUE.equals(jdbc.queryForObject(
                    "SELECT EXISTS (SELECT FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))",
                    Boolean.class,
                    holder));
        });
    }

    private void deleteTeam() {
        jdbc.update("DELETE FROM project_team WHERE id = ? AND workspace_id = ?", team, workspace);
    }

    private void insertVersion(UUID version, long item, int sequence) {
        jdbc.update(
                "INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,"
                        + " request_key, state, expires_at) VALUES (?, ?, ?, ?, ?, now(), gen_random_uuid(),"
                        + " 'AVAILABLE', now() + interval '30 days')",
                version,
                workspace,
                item,
                sequence,
                student);
    }

    private void insertDecision(UUID version) {
        UUID decision = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_decision(id, workspace_id, team_id, version_id, practice_id, problem_identity,"
                        + " root_id, state, decided_by, decided_at) VALUES (?, ?, ?, ?, ?, 'p', ?, 'OPEN', ?, now())",
                decision,
                workspace,
                team,
                version,
                practice,
                decision,
                student);
    }

    private List<ProjectTeams.Member> locked(UUID teamId) {
        return Objects.requireNonNull(transactions.execute(status -> teams.lockCurrentMembers(workspace, teamId)));
    }

    private long member() {
        long account =
                Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                        .getId());
        memberships.createMembership(course, account, WorkspaceRole.MEMBER);
        return account;
    }

    private void add(UUID row, long account, String joinedAt) {
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (?, ?, ?, ?, CAST(? AS timestamptz))",
                row,
                workspace,
                team,
                account,
                joinedAt);
    }
}
