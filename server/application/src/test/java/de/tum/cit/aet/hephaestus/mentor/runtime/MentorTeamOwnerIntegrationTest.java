package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentor.adapter.MentorWorkspaceCleanup;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The mentor's owner key: a person or a project team owns each row, the row policies show a team's rows only to that
 * team, and the team's deletion or its workspace's purge removes them.
 */
class MentorTeamOwnerIntegrationTest extends BaseIntegrationTest {
    private static final List<String> TABLES =
            List.of("mentor_source", "mentor_request", "mentor_event", "mentor_attempt");

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    @Autowired
    private MentorWorkspaceCleanup cleanup;

    /** The table owner, which row-level security does not limit. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    private final long member = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);

    @ParameterizedTest
    @ValueSource(strings = {"mentor_source", "mentor_request", "mentor_event", "mentor_attempt"})
    void shouldAdmitOnlyAnOwnerThatNamesItsTeamInItsWorkspace(String table) {
        long workspace = workspace();
        long other = workspace();
        UUID team = team(workspace);

        refused(table, () -> insert(table, "TEAM", null, workspace), "ck_" + table + "_team");
        refused(table, () -> insert(table, "PERSONAL", team, workspace), "ck_" + table + "_team");
        refused(table, () -> insert(table, "OTHER", null, workspace), "ck_" + table + "_owner_kind");
        refused(table, () -> insert(table, "TEAM", team, other), "sfk_" + table + "_team");
        if (!table.equals("mentor_source")) {
            // A source always names its binding's or its thread's workspace.
            refused(table, () -> insert(table, "TEAM", team, null), "ck_" + table + "_team_workspace");
        }
        assertThat(count(table, insert(table, "TEAM", team, workspace)))
                .as(table)
                .isOne();
        assertThat(count(table, insert(table, "PERSONAL", null, workspace)))
                .as(table)
                .isOne();
    }

    /** A member's question in a team thread has no Slack binding: the thread and the team message name it instead. */
    @Test
    void shouldKeyASlackSourceByItsBindingAndAnAppSourceByItsThreadMessage() {
        long workspace = workspace();
        UUID team = team(workspace);
        String thread = UUID.randomUUID().toString();
        String message = UUID.randomUUID().toString();

        refused(
                "slack",
                () -> source(new SourceRow(member, workspace, "SLACK", null, "TEAM", team, thread, message)),
                "ck_mentor_source_shape");
        refused(
                "app",
                () -> source(new SourceRow(member, workspace, "APP", 7L, "TEAM", team, thread, message)),
                "ck_mentor_source_shape");
        refused(
                "email",
                () -> source(new SourceRow(member, workspace, "EMAIL", null, "TEAM", team, thread, message)),
                "ck_mentor_source_transport");

        UUID asked = source(new SourceRow(member, workspace, "APP", null, "TEAM", team, thread, message));
        assertThat(owner.queryForMap("SELECT transport, binding_id FROM mentor_source WHERE id = ?", asked))
                .containsEntry("transport", "APP")
                .containsEntry("binding_id", null);
        refused(
                "a retried question",
                () -> source(new SourceRow(member, workspace, "APP", null, "TEAM", team, thread, message)),
                "uk_mentor_source_app");
        assertThat(count(
                        "mentor_source",
                        source(new SourceRow(member, workspace, "SLACK", 7L, "PERSONAL", null, thread, message))))
                .as("a Slack message with the same native ids")
                .isOne();
    }

    @Test
    void shouldRefuseARequestWhoseSourceBelongsToAnotherOwner() {
        long workspace = workspace();
        UUID team = team(workspace);
        UUID another = team(workspace);
        UUID personal = personalSource(workspace);
        UUID otherTeam = source(new SourceRow(
                member, workspace, "APP", null, "TEAM", another, "T1", UUID.randomUUID().toString()));

        for (UUID source : List.of(personal, otherTeam)) {
            assertThatThrownBy(() -> as(
                            () -> owners.ofTeamJob(workspace, team),
                            () -> request(jdbc, source, "TEAM", team, workspace)))
                    .as("the request cannot reference a source under a different owner")
                    .isInstanceOf(DataIntegrityViolationException.class);
        }
    }

    @Test
    void shouldKeepAnAppQuestionDuringSlackDisconnect() {
        long workspace = workspace();
        UUID team = team(workspace);
        Rows question = rows(workspace, "TEAM", team);
        Rows slack = rows(workspace, "PERSONAL", null);

        new TransactionTemplate(transactions).executeWithoutResult(status -> cleanup.eraseWorkspace(workspace));

        assertThat(count("mentor_source", slack.source())).isZero();
        assertThat(count("mentor_source", question.source())).isOne();
        assertThat(count("mentor_request", question.request())).isOne();
        assertThat(count("mentor_attempt", question.attempt())).isOne();
    }

    @Test
    void shouldKeepTeamAskersOutOfThePersonalSlackOwnerLookup() {
        long workspace = workspace();
        UUID team = team(workspace);
        String container = "D1";
        String message = UUID.randomUUID().toString();
        try {
            source(new SourceRow(member, workspace, "SLACK", 7L, "TEAM", team, container, message));
        } catch (DataIntegrityViolationException refused) {
            assertThat(refused.getMostSpecificCause())
                    .isInstanceOfSatisfying(SQLException.class, error -> assertThat(error.getSQLState()).isEqualTo("23514"));
            return;
        }

        assertThat(jdbc.queryForObject(
                        "SELECT count(public.mentor_source_owner(?, ?, ?))", Integer.class, 7L, container, message))
                .isZero();
    }

    @Test
    void shouldEraseEveryOwnersMentorRowsOfOnlyThePurgedWorkspace() {
        long purged = workspace();
        long kept = workspace();
        UUID team = team(purged);
        Rows teamRows = rows(purged, "TEAM", team);
        Rows personalRows = rows(purged, "PERSONAL", null);
        Rows keptRows = rows(kept, "PERSONAL", null);

        new TransactionTemplate(transactions).executeWithoutResult(status -> cleanup.deleteWorkspaceData(purged));

        for (String table : List.of("mentor_source", "mentor_request", "mentor_attempt")) {
            assertThat(count(table, teamRows.get(table))).as("team " + table).isZero();
            assertThat(count(table, personalRows.get(table)))
                    .as("personal " + table)
                    .isZero();
            assertThat(count(table, keptRows.get(table))).as("kept " + table).isOne();
        }
    }

    @Test
    void shouldEraseATeamsMentorRowsWhenTheTeamIsDeletedAndKeepThemWhenItIsRemoved() {
        long workspace = workspace();
        UUID deleted = team(workspace);
        UUID removed = team(workspace);
        Rows deletedRows = rows(workspace, "TEAM", deleted);
        Rows removedRows = rows(workspace, "TEAM", removed);
        Rows personalRows = rows(workspace, "PERSONAL", null);
        owner.update("INSERT INTO mentor_team_owner(workspace_id, team_id) VALUES (?, ?)", workspace, deleted);

        owner.update("UPDATE project_team SET removed_at = now() WHERE id = ?", removed);
        owner.update("DELETE FROM project_team WHERE id = ?", deleted);

        for (String table : TABLES) {
            assertThat(count(table, deletedRows.get(table)))
                    .as("deleted team " + table)
                    .isZero();
            assertThat(count(table, removedRows.get(table)))
                    .as("removed team " + table)
                    .isOne();
            assertThat(count(table, personalRows.get(table)))
                    .as("personal " + table)
                    .isOne();
        }
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM mentor_team_owner WHERE team_id = ?", Integer.class, deleted))
                .isZero();
    }

    /**
     * Each predicate of the team policy counts. The member's own binding fails the owner kind, another team of the
     * workspace fails the team, and the team's id under another workspace fails the workspace.
     */
    @ParameterizedTest
    @ValueSource(strings = {"mentor_source", "mentor_request", "mentor_event", "mentor_attempt"})
    void shouldShowATeamsRowOnlyToItsOwnTeamBinding(String table) {
        long workspace = workspace();
        long elsewhere = workspace();
        UUID team = team(workspace);
        UUID other = team(workspace);
        UUID row = rows(workspace, "TEAM", team).get(table);

        assertThat(visible(() -> owners.ofJob(member), table, row))
                .as("the member")
                .isZero();
        assertThat(visible(() -> owners.ofTeamJob(workspace, other), table, row))
                .as("another team")
                .isZero();
        assertThat(visible(() -> owners.ofTeamJob(elsewhere, team), table, row))
                .as("another workspace")
                .isZero();
        assertThat(visible(() -> owners.ofTeamJob(workspace, team), table, row))
                .as("the team")
                .isOne();
    }

    @Test
    void shouldLetATeamBindingWriteOnlyItsOwnTeamsRows() {
        long workspace = workspace();
        UUID team = team(workspace);
        UUID other = team(workspace);
        UUID personal = rows(workspace, "PERSONAL", null).source();
        UUID question = source(new SourceRow(
                member, workspace, "APP", null, "TEAM", team, UUID.randomUUID().toString(), "m1"));

        assertThat(as(() -> owners.ofTeamJob(workspace, team), () -> request(jdbc, question, "TEAM", team, workspace)))
                .isNotNull();
        for (Supplier<UUID> write : List.<Supplier<UUID>>of(
                () -> request(jdbc, question, "TEAM", other, workspace),
                () -> request(jdbc, personal, "PERSONAL", null, null))) {
            assertThatThrownBy(() -> as(() -> owners.ofTeamJob(workspace, team), write))
                    .isInstanceOf(DataAccessException.class)
                    .rootCause()
                    .hasMessageContaining("row-level security");
        }
        assertThatThrownBy(() -> as(() -> owners.ofJob(member), () -> request(jdbc, question, "TEAM", team, workspace)))
                .as("the member's own binding")
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining("row-level security");
    }

    /**
     * A member's erasure deletes the questions that they asked a team, which their binding cannot read. The delete
     * must therefore not read a column: a filtered delete also applies the read policies and finds no team row.
     */
    @Test
    void shouldLetAMembersErasureDeleteTheirTeamQuestionsAndNoOneElses() {
        long workspace = workspace();
        UUID team = team(workspace);
        Rows asked = rows(workspace, "TEAM", team);
        long colleague = ThreadLocalRandom.current().nextLong(1_000_000, Long.MAX_VALUE);
        UUID colleagues = source(new SourceRow(
                colleague,
                workspace,
                "APP",
                null,
                "TEAM",
                team,
                "T1",
                UUID.randomUUID().toString()));

        assertThat(as(() -> owners.ofJob(member), () -> {
                    assertThat(jdbc.update("DELETE FROM mentor_request WHERE id = ?", asked.request()))
                            .as("a filtered delete")
                            .isZero();
                    return asked.request();
                }))
                .isNotNull();
        as(() -> owners.ofJob(member), () -> {
            jdbc.update("DELETE FROM mentor_event");
            jdbc.update("DELETE FROM mentor_request");
            jdbc.update("DELETE FROM mentor_source");
            return asked.source();
        });

        for (String table : TABLES) {
            assertThat(count(table, asked.get(table))).as(table).isZero();
        }
        assertThat(count("mentor_source", colleagues))
                .as("another member's question")
                .isOne();
    }

    @Test
    void shouldLockOnlyTheBoundTeamsOrderingRow() {
        long workspace = workspace();
        UUID team = team(workspace);
        UUID other = team(workspace);

        as(() -> owners.ofTeamJob(workspace, team), () -> {
            jdbc.update("INSERT INTO mentor_team_owner(workspace_id, team_id) VALUES (?, ?)", workspace, team);
            return team;
        });
        assertThatThrownBy(() -> as(() -> owners.ofTeamJob(workspace, team), () -> {
                    jdbc.update("INSERT INTO mentor_team_owner(workspace_id, team_id) VALUES (?, ?)", workspace, other);
                    return other;
                }))
                .isInstanceOf(DataAccessException.class)
                .rootCause()
                .hasMessageContaining("row-level security");
        assertThat(as(
                        () -> owners.ofJob(member),
                        () -> jdbc.queryForObject(
                                "SELECT count(*) FROM mentor_team_owner WHERE team_id = ?", Integer.class, team)))
                .isZero();
        assertThat(as(
                        () -> owners.ofTeamJob(workspace, other),
                        () -> jdbc.queryForObject(
                                "SELECT count(*) FROM mentor_team_owner WHERE team_id = ?", Integer.class, team)))
                .isZero();
    }

    @Test
    void shouldRefuseATeamAndAnAccountBindingInOneTransaction() {
        long workspace = workspace();
        UUID team = team(workspace);
        var transaction = new TransactionTemplate(transactions);

        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
                    owners.ofJob(member);
                    owners.ofTeamJob(workspace, team);
                }))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
                    owners.ofTeamJob(workspace, team);
                    owners.ofJob(member);
                }))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> transaction.executeWithoutResult(status -> {
                    owners.ofTeamJob(workspace, team);
                    owners.ofTeamJob(workspace, UUID.randomUUID());
                }))
                .isInstanceOf(IllegalStateException.class);
    }

    private void refused(String table, Runnable write, String constraint) {
        assertThatThrownBy(write::run)
                .as("%s refuses through %s", table, constraint)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("\"" + constraint + "\"");
    }

    /** One row of each table for one owner: a source, its request with one attempt, and an event. */
    private record Rows(UUID source, UUID request, UUID attempt, UUID event) {
        UUID get(String table) {
            return switch (table) {
                case "mentor_source" -> source;
                case "mentor_request" -> request;
                case "mentor_attempt" -> attempt;
                case "mentor_event" -> event;
                default -> throw new IllegalArgumentException(table);
            };
        }
    }

    private Rows rows(long workspace, String ownerKind, @Nullable UUID team) {
        Long teamWorkspace = team == null ? null : workspace;
        UUID source = team == null
                ? source(new SourceRow(
                        member,
                        workspace,
                        "SLACK",
                        7L,
                        ownerKind,
                        null,
                        "D1",
                        UUID.randomUUID().toString()))
                : source(new SourceRow(
                        member,
                        workspace,
                        "APP",
                        null,
                        ownerKind,
                        team,
                        "T1",
                        UUID.randomUUID().toString()));
        UUID request = request(owner, source, ownerKind, team, teamWorkspace);
        return new Rows(
                source, request, attempt(request, ownerKind, team, teamWorkspace), event(workspace, ownerKind, team));
    }

    /** One row of the table, with the given owner columns; every other column is valid. */
    private UUID insert(String table, String ownerKind, @Nullable UUID team, @Nullable Long workspace) {
        long home = workspace == null ? workspace() : workspace;
        return switch (table) {
            case "mentor_source" ->
                source(new SourceRow(
                        member,
                        home,
                        "SLACK",
                        7L,
                        ownerKind,
                        team,
                        "D1",
                        UUID.randomUUID().toString()));
            case "mentor_request" -> request(owner, personalSource(home), ownerKind, team, workspace);
            case "mentor_attempt" ->
                attempt(request(owner, personalSource(home), "PERSONAL", null, null), ownerKind, team, workspace);
            case "mentor_event" ->
                workspace == null ? messageEvent(home, ownerKind, team) : event(home, ownerKind, team);
            default -> throw new IllegalArgumentException(table);
        };
    }

    private UUID personalSource(long workspace) {
        return source(new SourceRow(
                member,
                workspace,
                "SLACK",
                7L,
                "PERSONAL",
                null,
                "D1",
                UUID.randomUUID().toString()));
    }

    /** A source row: every argument is a column, so a test can write any combination of them. */
    private record SourceRow(
            long account,
            long workspace,
            String transport,
            @Nullable Long binding,
            String ownerKind,
            @Nullable UUID team,
            String container,
            String message) {}

    private UUID source(SourceRow row) {
        UUID source = UUID.randomUUID();
        owner.update(
                """
                INSERT INTO mentor_source(id, account_id, binding_id, workspace_id, container_id, native_message_id,
                    producer, revision, state, transport, owner_kind, team_id)
                VALUES (?, ?, ?, ?, ?, ?, 'MENTOR', '1700000000.000100', 'LIVE', ?, ?, ?)
                """,
                source,
                row.account(),
                row.binding(),
                row.workspace(),
                row.container(),
                row.message(),
                row.transport(),
                row.ownerKind(),
                row.team());
        return source;
    }

    private UUID request(
            JdbcTemplate as, UUID source, String ownerKind, @Nullable UUID team, @Nullable Long workspace) {
        UUID request = UUID.randomUUID();
        as.update("""
                INSERT INTO mentor_request(id, account_id, source_id, version, state, audience_transport,
                    audience_container_id, scope_account_generation, scope_reader_epoch, scope_consent_epoch,
                    scope_authority, opened_at, deadline, admitted_revision, admitted_source_ref, delivery_generation,
                    owner_kind, team_id, workspace_id)
                VALUES (?, ?, ?, 1, 'OPEN', 'APP', 'T1', 1, 1, 1, 'PERSONAL', now(), now() + interval '1 hour',
                    '1700000000.000100', 'app-message:1', 0, ?, ?, ?)
                """, request, member, source, ownerKind, team, workspace);
        return request;
    }

    private UUID attempt(UUID request, String ownerKind, @Nullable UUID team, @Nullable Long workspace) {
        UUID attempt = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_attempt(id, account_id, request_id, request_version, work_class, state, claims,
                    lease_epoch, due_at, deadline, created_at, owner_kind, team_id, workspace_id)
                SELECT ?, account_id, id, 1, 'INTERACTIVE', 'QUEUED', 0, 0, now(), now() + interval '1 hour', now(),
                    ?, ?, ? FROM mentor_request WHERE id = ?
                """, attempt, ownerKind, team, workspace, request);
        return attempt;
    }

    /** A sealed review's event, the only event that a team owns. */
    private UUID event(long workspace, String ownerKind, @Nullable UUID team) {
        UUID event = UUID.randomUUID();
        owner.update(
                """
                INSERT INTO mentor_event(id, account_id, kind, disposition, workspace_id, review_id, job_id,
                    admission_digest, occurred_at, received_at, owner_kind, team_id)
                VALUES (?, ?, 'REVIEW_SEALED', 'PENDING', ?, ?, ?, ?, now(), now(), ?, ?)
                """, event, member, workspace, review(workspace), UUID.randomUUID(), "a".repeat(64), ownerKind, team);
        return event;
    }

    private UUID messageEvent(long workspace, String ownerKind, @Nullable UUID team) {
        UUID event = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_event(id, account_id, binding_id, native_event_id, kind, source_id, disposition,
                    source_ref, occurred_at, received_at, owner_kind, team_id)
                VALUES (?, ?, 7, ?, 'MESSAGE', ?, 'RECORDED', 'provider-event:1', now(), now(), ?, ?)
                """, event, member, event.toString(), personalSource(workspace), ownerKind, team);
        return event;
    }

    private UUID review(long workspace) {
        Long item = owner.queryForObject(
                """
                INSERT INTO item(workspace_id, kind, source_id, created_at) VALUES (?, 'test.item', ?, now())
                RETURNING id
                """, Long.class, workspace, ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        UUID review = UUID.randomUUID();
        owner.update("""
                INSERT INTO review(id, workspace_id, item_id, kind, item_version, origin, ordered_at)
                VALUES (?, ?, ?, 'ITEM', 'test:1', 'REQUEST', now())
                """, review, workspace, item);
        return review;
    }

    private int visible(Runnable bind, String table, UUID row) {
        return as(
                bind, () -> jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE id = ?", Integer.class, row));
    }

    private <T> T as(Runnable bind, Supplier<T> work) {
        return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
            bind.run();
            return work.get();
        }));
    }

    private long workspace() {
        return Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("mentor-team-" + UUID.randomUUID()))
                .getId());
    }

    private UUID team(long workspace) {
        UUID team = UUID.randomUUID();
        owner.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Team', now())",
                team,
                workspace);
        return team;
    }

    private int count(String table, UUID id) {
        return Objects.requireNonNull(
                owner.queryForObject("SELECT count(*) FROM " + table + " WHERE id = ?", Integer.class, id));
    }
}
