package de.tum.cit.aet.hephaestus.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.integration.submission.TeamItemVersionRepository;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.project.dto.TeamProjectDTO;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.workspace.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspace.MembershipService;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceLifecycleService;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A change of a team project beside another writer, on two connections and in both orders: one waits for the other, or
 * passes it, and neither deadlocks. Writers that no route has yet write their rows with SQL.
 */
class TeamProjectLockIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private TeamProjectService teamProjects;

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

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private TeamItemVersionRepository versions;

    private TeamProjectRows rows;
    private Workspace course;
    private long workspace;
    private long practice;
    private long student;
    private UUID team;
    private long board;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        rows = new TeamProjectRows(jdbc);
        var scenario = data.scenario();
        course = scenario.workspace();
        workspace = Objects.requireNonNull(course.getId());
        practice = Objects.requireNonNull(scenario.practice().getId());
        rows.teamMentoring(workspace, true);
        student = Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                .getId());
        memberships.createMembership(course, student, WorkspaceRole.MEMBER);
        team = rows.team(workspace, "Cups", student);
        board = rows.item(workspace, team);
    }

    @Test
    void shouldMakeOneTeamOfTwoCreatesThatRunBesideEachOther() throws Exception {
        UUID key = UUID.randomUUID();
        var first = new AtomicReference<TeamProjectDTO>();
        var held = hold(() -> first.set(teamProjects.create(workspace, "Mugs", key)));

        var second = CompletableFuture.supplyAsync(() -> teamProjects.create(workspace, "Mugs", key));
        held.commitAfter(second, () -> assertThat(second).isNotDone());

        UUID created = Objects.requireNonNull(first.get()).id();
        assertThat(second.get(20, TimeUnit.SECONDS).id()).isEqualTo(created);
        assertThat(rows.teams(workspace)).isEqualTo(2);
        assertThat(rows.audit(created)).hasSize(1);
    }

    @Test
    void shouldWithdrawASubmissionThatCameBeforeTheRemoval() throws Exception {
        var held = hold(() -> rows.version(workspace, board, 1, student, "30 days"));

        removeBeside(held);

        assertThat(rows.versionStates(workspace, board)).containsExactly("WITHDRAWN");
    }

    @Test
    void shouldRefuseASubmissionThatComesAfterTheRemoval() throws Exception {
        var held = hold(() -> teamProjects.remove(workspace, team));

        var submitting = CompletableFuture.runAsync(() -> rows.version(workspace, board, 1, student, "30 days"));
        held.commitAfter(submitting, () -> assertThat(submitting).isNotDone());

        assertRefused(submitting);
        assertThat(rows.versionStates(workspace, board)).isEmpty();
    }

    @Test
    void shouldKeepADecisionThatCameBeforeTheRemoval() throws Exception {
        UUID version = rows.version(workspace, board, 1, student, "30 days");
        var held = hold(() -> decide(version));

        removeBeside(held);

        assertThat(decisions()).isOne();
        assertThat(rows.versionStates(workspace, board)).containsExactly("WITHDRAWN");
    }

    @Test
    void shouldRefuseADecisionThatComesAfterTheRemoval() throws Exception {
        UUID version = rows.version(workspace, board, 1, student, "30 days");
        var held = hold(() -> teamProjects.remove(workspace, team));

        var deciding = CompletableFuture.runAsync(() -> decide(version));
        held.commitAfter(deciding, () -> assertThat(deciding).isNotDone());

        assertRefused(deciding);
        assertThat(decisions()).isZero();
    }

    @Test
    void shouldRemoveATeamAfterAMemberLeftItBeside() throws Exception {
        rows.version(workspace, board, 1, student, "30 days");
        var held = hold(() ->
                jdbc.update("DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", team, student));

        removeBeside(held);

        assertThat(rows.versionStates(workspace, board)).containsExactly("WITHDRAWN");
    }

    @Test
    void shouldRemoveATeamBesideAJoin() throws Exception {
        long classmate =
                Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Classmate", Account.Status.ACTIVE))
                        .getId());
        memberships.createMembership(course, classmate, WorkspaceRole.MEMBER);
        // A join holds the team's key and the membership, which the removal does not wait for.
        var held = hold(() -> jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, clock_timestamp())",
                workspace,
                team,
                classmate));

        removeBeside(held);
    }

    @Test
    void shouldWithdrawWhatTheExpiryLeftWhenTheRemovalWaitsForIt() throws Exception {
        rows.version(workspace, board, 1, student, "-1 minute");
        rows.version(workspace, board, 2, student, "30 days");
        var held = hold(() -> assertThat(versions.expireDue(10)).isOne());

        removeBeside(held);

        assertThat(rows.versionStates(workspace, board)).containsExactly("EXPIRED", "WITHDRAWN");
    }

    @Test
    void shouldLetTheExpiryPassARunningRemoval() throws Exception {
        rows.version(workspace, board, 1, student, "-1 minute");
        var held = hold(() -> teamProjects.remove(workspace, team));

        var expiring = CompletableFuture.supplyAsync(() -> versions.expireDue(10));

        assertThat(expiring.get(20, TimeUnit.SECONDS)).isZero();
        held.commitAfter(CompletableFuture.completedFuture(null));
        assertThat(rows.versionStates(workspace, board)).containsExactly("WITHDRAWN");
    }

    @ParameterizedTest
    @MethodSource("endsOfTeamChanges")
    void shouldWriteNothingAfterWhatItWaitedForEndedTeamChanges(Consumer<TeamProjectLockIntegrationTest> end)
            throws Exception {
        var held = hold(() -> end.accept(this));

        var creating = CompletableFuture.runAsync(() -> teamProjects.create(workspace, "Mugs", UUID.randomUUID()));
        held.commitAfter(creating, () -> assertThat(creating).isNotDone());

        assertThatThrownBy(() -> creating.get(20, TimeUnit.SECONDS)).hasCauseInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(() -> teamProjects.remove(workspace, team)).isInstanceOf(EntityNotFoundException.class);
        assertThat(jdbc.queryForList(
                        "SELECT name FROM project_team WHERE workspace_id = ? AND removed_at IS NULL",
                        String.class,
                        workspace))
                .isSubsetOf(List.of("Cups"));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM config_audit_event WHERE entity_type = 'TEAM_PROJECT'"
                                + " AND workspace_id = ?",
                        Long.class,
                        workspace))
                .isZero();
    }

    static Stream<Named<Consumer<TeamProjectLockIntegrationTest>>> endsOfTeamChanges() {
        return Stream.of(
                Named.of("a purge", test -> test.lifecycle.purgeWorkspace(test.course.getWorkspaceSlug())),
                Named.of("a suspension", test -> test.lifecycle.suspendWorkspace(test.course.getWorkspaceSlug())),
                Named.of("the setting turned off", test -> test.rows.teamMentoring(test.workspace, false)));
    }

    @Test
    void shouldPurgeAWorkspaceAfterAChangeThatRanBeside() throws Exception {
        rows.version(workspace, board, 1, student, "30 days");
        var held = hold(() -> teamProjects.create(workspace, "Mugs", UUID.randomUUID()));

        var purging = CompletableFuture.runAsync(() -> lifecycle.purgeWorkspace(course.getWorkspaceSlug()));
        held.commitAfter(purging, () -> assertThat(purging).isNotDone());

        purging.get(20, TimeUnit.SECONDS);
        assertThat(rows.teams(workspace)).isZero();
    }

    @Test
    void shouldPurgeAWorkspaceAfterARemoval() {
        rows.version(workspace, board, 1, student, "30 days");
        teamProjects.remove(workspace, team);

        lifecycle.purgeWorkspace(course.getWorkspaceSlug());

        assertThat(rows.teams(workspace)).isZero();
    }

    private HeldTransaction hold(Runnable work) throws InterruptedException {
        return HeldTransaction.holdIn(transactions, jdbc, work);
    }

    /** Removes the team while {@code held} holds its rows; the removal ends once that transaction commits. */
    private void removeBeside(HeldTransaction held) throws Exception {
        var removing = CompletableFuture.runAsync(() -> teamProjects.remove(workspace, team));
        held.commitAfter(removing);
        removing.get(20, TimeUnit.SECONDS);
        assertThat(rows.removed(team)).isTrue();
    }

    private static void assertRefused(CompletableFuture<?> write) {
        assertThatThrownBy(() -> write.get(20, TimeUnit.SECONDS))
                .hasCauseInstanceOf(DataIntegrityViolationException.class);
    }

    private void decide(UUID version) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_decision(id, workspace_id, team_id, root_id, version_id, practice_id,"
                        + " problem_identity, state, decided_by, decided_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, 'key:a', 'OPEN', ?, now())",
                id,
                workspace,
                team,
                id,
                version,
                practice,
                student);
    }

    private long decisions() {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT count(*) FROM team_decision WHERE team_id = ?", Long.class, team));
    }
}
