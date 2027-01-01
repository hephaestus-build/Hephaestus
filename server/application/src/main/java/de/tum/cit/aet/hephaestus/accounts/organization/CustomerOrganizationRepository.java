package de.tum.cit.aet.hephaestus.accounts.organization;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

@WorkspaceAgnostic("The instance directory contains hosts, including the first host before any workspace exists")
interface CustomerOrganizationRepository extends JpaRepository<Organization, Long> {

    /** Serialize host allocation before testing parent and child domains, which a unique key cannot do. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Organization> findByFirstTrue();

    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM organization
                WHERE host = :host OR right(host, length(:host) + 1) = '.' || :host OR right(:host, length(host) + 1) = '.' || host)
            """, nativeQuery = true)
    boolean overlaps(@Param("host") String host);
}
