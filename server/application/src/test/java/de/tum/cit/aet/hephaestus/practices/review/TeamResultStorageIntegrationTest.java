package de.tum.cit.aet.hephaestus.practices.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.practices.model.Result;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.workspace.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspace.MembershipService;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceLifecycleService;
import java.time.Instant;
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
 * rows R1 to R13). A team result is written with SQL as a copy of a personal one, because nothing writes it yet: only
 * its audience, item, version and person differ.
 */
class TeamResultStorageIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ReviewIntegrationData data;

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

    /**
     * A result with no problem on {@code itemId} at {@code itemVersion}, from a review with this audience: a copy of a
     * personal result of the scenario, its review, its pinned practice and its frozen assignment. The copy is ended, so
     * several copies on one item and practice are not current at once; a link does not depend on it.
     */
    private UUID teamResult(
            @Nullable String audience,
            @Nullable UUID audienceTeam,
            @Nullable String versionKind,
            long itemId,
            String itemVersion,
            @Nullable Long person) {
        Result base = data.result(scenario, ResultOutcome.DOES_NOT_APPLY, Instant.now(), Instant.now(), itemVersion);
        UUID review = UUID.randomUUID();
        UUID result = UUID.randomUUID();
        jdbc.update(
                """
                INSERT INTO review SELECT (jsonb_populate_record(NULL::review, to_jsonb(v) || jsonb_build_object(
                  'id', ?::text, 'event_id', NULL, 'request_key', NULL, 'request_digest', NULL, 'item_id', ?::bigint,
                  'audience', ?::text, 'audience_team_id', ?::text, 'version_kind', ?::text))).*
                FROM review v WHERE v.id = ? AND v.workspace_id = ?
                """,
                review.toString(),
                itemId,
                audience,
                audienceTeam == null ? null : audienceTeam.toString(),
                versionKind,
                base.getReviewId(),
                id(course));
        jdbc.update("""
                INSERT INTO review_practice SELECT (jsonb_populate_record(NULL::review_practice, to_jsonb(p)
                  || jsonb_build_object('review_id', ?::text))).*
                FROM review_practice p WHERE p.review_id = ? AND p.workspace_id = ?
                """, review.toString(), base.getReviewId(), id(course));
        jdbc.update("""
                INSERT INTO review_item SELECT (jsonb_populate_record(NULL::review_item, to_jsonb(m)
                  || jsonb_build_object('review_id', ?::text, 'item_id', ?::bigint, 'state', 'LISTED',
                    'result_id', NULL, 'job_id', NULL, 'staged_payload', NULL, 'staged_attempt', NULL))).*
                FROM review_item m WHERE m.review_id = ? AND m.workspace_id = ?
                """, review.toString(), itemId, base.getReviewId(), id(course));
        jdbc.update("""
                INSERT INTO result SELECT (jsonb_populate_record(NULL::result, to_jsonb(r) || jsonb_build_object(
                  'id', ?::text, 'review_id', ?::text, 'item_id', ?::bigint, 'person_account_id', ?::bigint,
                  'ended_at', r.recorded_at, 'end_reason', 'REPLACED'))).*
                FROM result r WHERE r.id = ? AND r.workspace_id = ?
                """, result.toString(), review.toString(), itemId, person, base.getId(), id(course));
        // The personal original ends, so the next copy's original is the current result of its practice and item.
        jdbc.update(
                "UPDATE result SET ended_at = recorded_at, end_reason = 'REPLACED' WHERE id = ? AND workspace_id = ?",
                base.getId(),
                id(course));
        return result;
    }

    private void link(UUID result, UUID teamId) {
        jdbc.update(
                "INSERT INTO team_result(result_id, team_id, workspace_id) VALUES (?, ?, ?)",
                result,
                teamId,
                id(course));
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
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cups', now())",
                id,
                id(course));
        for (long account : accountIds) {
            jdbc.update(
                    "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                            + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                    id(course),
                    id,
                    account);
        }
        return id;
    }

    private long teamItem(UUID teamId, String kind) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO team_item(workspace_id, team_id, kind, created_at) VALUES (?, ?, ?, now()) RETURNING id",
                Long.class,
                id(course),
                teamId,
                kind));
    }

    /** The Practice Review item of a team item: its kind and the team item's id as its source (#5464). */
    private long item(String kind, long sourceId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id, kind, source_id) VALUES (?, ?, ?) RETURNING id",
                Long.class,
                id(course),
                kind,
                sourceId));
    }

    private UUID version(long teamItemId, long account) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,"
                        + " request_key, state, expires_at, title) VALUES (?, ?, ?, (SELECT count(*) + 1 FROM"
                        + " team_item_version WHERE item_id = ? AND workspace_id = ?), ?, now(), gen_random_uuid(),"
                        + " 'AVAILABLE', now() + interval '30 days', 'Cup return')",
                id,
                id(course),
                teamItemId,
                teamItemId,
                id(course),
                account);
        return id;
    }
}
