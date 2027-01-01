package de.tum.cit.aet.hephaestus.work.integrations.figma;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.connections.connection.ErasureProgress;
import de.tum.cit.aet.hephaestus.connections.integrations.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.connections.integrations.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.work.api.ItemImports;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
class FigmaConnectionDataErasure implements ConnectionDataErasure {
    private final OwnerScope owners;
    private final JdbcClient jdbc;
    private final ItemImports imports;
    private final ConversationContextLocks context;

    @Override
    public boolean covers(IntegrationKind kind) {
        return IntegrationKind.FIGMA.equals(kind);
    }

    @Override
    public Rows rows() {
        return Rows.SOURCE;
    }

    @Override
    public Set<Erased> erases(IntegrationKind kind) {
        return Set.of(Erased.WORK, Erased.CONTEXT_PERMISSIONS);
    }

    @Override
    public Set<Kept> keeps(IntegrationKind kind) {
        return Set.of();
    }

    private List<Long> files(WorkspaceConnectionRef ref) {
        return jdbc.sql(
                        "SELECT item_id FROM figma.file WHERE workspace_id=? AND connection_id=? ORDER BY item_id FOR UPDATE")
                .params(ref.workspaceId(), ref.connectionId())
                .query((row, index) -> row.getLong("item_id"))
                .list();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void hold(WorkspaceConnectionRef ref) {
        owners.keepWorkspaceJob(ref.workspaceId());
        jdbc.sql("SELECT id FROM figma.selection WHERE workspace_id=? AND connection_id=? ORDER BY id FOR UPDATE")
                .params(ref.workspaceId(), ref.connectionId())
                .query(UUID.class)
                .list();
        files(ref);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public ErasureProgress erase(WorkspaceConnectionRef ref) {
        context.requireExcluded(ref.workspaceId());
        owners.keepWorkspaceJob(ref.workspaceId());
        files(ref).forEach(item -> imports.withdraw(ref, item));
        jdbc.sql("DELETE FROM figma.member_grant WHERE workspace_id=? AND connection_id=?")
                .params(ref.workspaceId(), ref.connectionId())
                .update();
        jdbc.sql("DELETE FROM figma.selection WHERE workspace_id=? AND connection_id=?")
                .params(ref.workspaceId(), ref.connectionId())
                .update();
        return ErasureProgress.DONE;
    }
}
