package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
@WorkspaceAgnostic("An organization erasure visits every workspace in the bound organization")
@Transactional(propagation = Propagation.MANDATORY)
class OrganizationErasureRows {
    private final JdbcClient jdbc;

    public List<Long> accounts() {
        return jdbc.sql("""
            SELECT id FROM account WHERE organization_id=current_organization() AND status <> 'DELETED' ORDER BY id
            """).query((row, index) -> row.getLong(1)).list();
    }

    public List<UUID> pendingShipments(boolean enabled) {
        return jdbc.sql("""
            SELECT entry_id FROM privacy_journal WHERE organization_id=current_organization()
              AND shipped_at IS NULL AND (requires_shipping OR ?) ORDER BY id LIMIT 100
            """)
                .param(enabled)
                .query((row, index) -> Objects.requireNonNull(row.getObject(1, UUID.class)))
                .list();
    }
}
