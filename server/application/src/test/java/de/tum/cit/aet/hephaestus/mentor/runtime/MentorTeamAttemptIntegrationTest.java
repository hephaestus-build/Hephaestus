package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A project team's review attempt names no person, and an attempt's basis records what it read. Each row names its
 * parent's owner, so no reference, delete or cascade crosses owners, and a team's deletion removes only its own rows.
 */
class MentorTeamAttemptIntegrationTest extends BaseIntegrationTest {
    private static final List<String> TABLES = List.of(
            "mentor_event", "mentor_request", "mentor_attempt", "mentor_attempt_basis", "mentor_attempt_basis_edge");

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    /** The table owner, which row-level security does not limit. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    private final long member = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);

    /** The owner columns of a row: a person's account, or a team with its workspace and no account. */
    private record Owner(
            @Nullable Long account,
            String kind,
            @Nullable UUID team,
            @Nullable Long workspace) {}

    /** One opened review of an owner: its event, request, attempt, and the attempt's basis with one edge. */
    private record Review(UUID event, UUID request, UUID attempt) {
        UUID get(String table) {
            return switch (table) {
                case "mentor_event" -> event;
                case "mentor_request" -> request;
                default -> attempt;
            };
        }
    }

    @Test
    void shouldLeaveOnlyATeamsAttemptWithoutAnAccount() {
        long workspace = workspace();
        Owner team = team(workspace);
        UUID teamRequest = request(workspace, team, review(workspace));
        UUID personalRequest = request(workspace, person(), review(workspace));

        refused(() -> attempt(personalRequest, new Owner(null, "PERSONAL", null, null)), "ck_mentor_attempt_owner");
        assertThat(count("mentor_attempt", attempt(teamRequest, team))).isOne();
        refused(() -> attempt(teamRequest, team), "uk_mentor_attempt_team_version");
        // The team's review has no requester, so an attempt that names a person finds no request of that person.
        assertThatThrownBy(() -> attempt(request(workspace, team, review(workspace)), withAccount(team)))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("\"sfk_mentor_attempt_request\"");
    }

    @ParameterizedTest
    @ValueSource(strings = {"mentor_attempt_basis", "mentor_attempt_basis_edge"})
    void shouldAdmitOnlyABasisThatNamesItsOwner(String table) {
        long workspace = workspace();
        Owner team = team(workspace);
        UUID attempt = opened(workspace, team).attempt();

        refused(() -> basisRow(table, attempt, new Owner(null, "PERSONAL", null, null)), "ck_" + table + "_owner");
        refused(() -> basisRow(table, attempt, new Owner(null, "TEAM", null, workspace)), "ck_" + table + "_team");
        refused(
                () -> basisRow(table, attempt, new Owner(member, "PERSONAL", team.team(), null)),
                "ck_" + table + "_team");
        refused(() -> basisRow(table, attempt, new Owner(member, "OTHER", null, null)), "ck_" + table + "_owner_kind");
        refused(
                () -> basisRow(table, attempt, new Owner(null, "TEAM", team.team(), null)),
                "ck_" + table + "_team_workspace");
        if (table.equals("mentor_attempt_basis_edge")) {
            refused(() -> edge(attempt, 2, team, "TEXT"), "ck_mentor_attempt_basis_edge_kind");
        }
    }

    /**
     * A foreign key ignores row-level security, so each reference names its parent's owner. No team row names another
     * team's parent, and no person's row names a team's.
     */
    @Test
    void shouldRefuseARowWhoseParentBelongsToAnotherOwner() {
        long workspace = workspace();
        long elsewhere = workspace();
        Owner team = team(workspace);
        Owner otherTeam = team(workspace);
        Owner person = person();
        UUID otherTeamsRequest = request(workspace, otherTeam, review(workspace));
        UUID teamsRequest = request(workspace, team, review(workspace));
        UUID otherTeamsAttempt = attempt(request(workspace, otherTeam, review(workspace)), otherTeam);
        UUID teamsAttempt = attempt(request(workspace, team, review(workspace)), team);
        UUID personsAttempt = attempt(request(workspace, person, review(workspace)), person);
        UUID otherTeamsBasis = attempt(request(workspace, otherTeam, review(workspace)), otherTeam);
        basis(otherTeamsBasis, otherTeam);
        UUID teamsBasis = attempt(request(workspace, team, review(workspace)), team);
        basis(teamsBasis, team);
        Owner teamElsewhere = new Owner(null, "TEAM", team.team(), elsewhere);

        crossesOwners("a team attempt of another team's request", () -> attempt(otherTeamsRequest, team));
        crossesOwners("a person's attempt of a team request", () -> attempt(teamsRequest, person));
        crossesOwners("a team basis of another team's attempt", () -> basis(otherTeamsAttempt, team));
        crossesOwners("a team basis of a person's attempt", () -> basis(personsAttempt, team));
        crossesOwners("a team basis named in another workspace", () -> basis(teamsAttempt, teamElsewhere));
        crossesOwners("a person's basis of a team attempt", () -> basis(teamsAttempt, person));
        crossesOwners("a team edge of another team's basis", () -> edge(otherTeamsBasis, 1, team, "RESULT"));
        crossesOwners("a person's edge of a team basis", () -> edge(teamsBasis, 1, person, "RESULT"));
    }

    /** A team's hard deletion, while its review is opened, removes the review's rows of that team and no other. */
    @Test
    void shouldEraseAnOpenedTeamReviewWithItsTeamAndKeepEveryOtherOwnersRows() {
        long workspace = workspace();
        Owner deleted = team(workspace);
        Review deletedRows = opened(workspace, deleted);
        Review otherTeamRows = opened(workspace, team(workspace));
        Review personalRows = opened(workspace, person());

        owner.update("DELETE FROM project_team WHERE id = ?", deleted.team());

        for (String table : TABLES) {
            assertThat(count(table, deletedRows.get(table)))
                    .as("deleted team " + table)
                    .isZero();
            assertThat(count(table, otherTeamRows.get(table)))
                    .as("other team " + table)
                    .isOne();
            assertThat(count(table, personalRows.get(table)))
                    .as("personal " + table)
                    .isOne();
        }
    }

    /** The basis answers to its owner's binding, as its attempt does: the team's own, or the person's. */
    @ParameterizedTest
    @ValueSource(strings = {"mentor_attempt_basis", "mentor_attempt_basis_edge"})
    void shouldShowABasisOnlyToItsOwnersBinding(String table) {
        long workspace = workspace();
        long elsewhere = workspace();
        Owner team = team(workspace);
        UUID other = team(workspace).team();
        UUID teams = opened(workspace, team).attempt();
        UUID persons = opened(workspace, person()).attempt();
        UUID id = Objects.requireNonNull(team.team());

        assertThat(visible(() -> owners.ofTeamJob(workspace, id), table, teams))
                .as("the team")
                .isOne();
        assertThat(visible(() -> owners.ofTeamJob(workspace, Objects.requireNonNull(other)), table, teams))
                .as("another team")
                .isZero();
        assertThat(visible(() -> owners.ofTeamJob(elsewhere, id), table, teams))
                .as("another workspace")
                .isZero();
        assertThat(visible(() -> owners.ofJob(member), table, teams))
                .as("a member")
                .isZero();
        assertThat(visible(() -> owners.ofJob(member), table, persons))
                .as("the person")
                .isOne();
        assertThat(visible(() -> owners.ofTeamJob(workspace, id), table, persons))
                .as("the team, for a person's basis")
                .isZero();
    }

    /** An opened review: the event names its request, whose attempt has a basis with one edge. */
    private Review opened(long workspace, Owner who) {
        UUID review = review(workspace);
        UUID event = UUID.randomUUID();
        owner.update(
                """
                INSERT INTO mentor_event(id, account_id, kind, disposition, workspace_id, review_id, job_id,
                    admission_digest, occurred_at, received_at, owner_kind, team_id)
                VALUES (?, ?, 'REVIEW_SEALED', 'PENDING', ?, ?, ?, ?, now(), now(), ?, ?)
                """,
                event,
                who.account(),
                workspace,
                review,
                UUID.randomUUID(),
                "a".repeat(64),
                who.kind(),
                who.team());
        UUID request = request(workspace, who, review, event);
        owner.update("UPDATE mentor_event SET disposition = 'OPENED', request_id = ? WHERE id = ?", request, event);
        UUID attempt = attempt(request, who);
        basis(attempt, who);
        edge(attempt, 1, who, "RESULT");
        return new Review(event, request, attempt);
    }

    private UUID request(long workspace, Owner who, UUID review) {
        return request(workspace, who, review, UUID.randomUUID());
    }

    private UUID request(long workspace, Owner who, UUID review, UUID event) {
        UUID request = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_request(id, account_id, kind, event_id, review_id, workspace_id, version, state,
                    opened_at, deadline, owner_kind, team_id)
                VALUES (?, ?, 'REVIEW', ?, ?, ?, 1, 'OPEN', now(), now() + interval '2 hours', ?, ?)
                """, request, who.account(), event, review, workspace, who.kind(), who.team());
        return request;
    }

    private UUID attempt(UUID request, Owner who) {
        UUID attempt = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_attempt(id, account_id, request_id, request_version, work_class, state, claims,
                    lease_epoch, due_at, deadline, created_at, owner_kind, team_id, workspace_id)
                VALUES (?, ?, ?, 1, 'BACKGROUND', 'QUEUED', 0, 0, now(), now() + interval '2 hours', now(), ?, ?, ?)
                """, attempt, who.account(), request, who.kind(), who.team(), who.workspace());
        return attempt;
    }

    private UUID basis(UUID attempt, Owner who) {
        owner.update("""
                INSERT INTO mentor_attempt_basis(attempt_id, account_id, owner_kind, team_id, workspace_id, boundary_at,
                    oldest_edge_at, recorded_at)
                VALUES (?, ?, ?, ?, ?, CASE WHEN CAST(? AS varchar) = 'TEAM' THEN now() END, now(), now())
                """, attempt, who.account(), who.kind(), who.team(), who.workspace(), who.kind());
        return attempt;
    }

    private UUID edge(UUID attempt, int ordinal, Owner who, String kind) {
        owner.update(
                """
                INSERT INTO mentor_attempt_basis_edge(attempt_id, ordinal, account_id, owner_kind, team_id,
                    workspace_id, kind, ref_id, ref_revision, ref_at, bounded)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, '1', now(), true)
                """,
                attempt,
                ordinal,
                who.account(),
                who.kind(),
                who.team(),
                who.workspace(),
                kind,
                UUID.randomUUID().toString());
        return attempt;
    }

    private UUID basisRow(String table, UUID attempt, Owner who) {
        return table.equals("mentor_attempt_basis") ? basis(attempt, who) : edge(attempt, 2, who, "RESULT");
    }

    private Owner team(long workspace) {
        UUID team = UUID.randomUUID();
        owner.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Team', now())",
                team,
                workspace);
        return new Owner(null, "TEAM", team, workspace);
    }

    private Owner person() {
        return new Owner(member, "PERSONAL", null, null);
    }

    private Owner withAccount(Owner team) {
        return new Owner(member, team.kind(), team.team(), team.workspace());
    }

    private UUID review(long workspace) {
        Long item = owner.queryForObject(
                """
                INSERT INTO item(workspace_id, kind, source_id, created_at) VALUES (?, 'test.item', ?, now())
                RETURNING id
                """, Long.class, workspace, ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        UUID review = UUID.randomUUID();
        owner.update("""
                INSERT INTO review(id, workspace_id, item_id,item_kind, kind, item_version, origin, ordered_at, version_kind, audience)
                VALUES (?, ?, ?,(SELECT kind FROM item WHERE id=? AND workspace_id=?), 'ITEM', 'test:1', 'REQUEST', now(), 'ITEM_REVISION', 'PERSONAL')
                """, review, workspace, item, item, workspace);
        return review;
    }

    private long workspace() {
        return Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("mentor-attempt-" + UUID.randomUUID()))
                .getId());
    }

    private void refused(Runnable write, String constraint) {
        assertThatThrownBy(write::run)
                .as("refused through %s", constraint)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("\"" + constraint + "\"");
    }

    private void crossesOwners(String row, Runnable write) {
        assertThatThrownBy(write::run)
                .as("%s refers to a parent of another owner", row)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("\"sfk_mentor_");
    }

    private int visible(Runnable bind, String table, UUID attempt) {
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
            bind.run();
            return jdbc.queryForObject(
                    "SELECT count(*) FROM " + table + " WHERE attempt_id = ?", Integer.class, attempt);
        }));
    }

    private int count(String table, UUID id) {
        String key = table.startsWith("mentor_attempt_basis") ? "attempt_id" : "id";
        return Objects.requireNonNull(
                owner.queryForObject("SELECT count(*) FROM " + table + " WHERE " + key + " = ?", Integer.class, id));
    }
}
