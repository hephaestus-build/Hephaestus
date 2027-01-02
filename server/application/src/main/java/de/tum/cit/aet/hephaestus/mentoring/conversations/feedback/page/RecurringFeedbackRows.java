package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page;

import de.tum.cit.aet.hephaestus.context.evidence.Looked;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The recurring feedback of one person, with the answers that it rests on. */
@Repository
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class RecurringFeedbackRows {
    private final JdbcClient jdbc;
    private final OwnerScope owners;

    /** @param checks the answers that the words rest on, never empty */
    public record RecurringFeedback(
            UUID id,
            long workspace,
            long account,
            long criterion,
            String headline,
            String text,
            @Nullable String nextStep,
            Instant preparedAt,
            @Nullable Instant readAt,
            @Nullable UUID replaces,
            Set<UUID> checks) {
        public RecurringFeedback {
            checks = Set.copyOf(checks);
            if (checks.isEmpty()) throw new IllegalArgumentException("Recurring feedback rests on an answer");
        }
    }

    /** @param looked what the words can rest on beside the answers, by the {@link Looked names} of a look */
    @Transactional(propagation = Propagation.MANDATORY)
    public void add(RecurringFeedback feedback, Set<String> looked) {
        owners.keepWorkspaceJob(feedback.workspace());
        jdbc.sql("""
                INSERT INTO recurring_feedback
                    (id,workspace_id,account_id,criterion_id,headline,text,next_step,prepared_at,read_at,replaces_id,looked)
                VALUES (:id,:workspace,:account,:criterion,:headline,:text,:nextStep,:preparedAt,:readAt,:replaces,:looked)
                """)
                .param("id", feedback.id())
                .param("workspace", feedback.workspace())
                .param("account", feedback.account())
                .param("criterion", feedback.criterion())
                .param("headline", feedback.headline())
                .param("text", feedback.text())
                .param("nextStep", feedback.nextStep())
                .param("preparedAt", Timestamp.from(feedback.preparedAt()))
                .param("readAt", feedback.readAt() == null ? null : Timestamp.from(feedback.readAt()))
                .param("replaces", feedback.replaces())
                .param("looked", names(looked))
                .update();
        // In one order, so two writers that share answers cannot wait for each other.
        jdbc.sql("""
                INSERT INTO recurring_feedback_basis(workspace_id,recurring_feedback_id,check_id)
                SELECT :workspace,:feedback,c FROM unnest(CAST(:checks AS uuid[])) c ORDER BY c
                """)
                .param("workspace", feedback.workspace())
                .param("feedback", feedback.id())
                .param("checks", array(feedback.checks()))
                .update();
    }

    /**
     * @param replacedAt when newer feedback came, or null for what is current
     * @param stays false for replaced feedback that only a comment about the same answers could keep
     */
    public record OnPage(
            RecurringFeedback feedback, @Nullable Instant replacedAt, boolean stays) {}

    /** Whether the person has this feedback. */
    @Transactional(readOnly = true)
    public boolean exists(long workspace, long account, UUID id) {
        owners.keepWorkspaceJob(workspace);
        return jdbc.sql("""
                SELECT EXISTS (SELECT FROM recurring_feedback
                    WHERE workspace_id=:workspace AND account_id=:account AND id=:id)
                """)
                .param("workspace", workspace)
                .param("account", account)
                .param("id", id)
                .query(Boolean.class)
                .single();
    }

    /** Lets one answer to this feedback wait for another. False when the person has no such feedback. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean hold(long workspace, long account, UUID id) {
        owners.keepWorkspaceJob(workspace);
        return jdbc.sql("""
                SELECT id FROM recurring_feedback
                WHERE workspace_id=:workspace AND account_id=:account AND id=:id FOR NO KEY UPDATE
                """)
                .param("workspace", workspace)
                .param("account", account)
                .param("id", id)
                .query(UUID.class)
                .optional()
                .isPresent();
    }

    /** What no newer feedback replaced, newest first. */
    @Transactional
    public List<RecurringFeedback> current(long workspace, long account) {
        return rows(workspace, account, List.of()).stream()
                .filter(row -> row.replacedAt() == null)
                .map(OnPage::feedback)
                .toList();
    }

    /**
     * The current feedback and the replaced one that the person had marked before the newer one came, newest first. A
     * later answer keeps nothing: the newer feedback already stands for it. With {@code commented}, the answers that a
     * comment on the work explains, also the replaced feedback about one of them.
     */
    @Transactional
    public List<OnPage> onPage(long workspace, long account, Collection<UUID> commented) {
        return rows(workspace, account, commented);
    }

    private List<OnPage> rows(long workspace, long account, Collection<UUID> commented) {
        owners.keepWorkspaceJob(workspace);
        return jdbc.sql("""
                SELECT f.*, newer.prepared_at AS replaced_at,
                  newer.id IS NULL OR COALESCE(answer.resolution IN ('ADDRESSED','NOT_APPLICABLE'),false) AS stays,
                  ARRAY(SELECT b.check_id FROM recurring_feedback_basis b
                    WHERE b.workspace_id=f.workspace_id AND b.recurring_feedback_id=f.id) AS checks
                FROM recurring_feedback f
                LEFT JOIN recurring_feedback newer ON newer.workspace_id=f.workspace_id AND newer.replaces_id=f.id
                LEFT JOIN LATERAL (SELECT r.resolution FROM feedback_response r
                    WHERE r.workspace_id=f.workspace_id AND r.recurring_feedback_id=f.id
                      AND r.created_at<newer.prepared_at
                    ORDER BY r.created_at DESC, r.id DESC LIMIT 1) answer ON true
                WHERE f.workspace_id=:workspace AND f.account_id=:account
                  AND (newer.id IS NULL OR answer.resolution IN ('ADDRESSED','NOT_APPLICABLE')
                    OR EXISTS (SELECT 1 FROM recurring_feedback_basis b WHERE b.workspace_id=f.workspace_id
                        AND b.recurring_feedback_id=f.id AND b.check_id=ANY(CAST(:commented AS uuid[]))))
                ORDER BY f.prepared_at DESC, f.id DESC
                """)
                .param("workspace", workspace)
                .param("account", account)
                .param("commented", array(commented))
                .query((row, _) -> {
                    var replaced = row.getTimestamp("replaced_at");
                    return new OnPage(
                            feedback(row), replaced == null ? null : replaced.toInstant(), row.getBoolean("stays"));
                })
                .list();
    }

    /** Keeps the first time that the person opened the page with this feedback. */
    @Transactional
    public void read(long workspace, long account, Collection<UUID> shown, Instant at) {
        if (shown.isEmpty()) return;
        owners.keepWorkspaceJob(workspace);
        jdbc.sql("""
                UPDATE recurring_feedback SET read_at=:at
                WHERE workspace_id=:workspace AND account_id=:account AND id IN (:ids) AND read_at IS NULL
                """)
                .param("at", Timestamp.from(at))
                .param("workspace", workspace)
                .param("account", account)
                .param("ids", shown)
                .update();
    }

    @WorkspaceAgnostic("Retention finds the workspaces first; each workspace deletes in its own transaction")
    @Transactional(readOnly = true)
    public List<Long> workspacesWithExpired(Instant cutoff) {
        return jdbc.sql("SELECT w FROM public.workspaces_with_expired_recurring_feedback(:cutoff) w")
                .param("cutoff", Timestamp.from(cutoff))
                .query((row, _) -> row.getLong(1))
                .list();
    }

    @Transactional
    public int deleteExpired(long workspace, Instant cutoff) {
        owners.keepWorkspaceJob(workspace);
        return jdbc.sql("DELETE FROM recurring_feedback WHERE workspace_id=:workspace AND prepared_at<=:cutoff")
                .param("workspace", workspace)
                .param("cutoff", Timestamp.from(cutoff))
                .update();
    }

    /** Deletes the feedback of everybody in the workspace that can rest on one of these looks. */
    @Transactional
    public int deleteResting(long workspace, Set<String> looked) {
        owners.keepWorkspaceJob(workspace);
        return jdbc.sql("DELETE FROM recurring_feedback WHERE workspace_id=:workspace AND looked && :looked")
                .param("workspace", workspace)
                .param("looked", names(looked))
                .update();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public int deleteWorkspace(long workspace) {
        owners.keepWorkspaceJob(workspace);
        return jdbc.sql("DELETE FROM recurring_feedback WHERE workspace_id=:workspace")
                .param("workspace", workspace)
                .update();
    }

    private static SqlArrayValue names(Set<String> looked) {
        return new SqlArrayValue("text", looked.toArray());
    }

    private static String array(Collection<UUID> ids) {
        return ids.stream().map(UUID::toString).collect(Collectors.joining(",", "{", "}"));
    }

    private static RecurringFeedback feedback(ResultSet row) throws SQLException {
        var read = row.getTimestamp("read_at");
        return new RecurringFeedback(
                row.getObject("id", UUID.class),
                row.getLong("workspace_id"),
                row.getLong("account_id"),
                row.getLong("criterion_id"),
                row.getString("headline"),
                row.getString("text"),
                row.getString("next_step"),
                row.getTimestamp("prepared_at").toInstant(),
                read == null ? null : read.toInstant(),
                row.getObject("replaces_id", UUID.class),
                Stream.of((UUID[]) row.getArray("checks").getArray()).collect(Collectors.toSet()));
    }
}
