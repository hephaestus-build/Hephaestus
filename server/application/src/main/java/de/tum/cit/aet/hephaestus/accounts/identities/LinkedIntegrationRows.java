package de.tum.cit.aet.hephaestus.accounts.identities;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.IntegrationTable;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.IntegrationTables;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** AccountService holds the active links and has flushed the disabled link. A retry removes no additional rows. */
@Repository
@ConditionalOnServerRole
public class LinkedIntegrationRows {
    private final JdbcTemplate jdbc;
    private final List<String> deletes;

    public LinkedIntegrationRows(JdbcTemplate jdbc, List<IntegrationTables> integrations) {
        this.jdbc = jdbc;
        deletes = integrations.stream()
                .flatMap(integration -> integration.tables().stream())
                .filter(table -> table.owner() == IntegrationTable.Owner.LINK)
                .map(IntegrationTable::table)
                .sorted()
                .map(table -> "DELETE FROM \"" + table.replace(".", "\".\"") + "\" WHERE identity_id=?")
                .toList();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic(
            "Unlink removes only the account's disabled identity across all its workspaces in this organization")
    public void delete(long identityId) {
        if (deletes.isEmpty()) return;
        String link = jdbc.queryForObject("""
            SELECT set_config('hephaestus.unlink_identity', id::text, true) FROM public.identity
            WHERE id=? AND disabled_at IS NOT NULL AND NULLIF(pg_catalog.current_setting('hephaestus.owner_workspace',true),'') IS NULL
                AND coalesce(public.current_owner_account(),account_id)=account_id
            """, String.class, identityId);
        if (link == null) throw new IllegalStateException("Unlink needs a disabled identity");
        for (String delete : deletes) jdbc.update(delete, identityId);
        jdbc.queryForObject("SELECT set_config('hephaestus.unlink_identity','',true)", String.class);
    }
}
