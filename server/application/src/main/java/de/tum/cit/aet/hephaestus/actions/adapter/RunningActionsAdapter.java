package de.tum.cit.aet.hephaestus.actions.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RunningActions;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class RunningActionsAdapter implements RunningActions {
    private final JdbcTemplate jdbc;

    @Override
    @WorkspaceAgnostic("Erasure waits for the selected delivery keys in all of the person's workspaces")
    public boolean anyRunningByKey(Collection<String> idempotencyKeys) {
        return !idempotencyKeys.isEmpty()
                && Boolean.TRUE.equals(jdbc.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM agent_action WHERE idempotency_key = ANY (?) AND ended_at IS NULL)",
                        Boolean.class,
                        new SqlArrayValue("text", idempotencyKeys.toArray())));
    }

    @Override
    @WorkspaceAgnostic("Erasure waits for sends to this account in every workspace")
    public boolean sendingSlackMessage(long accountId, Duration limit) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM agent_action WHERE subject_account_id=? AND wanted='PRESENT'
                  AND ended_at IS NULL AND ((kind='SLACK_POST' AND state='EXECUTING')
                    OR (kind='SLACK_NOTICE' AND payload #>> '{mentor,team}' IS NOT NULL
                      AND (state='EXECUTING' OR write_started_at IS NOT NULL)))
                  AND created_at+make_interval(secs=>?)>clock_timestamp())
                """, Boolean.class, accountId, limit.toSeconds()));
    }

    @Override
    public List<ExternalDelivery> overdueSlackReplies(long accountId, Duration limit) {
        return jdbc.query(
                """
                SELECT workspace_id, payload #>> '{mentor,team}' AS team, payload->>'channelId' AS channel,
                       payload->>'messageTs' AS after_ts
                  FROM agent_action
                 WHERE subject_account_id=? AND kind='SLACK_NOTICE' AND wanted='PRESENT'
                   AND payload #>> '{mentor,team}' IS NOT NULL AND write_started_at IS NOT NULL
                   AND ended_at IS NULL AND created_at+make_interval(secs=>?)<=clock_timestamp()
                """,
                (row, index) -> new ExternalDelivery(
                        row.getLong(1),
                        SlackReplyDeletion.possible(
                                Objects.requireNonNull(row.getString(2)),
                                Objects.requireNonNull(row.getString(3)),
                                Objects.requireNonNull(row.getString(4)))),
                accountId,
                limit.toSeconds());
    }
}
