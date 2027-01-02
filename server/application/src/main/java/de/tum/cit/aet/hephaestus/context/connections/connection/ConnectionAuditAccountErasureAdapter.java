package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Keeps connection lifecycle facts without the erased account's attribution or free text. */
@Component
@OwnerScope.StoredOwnerOperation
@ErasesColumns({"connection_audit.actor_account_id", "connection_audit.actor_ref", "connection_audit.detail"})
@RequiredArgsConstructor
public class ConnectionAuditAccountErasureAdapter {
    private final JdbcTemplate jdbc;
    private final ActorPlaces places;

    @WorkspaceAgnostic("Account erasure removes actor details from every connection of the account")
    public void eraseAccount(long accountId) {
        places.inWorkspaces((organization, workspace) -> jdbc.update(
                "UPDATE connection_audit SET actor_account_id=NULL,actor_ref=NULL,detail=NULL WHERE workspace_id=? AND actor_account_id=?",
                workspace,
                accountId));
    }
}
