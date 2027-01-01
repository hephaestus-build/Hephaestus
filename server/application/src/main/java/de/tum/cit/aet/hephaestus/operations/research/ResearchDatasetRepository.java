package de.tum.cit.aet.hephaestus.operations.research;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

/** The instant that one repeatable-read research snapshot starts from. */
@Transactional(readOnly = true)
interface ResearchDatasetRepository extends Repository<ResearchDisclosure, UUID> {
    @WorkspaceAgnostic("The current transaction time reads no workspace-owned table")
    @Query(value = "SELECT now()", nativeQuery = true)
    Instant cutoff();
}
