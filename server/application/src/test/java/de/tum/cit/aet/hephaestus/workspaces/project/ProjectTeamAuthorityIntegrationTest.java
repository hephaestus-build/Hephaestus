package de.tum.cit.aet.hephaestus.workspaces.project;

import static de.tum.cit.aet.hephaestus.accounts.auth.oauth.VerifiedAccountClaimFixture.verifiedClaim;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.PeopleRegistryService;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.TestErasure;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.ProjectTeams;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Who receives a project team's work, and every way a membership ends or moves. The rows are written with SQL, because
 * nothing writes them yet.
 */
class ProjectTeamAuthorityIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ProjectTeams teams;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private PeopleRegistryService people;

    private Workspace course;
    private Workspace otherCourse;
    private long student;
    private long classmate;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        course = workspace("course");
        otherCourse = workspace("other-course");
        student = account(Account.Status.ACTIVE);
        classmate = account(Account.Status.ACTIVE);
        join(course, student, WorkspaceRole.MEMBER);
        join(course, classmate, WorkspaceRole.MEMBER);
    }

    @Test
    void shouldGrantATeamOnlyToItsOwnCurrentMembers() {
        long owner = account(Account.Status.ACTIVE);
        long admin = account(Account.Status.ACTIVE);
        join(course, owner, WorkspaceRole.OWNER);
        join(course, admin, WorkspaceRole.ADMIN);
        join(otherCourse, student, WorkspaceRole.MEMBER);
        UUID team = team(course, student);
        UUID neighbours = team(course, classmate);
        UUID elsewhere = team(otherCourse, student);

        assertThat(isMember(course, team, student)).isTrue();
        assertThat(isMember(otherCourse, elsewhere, student)).isTrue();

        assertThat(isMember(course, team, classmate)).isFalse();
        assertThat(isMember(course, neighbours, student)).isFalse();
        assertThat(isMember(course, team, owner)).as("a workspace owner").isFalse();
        assertThat(isMember(course, team, admin)).as("a workspace admin").isFalse();
        assertThat(isMember(course, UUID.randomUUID(), student)).isFalse();
        assertThat(isMember(course, elsewhere, student))
                .as("a team of another workspace")
                .isFalse();
        assertThat(isMember(otherCourse, team, student)).isFalse();
        assertThat(isMember(otherCourse, team, classmate)).isFalse();
    }

    @Test
    void shouldGrantNothingForARemovedTeamOrToAPersonRemovedFromIt() {
        UUID removed = team(course, student);
        UUID left = team(course, student);

        jdbc.update(
                "UPDATE project_team SET removed_at = now() WHERE id = ? AND workspace_id = ?", removed, id(course));
        jdbc.update(
                "DELETE FROM project_team_member WHERE team_id = ? AND workspace_id = ? AND account_id = ?",
                left,
                id(course),
                student);

        assertThat(isMember(course, removed, student)).isFalse();
        assertThat(isMember(course, left, student)).isFalse();
    }

    @Test
    void shouldCountOnlyANotRemovedTeamOfTheWorkspaceAsStanding() {
        UUID standing = team(course);
        UUID removed = team(course);
        jdbc.update(
                "UPDATE project_team SET removed_at = now() WHERE id = ? AND workspace_id = ?", removed, id(course));

        assertThat(teams.isStandingTeam(id(course), standing)).isTrue();
        assertThat(teams.isStandingTeam(id(course), removed))
                .as("a removed team")
                .isFalse();
        assertThat(teams.isStandingTeam(id(otherCourse), standing))
                .as("a team of another workspace")
                .isFalse();
        assertThat(teams.isStandingTeam(id(course), UUID.randomUUID()))
                .as("an unknown team")
                .isFalse();
    }

    /** The batch read returns exactly the teams for which the single read confirms membership. */
    @Test
    void shouldNameInOneReadEachTeamThatTheSingleReadsAccept() {
        join(otherCourse, student, WorkspaceRole.MEMBER);
        UUID team = team(course, student);
        UUID removed = team(course, student);
        UUID left = team(course, student);
        UUID neighbours = team(course, classmate);
        UUID elsewhere = team(otherCourse, student);
        jdbc.update(
                "UPDATE project_team SET removed_at = now() WHERE id = ? AND workspace_id = ?", removed, id(course));
        jdbc.update(
                "DELETE FROM project_team_member WHERE team_id = ? AND workspace_id = ? AND account_id = ?",
                left,
                id(course),
                student);
        var candidates = List.of(team, removed, left, neighbours, elsewhere);

        assertThat(teams.currentTeams(id(course), student))
                .containsExactlyInAnyOrderElementsOf(candidates.stream()
                        .filter(candidate -> teams.isCurrentMember(id(course), candidate, student))
                        .toList())
                .containsExactly(team);
        assertThat(teams.currentTeams(id(otherCourse), student))
                .as("another workspace")
                .containsExactly(elsewhere);
        assertThat(teams.currentTeams(id(course), account(Account.Status.ACTIVE)))
                .as("an account outside the workspace")
                .isEmpty();
    }

    @Test
    void shouldGrantAMemberAgainAfterARejoinAndNoTeamElsewhere() {
        join(otherCourse, student, WorkspaceRole.MEMBER);
        UUID team = team(course);
        UUID elsewhere = team(otherCourse, student);

        add(course, team, student, Instant.parse("2026-10-01T08:00:00Z"));
        assertThat(isMember(course, team, student)).isTrue();
        assertThat(isMember(course, team, classmate)).isFalse();

        // A leave deletes the row, so a rejoin is a new membership.
        jdbc.update(
                "DELETE FROM project_team_member WHERE team_id = ? AND workspace_id = ? AND account_id = ?",
                team,
                id(course),
                student);
        assertThat(isMember(course, team, student)).as("a removed member").isFalse();
        add(course, team, student, Instant.parse("2026-10-20T08:00:00Z"));
        assertThat(isMember(course, team, student)).as("a rejoin").isTrue();

        assertThat(isMember(course, elsewhere, student))
                .as("a team of another workspace")
                .isFalse();
        assertThat(isMember(otherCourse, elsewhere, student)).isTrue();

        jdbc.update("UPDATE project_team SET removed_at = now() WHERE id = ? AND workspace_id = ?", team, id(course));
        assertThat(isMember(course, team, student)).as("a removed team").isFalse();
    }

    @Test
    void shouldEndTeamMembershipsWithTheWorkspaceMembershipAndNotRestoreThem() {
        join(otherCourse, student, WorkspaceRole.MEMBER);
        UUID team = team(course, student, classmate);
        UUID elsewhere = team(otherCourse, student);

        memberships.leave(id(course), student);

        assertThat(isMember(course, team, student)).isFalse();
        assertThat(rows(course, student)).isZero();
        assertThat(isMember(course, team, classmate)).isTrue();
        assertThat(isMember(otherCourse, elsewhere, student)).isTrue();

        memberships.createMembership(course, student, WorkspaceRole.MEMBER);

        assertThat(isMember(course, team, student)).as("a return is a new act").isFalse();
        assertThat(rows(course, student)).isZero();
    }

    @Test
    void shouldEndTeamMembershipsWhenAnyOtherWriterEndsTheWorkspaceMembership() {
        UUID team = team(course, student);

        // As a provider sync departs a member.
        jdbc.update(
                "UPDATE membership SET left_at = now(), role_source = 'PROVIDER' WHERE workspace_id = ? AND account_id"
                        + " = ?",
                id(course),
                student);

        assertThat(isMember(course, team, student)).isFalse();
        assertThat(rows(course, student)).isZero();
    }

    @Test
    void shouldDeleteAnErasedAccountsTeamMembershipsAndNoOthers() {
        UUID team = team(course, student, classmate);
        // Only these two stores, so the end of the workspace membership does not hide the first one.
        var erasure = TestErasure.of(beans)
                .only("project_team_member", "account")
                .firstLook(Duration.ZERO)
                .build();

        ErasureFixtures.eraseAccount(erasure, student);

        assertThat(rows(course, student)).isZero();
        assertThat(isMember(course, team, classmate)).isTrue();
    }

    @Test
    void shouldDeleteThePurgedWorkspacesTeamsAndNoOthers() {
        join(otherCourse, student, WorkspaceRole.MEMBER);
        team(course, student, classmate);
        UUID elsewhere = team(otherCourse, student);

        lifecycle.purgeWorkspace(course.getWorkspaceSlug());

        assertThat(count("SELECT count(*) FROM project_team WHERE workspace_id = ?", id(course)))
                .isZero();
        assertThat(count("SELECT count(*) FROM project_team_member WHERE workspace_id = ?", id(course)))
                .isZero();
        assertThat(isMember(otherCourse, elsewhere, student)).isTrue();
    }

    @Test
    void shouldDeleteTheTeamsOfAnErasedAccountsPersonalSpaceWithTheSpace() {
        String slug = Unique.personalSlug();
        Long space = jdbc.queryForObject(
                "INSERT INTO workspace (slug, display_name, account_login, account_type, status, kind,"
                        + " personal_account_id) VALUES (?, 'Personal space',"
                        + " ?, 'USER', 'ACTIVE', 'PERSONAL', ?) RETURNING id",
                Long.class,
                slug,
                slug,
                student);
        Workspace personal = workspaces.findById(Objects.requireNonNull(space)).orElseThrow();
        join(personal, student, WorkspaceRole.MEMBER);
        team(personal, student);
        UUID shared = team(course, student, classmate);

        ErasureFixtures.eraseAccount(personData, student);

        assertThat(count("SELECT count(*) FROM workspace WHERE id = ?", space)).isZero();
        assertThat(count("SELECT count(*) FROM project_team WHERE workspace_id = ?", space))
                .isZero();
        assertThat(isMember(course, shared, classmate)).isTrue();
    }

    @Test
    void shouldGiveAClaimingAccountTheTeamsOfAMembershipThatTheClaimMakesCurrentAgain() {
        long unclaimed = account(Account.Status.UNCLAIMED);
        var identity = identity(unclaimed);
        join(course, unclaimed, WorkspaceRole.MEMBER);
        UUID absorbed = team(course, unclaimed);
        UUID own = team(course, student);
        memberships.leave(id(course), student);

        people.absorbUnclaimed(verifiedClaim(student, unclaimed, identity));

        assertThat(isMember(course, absorbed, student)).isTrue();
        assertThat(isMember(course, own, student))
                .as("ended with the membership")
                .isFalse();
    }

    @Test
    void shouldKeepAClaimingAccountsTeamsWhenTheAbsorbedMembershipHadEnded() {
        long unclaimed = account(Account.Status.UNCLAIMED);
        var identity = identity(unclaimed);
        join(course, unclaimed, WorkspaceRole.MEMBER);
        UUID absorbed = team(course, unclaimed);
        UUID own = team(course, student);
        memberships.leave(id(course), unclaimed);

        people.absorbUnclaimed(verifiedClaim(student, unclaimed, identity));

        assertThat(isMember(course, own, student)).isTrue();
        assertThat(isMember(course, absorbed, student)).isFalse();
    }

    @Test
    void shouldMoveAnAbsorbedAccountsTeamsToTheAccountThatClaimsIt() {
        long unclaimed = account(Account.Status.UNCLAIMED);
        var identity = identity(unclaimed);
        join(course, unclaimed, WorkspaceRole.MEMBER);
        join(otherCourse, unclaimed, WorkspaceRole.MEMBER);
        UUID shared = team(course, student, unclaimed);
        UUID onlyAbsorbed = team(course, unclaimed);
        UUID elsewhere = team(otherCourse, unclaimed);

        people.absorbUnclaimed(verifiedClaim(student, unclaimed, identity));

        assertThat(isMember(course, shared, student)).isTrue();
        assertThat(isMember(course, onlyAbsorbed, student)).isTrue();
        assertThat(isMember(otherCourse, elsewhere, student)).isTrue();
        assertThat(count(
                        "SELECT count(*) FROM project_team_member WHERE team_id = ? AND workspace_id = " + id(course),
                        shared))
                .isOne();
        assertThat(rows(course, unclaimed)).isZero();
        assertThat(rows(otherCourse, unclaimed)).isZero();
    }

    @Test
    void shouldStartAMovedTeamMembershipAtTheClaim() {
        long unclaimed = account(Account.Status.UNCLAIMED);
        var identity = identity(unclaimed);
        join(course, unclaimed, WorkspaceRole.MEMBER);
        UUID shared = team(course, student, unclaimed);
        UUID moved = team(course, unclaimed);
        Instant ownJoin = joinedAt(shared, student);
        Instant beforeClaim = Objects.requireNonNull(jdbc.queryForObject("SELECT clock_timestamp()", Timestamp.class))
                .toInstant();

        people.absorbUnclaimed(verifiedClaim(student, unclaimed, identity));

        assertThat(joinedAt(moved, student)).isAfter(beforeClaim);
        assertThat(joinedAt(shared, student)).isEqualTo(ownJoin);
    }

    @Test
    void shouldRefuseARowWithoutACurrentMembershipOrAcrossWorkspaces() {
        long outsider = account(Account.Status.ACTIVE);
        join(otherCourse, outsider, WorkspaceRole.MEMBER);
        UUID team = team(course);
        UUID elsewhere = team(otherCourse);

        assertThatThrownBy(() -> add(course, team, outsider)).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> add(course, elsewhere, student)).isInstanceOf(DataIntegrityViolationException.class);

        add(course, team, student);
        memberships.leave(id(course), student);
        assertThatThrownBy(() -> add(course, team, student)).isInstanceOf(DataIntegrityViolationException.class);

        add(course, team, classmate);
        assertThatThrownBy(() -> jdbc.update(
                        "UPDATE project_team_member SET account_id = ? WHERE workspace_id = ? AND team_id = ?",
                        student,
                        id(course),
                        team))
                .as("a row moved onto an ended membership")
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void shouldRefuseARowForAMembershipThatEndsWhileTheRowIsInserted() throws Exception {
        UUID team = team(course);
        var leaving = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.update(
                        "UPDATE membership SET left_at = now() WHERE workspace_id = ? AND account_id = ?",
                        id(course),
                        student));

        var insert = CompletableFuture.runAsync(() -> add(course, team, student), Thread::startVirtualThread);
        leaving.commitAfter(insert);

        assertThatThrownBy(insert::join)
                .isInstanceOf(CompletionException.class)
                .hasCauseInstanceOf(DataIntegrityViolationException.class);
        assertThat(rows(course, student)).isZero();
    }

    @Test
    void shouldDeleteARowThatIsInsertedWhileItsMembershipEnds() throws Exception {
        UUID team = team(course);
        var joining = HeldTransaction.holdIn(transactions, jdbc, () -> add(course, team, student));

        var leave = CompletableFuture.runAsync(
                () -> jdbc.update(
                        "UPDATE membership SET left_at = now() WHERE workspace_id = ? AND account_id = ?",
                        id(course),
                        student),
                Thread::startVirtualThread);
        joining.commitAfter(leave);
        leave.join();

        assertThat(rows(course, student)).isZero();
    }

    private Workspace workspace(String name) {
        return workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                name + "-" + UUID.randomUUID().toString().substring(0, 8)));
    }

    private long account(Account.Status status) {
        return Objects.requireNonNull(
                accounts.save(AccountFixtures.withStatus("Student", status)).getId());
    }

    private PersonIdentity identity(long accountId) {
        var provider = IdentityProviderFixtures.provider(providers, IdentityProviderType.GITHUB, "https://github.com");
        var identity = new Identity();
        identity.setAccount(accounts.findById(accountId).orElseThrow());
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey("U" + UUID.randomUUID().toString().substring(0, 8));
        identity.setProviderTeamId("");
        identities.save(identity);
        return PersonIdentity.of(identity.getProviderId(), identity.getProviderUserKey(), identity.getProviderTeamId());
    }

    private void join(Workspace workspace, long account, WorkspaceRole role) {
        memberships.createMembership(workspace, account, role);
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }

    private Instant joinedAt(UUID team, long account) {
        return Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT joined_at FROM project_team_member WHERE team_id = ? AND account_id = ?",
                        Timestamp.class,
                        team,
                        account))
                .toInstant();
    }

    private UUID team(Workspace workspace, long... accountIds) {
        UUID team = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cup return', now())",
                team,
                id(workspace));
        for (long account : accountIds) add(workspace, team, account);
        return team;
    }

    private void add(Workspace workspace, UUID team, long account) {
        add(workspace, team, account, Instant.now());
    }

    private void add(Workspace workspace, UUID team, long account, Instant joinedAt) {
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (?, ?, ?, ?, ?)",
                UUID.randomUUID(),
                id(workspace),
                team,
                account,
                Timestamp.from(joinedAt));
    }

    private boolean isMember(Workspace workspace, UUID team, long account) {
        return teams.isCurrentMember(id(workspace), team, account);
    }

    private long rows(Workspace workspace, long account) {
        return count(
                "SELECT count(*) FROM project_team_member WHERE workspace_id = " + id(workspace)
                        + " AND account_id = ?",
                account);
    }

    private long count(String sql, Object argument) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, argument));
    }
}
