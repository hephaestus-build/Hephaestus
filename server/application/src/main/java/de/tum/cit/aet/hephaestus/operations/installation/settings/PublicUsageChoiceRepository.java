package de.tum.cit.aet.hephaestus.operations.installation.settings;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("One row for the installation: a CHECK allows only id = 1")
@Transactional(readOnly = true)
interface PublicUsageChoiceRepository extends Repository<PublicUsageChoice, Long> {
    /** The saved switch of the Statistics page, or null when no instance admin saved one. */
    @Query(value = "SELECT public_usage_allowed FROM public_usage_policy WHERE id = 1", nativeQuery = true)
    @Nullable
    Boolean readPublicUsageAllowed();

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            INSERT INTO public_usage_policy (id, public_usage_allowed) VALUES (1, :allowed)
            ON CONFLICT (id) DO UPDATE SET public_usage_allowed = EXCLUDED.public_usage_allowed
            """, nativeQuery = true)
    void choose(@Param("allowed") boolean allowed);

    /** Forgets the choice, so the configuration decides again. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = "DELETE FROM public_usage_policy WHERE id = 1", nativeQuery = true)
    void forget();
}
