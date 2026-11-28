package de.tum.cit.aet.hephaestus.practices.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.workspace.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspace.MembershipService;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceLifecycleService;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Which links between a team observation and its project team the database admits, and how a link goes (TEAM-STORAGE
 * rows R1 to R13). A team result is written with SQL by {@link TeamStorageData}, because nothing writes it yet.
 */
class TeamResultStorageIntegrationTest extends BaseIntegrationTest {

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

        link(result, team);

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
        assertRefused(() -> link(onProviderWork, team));
        assertRefused(() -> link(theirs, team));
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
        UUID noAudience = teamResult(null, null, null, item, version.toString(), null);
        UUID operational = teamResult("OPERATIONAL", null, "ITEM_REVISION", item, version.toString(), null);
        UUID anotherTeams = teamResult("TEAM", standing, "SUBMITTED_VERSION", item, version.toString(), null);
        UUID revision = teamResult("TEAM", team, "ITEM_REVISION", item, version.toString(), null);

        for (UUID refused : new UUID[] {personal, noAudience, operational, anotherTeams, revision}) {
            assertRefused(() -> link(refused, team));
        }
    }

    @Test
    void shouldRefuseAVersionOfAnotherItemOrAnItemOfAnotherKind() {
        UUID otherVersion = version(teamItem(team, "team.board"), student);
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
            assertRefused(() -> link(refused, team));
        }
    }

    @Test
    void shouldDeleteTheLinksOfAPurgedWorkspace() {
        UUID result = teamResult("TEAM", team, "SUBMITTED_VERSION", item, version.toString(), null);
        link(result, team);

        lifecycle.purgeWorkspace(course.getWorkspaceSlug());

        assertThat(links(result)).isZero();
    }

    private UUID teamResult(
            @Nullable String audience,
            @Nullable UUID audienceTeam,
            @Nullable String versionKind,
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
