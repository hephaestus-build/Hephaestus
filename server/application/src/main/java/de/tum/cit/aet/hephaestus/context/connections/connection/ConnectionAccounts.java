package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery.ConnectionView;
import java.util.List;
import java.util.Set;

/** Account references for personal data export and erasure. The stored credentials stay in Connections. */
public interface ConnectionAccounts {
    List<StoredAccount> findStoredAccounts(long workspaceId);

    List<ConnectionView> findViewsByWorkspaceId(long workspaceId);

    /** The accounts at this server that the token connections of the workspace store. */
    Set<String> findStoredAccountIds(long workspaceId, String kind, String serverUrl);

    interface StoredAccount {
        Long getConnectionId();

        String getAccountId();
    }
}
