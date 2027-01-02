package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Reservations have no workspace data and survive workspace deletion. */
@WorkspaceAgnostic("Instance-wide DNS namespace reservations")
@Transactional(readOnly = true)
public interface WorkspaceSlugReservationRepository
        extends Repository<WorkspaceSlugReservation, WorkspaceSlugReservation.Key> {
    boolean existsByIdSlug(String slug);

    /** Removes a reservation's plaintext; the caller reserves its {@link WorkspaceNamespaceReservation} token. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = "DELETE FROM workspace_slug_reservation WHERE slug = :slug", nativeQuery = true)
    int release(@Param("slug") String slug);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(
            value = "INSERT INTO workspace_slug_reservation (slug) VALUES (:slug) ON CONFLICT DO NOTHING",
            nativeQuery = true)
    int reserve(@Param("slug") String slug);
}
