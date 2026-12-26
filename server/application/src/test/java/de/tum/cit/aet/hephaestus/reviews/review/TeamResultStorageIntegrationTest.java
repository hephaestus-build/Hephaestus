package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamResults;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.work.contract.SubmittedTeamItems;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Which links between a team observation and its project team the database admits, and how a link goes (TEAM-STORAGE
 * rows R1 to R13). The writer asks Work about the version before it stores a link.
 */
class TeamResultStorageIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private TeamResults writer;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private TeamStorageData teams;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    private ReviewIntegrationData.Scenario scenario;
    private Workspace course;
    private long student;
    private UUID team;
    private long teamItem;
    private UUID version;
    private long item;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        course = scenario.workspace();
        student = account();
        team = team(student);
        teamItem = teamItem(team, "team.board");
        version = version(teamItem, student);
        item = item("team.board", teamItem);
    }

    @Test
    void shouldLinkATeamReviewsResultOnAVersionOfTheTeamsItem() {
        UUID result = teamResult("TEAM", team, "SUBMITTED_VERSION", item, version.toString(), null);

        transactions.executeWithoutResult(status -> writer.link(id(course), team, List.of(result)));

        assertThat(links(result)).isOne();
    }

    @Test
    void shouldRefuseAResultWithAPersonOrOutsideTheTeamsItems() {
        UUID withPerson = teamResult("TEAM", team, "SUBMITTED_VERSION", item, version.toString(), student);
        UUID onProviderWork = teamResult(
                "TEAM",
                team,
                "SUBMITTED_VERSION",
                Objects.requireNonNull(scenario.item().getId()),
                version.toString(),
                null);
        long classmate = account();
        UUID otherTeam = team(classmate);
        long theirTeamItem = teamItem(otherTeam, "team.board");
        long theirItem = item("team.board", theirTeamItem);
        UUID theirs = teamResult(
                "TEAM",
                team,
                "SUBMITTED_VERSION",
                theirItem,
                version(theirTeamItem, classmate).toString(),
                null);

        assertRefused(() -> link(withPerson, team));
        assertInvalidVersion(onProviderWork);
        assertInvalidVersion(theirs);
        assertRefused(() -> link(theirs, otherTeam));
    }

    @Test
    void shouldRefuseALinkInAnotherWorkspaceOrASecondLink() {
        UUID result = teamResult("TEAM", team, "SUBMITTED_VERSION", item, version.toString(), null);
        long elsewhere = Objects.requireNonNull(data.scenario().workspace().getId());

        assertRefused(() -> jdbc.update(
                "INSERT INTO team_result(result_id, team_id, workspace_id) VALUES (?, ?, ?)", result, team, elsewhere));
        link(result, team);
        assertRefused(() -> link(result, team));
    }

    @Test
    void shouldKeepWhetherTheResultNamesADeveloper() {
        var teamOnly = teamResult("TEAM", team, "SUBMITTED_VERSION", item, version.toString(), null);
        var personal = teamResult("PERSONAL", null, "ITEM_REVISION", item, version.toString(), student);
        var update = "UPDATE result SET person_account_id = ? WHERE workspace_id = ? AND id = ?";
        assertThatThrownBy(() -> jdbc.update(update, student, id(course), teamOnly))
                .hasStackTraceContaining("a result cannot gain or lose a developer");
        assertThatThrownBy(() -> jdbc.update(update, null, id(course), personal))
                .hasStackTraceContaining("a result cannot gain or lose a developer");
    }

    @Test
    void shouldRefuseEveryChangeOfALink() {
        UUID result = teamResult("TEAM", team, "SUBMITTED_VERSION", item, version.toString(), null);
        link(result, team);

        assertRefused(
                () -> jdbc.update("UPDATE team_result SET team_id = gen_random_uuid() WHERE result_id = ?", result));
        assertRefused(() -> jdbc.update("UPDATE team_result SET team_id = team_id WHERE result_id = ?", result));
    }

    @Test
    void shouldDeleteTheLinkWithItsResult() {
        UUID result = teamResult("TEAM", team, "SUBMITTED_VERSION", item, version.toString(), null);
        link(result, team);

        jdbc.update("DELETE FROM result WHERE id = ? AND workspace_id = ?", result, id(course));

        assertThat(links(result)).isZero();
    }

    @Test
    void shouldRefuseAResultOfAReviewThatIsNotThisTeamsReviewOfASubmittedVersion() {
        UUID standing = team(student);
        UUID personal = teamResult("PERSONAL", null, "ITEM_REVISION", item, version.toString(), null);
        UUID operational = teamResult("OPERATIONAL", null, "ITEM_REVISION", item, version.toString(), null);
        UUID anotherTeams = teamResult("TEAM", standing, "SUBMITTED_VERSION", item, version.toString(), null);
        UUID revision = teamResult("TEAM", team, "ITEM_REVISION", item, version.toString(), null);

        for (UUID refused : new UUID[] {personal, operational, anotherTeams, revision}) {
            assertRefused(() -> link(refused, team));
        }
    }

    @Test
    void shouldRefuseAVersionOfAnotherItemOrAnItemOfAnotherKind() {
        long otherItem = teamItem(team, "team.board");
        item("team.board", otherItem);
        UUID otherVersion = version(otherItem, student);
        UUID notThisItems = teamResult("TEAM", team, "SUBMITTED_VERSION", item, otherVersion.toString(), null);
        UUID unknown = teamResult(
                "TEAM", team, "SUBMITTED_VERSION", item, UUID.randomUUID().toString(), null);
        long repositoryItem = teamItem(team, "team.repository");
        long mismatched = item("team.board", repositoryItem);
        UUID otherKind = teamResult(
                "TEAM",
                team,
                "SUBMITTED_VERSION",
                mismatched,
                version(repositoryItem, student).toString(),
                null);

        for (UUID refused : new UUID[] {notThisItems, unknown, otherKind}) {
            assertInvalidVersion(refused);
        }
    }

    @Test
    void shouldDeleteTheLinksOfAPurgedWorkspace() {
        UUID result = teamResult("TEAM", team, "SUBMITTED_VERSION", item, version.toString(), null);
        link(result, team);

        lifecycle.purgeWorkspace(course.getWorkspaceSlug());

        assertThat(links(result)).isZero();
    }

    @Test
    void shouldRejectTheWholeSetWhenAVersionDoesNotHaveItsExactId() {
        for (String id : new String[] {"bad", "1-1-1-1-1", UUID.randomUUID().toString()}) {
            assertInvalidVersion(teamResult("TEAM", team, "SUBMITTED_VERSION", item, id, null));
        }
    }

    private void assertInvalidVersion(UUID refused) {
        var good = teamResult("TEAM", team, "SUBMITTED_VERSION", item, version.toString(), null);
        assertThatThrownBy(() -> transactions.executeWithoutResult(
                        status -> writer.link(id(course), team, List.of(good, refused))))
                .isInstanceOf(IllegalStateException.class);
        assertThat(links(good)).isZero();
        assertThat(links(refused)).isZero();
    }

    @Test
    void shouldSkipTheQueryForNoVersions(@Autowired SubmittedTeamItems versions, @Autowired SqlStatementCounter sql) {
        var empty = sql.measure(() -> versions.ofTeam(id(course), team, Set.of()));
        assertThat(empty.value()).isEmpty();
        assertThat(empty.statements()).isZero();
    }

    @Test
    void shouldOmitAnotherWorkspacesVersion(@Autowired SubmittedTeamItems versions) {
        var elsewhere = data.scenario().workspace();
        assertThat(versions.ofTeam(id(elsewhere), team, Set.of(version))).isEmpty();

        var result = teamResult("TEAM", team, "SUBMITTED_VERSION", item, version.toString(), null);
        transactions.executeWithoutResult(status -> writer.link(id(elsewhere), team, List.of(result)));
        assertThat(links(result)).isZero();
    }

    @Test
    void shouldOmitAnotherTeamsVersion(@Autowired SubmittedTeamItems versions) {
        assertThat(versions.ofTeam(id(course), team(account()), Set.of(version)))
                .isEmpty();
    }

    @Test
    void shouldLinkAnEndedVersion() {
        var result = teamResult("TEAM", team, "SUBMITTED_VERSION", item, version.toString(), null);
        jdbc.update(
                "UPDATE team_item_version SET state='WITHDRAWN', title=NULL WHERE workspace_id=? AND id=?",
                id(course),
                version);
        transactions.executeWithoutResult(status -> writer.link(id(course), team, List.of(result)));
        assertThat(links(result)).isOne();
    }

    @Test
    void shouldLinkAVersionOfARemovedItem() {
        var result = teamResult("TEAM", team, "SUBMITTED_VERSION", item, version.toString(), null);
        jdbc.update("UPDATE team_item SET removed_at=now() WHERE workspace_id=? AND id=?", id(course), teamItem);
        jdbc.update("UPDATE item SET removed_at=now() WHERE workspace_id=? AND id=?", id(course), item);
        transactions.executeWithoutResult(status -> writer.link(id(course), team, List.of(result)));
        assertThat(links(result)).isOne();
    }

    private UUID teamResult(
            String audience,
            @Nullable UUID audienceTeam,
            String versionKind,
            long itemId,
            String itemVersion,
            @Nullable Long person) {
        return teams.result(scenario, audience, audienceTeam, versionKind, itemId, itemVersion, person);
    }

    private void link(UUID result, UUID teamId) {
        teams.link(course, result, teamId);
    }

    private long links(UUID result) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT count(*) FROM team_result WHERE result_id = ?", Long.class, result));
    }

    private static void assertRefused(Runnable write) {
        assertThatThrownBy(write::run).isInstanceOf(DataIntegrityViolationException.class);
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }

    private long account() {
        long id = Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                .getId());
        memberships.createMembership(course, id, WorkspaceRole.MEMBER);
        return id;
    }

    private UUID team(long... accountIds) {
        return teams.team(course, accountIds);
    }

    private long teamItem(UUID teamId, String kind) {
        return teams.teamItem(course, teamId, kind);
    }

    private long item(String kind, long sourceId) {
        return teams.item(course, kind, sourceId);
    }

    private UUID version(long teamItemId, long account) {
        return teams.version(course, teamItemId, account);
    }
}
