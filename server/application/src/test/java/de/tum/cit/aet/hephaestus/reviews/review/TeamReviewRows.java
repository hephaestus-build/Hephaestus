package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.sql.Timestamp;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Team reviews as a team's setup records them. The seeders of these tests create a review for a person, and a review
 * keeps the audience it was created with, so a test rewrites the seeded row into the one a team's setup creates.
 */
public final class TeamReviewRows {
    private final JdbcClient jdbc;

    public TeamReviewRows(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Turns the workspace's team mentoring on or off, as an admin does. While it is off, the content audience guard
     * lets nobody read a team review, so a test that reads team content turns it on first.
     */
    public void teamMentoring(long workspaceId, boolean on) {
        jdbc.sql("UPDATE workspace SET team_mentor_enabled = :on WHERE id = :ws")
                .param("on", on)
                .param("ws", workspaceId)
                .update();
    }

    /** A new team of the workspace, with {@code member} as its member. */
    public UUID team(long workspaceId, long member) {
        UUID team = UUID.randomUUID();
        jdbc.sql("INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (:id, :ws, :name, now())")
                .param("id", team)
                .param("ws", workspaceId)
                .param("name", team.toString())
                .update();
        join(workspaceId, team, member);
        return team;
    }

    public void join(long workspaceId, UUID team, long member) {
        jdbc.sql("INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (:id, :ws, :team, :account, now())")
                .param("id", UUID.randomUUID())
                .param("ws", workspaceId)
                .param("team", team)
                .param("account", member)
                .update();
    }

    /** Gives {@code review} the audience of {@code team}. */
    public void readBy(UUID review, UUID team) {
        audience(review, ReviewAudience.TEAM, team);
    }

    /** Gives {@code review} an audience, with the kind of version an item review has. */
    public void audience(UUID review, ReviewAudience audience, @Nullable UUID team) {
        audience(review, "ITEM_REVISION", audience, team);
    }

    /**
     * Gives {@code review} an audience and a kind of version. The audience guard is a trigger, so the rewrite turns
     * triggers off for its own statement only; the checks on the row still hold. Feedback written earlier keeps its old
     * audience, so give the review its audience first.
     */
    public void audience(UUID review, String versionKind, ReviewAudience audience, @Nullable UUID team) {
        // The driver sends the three statements as one implicit transaction outside a test's transaction; inside one,
        // the last statement turns the triggers back on.
        jdbc.sql("SET LOCAL session_replication_role = replica;"
                        + " UPDATE review SET version_kind = :kind, audience = :audience, audience_team_id = :team"
                        + " WHERE id = :id; SET LOCAL session_replication_role = origin")
                .param("kind", versionKind)
                .param("audience", audience.name())
                .param("team", team)
                .param("id", review)
                .update();
    }

    /**
     * Feedback of {@code review} to the developer of {@code basis}, which rests on it. A delivered row was delivered when
     * the result was recorded; a withheld one needs {@code stopReason}.
     */
    public UUID feedback(
            UUID review,
            Result basis,
            String destination,
            String state,
            @Nullable String stopReason,
            boolean delivered) {
        UUID id = feedbackRow(review, basis, destination, state, stopReason, delivered);
        basis(id, basis, 0, false);
        return id;
    }

    /**
     * Feedback like {@link #feedback}, whose basis lies across the team boundary from {@code review}. The basis trigger
     * refuses that shape for every writer (ADR 0167 decision 3), so only a test of the readers writes it. A read with a
     * {@link TeamAudience} feedback fragment looks at the basis itself and hides such a row. A read with a {@code
     * FeedbackAudience} fragment relies on the audience stored with the feedback. Only {@code READABLE} looks at the
     * sources too, and only for reviews that ended.
     */
    public UUID feedbackAcrossTheBoundary(
            UUID review,
            Result basis,
            String destination,
            String state,
            @Nullable String stopReason,
            boolean delivered) {
        UUID id = feedbackRow(review, basis, destination, state, stopReason, delivered);
        basis(id, basis, 0, true);
        return id;
    }

    /** One more basis of {@code feedback} across the team boundary, as in {@link #feedbackAcrossTheBoundary}. */
    public void basisAcrossTheBoundary(UUID feedback, Result basis, int ordinal) {
        basis(feedback, basis, ordinal, true);
    }

    private UUID feedbackRow(
            UUID review,
            Result basis,
            String destination,
            String state,
            @Nullable String stopReason,
            boolean delivered) {
        UUID id = UUID.randomUUID();
        var at = Timestamp.from(basis.getRecordedAt());
        jdbc.sql(
                        "INSERT INTO feedback(id, workspace_id, review_id, item_id,item_kind, person_account_id, destination, state,"
                                + " stop_reason, body, checks, created_at, delivered_at) VALUES (:id, :ws, :review, :item,(SELECT kind FROM item WHERE id=:item AND workspace_id=:ws),"
                                + " :developer, :destination, :state, :reason, 'Recorded feedback', '{}'::jsonb, :at, :delivered)")
                .param("id", id)
                .param("ws", basis.getWorkspaceId())
                .param("review", review)
                .param("item", basis.getItemId())
                .param("developer", Objects.requireNonNull(basis.getDeveloperId()))
                .param("destination", destination)
                .param("state", state)
                .param("reason", stopReason)
                .param("at", at)
                .param("delivered", delivered ? at : null)
                .update();
        return id;
    }

    /** A basis across the boundary is written with the triggers off for its own statement only, as in audience(). */
    private void basis(UUID feedback, Result basis, int ordinal, boolean acrossTheBoundary) {
        String insert = "INSERT INTO text_source(id, workspace_id, feedback_id, result_id, person_account_id, ordinal,"
                + " practice_id, review_id, review_audience)"
                + " SELECT :id, :ws, :feedback, r.id, :developer, :ordinal, r.practice_id, r.review_id, v.audience"
                + " FROM result r JOIN review v ON v.id = r.review_id WHERE r.id = :result";
        jdbc.sql(
                        acrossTheBoundary
                                ? "SET LOCAL session_replication_role = replica; " + insert
                                        + "; SET LOCAL session_replication_role = origin"
                                : insert)
                .param("id", UUID.randomUUID())
                .param("ws", basis.getWorkspaceId())
                .param("feedback", feedback)
                .param("result", basis.getId())
                .param("developer", Objects.requireNonNull(basis.getDeveloperId()))
                .param("ordinal", ordinal)
                .update();
    }

    /** A summary copy of {@code feedback} that the provider confirmed. */
    public void postedCopy(Result basis, UUID feedback) {
        UUID id = UUID.randomUUID();
        var at = Timestamp.from(basis.getRecordedAt());
        JdbcClient.create(PostgreSQLTestContainer.ownerJdbc())
                .sql("""
                WITH sample (id,workspace_id,feedback_id,kind,position,state,write_started_at,write_key,write_marker,external_ref,external_url,created_at,posted_at) AS (
                 VALUES (CAST(:id AS uuid),:ws,CAST(:feedback AS uuid),'SUMMARY',0,'POSTED',CAST(:at AS timestamptz),:key,:marker,:ref,:url,CAST(:at AS timestamptz),CAST(:at AS timestamptz))
                ), stored AS (
                 INSERT INTO feedback_copy (id,workspace_id,feedback_id,kind,position,created_at)
                 SELECT id,workspace_id,feedback_id,kind,position,created_at FROM sample RETURNING id
                )
                INSERT INTO comment_placement (copy_id,workspace_id,owner_id,wanted,seen,state,write_started_at,write_key,write_marker,external_ref,external_url,posted_at)
                SELECT id,workspace_id,feedback_id,'PRESENT','PRESENT',
                       state,write_started_at,write_key,write_marker,external_ref,external_url,posted_at FROM sample JOIN stored USING(id)
                """)
                .param("id", id)
                .param("ws", basis.getWorkspaceId())
                .param("feedback", feedback)
                .param("at", at)
                .param("key", id.toString())
                .param("marker", FeedbackTestMarkers.copyMarker(id))
                .param("ref", "comment-" + id)
                .param("url", "https://example.test/comment/" + id)
                .update();
    }
}
