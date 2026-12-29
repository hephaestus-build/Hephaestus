package de.tum.cit.aet.hephaestus.delivery.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RunningActions;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
import java.util.Collection;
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
    public boolean anyRunningByKey(Collection<String> idempotencyKeys) {
        return !idempotencyKeys.isEmpty()
                && Boolean.TRUE.equals(jdbc.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM agent_action WHERE idempotency_key = ANY (?) AND ended_at IS NULL)",
                        Boolean.class,
                        new SqlArrayValue("text", idempotencyKeys.toArray())));
    }

    @Override
    public boolean sendingSlackMessage(long accountId, Duration limit) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM agent_action WHERE subject_account_id=? AND kind='SLACK_POST'
                  AND wanted='PRESENT' AND state='EXECUTING' AND created_at+make_interval(secs=>?)>clock_timestamp())
                """, Boolean.class, accountId, limit.toSeconds()));
    }
}
