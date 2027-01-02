package de.tum.cit.aet.hephaestus.organizations.organization;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.OrganizationErasureState;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
@WorkspaceAgnostic("The deadline and the final erasure belong to the organization")
@Transactional(propagation = Propagation.MANDATORY)
class OrganizationErasureStatus implements OrganizationErasureState {
    private final JdbcClient jdbc;

    @Transactional(readOnly = true)
    @Override
    public double oldestOverdueSeconds() {
        return jdbc.sql("""
            SELECT COALESCE(EXTRACT(EPOCH FROM CURRENT_TIMESTAMP-min(erase_after)),0)
            FROM organization WHERE state='ERASING' AND erase_after <= CURRENT_TIMESTAMP AND NOT first_organization
            """).query(Double.class).single();
    }

    @Override
    public void markRestored() {
        if (jdbc.sql("""
                    UPDATE organization SET state='ERASING',erase_after=CURRENT_TIMESTAMP,version=version+1
                    WHERE id=current_organization() AND NOT first_organization
                    """).update() != 1) throw new IllegalStateException("Cannot restore this organization erasure");
    }

    @Override
    public boolean due() {
        return jdbc.sql("""
            SELECT id FROM organization WHERE id=current_organization() AND NOT first_organization
                AND state='ERASING' AND erase_after <= CURRENT_TIMESTAMP FOR UPDATE
            """).query(Long.class).optional().isPresent();
    }

    @Override
    public boolean finish() {
        return jdbc.sql("SELECT finish_organization_erasure()")
                .query(Boolean.class)
                .single();
    }
}
