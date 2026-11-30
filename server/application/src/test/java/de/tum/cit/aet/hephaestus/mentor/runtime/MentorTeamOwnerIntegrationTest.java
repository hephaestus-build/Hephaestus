package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentor.adapter.MentorWorkspaceCleanup;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspacePurgeContributor;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.aop.support.AopUtils;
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

    @Autowired
    private List<WorkspacePurgeContributor> purges;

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
        // A child row in another workspace also misses its parent's team key, and either refusal can report first.
        assertThatThrownBy(() -> insert(table, "TEAM", team, other))
                .as("%s refuses a team of another workspace", table)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageMatching("(?s).*\"sfk_" + table + "_(?:source_|request_)?team\".*");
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
                () -> source(new SourceRow(member, workspace, "SLACK", null, "PERSONAL", null, thread, message)),
                "ck_mentor_source_shape");
        refused(
                "app",
                () -> source(new SourceRow(member, workspace, "APP", 7L, "TEAM", team, thread, message)),
                "ck_mentor_source_shape");
        refused(
                "email",
                () -> source(new SourceRow(member, workspace, "EMAIL", null, "PERSONAL", null, thread, message)),
                "ck_mentor_source_transport");
        // mentor_source_owner looks a Slack message up for a person, so it can never return a team's asker.
        refused(
                "a team's Slack message",
                () -> source(new SourceRow(member, workspace, "SLACK", 7L, "TEAM", team, thread, message)),
                "ck_mentor_source_team_transport");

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

    /**
     * A foreign key ignores row-level security, so each reference names its parent's owner. No row points to a parent
     * of another person or team, and no delete or cascade crosses owners.
     */
    @Test
    void shouldRefuseARowWhoseParentBelongsToAnotherOwner() {
        long workspace = workspace();
        UUID team = team(workspace);
        UUID otherTeam = team(workspace);
        // Every parent is new, so a row's own unique keys cannot refuse it before its owner keys do.
        UUID personalSource = personalSource(workspace);
        UUID otherTeamSource = teamSource(workspace, otherTeam);
        UUID teamSource = teamSource(workspace, team);
        UUID teamEventSource = teamSource(workspace, team);
        UUID eventSource = personalSource(workspace);
        UUID personalRequest = personalRequest(workspace);
        UUID otherTeamRequest = teamRequest(otherTeam);
        UUID teamRequest = teamRequest(team);
        UUID teamEventRequest = teamRequest(team);

        crossesOwners(
                "a team request of a person's source", () -> request(owner, personalSource, "TEAM", team, workspace));
        crossesOwners(
                "a team request of another team's source",
                () -> request(owner, otherTeamSource, "TEAM", team, workspace));
        crossesOwners("a team attempt of a person's request", () -> attempt(personalRequest, "TEAM", team, workspace));
        crossesOwners(
                "a team attempt of another team's request", () -> attempt(otherTeamRequest, "TEAM", team, workspace));
        crossesOwners("a person's request of a team source", () -> request(owner, teamSource, "PERSONAL", null, null));
        crossesOwners("a person's attempt of a team request", () -> attempt(teamRequest, "PERSONAL", null, null));
        crossesOwners("a person's event of a team source", () -> messageEvent(teamEventSource, null, "PERSONAL", null));
        crossesOwners(
                "a person's event of a team request",
                () -> messageEvent(eventSource, teamEventRequest, "PERSONAL", null));
    }

    @Test
    void shouldKeepAnAppQuestionDuringSlackDisconnect() {
        long workspace = workspace();
        UUID team = team(workspace);
        Rows question = rows(workspace, "TEAM", team);
        Rows slack = rows(workspace, "PERSONAL", null);

        new TransactionTemplate(transactions).executeWithoutResult(status -> cleanup.eraseSlackRows(workspace));

        for (String table : List.of("mentor_source", "mentor_request", "mentor_attempt")) {
            assertThat(count(table, slack.get(table))).as("Slack " + table).isZero();
            assertThat(count(table, question.get(table))).as("team " + table).isOne();
        }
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

    /**
     * A purge erases the mentor rows before it deletes the project teams. The mentor purge locks sources by id, as a
     * member's erasure does. The team deletion's cascade, in no fixed order, then finds no row that a member's erasure
     * locks, so the two cannot deadlock.
     */
    @Test
    void shouldEraseTheMentorRowsBeforeAPurgeDeletesTheProjectTeams() {
        var order = purges.stream()
                .map(contributor -> AopUtils.getTargetClass(contributor).getSimpleName())
                .toList();

        assertThat(order.indexOf("MentorWorkspaceCleanup"))
                .isNotNegative()
                .isLessThan(order.indexOf("ProjectTeamLifecycleAdapter"));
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
        UUID personal = rows(workspace, "PERSONAL", null).get(table);

        assertThat(visible(() -> owners.ofTeamJob(workspace, team), table, personal))
                .as("a person's row")
                .isZero();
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
     * must therefore not read a column: a filtered delete also applies the read policies and finds no team row. A
     * team's sealed review names no person, so it stays.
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

        for (String table : List.of("mentor_source", "mentor_request", "mentor_attempt")) {
            assertThat(count(table, asked.get(table))).as(table).isZero();
        }
        assertThat(count("mentor_event", asked.event()))
                .as("the team's sealed review")
                .isOne();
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

    /** A person's rows when the team is null, and otherwise the team's: its member's app question. */
    private Rows rows(long workspace, String ownerKind, @Nullable UUID team) {
        Long teamWorkspace = team == null ? null : workspace;
        UUID source = team == null ? personalSource(workspace) : teamSource(workspace, team);
        UUID request = request(owner, source, ownerKind, team, teamWorkspace);
        return new Rows(
                source, request, attempt(request, ownerKind, team, teamWorkspace), event(workspace, ownerKind, team));
    }

    /**
     * One row of the table, with the given owner columns; every other column is valid. A team row's parent is the
     * team's, in the team's workspace, and every other row's parent is a person's, so only the row's own owner columns
     * can refuse it.
     */
    private UUID insert(String table, String ownerKind, @Nullable UUID team, @Nullable Long workspace) {
        long home = workspace == null ? workspace() : workspace;
        @Nullable UUID asTeam = ownerKind.equals("TEAM") ? team : null;
        return switch (table) {
            case "mentor_source" ->
                source(new SourceRow(
                        member,
                        home,
                        ownerKind.equals("TEAM") ? "APP" : "SLACK",
                        ownerKind.equals("TEAM") ? null : 7L,
                        ownerKind,
                        team,
                        "D1",
                        UUID.randomUUID().toString()));
            case "mentor_request" ->
                request(
                        owner,
                        asTeam != null ? teamSource(teamWorkspace(asTeam), asTeam) : personalSource(home),
                        ownerKind,
                        team,
                        workspace);
            case "mentor_attempt" ->
                attempt(asTeam != null ? teamRequest(asTeam) : personalRequest(home), ownerKind, team, workspace);
            case "mentor_event" ->
                workspace == null
                        ? messageEvent(personalSource(home), null, ownerKind, team)
                        : event(home, ownerKind, team);
            default -> throw new IllegalArgumentException(table);
        };
    }

    private UUID teamSource(long workspace, UUID team) {
        return source(new SourceRow(
                member,
                workspace,
                "APP",
                null,
                "TEAM",
                team,
                "T1",
                UUID.randomUUID().toString()));
    }

    private UUID teamRequest(UUID team) {
        long workspace = teamWorkspace(team);
        return request(owner, teamSource(workspace, team), "TEAM", team, workspace);
    }

    private UUID personalRequest(long workspace) {
        return request(owner, personalSource(workspace), "PERSONAL", null, null);
    }

    private long teamWorkspace(UUID team) {
        return Objects.requireNonNull(
                owner.queryForObject("SELECT workspace_id FROM project_team WHERE id = ?", Long.class, team));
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

    /** A sealed review's event, the only event that a team owns. A team's event names no person. */
    private UUID event(long workspace, String ownerKind, @Nullable UUID team) {
        UUID event = UUID.randomUUID();
        owner.update(
                """
                INSERT INTO mentor_event(id, account_id, kind, disposition, workspace_id, review_id, job_id,
                    admission_digest, occurred_at, received_at, owner_kind, team_id)
                VALUES (?, ?, 'REVIEW_SEALED', 'PENDING', ?, ?, ?, ?, now(), now(), ?, ?)
                """,
                event,
                ownerKind.equals("TEAM") ? null : member,
                workspace,
                review(workspace),
                UUID.randomUUID(),
                "a".repeat(64),
                ownerKind,
                team);
        return event;
    }

    /** A provider event of the source, linked to the request when one is given. */
    private UUID messageEvent(UUID source, @Nullable UUID request, String ownerKind, @Nullable UUID team) {
        UUID event = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_event(id, account_id, binding_id, native_event_id, kind, source_id, request_id,
                    disposition, source_ref, occurred_at, received_at, owner_kind, team_id)
                VALUES (?, ?, 7, ?, 'MESSAGE', ?, ?, 'RECORDED', 'provider-event:1', now(), now(), ?, ?)
                """, event, member, event.toString(), source, request, ownerKind, team);
        return event;
    }

    private void crossesOwners(String row, Supplier<UUID> write) {
        assertThatThrownBy(write::get)
                .as("%s refers to a parent of another owner", row)
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("\"sfk_mentor_");
    }

    private UUID review(long workspace) {
        Long item = owner.queryForObject(
                """
                INSERT INTO item(workspace_id, kind, source_id, created_at) VALUES (?, 'test.item', ?, now())
                RETURNING id
                """, Long.class, workspace, ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        UUID review = UUID.randomUUID();
        owner.update("""
                INSERT INTO review(id, workspace_id, item_id, kind, item_version, origin, ordered_at, version_kind, audience)
                VALUES (?, ?, ?, 'ITEM', 'test:1', 'REQUEST', now(), 'ITEM_REVISION', 'PERSONAL')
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
