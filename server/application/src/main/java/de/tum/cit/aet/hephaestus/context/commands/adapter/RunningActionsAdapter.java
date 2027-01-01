package de.tum.cit.aet.hephaestus.context.commands.adapter;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.RunningActions;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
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
    @WorkspaceAgnostic("Erasure waits for the selected delivery keys in all of the person's workspaces")
    public boolean anyRunningByKey(Collection<String> idempotencyKeys) {
        return !idempotencyKeys.isEmpty()
                && Boolean.TRUE.equals(jdbc.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM agent_action WHERE idempotency_key = ANY (?) AND ended_at IS NULL)",
                        Boolean.class,
                        new SqlArrayValue("text", idempotencyKeys.toArray())));
    }
}
