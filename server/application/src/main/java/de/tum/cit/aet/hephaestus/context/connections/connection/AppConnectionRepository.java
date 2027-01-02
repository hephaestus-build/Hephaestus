package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.apps.AppConnections;
import de.tum.cit.aet.hephaestus.accounts.identities.apps.AppRegistrations.AppConnectionDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
class AppConnectionRepository implements AppConnections {
    private final JdbcClient jdbc;

    /** An installation app counts dependencies across organizations but never lists their connections. */
    @Override
    public Dependents dependents(UUID app) {
        return jdbc.sql("SELECT connections,sign_ins,linked_accounts FROM public.app_dependents(?)")
                .param(app)
                .query(Dependents.class)
                .single();
    }

    @Override
    public List<AppConnectionDTO> activeForApp(UUID app, @Nullable Long workspace) {
        return jdbc.sql("""
                SELECT c.workspace_id,c.id AS connection_id FROM connection c
                JOIN public.workspace_directory w ON w.id=c.workspace_id
                WHERE c.app_id=:app AND w.organization_id=current_organization() AND c.state='ACTIVE'
                  AND (CAST(:workspace AS bigint) IS NULL OR c.workspace_id=:workspace)
                ORDER BY c.workspace_id,c.id
                """)
                .param("app", app)
                .param("workspace", workspace)
                .query((row, index) -> new AppConnectionDTO(row.getLong(1), row.getLong(2)))
                .list();
    }
}
