package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery.ConnectionView;
import java.util.List;

/** Account references for personal data export and erasure. The stored credentials stay in Connections. */
public interface ConnectionAccounts {
    List<StoredAccount> findStoredAccounts(long workspaceId);

    List<ConnectionView> findViewsByWorkspaceId(long workspaceId);

    List<Long> findWorkspaceIdsByStoredAccount(String kind, String serverUrl, String accountId);

    List<Long> findWorkspaceIdsOfAnotherAccount(Long[] workspaceIds, String kind, String serverUrl, String accountId);

    interface StoredAccount {
        Long getConnectionId();

        String getAccountId();
    }
}
