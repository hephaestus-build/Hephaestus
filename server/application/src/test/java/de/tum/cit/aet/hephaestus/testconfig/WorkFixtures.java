package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.work.api.ItemImports;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.util.Objects;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Select work through the same connection fence and item writer as a provider. */
public final class WorkFixtures {
    private WorkFixtures() {}

    public static ItemRef supply(long workspaceId,long connectionId,ItemKind kind,String nativeId,@Nullable Long parentItemId) {
        return write(jdbc -> {
            var owner = source(jdbc,workspaceId,connectionId);
            var version = jdbc.sql("""
                    SELECT lifecycle_generation,credentials_generation FROM connection
                    WHERE workspace_id=? AND id=?
                    """).params(workspaceId,connectionId)
                    .query((row,index) -> new ConnectionVersion(row.getLong(1),row.getLong(2))).single();
            return new ItemImports(jdbc).supply(owner,version,kind,nativeId,parentItemId);
        });
    }

    public static boolean withdraw(long workspaceId,long connectionId,long itemId) {
        return write(jdbc -> new ItemImports(jdbc).withdraw(source(jdbc,workspaceId,connectionId),itemId));
    }

    private static WorkspaceConnectionRef source(JdbcClient jdbc,long workspaceId,long connectionId) {
        var tool = jdbc.sql("SELECT kind FROM connection WHERE workspace_id=? AND id=?")
                .params(workspaceId,connectionId).query(String.class).single();
        // Fixtures that persisted a connection directly skipped server registration at activation.
        jdbc.sql("""
                UPDATE connection c SET server_id=s.id FROM integration_server s,workspace w
                WHERE c.workspace_id=? AND c.id=? AND c.server_id IS NULL AND w.id=c.workspace_id
                    AND s.organization_id=w.organization_id AND s.workspace_id IS NULL
                    AND s.type=c.kind AND s.server_url=c.server_url
                """).params(workspaceId,connectionId).update();
        return new WorkspaceConnectionRef(IntegrationKind.fromName(tool),workspaceId,null,connectionId);
    }

    private static <T> T write(Function<JdbcClient,T> action) {
        var jdbc=WorkspaceTestFixtures.monitorJdbc();
        if (TransactionSynchronizationManager.isActualTransactionActive()) return action.apply(JdbcClient.create(jdbc));
        var transactions=new TransactionTemplate(new DataSourceTransactionManager(Objects.requireNonNull(jdbc.getDataSource())));
        return Objects.requireNonNull(transactions.execute(status -> action.apply(JdbcClient.create(jdbc))));
    }
}
