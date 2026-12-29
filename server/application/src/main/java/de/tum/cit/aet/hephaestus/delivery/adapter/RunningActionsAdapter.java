package de.tum.cit.aet.hephaestus.delivery.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RunningActions;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;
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
    public Set<UUID> running(Collection<UUID> actionIds) {
        if (actionIds.isEmpty()) return Set.of();
        return Set.copyOf(jdbc.queryForList(
                "SELECT id FROM agent_action WHERE id = ANY (?) AND ended_at IS NULL",
                UUID.class,
                new SqlArrayValue("uuid", actionIds.toArray())));
    }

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
