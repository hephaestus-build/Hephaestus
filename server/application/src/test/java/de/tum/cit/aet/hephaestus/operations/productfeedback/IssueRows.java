package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionState;
import de.tum.cit.aet.hephaestus.context.commands.action.IssueActions;
import de.tum.cit.aet.hephaestus.context.commands.action.IssueActions.IssueAction;
import de.tum.cit.aet.hephaestus.platform.persistence.TimeOrderedIds;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Arranges and reads the actions that hold a report's GitHub issues. */
record IssueRows(JdbcTemplate jdbc, IssueActions actions, ReportIssues reports, TransactionTemplate transactions) {
    /** An issue that Hephaestus created and that GitHub confirmed. Later calls make later issues of the report. */
    UUID filed(UUID report, String key, IssuePlace place, @Nullable Long account) {
        return insert(report, key, reports.stored(place), account, """
                'DONE', NULL, now(), 'COMPLETED', now(), 'PRESENT', NULL, NULL
                """);
    }

    /** An action whose write is waiting, and that a restore holds because it can have written after the backup. */
    UUID heldByRestore(UUID report, String key, @Nullable IssuePlace place, @Nullable Long account) {
        return insert(report, key, place == null ? null : reports.stored(place), account, """
                'ADMITTED', '{}'::jsonb, NULL, NULL, NULL, 'NOTHING', 'PENDING', now()
                """);
    }

    /** GitHub did not confirm the refusal comment on the private issue. No public issue was attempted. */
    void unclearComment(UUID report, String key, long account) {
        insert(report, key, null, account, """
                'UNCERTAIN', NULL, now(), 'WRITE_UNCONFIRMED', now(), 'UNKNOWN', NULL, NULL
                """);
    }

    private UUID insert(UUID report, String key, @Nullable String place, @Nullable Long account, String endAndRestore) {
        UUID id = TimeOrderedIds.next();
        jdbc.update("""
                INSERT INTO agent_action (id, kind, lane_key, idempotency_key, delivery_key, subject_account_id,
                    readback_ref, attempts, max_attempts, checks, lease_epoch, next_attempt_at, created_at, updated_at,
                    wanted, wanted_revision, state, payload, ended_at, stop_reason, write_started_at, seen,
                    restore_outcome, restore_barrier_at)
                VALUES (?, 'FILE_ISSUE', ?, ?, ?, ?, ?, 1, 5, 0, 1, now(), now(), now(), 'PRESENT', 1,
                """ + endAndRestore + ")", id, IssueActionKeys.lane(report), key, "v0:" + key, account, place);
        return id;
    }

    /** The removal of an issue that may exist under this marker. */
    UUID removal(UUID report, UUID marker, IssuePlace place) {
        transactions.executeWithoutResult(status -> reports.search(report, marker, place));
        return id(IssueActionKeys.key(marker));
    }

    UUID id(String key) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT id FROM agent_action WHERE idempotency_key = ?", UUID.class, key));
    }

    List<IssueAction> of(UUID report) {
        return actions.of(List.of(report));
    }

    IssueAction get(UUID report, UUID id) {
        return of(report).stream()
                .filter(action -> action.id().equals(id))
                .findFirst()
                .orElseThrow();
    }

    IssuePlace place(IssueAction action) {
        return Objects.requireNonNull(reports.place(action.place()));
    }

    /** The removals that still run. */
    List<IssueAction> running(UUID report) {
        return of(report).stream()
                .filter(action -> action.state() == ActionState.ADMITTED || action.state() == ActionState.EXECUTING)
                .toList();
    }

    void delete(Collection<UUID> reportIds) {
        for (UUID report : reportIds)
            jdbc.update(
                    "DELETE FROM agent_action WHERE kind = 'FILE_ISSUE' AND split_part(lane_key, ':', 2) = ?",
                    report.toString());
    }
}
