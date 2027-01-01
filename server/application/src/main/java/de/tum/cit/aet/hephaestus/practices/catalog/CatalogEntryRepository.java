package de.tum.cit.aet.hephaestus.practices.catalog;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("The instance catalog has no workspace owner")
@Transactional(readOnly = true)
public interface CatalogEntryRepository extends JpaRepository<CatalogEntry, CatalogEntry.Id> {
    List<CatalogEntry> findByIdTypeOrderByIdSlugAsc(CatalogEntryType type);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
        UPDATE CatalogEntry entry
           SET entry.position = null, entry.updatedAt = :updatedAt
         WHERE entry.position IS NOT NULL
        """)
    int clearPositions(@Param("updatedAt") Instant updatedAt);
}
