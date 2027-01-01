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

    @Transactional(readOnly = true)
    public double oldestOverdueSeconds() {
        return jdbc.sql("""
            SELECT COALESCE(EXTRACT(EPOCH FROM CURRENT_TIMESTAMP-min(erase_after)),0)
            FROM organization WHERE state='ERASING' AND erase_after <= CURRENT_TIMESTAMP AND NOT first_organization
            """).query(Double.class).single();
    }

    public void markRestored() {
        if (jdbc.sql("""
                    UPDATE organization SET state='ERASING',erase_after=CURRENT_TIMESTAMP,version=version+1
                    WHERE id=current_organization() AND NOT first_organization
                    """).update() != 1) throw new IllegalStateException("Cannot restore this organization erasure");
    }

    public boolean due() {
        return jdbc.sql("""
            SELECT id FROM organization WHERE id=current_organization() AND NOT first_organization
                AND state='ERASING' AND erase_after <= CURRENT_TIMESTAMP FOR UPDATE
            """).query(Long.class).optional().isPresent();
    }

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

    public boolean finish() {
        return jdbc.sql("SELECT finish_organization_erasure()")
                .query(Boolean.class)
                .single();
    }
}
