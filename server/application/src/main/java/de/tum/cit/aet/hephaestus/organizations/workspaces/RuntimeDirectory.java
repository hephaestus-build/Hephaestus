package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

@Repository
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
public class RuntimeDirectory {
    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;

    /** Resolve the workspace before the callback binds its organization. */
    public Optional<Long> organizationOf(long workspace) {
        return Objects.requireNonNull(transactions.execute(status -> {
            jdbc.sql("SELECT set_config('hephaestus.runtime_callback', 'on', true)")
                    .query(String.class)
                    .single();
            return jdbc.sql("SELECT public.runtime_workspace_organization(?)")
                    .param(workspace)
                    .query(Long.class)
                    .optional();
        }));
    }
}
