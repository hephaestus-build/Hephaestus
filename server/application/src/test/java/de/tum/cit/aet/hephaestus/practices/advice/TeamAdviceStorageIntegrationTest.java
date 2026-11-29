package de.tum.cit.aet.hephaestus.practices.advice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.practices.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.practices.review.TeamStorageData;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.workspace.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspace.MembershipService;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceLifecycleService;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Which team guidance the database admits, how a revision loses its text with its evidence, and how the guidance goes
 * (TEAM-GUIDANCE rows A1 to A13). The rows are written with SQL, because nothing writes team guidance yet.
 */
class TeamAdviceStorageIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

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

    @Autowired
    private PracticeVersionService practices;

    private ReviewIntegrationData.Scenario scenario;
    private Workspace course;
    private long practice;
    private long student;
    private UUID team;
    private long board;
    private long item;
    private UUID version;
    private UUID advice;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        course = scenario.workspace();
        practice = Objects.requireNonNull(scenario.practice().getId());
        student = account();
        team = teams.team(course, student);
        board = teams.teamItem(course, team, "team.board");
        item = teams.item(course, "team.board", board);
        version = teams.version(course, board, student);
        advice = advice(team, practice);
    }

    @Test
    void shouldAdmitASourceOnAnAvailableVersionThatItsLinkedResultObserved() {
        UUID revision = revision();

        source(revision, observed(version), version);

        assertThat(count("team_advice_source", "revision_id", revision)).isOne();
    }

    @Test
    void shouldRefuseASourceWhoseResultHasNoLinkToTheTeam() {
        UUID unlinked = teams.result(scenario, "TEAM", team, "SUBMITTED_VERSION", item, version.toString(), null);

        assertRefused(() -> source(revision(), unlinked, version));
    }

    @Test
    void shouldRefuseASourceWhoseProblemIsNotOfItsResult() {
        UUID revision = revision();
        UUID result = observed(version);

        assertRefused(() -> source(revision, result, UUID.randomUUID(), version));
        assertThat(count("team_advice_source", "revision_id", revision)).isZero();
    }

    @Test
    void shouldRefuseASourceOnAVersionThatIsEndedExpiredElsewhereOrNotTheResults() {
        UUID revision = revision();
        UUID result = observed(version);
        UUID later = teams.version(course, board, student);
        UUID otherItems = teams.version(course, teams.teamItem(course, team, "team.board"), student);
        long classmate = account();
        UUID otherTeam = teams.team(course, classmate);
        UUID otherTeams = teams.version(course, teams.teamItem(course, otherTeam, "team.board"), classmate);

        assertRefused(() -> source(revision, result, later));
        assertRefused(() -> source(revision, result, otherItems));
        assertRefused(() -> source(revision, result, otherTeams));
        assertRefused(() -> source(revision, result, UUID.randomUUID()));

        jdbc.update("UPDATE team_item_version SET expires_at = now() - interval '1 second' WHERE id = ?", version);
        assertRefused(() -> source(revision, result, version));

        UUID ended = teams.version(course, board, student);
        UUID observedEnded = observed(ended);
        jdbc.update("UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE id = ?", ended);
        assertRefused(() -> source(revision, observedEnded, ended));
    }

    @Test
    void shouldRedactEachRevisionWithASourceOnAVersionThatLeavesAvailable() {
        long classmate = account();
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                id(course),
                team,
                classmate);
        UUID withdrawn = sourced(teams.version(course, board, classmate));
        long removedBoard = teams.teamItem(course, team, "team.board");
        UUID removedItem = sourcedOn(removedBoard);
        UUID expired = sourced(teams.version(course, board, student));
        UUID erased = sourced(teams.version(course, board, student));
        UUID deleted = sourced(teams.version(course, board, student));
        UUID untouched = sourced(version);

        jdbc.update("DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", team, classmate);
        jdbc.update("UPDATE team_item SET removed_at = now() WHERE id = ?", removedBoard);
        jdbc.update("UPDATE team_item_version SET state = 'EXPIRED', title = NULL WHERE id = ?", versionOf(expired));
        jdbc.update(
                "UPDATE team_item_version SET state = 'ERASED', title = NULL, submitted_by = NULL WHERE id = ?",
                versionOf(erased));
        UUID deletedVersion = versionOf(deleted);
        jdbc.update("DELETE FROM team_item_version WHERE id = ?", deletedVersion);

        for (UUID revision : new UUID[] {withdrawn, removedItem, expired, erased, deleted}) {
            assertThat(revisionRow(revision)).containsEntry("text", null);
            assertThat(revisionRow(revision).get("stale_at")).isNotNull();
        }
        assertThat(revisionRow(untouched)).containsEntry("text", "Name who returns the cups.");
        assertThat(revisionRow(untouched)).containsEntry("stale_at", null);
    }

    @Test
    void shouldRedactTheRevisionOfASourceWhoseResultIsDeleted() {
        UUID revision = revision();
        UUID result = observed(version);
        source(revision, result, version);

        jdbc.update("DELETE FROM result WHERE id = ? AND workspace_id = ?", result, id(course));

        assertThat(count("team_advice_source", "revision_id", revision)).isZero();
        assertThat(revisionRow(revision)).containsEntry("text", null);
        assertThat(revisionRow(revision).get("stale_at")).isNotNull();
    }

    @Test
    void shouldRedactARevisionOnceWhenSeveralOfItsSourcesEndOrGo() {
        long classmate = account();
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                id(course),
                team,
                classmate);
        UUID first = teams.version(course, board, classmate);
        UUID second = teams.version(course, board, classmate);
        UUID left = revision();
        UUID firstResult = observed(first);
        UUID secondResult = observed(second);
        source(left, firstResult, first);
        source(left, secondResult, second);

        // One leave ends both versions of one revision.
        jdbc.update("DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", team, classmate);
        Object staleAt = revisionRow(left).get("stale_at");
        assertThat(staleAt).isNotNull();

        // The results go after the redaction: the revision stays redacted once.
        jdbc.update(
                "DELETE FROM result WHERE id IN (?, ?) AND workspace_id = ?", firstResult, secondResult, id(course));
        assertThat(revisionRow(left)).containsEntry("text", null).containsEntry("stale_at", staleAt);

        // One delete removes two sources of one revision.
        UUID both = revision();
        UUID one = observed(version);
        UUID other = observed(version);
        source(both, one, version);
        source(both, other, version);
        jdbc.update("DELETE FROM result WHERE id IN (?, ?) AND workspace_id = ?", one, other, id(course));
        assertThat(revisionRow(both)).containsEntry("text", null);
        assertThat(count("team_advice_source", "revision_id", both)).isZero();
    }

    @Test
    void shouldAdmitADecisionSourceOnlyForADecisionOfTheRevisionsTeam() {
        UUID revision = revision();
        long classmate = account();
        UUID otherTeam = teams.team(course, classmate);
        UUID theirVersion = teams.version(course, teams.teamItem(course, otherTeam, "team.board"), classmate);
        UUID theirs = decision(otherTeam, theirVersion, classmate);

        decisionSource(revision, decision(team, version, student));

        assertRefused(() -> decisionSource(revision, theirs));
        assertRefused(() -> decisionSource(revision, UUID.randomUUID()));
        assertThat(count("team_advice_decision_source", "revision_id", revision))
                .isOne();
    }

    @Test
    void shouldRefuseEveryChangeOfASourceAndEveryRevisionChangeButLosingItsText() {
        UUID revision = revision();
        source(revision, observed(version), version);
        decisionSource(revision, decision(team, version, student));

        assertRefused(() -> jdbc.update("UPDATE team_advice_source SET ordinal = 1 WHERE revision_id = ?", revision));
        assertRefused(() -> jdbc.update(
                "UPDATE team_advice_decision_source SET decision_id = decision_id WHERE revision_id = ?", revision));
        assertRefused(() -> jdbc.update("UPDATE team_advice_revision SET text = 'Other' WHERE id = ?", revision));
        assertRefused(() ->
                jdbc.update("UPDATE team_advice_revision SET review_id = gen_random_uuid() WHERE id = ?", revision));
        assertRefused(() -> jdbc.update("UPDATE team_advice_revision SET text = NULL WHERE id = ?", revision));

        jdbc.update("UPDATE team_advice_revision SET text = NULL, stale_at = now() WHERE id = ?", revision);
        assertRefused(() -> jdbc.update(
                "UPDATE team_advice_revision SET stale_at = stale_at + interval '1 day' WHERE id = ?", revision));
        assertThat(revisionRow(revision)).containsEntry("text", null);
    }

    @Test
    void shouldDeleteTheTeamGuidanceOfAPurgedWorkspace() {
        UUID revision = revision();
        source(revision, observed(version), version);
        decisionSource(revision, decision(team, version, student));

        lifecycle.purgeWorkspace(course.getWorkspaceSlug());

        for (String table :
                new String[] {"team_advice", "team_advice_revision", "team_advice_source", "team_advice_decision_source"
                }) {
            assertThat(count(table, "workspace_id", id(course))).as(table).isZero();
        }
    }

    @Test
    void shouldDeleteTheTeamGuidanceOfADeletedPractice() {
        long deletedPractice = Objects.requireNonNull(practices
                .create(new PracticeVersionService.NewPractice(
                        id(course),
                        "other-" + UUID.randomUUID().toString().substring(0, 8),
                        new ItemKind("scm.pull_request"),
                        DefinitionTestFixtures.definition(),
                        null,
                        0,
                        student))
                .getId());
        UUID guidance = advice(team, deletedPractice);

        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET CONSTRAINTS ALL DEFERRED");
            jdbc.update(
                    "DELETE FROM practice_version WHERE practice_id = ? AND workspace_id = ?",
                    deletedPractice,
                    id(course));
            jdbc.update("DELETE FROM practice WHERE id = ? AND workspace_id = ?", deletedPractice, id(course));
        });

        assertThat(count("team_advice", "id", guidance)).isZero();
        assertThat(count("team_advice", "id", advice)).isOne();
    }

    @Test
    void shouldKeepTeamGuidanceOutOfThePersonalAdviceTables() {
        source(revision(), observed(version), version);

        assertThat(count("practice_advice", "workspace_id", id(course))).isZero();
        assertThat(count("practice_advice_revision", "workspace_id", id(course)))
                .isZero();
        assertThat(count("practice_advice_source", "workspace_id", id(course))).isZero();
    }

    @Test
    void shouldAdmitGuidanceOnlyForATeamOfItsWorkspaceAndKeepItsOwner() {
        Workspace elsewhere = data.scenario().workspace();
        UUID theirs = teams.team(elsewhere);

        assertRefused(() -> advice(theirs, practice));
        assertRefused(() -> advice(UUID.randomUUID(), practice));

        assertRefused(() -> jdbc.update("UPDATE team_advice SET team_id = ? WHERE id = ?", teams.team(course), advice));
        assertRefused(() ->
                jdbc.update("UPDATE team_advice SET created_at = created_at - interval '1 day' WHERE id = ?", advice));
        jdbc.update(
                "UPDATE team_advice SET state = 'RETIRED', retire_reason = 'RESOLVED', retired_at = now(),"
                        + " version = version + 1 WHERE id = ?",
                advice);
        assertThat(jdbc.queryForObject("SELECT state FROM team_advice WHERE id = ?", String.class, advice))
                .isEqualTo("RETIRED");
    }

    /** A revision on {@code versionId}'s own result, so the version's end alone reaches it. */
    private UUID sourced(UUID versionId) {
        UUID revision = revision();
        source(revision, observed(versionId), versionId);
        return revision;
    }

    /** A revision with a source on a version of {@code teamItem}, a second board of the team. */
    private UUID sourcedOn(long teamItem) {
        long reviewItem = teams.item(course, "team.board", teamItem);
        UUID onItem = teams.version(course, teamItem, student);
        UUID result = teams.result(scenario, "TEAM", team, "SUBMITTED_VERSION", reviewItem, onItem.toString(), null);
        teams.link(course, result, team);
        UUID revision = revision();
        source(revision, result, onItem);
        return revision;
    }

    private UUID versionOf(UUID revision) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT version_id FROM team_advice_source WHERE revision_id = ?", UUID.class, revision));
    }

    /** A team review's result on {@code versionId}, linked to the team. */
    private UUID observed(UUID versionId) {
        UUID result = teams.result(scenario, "TEAM", team, "SUBMITTED_VERSION", item, versionId.toString(), null);
        teams.link(course, result, team);
        return result;
    }

    private UUID advice(UUID teamId, long practiceId) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_advice(id, workspace_id, team_id, practice_id, state, version, created_at)"
                        + " VALUES (?, ?, ?, ?, 'CURRENT', 0, now())",
                id,
                id(course),
                teamId,
                practiceId);
        return id;
    }

    private UUID revision() {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_advice_revision(id, workspace_id, team_id, advice_id, number, text, review_id,"
                        + " cited_count, source_count, written_at) VALUES (?, ?, ?, ?, (SELECT count(*) + 1 FROM"
                        + " team_advice_revision WHERE advice_id = ?), 'Name who returns the cups.',"
                        + " gen_random_uuid(), 1, 1, now())",
                id,
                id(course),
                team,
                advice,
                advice);
        return id;
    }

    private void source(UUID revision, UUID result, UUID versionId) {
        source(revision, result, null, versionId);
    }

    private void source(UUID revision, UUID result, @Nullable UUID problem, UUID versionId) {
        jdbc.update(
                "INSERT INTO team_advice_source(id, workspace_id, team_id, revision_id, result_id, problem_id,"
                        + " version_id, cited, ordinal) VALUES (gen_random_uuid(), ?, ?, ?, ?, ?, ?, true, 0)",
                id(course),
                team,
                revision,
                result,
                problem,
                versionId);
    }

    private void decisionSource(UUID revision, UUID decision) {
        jdbc.update(
                "INSERT INTO team_advice_decision_source(id, workspace_id, team_id, revision_id, decision_id)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, ?)",
                id(course),
                team,
                revision,
                decision);
    }

    private UUID decision(UUID teamId, UUID versionId, long decidedBy) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_decision(id, workspace_id, team_id, root_id, version_id, practice_id,"
                        + " problem_identity, state, decided_by, decided_at) VALUES (?, ?, ?, ?, ?, ?, 'key:a',"
                        + " 'OPEN', ?, now())",
                id,
                id(course),
                teamId,
                id,
                versionId,
                practice,
                decidedBy);
        return id;
    }

    private Map<String, @Nullable Object> revisionRow(UUID revision) {
        return jdbc.queryForMap("SELECT text, stale_at FROM team_advice_revision WHERE id = ?", revision);
    }

    private long count(String table, String column, Object value) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE " + column + " = ?", Long.class, value));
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
}
