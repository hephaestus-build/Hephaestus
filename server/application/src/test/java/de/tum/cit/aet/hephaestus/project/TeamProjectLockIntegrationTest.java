package de.tum.cit.aet.hephaestus.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.core.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.submission.TeamItemVersionRepository;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.project.dto.TeamProjectDTO;
import de.tum.cit.aet.hephaestus.project.spi.ProjectTeams;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.workspace.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspace.MembershipService;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceLifecycleService;
import java.time.Instant;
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

    @Autowired
    private ProjectTeams projectTeams;

    @Autowired
    private PersonDataWriteFence fence;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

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

    @Test
    void shouldBeginAJoinAfterTheTeamIsFree() throws Exception {
        long classmate = classmate();
        var held = hold(() -> jdbc.queryForList("SELECT id FROM project_team WHERE id = ? FOR UPDATE", team));
        var joining = CompletableFuture.runAsync(() -> teamProjects.addMember(workspace, team, classmate));
        var released = new AtomicReference<Instant>();

        held.commitAfter(joining, () -> {
            assertThat(joining).isNotDone();
            released.set(rows.databaseTime());
        });
        joining.get(20, TimeUnit.SECONDS);

        assertThat(rows.joinedAt(team, classmate)).isAfter(released.get());
    }

    @Test
    void shouldRefuseAJoinThatWaitedForThePersonsLeave() throws Exception {
        long classmate = classmate();
        var held = hold(() -> memberships.leave(workspace, classmate));

        assertRefusedAfter(held, () -> teamProjects.addMember(workspace, team, classmate));

        assertThat(rows.members(team)).containsExactly(student);
    }

    @Test
    void shouldEndAMembershipThatCameBeforeThePersonsLeave() throws Exception {
        long classmate = classmate();
        var held = hold(() -> teamProjects.addMember(workspace, team, classmate));

        var leaving = CompletableFuture.runAsync(() -> memberships.leave(workspace, classmate));
        held.commitAfter(leaving, () -> assertThat(leaving).isNotDone());
        leaving.get(20, TimeUnit.SECONDS);

        assertThat(rows.members(team)).containsExactly(student);
    }

    @Test
    void shouldRefuseAJoinThatWaitedForTheTeamsRemoval() throws Exception {
        long classmate = classmate();
        var held = hold(() -> teamProjects.remove(workspace, team));

        assertRefusedAfter(held, () -> teamProjects.addMember(workspace, team, classmate));

        assertThat(rows.members(team)).containsExactly(student);
    }

    @Test
    void shouldRemoveATeamAfterAJoinThatRanBeside() throws Exception {
        long classmate = classmate();
        var held = hold(() -> teamProjects.addMember(workspace, team, classmate));

        removeBeside(held);
    }

    /** An erasure takes the person's identity locks alone, and a join takes them shared before the account. */
    @Test
    void shouldRefuseAJoinThatWaitedForThePersonsErasure() throws Exception {
        long classmate = classmate();
        PersonIdentity identity = identity(classmate);
        var held = hold(() -> {
            fence.holdForErasure(List.of(identity));
            jdbc.update("UPDATE account SET status = 'DELETING', deleted_at = now() WHERE id = ?", classmate);
        });

        assertRefusedAfter(held, () -> teamProjects.addMember(workspace, team, classmate));

        assertThat(rows.members(team)).containsExactly(student);
    }

    @Test
    void shouldMakeAnErasureWaitForARunningJoin() throws Exception {
        long classmate = classmate();
        PersonIdentity identity = identity(classmate);
        var held = hold(() -> teamProjects.addMember(workspace, team, classmate));

        var erasing = CompletableFuture.runAsync(
                () -> transactions.executeWithoutResult(status -> fence.holdForErasure(List.of(identity))));
        held.commitAfter(erasing, () -> assertThat(erasing).isNotDone());

        erasing.get(20, TimeUnit.SECONDS);
        assertThat(rows.members(team)).containsExactlyInAnyOrder(student, classmate);
    }

    /**
     * A writer of the team's work holds the member before the team. A removal that held the team while it waited for the
     * member would deadlock with that writer.
     */
    @Test
    void shouldHoldNoTeamLockThatAWriterNeedsWhileAMemberRemovalWaitsForTheMember() throws Exception {
        var held = hold(() -> jdbc.queryForList(
                "SELECT id FROM project_team_member WHERE team_id = ? AND account_id = ? FOR SHARE", team, student));
        var removing = CompletableFuture.runAsync(() -> teamProjects.removeMember(workspace, team, student));

        held.commitAfter(removing, () -> {
            assertThat(removing).isNotDone();
            transactions.executeWithoutResult(
                    status -> jdbc.queryForList("SELECT id FROM project_team WHERE id = ? FOR SHARE NOWAIT", team));
        });
        removing.get(20, TimeUnit.SECONDS);

        assertThat(rows.members(team)).isEmpty();
    }

    @Test
    void shouldRemoveAMemberAfterTheMembersWereLockedForTheTeam() throws Exception {
        var held = hold(() ->
                assertThat(projectTeams.lockCurrentMembers(workspace, team)).hasSize(1));

        var removing = CompletableFuture.runAsync(() -> teamProjects.removeMember(workspace, team, student));
        held.commitAfter(removing, () -> assertThat(removing).isNotDone());
        removing.get(20, TimeUnit.SECONDS);

        assertThat(rows.members(team)).isEmpty();
    }

    @Test
    void shouldRemoveAMemberAfterASubmissionThatCameBefore() throws Exception {
        var held = hold(() -> rows.version(workspace, board, 1, student, "30 days"));

        var removing = CompletableFuture.runAsync(() -> teamProjects.removeMember(workspace, team, student));
        held.commitAfter(removing, () -> assertThat(removing).isNotDone());
        removing.get(20, TimeUnit.SECONDS);

        assertThat(rows.members(team)).isEmpty();
        assertThat(rows.versionStates(workspace, board)).hasSize(1);
    }

    @Test
    void shouldRefuseASubmissionThatComesAfterTheMembersRemoval() throws Exception {
        var held = hold(() -> teamProjects.removeMember(workspace, team, student));

        var submitting = CompletableFuture.runAsync(() -> rows.version(workspace, board, 1, student, "30 days"));
        held.commitAfter(submitting, () -> assertThat(submitting).isNotDone());

        assertRefused(submitting);
        assertThat(rows.versionStates(workspace, board)).isEmpty();
    }

    @Test
    void shouldRemoveATeamAfterAMemberRemovalThatRanBeside() throws Exception {
        rows.version(workspace, board, 1, student, "30 days");
        var held = hold(() -> teamProjects.removeMember(workspace, team, student));

        removeBeside(held);

        assertThat(rows.versionStates(workspace, board)).containsExactly("WITHDRAWN");
    }

    @Test
    void shouldFindNoTeamForAMemberRemovalThatWaitedForTheTeamsRemoval() throws Exception {
        var held = hold(() -> teamProjects.remove(workspace, team));

        assertRefusedAfter(held, () -> teamProjects.removeMember(workspace, team, student));

        assertThat(rows.members(team)).containsExactly(student);
    }

    @ParameterizedTest
    @MethodSource("endsOfTeamChanges")
    void shouldWriteNothingAfterWhatItWaitedForEndedTeamChanges(Consumer<TeamProjectLockIntegrationTest> end)
            throws Exception {
        var held = hold(() -> end.accept(this));

        assertRefusedAfter(held, () -> teamProjects.create(workspace, "Mugs", UUID.randomUUID()));

        assertThatThrownBy(() -> teamProjects.addMember(workspace, team, student))
                .isInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(() -> teamProjects.removeMember(workspace, team, student))
                .isInstanceOf(EntityNotFoundException.class);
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

    @Test
    void shouldRefuseAJoinByLinkThatWaitedForTheLinksRevoke() throws Exception {
        long classmate = classmate();
        String token = link();
        var held = hold(() -> teamProjects.revokeJoinLink(workspace, team));

        assertRefusedAfter(held, () -> teamProjects.join(workspace, classmate, token));

        assertThat(rows.members(team)).containsExactly(student);
    }

    @Test
    void shouldRevokeALinkAfterAJoinThatHeldIt() throws Exception {
        long classmate = classmate();
        String token = link();
        var held = hold(() -> teamProjects.join(workspace, classmate, token));

        var revoking = CompletableFuture.runAsync(() -> teamProjects.revokeJoinLink(workspace, team));
        held.commitAfter(revoking, () -> assertThat(revoking).isNotDone());
        revoking.get(20, TimeUnit.SECONDS);

        assertThat(rows.members(team)).containsExactlyInAnyOrder(student, classmate);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM project_team_join_link WHERE team_id = ?", Long.class, team))
                .isZero();
    }

    @Test
    void shouldRefuseAJoinByLinkThatWaitedForTheTeamsRemoval() throws Exception {
        long classmate = classmate();
        String token = link();
        var held = hold(() -> teamProjects.remove(workspace, team));

        assertRefusedAfter(held, () -> teamProjects.join(workspace, classmate, token));

        assertThat(rows.members(team)).containsExactly(student);
    }

    @Test
    void shouldRemoveATeamAfterAJoinByLinkThatRanBeside() throws Exception {
        long classmate = classmate();
        String token = link();
        var held = hold(() -> teamProjects.join(workspace, classmate, token));

        removeBeside(held);
    }

    @Test
    void shouldRefuseAJoinByLinkThatWaitedForThePersonsLeave() throws Exception {
        long classmate = classmate();
        String token = link();
        var held = hold(() -> memberships.leave(workspace, classmate));

        assertRefusedAfter(held, () -> teamProjects.join(workspace, classmate, token));

        assertThat(rows.members(team)).containsExactly(student);
    }

    @Test
    void shouldRefuseAJoinByLinkThatWaitedForThePersonsErasure() throws Exception {
        long classmate = classmate();
        String token = link();
        PersonIdentity identity = identity(classmate);
        var held = hold(() -> {
            fence.holdForErasure(List.of(identity));
            jdbc.update("UPDATE account SET status = 'DELETING', deleted_at = now() WHERE id = ?", classmate);
        });

        assertRefusedAfter(held, () -> teamProjects.join(workspace, classmate, token));

        assertThat(rows.members(team)).containsExactly(student);
    }

    @Test
    void shouldMakeOneMembershipOfAJoinByLinkBesideAStaffAdd() throws Exception {
        long classmate = classmate();
        String token = link();
        var held = hold(() -> teamProjects.addMember(workspace, team, classmate));

        var joining = CompletableFuture.supplyAsync(() -> teamProjects.join(workspace, classmate, token));
        held.commitAfter(joining, () -> assertThat(joining).isNotDone());

        assertThat(joining.get(20, TimeUnit.SECONDS).joinedAt()).isEqualTo(rows.joinedAt(team, classmate));
        assertThat(rows.members(team)).containsExactlyInAnyOrder(student, classmate);
    }

    @Test
    void shouldAdmitNeitherToTheWorkspaceNorToTheTeamAJoinThatWaitedForTheLinksRevoke() throws Exception {
        long newcomer = newcomer();
        String token = link();
        var held = hold(() -> teamProjects.revokeJoinLink(workspace, team));

        assertRefusedAfter(held, () -> teamProjects.join(workspace, newcomer, token));

        assertThat(rows.members(team)).containsExactly(student);
        assertThat(memberships(newcomer)).isZero();
    }

    @Test
    void shouldRevokeALinkAfterAJoinThatAdmittedAPersonWhoWasNotAMember() throws Exception {
        long newcomer = newcomer();
        String token = link();
        var held = hold(() -> teamProjects.join(workspace, newcomer, token));

        var revoking = CompletableFuture.runAsync(() -> teamProjects.revokeJoinLink(workspace, team));
        held.commitAfter(revoking, () -> assertThat(revoking).isNotDone());
        revoking.get(20, TimeUnit.SECONDS);

        assertThat(rows.members(team)).containsExactlyInAnyOrder(student, newcomer);
        assertThat(memberships(newcomer)).isOne();
    }

    @Test
    void shouldAdmitNoOneThroughAJoinThatWaitedForTheWorkspacesSuspension() throws Exception {
        long newcomer = newcomer();
        String token = link();
        var held = hold(() -> lifecycle.suspendWorkspace(course.getWorkspaceSlug()));

        assertRefusedAfter(held, () -> teamProjects.join(workspace, newcomer, token));

        assertThat(rows.members(team)).containsExactly(student);
        assertThat(memberships(newcomer)).isZero();
    }

    @Test
    void shouldAdmitAPersonOnceWhenTheirTwoJoinsRunBesideEachOther() throws Exception {
        long newcomer = newcomer();
        String token = link();
        var held = hold(() -> teamProjects.join(workspace, newcomer, token));

        var again = CompletableFuture.supplyAsync(() -> teamProjects.join(workspace, newcomer, token));
        held.commitAfter(again, () -> assertThat(again).isNotDone());

        assertThat(again.get(20, TimeUnit.SECONDS).joinedAt()).isEqualTo(rows.joinedAt(team, newcomer));
        assertThat(rows.members(team)).containsExactlyInAnyOrder(student, newcomer);
        assertThat(memberships(newcomer)).isOne();
    }

    @Test
    void shouldAdmitNoOneThroughAJoinThatWaitedForThePersonsErasure() throws Exception {
        long newcomer = newcomer();
        String token = link();
        PersonIdentity identity = identity(newcomer);
        var held = hold(() -> {
            fence.holdForErasure(List.of(identity));
            jdbc.update("UPDATE account SET status = 'DELETING', deleted_at = now() WHERE id = ?", newcomer);
        });

        assertRefusedAfter(held, () -> teamProjects.join(workspace, newcomer, token));

        assertThat(rows.members(team)).containsExactly(student);
        assertThat(memberships(newcomer)).isZero();
    }

    @Test
    void shouldLetAMemberLeaveAfterASubmissionThatCameBefore() throws Exception {
        var held = hold(() -> rows.version(workspace, board, 1, student, "30 days"));

        var leaving = CompletableFuture.runAsync(() -> teamProjects.leave(workspace, team, student));
        held.commitAfter(leaving, () -> assertThat(leaving).isNotDone());
        leaving.get(20, TimeUnit.SECONDS);

        assertThat(rows.members(team)).isEmpty();
        assertThat(rows.versionStates(workspace, board)).hasSize(1);
    }

    @Test
    void shouldRemoveATeamAfterAMemberLeftItByOwnActBeside() throws Exception {
        var held = hold(() -> teamProjects.leave(workspace, team, student));

        removeBeside(held);

        assertThat(rows.members(team)).isEmpty();
    }

    @Test
    void shouldPurgeAWorkspaceWithAJoinLink() {
        link();

        lifecycle.purgeWorkspace(course.getWorkspaceSlug());

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM project_team_join_link WHERE workspace_id = ?", Long.class, workspace))
                .isZero();
    }

    /** The team's join link, made in its own transaction as an admin's call does. */
    private String link() {
        return teamProjects.createJoinLink(workspace, team, null).link().token();
    }

    private HeldTransaction hold(Runnable work) throws InterruptedException {
        return HeldTransaction.holdIn(transactions, jdbc, work);
    }

    private long classmate() {
        long classmate =
                Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Classmate", Account.Status.ACTIVE))
                        .getId());
        memberships.createMembership(course, classmate, WorkspaceRole.MEMBER);
        return classmate;
    }

    /** An active account with no membership of the course. */
    private long newcomer() {
        return Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Newcomer", Account.Status.ACTIVE))
                .getId());
    }

    private long memberships(long account) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM membership WHERE workspace_id = ? AND account_id = ?",
                Long.class,
                workspace,
                account));
    }

    private PersonIdentity identity(long account) {
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(
                        () -> providers.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        var identity = new Identity();
        identity.setAccount(accounts.findById(account).orElseThrow());
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey("U" + account);
        identity.setTeamKey("");
        identities.save(identity);
        return PersonIdentity.of(identity.getProviderId(), identity.getProviderUserKey(), identity.getTeamKey());
    }

    /** Runs the change beside {@code held}; it waits, and then finds nothing that it may change. */
    private void assertRefusedAfter(HeldTransaction held, Runnable change) throws Exception {
        var changing = CompletableFuture.runAsync(change);
        held.commitAfter(changing, () -> assertThat(changing).isNotDone());
        assertThatThrownBy(() -> changing.get(20, TimeUnit.SECONDS)).hasCauseInstanceOf(EntityNotFoundException.class);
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
