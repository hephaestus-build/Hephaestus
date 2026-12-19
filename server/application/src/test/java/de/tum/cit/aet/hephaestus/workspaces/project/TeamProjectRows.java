package de.tum.cit.aet.hephaestus.workspaces.project;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;

/** The rows around a team project: what no route writes yet is written with SQL, and every effect is read back. */
public final class TeamProjectRows {

    private final JdbcTemplate jdbc;

    public TeamProjectRows(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void teamMentoring(long workspace, boolean enabled) {
        jdbc.update("UPDATE workspace SET team_mentor_enabled = ? WHERE id = ?", enabled, workspace);
    }

    public UUID team(long workspace, String name, long... accounts) {
        UUID team = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, ?, now())",
                team,
                workspace,
                name);
        for (long account : accounts) {
            jdbc.update(
                    "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                            + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                    workspace,
                    team,
                    account);
        }
        return team;
    }

    List<@Nullable Long> members(UUID team) {
        return jdbc.queryForList(
                "SELECT account_id FROM project_team_member WHERE team_id = ? ORDER BY account_id", Long.class, team);
    }

    Instant joinedAt(UUID team, long account) {
        return Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT joined_at FROM project_team_member WHERE team_id = ? AND account_id = ?",
                        Timestamp.class,
                        team,
                        account))
                .toInstant();
    }

    Instant databaseTime() {
        return Objects.requireNonNull(jdbc.queryForObject("SELECT clock_timestamp()", Timestamp.class))
                .toInstant();
    }

    long memberRemovalFacts(long workspace, UUID team, long account) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM privacy_journal WHERE kind = 'TEAM_MEMBER_REMOVED' AND refs ="
                        + " jsonb_build_object('workspaceId', ?::bigint, 'teamId', ?::text, 'accountId', ?::bigint)",
                Long.class,
                workspace,
                team.toString(),
                account));
    }

    public long item(long workspace, UUID team) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO team_item(workspace_id, team_id, kind, created_at) VALUES (?, ?, 'team.board', now())"
                        + " RETURNING id",
                Long.class,
                workspace,
                team));
    }

    UUID version(long workspace, long item, int sequence, long submitter, String expiresIn) {
        UUID version = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,"
                        + " request_key, state, expires_at) VALUES (?, ?, ?, ?, ?, now(), gen_random_uuid(),"
                        + " 'AVAILABLE', clock_timestamp() + CAST(? AS interval))",
                version,
                workspace,
                item,
                sequence,
                submitter,
                expiresIn);
        return version;
    }

    List<@Nullable String> versionStates(long workspace, long item) {
        return jdbc.queryForList(
                "SELECT state FROM team_item_version WHERE workspace_id = ? AND item_id = ? ORDER BY sequence_number",
                String.class,
                workspace,
                item);
    }

    boolean removed(UUID team) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT removed_at IS NOT NULL FROM project_team WHERE id = ?", Boolean.class, team));
    }

    long teams(long workspace) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT count(*) FROM project_team WHERE workspace_id = ?", Long.class, workspace));
    }

    /** The team's audit rows, oldest first. */
    List<Map<String, @Nullable Object>> audit(UUID team) {
        return jdbc.queryForList(
                "SELECT workspace_id, action, old_value, new_value FROM config_audit_event"
                        + " WHERE entity_type = 'TEAM_PROJECT' AND entity_id = ? ORDER BY occurred_at, id",
                team.toString());
    }

    long removalFacts(long workspace, UUID team) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM privacy_journal WHERE kind = 'TEAM_REMOVED'"
                        + " AND refs = jsonb_build_object('workspaceId', ?::bigint, 'teamId', ?::text)",
                Long.class,
                workspace,
                team.toString()));
    }
}
