package de.tum.cit.aet.hephaestus.platform.persistence;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Takes the lock of the {@link MaintenanceBarrier} for a start that records itself in its own transaction. */
@Repository
@RequiredArgsConstructor
@WorkspaceAgnostic("The barrier belongs to the database, not to a workspace")
public class MaintenanceBarrierRepository {
    private final JdbcClient jdbc;

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lifted() {
        return jdbc.sql("SELECT " + MaintenanceBarrier.LIFTED)
                .query(Boolean.class)
                .single();
    }
}
