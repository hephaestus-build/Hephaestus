package de.tum.cit.aet.hephaestus.workspaces.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.practices.review.TeamStorageData;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.DecisionState;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.TeamDecisions;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.TeamDecisions.Head;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The current team decisions of one team item: the head of each chain, as every reader of "current" sees it. The rows
 * are written with SQL, because nothing writes them yet.
 */
class TeamDecisionsIntegrationTest extends BaseIntegrationTest {
    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MICROS);
    private static final String NOTE = "We keep it as it is";

    @Autowired
    private TeamDecisions decisions;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private TeamStorageData teams;

    @Autowired
    private JdbcTemplate jdbc;

    private ReviewIntegrationData.Scenario scenario;
    private UUID team;
    private long board;
    private UUID version;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        team = teams.team(scenario.workspace(), author(scenario));
        board = teams.teamItem(scenario.workspace(), team, "team.board");
        version = teams.version(scenario.workspace(), board, author(scenario));
    }

    @Test
    void shouldReturnAFirstRecordWhenNothingSupersedesIt() {
        UUID first = record(scenario, team, version, "key:a", NOW, null);

        assertThat(current(board)).containsExactly(head(first, first, version, "key:a", NOW));
    }

    @Test
    void shouldReturnTheSuccessorWhenARecordIsSuperseded() {
        UUID first = record(scenario, team, version, "key:a", NOW.minusSeconds(60), null);
        UUID second = record(scenario, team, version, "key:a", NOW, first);

        assertThat(current(board)).containsExactly(head(second, first, version, "key:a", NOW));
    }

    @Test
    void shouldCarryTheStateAndNoteOfTheHeadWhenItSupersedesAnEarlierRecord() {
        UUID first = record(
                scenario, team, version, "key:a", NOW.minusSeconds(60), null, "OPEN", "We look at it next week.");
        UUID second = record(
                scenario,
                team,
                version,
                "key:a",
                NOW,
                first,
                "ACTED_ON",
                "We moved the cup return to Friday. The team owns it.");

        assertThat(current(board))
                .containsExactly(new Head(
                        second,
                        first,
                        practice(scenario),
                        "key:a",
                        version,
                        DecisionState.ACTED_ON,
                        "We moved the cup return to Friday. The team owns it.",
                        NOW));
    }

    @Test
    void shouldMapTheStateWhenTheTeamDismissedTheProblem() {
        UUID dismissed = record(scenario, team, version, "key:a", NOW, null, "DISMISSED", "It does not apply to us.");

        assertThat(current(board)).singleElement().satisfies(head -> {
            assertThat(head.id()).isEqualTo(dismissed);
            assertThat(head.state()).isEqualTo(DecisionState.DISMISSED);
            assertThat(head.note()).isEqualTo("It does not apply to us.");
        });
    }

    @Test
    void shouldKeepTheHeadAndItsNoteWhenItsVersionIsWithdrawnOrExpires() {
        UUID later = teams.version(scenario.workspace(), board, author(scenario));
        UUID onWithdrawn =
                record(scenario, team, version, "key:a", NOW.minusSeconds(60), null, "ACTED_ON", "We fixed the list.");
        UUID onExpired = record(scenario, team, later, "key:b", NOW, null, "DISMISSED", "It does not apply to us.");
        end(version, "WITHDRAWN");
        end(later, "EXPIRED");

        assertThat(current(board))
                .extracting(Head::id, Head::versionId, Head::state, Head::note)
                .containsExactly(
                        tuple(onExpired, later, DecisionState.DISMISSED, "It does not apply to us."),
                        tuple(onWithdrawn, version, DecisionState.ACTED_ON, "We fixed the list."));
    }

    @Test
    void shouldReturnOneHeadForEachChainWhenTwoProblemsAreDecided() {
        UUID a = record(scenario, team, version, "key:a", NOW.minusSeconds(60), null);
        UUID b = record(scenario, team, version, "key:b", NOW, null);
        UUID nextA = record(scenario, team, version, "key:a", NOW.minusSeconds(30), a);

        assertThat(current(board)).extracting(Head::id).containsExactly(b, nextA);
    }

    @Test
    void shouldLeaveOutTheChainsOfAnotherTeamAndAnotherWorkspace() {
        UUID ours = record(scenario, team, version, "key:a", NOW, null);
        UUID otherTeam = teams.team(scenario.workspace(), author(scenario));
        long theirBoard = teams.teamItem(scenario.workspace(), otherTeam, "team.board");
        record(
                scenario,
                otherTeam,
                teams.version(scenario.workspace(), theirBoard, author(scenario)),
                "key:a",
                NOW,
                null);
        var elsewhere = data.scenario();
        UUID foreignTeam = teams.team(elsewhere.workspace(), author(elsewhere));
        long foreignBoard = teams.teamItem(elsewhere.workspace(), foreignTeam, "team.board");
        record(
                elsewhere,
                foreignTeam,
                teams.version(elsewhere.workspace(), foreignBoard, author(elsewhere)),
                "key:a",
                NOW,
                null);

        assertThat(current(board)).extracting(Head::id).containsExactly(ours);
        assertThat(decisions.current(id(scenario.workspace()), otherTeam, board))
                .isEmpty();
        assertThat(decisions.current(id(scenario.workspace()), foreignTeam, foreignBoard))
                .isEmpty();
        assertThat(decisions.current(id(elsewhere.workspace()), team, board)).isEmpty();
    }

    @Test
    void shouldLeaveOutTheChainOfAnotherTeamItem() {
        UUID ours = record(scenario, team, version, "key:a", NOW, null);
        long list = teams.teamItem(scenario.workspace(), team, "team.list");
        UUID theirs =
                record(scenario, team, teams.version(scenario.workspace(), list, author(scenario)), "key:a", NOW, null);

        assertThat(current(board)).extracting(Head::id).containsExactly(ours);
        assertThat(current(list)).extracting(Head::id).containsExactly(theirs);
    }

    @Test
    void shouldSortTheNewestDecisionFirstThenTheLowerIdWhenTwoAreDecidedAtOnce() {
        UUID older = record(scenario, team, version, "key:a", NOW.minusSeconds(60), null);
        UUID tieB = record(scenario, team, version, "key:b", NOW, null);
        UUID tieC = record(scenario, team, version, "key:c", NOW, null);
        // PostgreSQL orders a uuid by its bytes, which is the order of its lower-case text.
        var tied = List.of(tieB, tieC).stream()
                .sorted(Comparator.comparing(UUID::toString))
                .toList();

        assertThat(current(board)).extracting(Head::id).containsExactly(tied.get(0), tied.get(1), older);
    }

    private void end(UUID versionId, String state) {
        jdbc.update(
                "UPDATE team_item_version SET state = ?, title = NULL WHERE id = ? AND workspace_id = ?",
                state,
                versionId,
                id(scenario.workspace()));
    }

    private List<Head> current(long teamItem) {
        return decisions.current(id(scenario.workspace()), team, teamItem);
    }

    private Head head(UUID id, UUID root, UUID versionId, String identity, Instant decidedAt) {
        return new Head(id, root, practice(scenario), identity, versionId, DecisionState.OPEN, NOTE, decidedAt);
    }

    private UUID record(
            ReviewIntegrationData.Scenario in,
            UUID teamId,
            UUID versionId,
            String identity,
            Instant decidedAt,
            @Nullable UUID supersedes) {
        return record(in, teamId, versionId, identity, decidedAt, supersedes, "OPEN", NOTE);
    }

    private UUID record(
            ReviewIntegrationData.Scenario in,
            UUID teamId,
            UUID versionId,
            String identity,
            Instant decidedAt,
            @Nullable UUID supersedes,
            String state,
            String note) {
        UUID id = UUID.randomUUID();
        UUID root = supersedes == null
                ? id
                : Objects.requireNonNull(
                        jdbc.queryForObject("SELECT root_id FROM team_decision WHERE id = ?", UUID.class, supersedes));
        jdbc.update(
                "INSERT INTO team_decision(id, workspace_id, team_id, root_id, supersedes_id, version_id, practice_id,"
                        + " problem_identity, state, note, decided_by, decided_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                id,
                id(in.workspace()),
                teamId,
                root,
                supersedes,
                versionId,
                practice(in),
                identity,
                state,
                note,
                author(in),
                Timestamp.from(decidedAt));
        return id;
    }

    private static long author(ReviewIntegrationData.Scenario in) {
        return Objects.requireNonNull(in.account().getId());
    }

    private static long practice(ReviewIntegrationData.Scenario in) {
        return Objects.requireNonNull(in.practice().getId());
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }
}
