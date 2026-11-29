package de.tum.cit.aet.hephaestus.practices.review;

import de.tum.cit.aet.hephaestus.practices.spi.ReviewAudience;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Team reviews as the first writer will record them. No writer records a {@code TEAM} audience yet, so a test gives an
 * existing review its audience the one time that the audience guard allows: a review without one gains one once.
 */
public final class TeamReviewRows {
    private final JdbcClient jdbc;

    public TeamReviewRows(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** A new team of the workspace, with {@code member} as its member. */
    public UUID team(long workspaceId, long member) {
        UUID team = UUID.randomUUID();
        jdbc.sql("INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (:id, :ws, :name, now())")
                .param("id", team)
                .param("ws", workspaceId)
                .param("name", team.toString())
                .update();
        jdbc.sql("INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (:id, :ws, :team, :account, now())")
                .param("id", UUID.randomUUID())
                .param("ws", workspaceId)
                .param("team", team)
                .param("account", member)
                .update();
        return team;
    }

    /** Gives {@code review} the audience of {@code team}. */
    public void readBy(UUID review, UUID team) {
        audience(review, ReviewAudience.TEAM, team);
    }

    /** Gives {@code review} an audience, with the kind of version an item review has. */
    public void audience(UUID review, ReviewAudience audience, @Nullable UUID team) {
        jdbc.sql("UPDATE review SET version_kind = 'ITEM_REVISION', audience = :audience, audience_team_id = :team"
                        + " WHERE id = :id")
                .param("audience", audience.name())
                .param("team", team)
                .param("id", review)
                .update();
    }
}
