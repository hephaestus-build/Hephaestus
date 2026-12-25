package de.tum.cit.aet.hephaestus.workspaces.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonRemovals;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.practices.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionService;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.ProviderSyncs;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.submission.TeamItemVersionRepository;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.ProviderSyncLocks;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamProjectDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamProjectDisclosure;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.ProjectTeams;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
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
@ResourceLock("the expiry of team versions")
class TeamProjectLockIntegrationTest extends BaseIntegrationTest {

    /** Also the versions of other tests, whose number no test knows. */
    private static final int EVERY_VERSION = Integer.MAX_VALUE;

    @Autowired
    private ProviderSyncLocks providerSyncLocks;

    @Autowired
    private TeamProjectService teamProjects;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private PracticeVersionService practices;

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
    private PersonRemovals removals;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    private TeamProjectRows rows;
    private Workspace course;
    private long workspace;
    private long student;
    private UUID team;
    private long board;
    private long stranger;
    private @Nullable PersonIdentity strangerIdentity;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        rows = new TeamProjectRows(jdbc);
        course = workspaces.saveAndFlush(WorkspaceTestFixtures.activeWorkspace("cups-" + UUID.randomUUID()));
        workspace = Objects.requireNonNull(course.getId());
        memberships.createMembership(course, newAccount("Owner"), WorkspaceRole.OWNER);
        rows.teamMentoring(workspace, true);
        student = newAccount("Student");
        memberships.createMembership(course, student, WorkspaceRole.MEMBER);
        team = rows.team(workspace, "Cups", student);
        board = rows.item(workspace, team);
    }

    @Test
    void shouldMakeOneTeamOfTwoCreatesThatRunBesideEachOther() throws Exception {
        UUID key = UUID.randomUUID();
        var first = new AtomicReference<TeamProjectDTO>();
        var held = hold(() -> first.set(teamProjects.create(workspace, "Mugs", key)));

        var second = CompletableFuture.supplyAsync(
                () -> teamProjects.create(workspace, "Mugs", key), Thread::startVirtualThread);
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

        var submitting = CompletableFuture.runAsync(
                () -> rows.version(workspace, board, 1, student, "30 days"), Thread::startVirtualThread);
        held.commitAfter(submitting, () -> assertThat(submitting).isNotDone());

        assertRefused(submitting);
        assertThat(rows.versionStates(workspace, board)).isEmpty();
    }

    @Test
    void shouldKeepADecisionThatCameBeforeTheRemoval() throws Exception {
        UUID version = rows.version(workspace, board, 1, student, "30 days");
        long practice = practice();
        var held = hold(() -> decide(version, practice));

        removeBeside(held);

        assertThat(decisions()).isOne();
        assertThat(rows.versionStates(workspace, board)).containsExactly("WITHDRAWN");
    }

    @Test
    void shouldRefuseADecisionThatComesAfterTheRemoval() throws Exception {
        UUID version = rows.version(workspace, board, 1, student, "30 days");
        long practice = practice();
        var held = hold(() -> teamProjects.remove(workspace, team));

        var deciding = CompletableFuture.runAsync(() -> decide(version, practice), Thread::startVirtualThread);
        held.commitAfter(deciding, () -> assertThat(deciding).isNotDone());

        assertRefused(deciding);
        assertThat(decisions()).isZero();
    }

    @Test
    void shouldWithdrawWhatTheExpiryLeftWhenTheRemovalWaitsForIt() throws Exception {
        rows.version(workspace, board, 1, student, "-1 minute");
        rows.version(workspace, board, 2, student, "30 days");
        var held = hold(() -> {
            versions.expireDue(EVERY_VERSION);
            assertThat(rows.versionStates(workspace, board)).containsExactly("EXPIRED", "AVAILABLE");
        });

        removeBeside(held);

        assertThat(rows.versionStates(workspace, board)).containsExactly("EXPIRED", "WITHDRAWN");
    }

    @Test
    void shouldLetTheExpiryPassARunningRemoval() throws Exception {
        rows.version(workspace, board, 1, student, "-1 minute");
        var held = hold(() -> teamProjects.remove(workspace, team));

        var expiring =
                CompletableFuture.supplyAsync(() -> versions.expireDue(EVERY_VERSION), Thread::startVirtualThread);

        expiring.get(20, TimeUnit.SECONDS);
        assertThat(rows.versionStates(workspace, board)).containsExactly("AVAILABLE");
        held.commitAfter(CompletableFuture.completedFuture(null));
        assertThat(rows.versionStates(workspace, board)).containsExactly("WITHDRAWN");
    }

    @Test
    void shouldBeginAJoinAfterTheTeamIsFree() throws Exception {
        long classmate = classmate();
        var held = hold(() -> jdbc.queryForList("SELECT id FROM project_team WHERE id = ? FOR UPDATE", team));
        var joining = CompletableFuture.runAsync(
                () -> teamProjects.addMember(workspace, team, classmate), Thread::startVirtualThread);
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
    void shouldRefuseAnAddThatWaitedAtTheWorkspaceForThePersonsLeave() throws Exception {
        long classmate = classmate();
        var held = hold(() -> memberships.leave(workspace, classmate));

        var joining = CompletableFuture.runAsync(
                () -> teamProjects.addMember(workspace, team, classmate), Thread::startVirtualThread);
        held.commitAfter(
                joining,
                () -> assertThat(held.blockedStatements())
                        .anySatisfy(statement -> assertThat(statement)
                                .containsIgnoringCase("from workspace")
                                .containsIgnoringCase("for share")));

        assertThatThrownBy(() -> joining.get(20, TimeUnit.SECONDS)).cause().isInstanceOf(EntityNotFoundException.class);
        assertThat(rows.members(team)).containsExactly(student);
    }

    @Test
    void shouldEndAMembershipThatCameBeforeThePersonsLeave() throws Exception {
        long classmate = classmate();
        var held = hold(() -> teamProjects.addMember(workspace, team, classmate));

        var leaving =
                CompletableFuture.runAsync(() -> memberships.leave(workspace, classmate), Thread::startVirtualThread);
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
            removals.holdForErasure(List.of(identity));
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
                () -> transactions.executeWithoutResult(status -> removals.holdForErasure(List.of(identity))),
                Thread::startVirtualThread);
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
        var removing = CompletableFuture.runAsync(
                () -> teamProjects.removeMember(workspace, team, student), Thread::startVirtualThread);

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

        var removing = CompletableFuture.runAsync(
                () -> teamProjects.removeMember(workspace, team, student), Thread::startVirtualThread);
        held.commitAfter(removing, () -> assertThat(removing).isNotDone());
        removing.get(20, TimeUnit.SECONDS);

        assertThat(rows.members(team)).isEmpty();
    }

    @Test
    void shouldRemoveAMemberAfterASubmissionThatCameBefore() throws Exception {
        var held = hold(() -> rows.version(workspace, board, 1, student, "30 days"));

        var removing = CompletableFuture.runAsync(
                () -> teamProjects.removeMember(workspace, team, student), Thread::startVirtualThread);
        held.commitAfter(removing, () -> assertThat(removing).isNotDone());
        removing.get(20, TimeUnit.SECONDS);

        assertThat(rows.members(team)).isEmpty();
        assertThat(rows.versionStates(workspace, board)).hasSize(1);
    }

    @Test
    void shouldRefuseASubmissionThatComesAfterTheMembersRemoval() throws Exception {
        var held = hold(() -> teamProjects.removeMember(workspace, team, student));

        var submitting = CompletableFuture.runAsync(
                () -> rows.version(workspace, board, 1, student, "30 days"), Thread::startVirtualThread);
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
        return Stream.concat(
                endsOfTeamRemovals(),
                Stream.of(Named.of("the setting turned off", test -> test.rows.teamMentoring(test.workspace, false))));
    }

    @ParameterizedTest
    @MethodSource("endsOfTeamRemovals")
    void shouldTakeNobodyOutAfterWhatItWaitedForEndedTheWorkspace(Consumer<TeamProjectLockIntegrationTest> end)
            throws Exception {
        var held = hold(() -> end.accept(this));

        assertRefusedAfter(held, () -> teamProjects.removeMember(workspace, team, student));

        assertThatThrownBy(() -> teamProjects.remove(workspace, team)).isInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(() -> teamProjects.revokeJoinLink(workspace, team))
                .isInstanceOf(EntityNotFoundException.class);
    }

    static Stream<Named<Consumer<TeamProjectLockIntegrationTest>>> endsOfTeamRemovals() {
        return Stream.of(
                Named.of("a purge", test -> test.lifecycle.purgeWorkspace(test.course.getWorkspaceSlug())),
                Named.of("a suspension", test -> test.lifecycle.suspendWorkspace(test.course.getWorkspaceSlug())));
    }

    @Test
    void shouldTakeAMemberOutAfterTheSettingWasTurnedOff() throws Exception {
        var held = hold(() -> rows.teamMentoring(workspace, false));

        var removing = CompletableFuture.runAsync(
                () -> teamProjects.removeMember(workspace, team, student), Thread::startVirtualThread);
        held.commitAfter(removing, () -> assertThat(removing).isNotDone());
        removing.get(20, TimeUnit.SECONDS);

        assertThat(rows.members(team)).isEmpty();
    }

    @Test
    void shouldPurgeAWorkspaceAfterAChangeThatRanBeside() throws Exception {
        rows.version(workspace, board, 1, student, "30 days");
        var held = hold(() -> teamProjects.create(workspace, "Mugs", UUID.randomUUID()));

        var purging = CompletableFuture.runAsync(
                () -> lifecycle.purgeWorkspace(course.getWorkspaceSlug()), Thread::startVirtualThread);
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

        assertRefusedAfter(held, () -> teamProjects.join(course.getWorkspaceSlug(), classmate, token));

        assertThat(rows.members(team)).containsExactly(student);
    }

    @Test
    void shouldRevokeALinkAfterAJoinThatHeldIt() throws Exception {
        long classmate = classmate();
        String token = link();
        var held = hold(() -> teamProjects.join(course.getWorkspaceSlug(), classmate, token));

        var revoking = CompletableFuture.runAsync(
                () -> teamProjects.revokeJoinLink(workspace, team), Thread::startVirtualThread);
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

        assertRefusedAfter(held, () -> teamProjects.join(course.getWorkspaceSlug(), classmate, token));

        assertThat(rows.members(team)).containsExactly(student);
    }

    @Test
    void shouldRemoveATeamAfterAJoinByLinkThatRanBeside() throws Exception {
        long classmate = classmate();
        String token = link();
        var held = hold(() -> teamProjects.join(course.getWorkspaceSlug(), classmate, token));

        removeBeside(held);
    }

    /** J4 beside the leave: a person's own leave blocks nothing, so the join that waited makes them a member again. */
    @Test
    void shouldMakeAPersonAMemberAgainWhenTheirJoinByLinkWaitedForTheirLeave() throws Exception {
        long classmate = classmate();
        String token = link();
        var held = hold(() -> memberships.leave(workspace, classmate));

        var joining = CompletableFuture.supplyAsync(
                () -> teamProjects.join(course.getWorkspaceSlug(), classmate, token), Thread::startVirtualThread);
        held.commitAfter(joining, () -> assertThat(joining).isNotDone());

        assertThat(joining.get(20, TimeUnit.SECONDS).disclosures())
                .startsWith(TeamProjectDisclosure.JOINING_MAKES_YOU_A_WORKSPACE_MEMBER);
        assertThat(currentMember(classmate)).isTrue();
        assertThat(rows.members(team)).containsExactlyInAnyOrder(student, classmate);
    }

    /** J7: a join by a person who is not a member yet, after the change it waited for, writes nothing at all. */
    @ParameterizedTest
    @MethodSource("endsOfAJoin")
    void shouldWriteNothingForANonMembersJoinThatWaitedForTheEndOfItsLink(Consumer<TeamProjectLockIntegrationTest> end)
            throws Exception {
        String token = link();
        stranger = newAccount("Stranger");
        strangerIdentity = identity(stranger);
        var held = hold(() -> end.accept(this));

        assertRefusedAfter(held, () -> teamProjects.join(course.getWorkspaceSlug(), stranger, token));

        assertThat(membershipRows(stranger)).isZero();
        assertThat(roleAuditRows(stranger)).isZero();
        assertThat(rows.members(team)).doesNotContain(stranger);
    }

    static Stream<Named<Consumer<TeamProjectLockIntegrationTest>>> endsOfAJoin() {
        return Stream.of(
                Named.of("a revoke", test -> test.teamProjects.revokeJoinLink(test.workspace, test.team)),
                Named.of("the team's removal", test -> test.teamProjects.remove(test.workspace, test.team)),
                Named.of("the setting turned off", test -> test.rows.teamMentoring(test.workspace, false)),
                Named.of("a purge", test -> test.lifecycle.purgeWorkspace(test.course.getWorkspaceSlug())),
                Named.of("the person's erasure", test -> {
                    test.removals.holdForErasure(List.of(Objects.requireNonNull(test.strangerIdentity)));
                    test.jdbc.update(
                            "UPDATE account SET status = 'DELETING', deleted_at = now() WHERE id = ?", test.stranger);
                }));
    }

    /** J7, the other order: the join by a non-member commits first, and the revoke after it ends only the link. */
    @Test
    void shouldRevokeALinkAfterANonMembersJoinThatHeldIt() throws Exception {
        String token = link();
        long newcomer = newAccount("Newcomer");
        var held = hold(() -> teamProjects.join(course.getWorkspaceSlug(), newcomer, token));

        var revoking = CompletableFuture.runAsync(
                () -> teamProjects.revokeJoinLink(workspace, team), Thread::startVirtualThread);
        held.commitAfter(revoking, () -> assertThat(revoking).isNotDone());
        revoking.get(20, TimeUnit.SECONDS);

        assertThat(currentMember(newcomer)).isTrue();
        assertThat(rows.members(team)).containsExactlyInAnyOrder(student, newcomer);
    }

    /** J8: a provider roster sync and a join both take the workspace row first, so one waits for the other. */
    @Test
    void shouldJoinAfterAProviderRosterSyncThatRanBeside() throws Exception {
        long classmate = classmate();
        String token = link();
        var held = hold(() -> ProviderSyncs.sync(transactions, providerSyncLocks, memberships, course, Map.of()));

        var joining = CompletableFuture.supplyAsync(
                () -> teamProjects.join(course.getWorkspaceSlug(), classmate, token), Thread::startVirtualThread);
        held.commitAfter(joining, () -> assertThat(joining).isNotDone());

        assertThat(joining.get(20, TimeUnit.SECONDS).teamId()).isEqualTo(team);
        assertThat(currentMember(classmate)).isTrue();
        assertThat(rows.members(team)).containsExactly(classmate);
    }

    /** J8, the other order: the sync waits for the join and then departs the person it does not list. */
    @Test
    void shouldSyncTheRosterAfterAJoinThatRanBeside() throws Exception {
        String token = link();
        long newcomer = newAccount("Newcomer");
        var held = hold(() -> teamProjects.join(course.getWorkspaceSlug(), newcomer, token));

        var syncing = CompletableFuture.runAsync(
                () -> ProviderSyncs.sync(transactions, providerSyncLocks, memberships, course, Map.of()),
                Thread::startVirtualThread);
        held.commitAfter(syncing, () -> assertThat(syncing).isNotDone());
        syncing.get(20, TimeUnit.SECONDS);

        assertThat(currentMember(newcomer)).isFalse();
        assertThat(rows.members(team)).doesNotContain(newcomer);
    }

    /** B6: the join that waited for an admin's removal from the workspace finds the block and writes nothing. */
    @Test
    void shouldRefuseAJoinByLinkThatWaitedForAnAdminsRemovalFromTheWorkspace() throws Exception {
        long classmate = classmate();
        String token = link();
        var held = hold(() -> removeAsAdmin(classmate));

        assertRefusedAfter(held, () -> teamProjects.join(course.getWorkspaceSlug(), classmate, token));

        assertThat(currentMember(classmate)).isFalse();
        assertThat(rows.members(team)).containsExactly(student);
        assertThat(blocks(classmate)).isOne();
    }

    /** B6, the other order: the removal waits for the join and then ends the team membership the join made. */
    @Test
    void shouldRemoveAPersonFromTheWorkspaceAfterAJoinByLinkThatRanBeside() throws Exception {
        long classmate = classmate();
        String token = link();
        var held = hold(() -> teamProjects.join(course.getWorkspaceSlug(), classmate, token));

        var removing = CompletableFuture.runAsync(() -> removeAsAdmin(classmate), Thread::startVirtualThread);
        held.commitAfter(removing, () -> assertThat(removing).isNotDone());
        removing.get(20, TimeUnit.SECONDS);

        assertThat(currentMember(classmate)).isFalse();
        assertThat(rows.members(team)).containsExactly(student);
        assertThat(blocks(classmate)).isOne();
    }

    /** B6 for a team: the join that waited for an admin's removal from the team finds the block. */
    @Test
    void shouldRefuseAJoinByLinkThatWaitedForAnAdminsRemovalFromTheTeam() throws Exception {
        long classmate = classmate();
        String token = link();
        teamProjects.addMember(workspace, team, classmate);
        var held = hold(() -> teamProjects.removeMember(workspace, team, classmate));

        assertRefusedAfter(held, () -> teamProjects.join(course.getWorkspaceSlug(), classmate, token));

        assertThat(currentMember(classmate)).isTrue();
        assertThat(rows.members(team)).containsExactly(student);
        assertThat(blocks(classmate)).isOne();
    }

    /** B6 for a team, the other order: the removal waits for the join and then takes the person out again. */
    @Test
    void shouldRemoveAPersonFromTheTeamAfterAJoinByLinkThatRanBeside() throws Exception {
        long classmate = classmate();
        String token = link();
        var held = hold(() -> teamProjects.join(course.getWorkspaceSlug(), classmate, token));

        var removing = CompletableFuture.runAsync(
                () -> teamProjects.removeMember(workspace, team, classmate), Thread::startVirtualThread);
        held.commitAfter(removing, () -> assertThat(removing).isNotDone());
        removing.get(20, TimeUnit.SECONDS);

        assertThat(rows.members(team)).containsExactly(student);
        assertThat(blocks(classmate)).isOne();
    }

    @Test
    void shouldRefuseAJoinByLinkThatWaitedForThePersonsErasure() throws Exception {
        long classmate = classmate();
        String token = link();
        PersonIdentity identity = identity(classmate);
        var held = hold(() -> {
            removals.holdForErasure(List.of(identity));
            jdbc.update("UPDATE account SET status = 'DELETING', deleted_at = now() WHERE id = ?", classmate);
        });

        assertRefusedAfter(held, () -> teamProjects.join(course.getWorkspaceSlug(), classmate, token));

        assertThat(rows.members(team)).containsExactly(student);
    }

    @Test
    void shouldMakeOneMembershipOfAJoinByLinkBesideAStaffAdd() throws Exception {
        long classmate = classmate();
        String token = link();
        var held = hold(() -> teamProjects.addMember(workspace, team, classmate));

        var joining = CompletableFuture.supplyAsync(
                () -> teamProjects.join(course.getWorkspaceSlug(), classmate, token), Thread::startVirtualThread);
        held.commitAfter(joining, () -> assertThat(joining).isNotDone());

        assertThat(joining.get(20, TimeUnit.SECONDS).joinedAt()).isEqualTo(rows.joinedAt(team, classmate));
        assertThat(rows.members(team)).containsExactlyInAnyOrder(student, classmate);
    }

    @Test
    void shouldLetAMemberLeaveAfterASubmissionThatCameBefore() throws Exception {
        var held = hold(() -> rows.version(workspace, board, 1, student, "30 days"));

        var leaving = CompletableFuture.runAsync(
                () -> teamProjects.leave(workspace, team, student), Thread::startVirtualThread);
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
        return teamProjects.createJoinLink(workspace, team).link().token();
    }

    private HeldTransaction hold(Runnable work) throws InterruptedException {
        return HeldTransaction.holdIn(transactions, jdbc, work);
    }

    private long classmate() {
        long classmate = newAccount("Classmate");
        memberships.createMembership(course, classmate, WorkspaceRole.MEMBER);
        return classmate;
    }

    /** An active account that is no member of the course. */
    private long newAccount(String name) {
        return Objects.requireNonNull(accounts.save(AccountFixtures.withStatus(name, Account.Status.ACTIVE))
                .getId());
    }

    /** An admin's removal of the person from the course, as the admin route runs it. */
    private void removeAsAdmin(long account) {
        WorkspaceContextHolder.setContext(WorkspaceContext.fromWorkspace(course, Set.of(WorkspaceRole.ADMIN), null));
        try {
            memberships.removeMembership(workspace, account);
        } finally {
            WorkspaceContextHolder.clearContext();
        }
    }

    private boolean currentMember(long account) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS (SELECT FROM membership WHERE workspace_id = ? AND account_id = ? AND left_at IS NULL)",
                Boolean.class,
                workspace,
                account));
    }

    private long membershipRows(long account) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM membership WHERE workspace_id = ? AND account_id = ?",
                Long.class,
                workspace,
                account));
    }

    private long roleAuditRows(long account) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM config_audit_event WHERE entity_type = 'WORKSPACE_ROLE'"
                        + " AND workspace_id = ? AND entity_id = ?",
                Long.class,
                workspace,
                String.valueOf(account)));
    }

    private long blocks(long account) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM team_join_block WHERE workspace_id = ? AND account_id = ?",
                Long.class,
                workspace,
                account));
    }

    private PersonIdentity identity(long account) {
        var provider = IdentityProviderFixtures.provider(providers, IdentityProviderType.GITHUB, "https://github.com");
        var identity = new Identity();
        identity.setAccount(accounts.findById(account).orElseThrow());
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey("U" + account);
        identity.setProviderTeamId("");
        identities.save(identity);
        return PersonIdentity.of(identity.getProviderId(), identity.getProviderUserKey(), identity.getProviderTeamId());
    }

    /** Runs the change beside {@code held}; it waits, and then finds nothing that it may change. */
    private void assertRefusedAfter(HeldTransaction held, Runnable change) throws Exception {
        var changing = CompletableFuture.runAsync(change, Thread::startVirtualThread);
        held.commitAfter(changing, () -> assertThat(changing).isNotDone());
        assertThatThrownBy(() -> changing.get(20, TimeUnit.SECONDS)).hasCauseInstanceOf(EntityNotFoundException.class);
    }

    /** Removes the team while {@code held} holds its rows; the removal ends once that transaction commits. */
    private void removeBeside(HeldTransaction held) throws Exception {
        var removing =
                CompletableFuture.runAsync(() -> teamProjects.remove(workspace, team), Thread::startVirtualThread);
        held.commitAfter(removing);
        removing.get(20, TimeUnit.SECONDS);
        assertThat(rows.removed(team)).isTrue();
    }

    private static void assertRefused(CompletableFuture<?> write) {
        assertThatThrownBy(() -> write.get(20, TimeUnit.SECONDS))
                .hasCauseInstanceOf(DataIntegrityViolationException.class);
    }

    /** The practice that a decision names. */
    private long practice() {
        return Objects.requireNonNull(practices
                .create(new PracticeVersionService.NewPractice(
                        workspace,
                        "decided",
                        new ItemKind("scm.pull_request"),
                        DefinitionTestFixtures.definition(),
                        null,
                        0,
                        student))
                .getId());
    }

    private void decide(UUID version, long practice) {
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
