package de.tum.cit.aet.hephaestus.organizations.organization;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
@WorkspaceAgnostic("The instance directory contains hosts, including the first host before any workspace exists")
interface CustomerOrganizationRepository extends JpaRepository<Organization, Long> {

    /** Serialize host allocation before testing parent and child domains, which a unique key cannot do. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Organization> findByFirstTrue();

    @Transactional(propagation = Propagation.MANDATORY)
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT o FROM CustomerOrganization o WHERE o.id = :id")
    Optional<Organization> lockById(@Param("id") long id);

    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM organization
                WHERE id <> :id AND (host = :host OR right(host, length(:host) + 1) = '.' || :host
                    OR right(:host, length(host) + 1) = '.' || host))
            """, nativeQuery = true)
    boolean overlaps(@Param("id") long id, @Param("host") String host);
}
