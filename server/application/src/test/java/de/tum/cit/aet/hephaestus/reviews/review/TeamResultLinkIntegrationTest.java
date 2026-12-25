package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamResults;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What the seal's link of team results writes (W3b rows R1 to R3): the results of the team's review of its submitted
 * version, and nothing else, a statement that reads only Practice Review's tables. The table's own rule checks the work, so a result of another team's work is the caller's to filter out.
 */
class TeamResultLinkIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private TeamResults teamResults;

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

    private ReviewIntegrationData.Scenario scenario;
    private Workspace course;
    private long student;
    private UUID team;
    private long teamItem;
    private UUID version;
    private long item;

    @BeforeEach
    void setUp() {
        scenario = data.scenario();
        course = scenario.workspace();
        student = account();
        team = teams.team(course, student);
        teamItem = teams.teamItem(course, team, "team.board");
        version = teams.version(course, teamItem, student);
        item = teams.item(course, "team.board", teamItem);
    }

    /** R1 */
    @Test
    void shouldLinkEveryTeamResultOfTheTeamsReviewToTheTeam() {
        UUID first = teamResult(team, item, version, null);
        UUID second = teamResult(team, item, version, null);

        link(team, first, second);

        assertThat(links(first)).isEqualTo(team);
        assertThat(links(second)).isEqualTo(team);
    }

    /** R2 */
    @Test
    void shouldAddNothingWhenTheSameResultsAreLinkedAgain() {
        UUID result = teamResult(team, item, version, null);
        link(team, result);

        link(team, result);
        link(team);

        assertThat(count()).isOne();
    }

    /** R3: a result that is not the team's is left unlinked, and no result makes the call fail. */
    @Test
    void shouldLeaveEveryResultOfAnotherReviewUnlinked() {
        UUID ours = teamResult(team, item, version, null);
        UUID withPerson = teamResult(team, item, version, student);
        long classmate = account();
        UUID otherTeam = teams.team(course, classmate);
        long theirTeamItem = teams.teamItem(course, otherTeam, "team.board");
        UUID theirVersion = teams.version(course, theirTeamItem, classmate);
        UUID theirs = teamResult(otherTeam, teams.item(course, "team.board", theirTeamItem), theirVersion, null);
        UUID ofAnotherAudience =
                teams.result(scenario, "TEAM", otherTeam, "SUBMITTED_VERSION", item, version.toString(), null);

        link(team, ours, withPerson, theirs, ofAnotherAudience);

        assertThat(links(ours)).isEqualTo(team);
        assertThat(links(withPerson)).isNull();
        assertThat(links(theirs)).isNull();
        assertThat(links(ofAnotherAudience)).isNull();
        assertThat(count()).isOne();
    }

    /** R3: the link names the workspace of the results, so another workspace's results are never linked. */
    @Test
    void shouldLinkNothingInAnotherWorkspace() {
        UUID result = teamResult(team, item, version, null);
        long elsewhere = Objects.requireNonNull(data.scenario().workspace().getId());

        transactions.executeWithoutResult(status -> teamResults.link(elsewhere, team, List.of(result)));

        assertThat(count()).isZero();
        assertThat(links(result)).isNull();
    }

    private UUID teamResult(UUID audienceTeam, long itemId, UUID itemVersion, @Nullable Long person) {
        return teams.result(
                scenario, "TEAM", audienceTeam, "SUBMITTED_VERSION", itemId, itemVersion.toString(), person);
    }

    private void link(UUID teamId, UUID... results) {
        transactions.executeWithoutResult(
                status -> teamResults.link(Objects.requireNonNull(course.getId()), teamId, List.of(results)));
    }

    private @Nullable UUID links(UUID result) {
        return jdbc.queryForList("SELECT team_id FROM team_result WHERE result_id = ?", UUID.class, result).stream()
                .findFirst()
                .orElse(null);
    }

    /** The links in the course, and the links of its team that name another workspace. */
    private long count() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM team_result WHERE workspace_id = ? OR team_id = ?",
                Long.class,
                course.getId(),
                team));
    }

    private long account() {
        long id = Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                .getId());
        memberships.createMembership(course, id, WorkspaceRole.MEMBER);
        return id;
    }
}
