package de.tum.cit.aet.hephaestus.operations.installation.settings;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("Each organization chooses whether to publish statistics")
@Transactional(readOnly = true)
interface PublicUsageChoiceRepository extends JpaRepository<PublicUsageChoice, Long> {
    /** The organization’s choice under a write lock, for a short change of the public usage page. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM PublicUsageChoice s WHERE s.organizationId = :id")
    Optional<PublicUsageChoice> lockById(@Param("id") long id);

    /** The saved switch of the public usage page, or null when no admin saved one; a plain read of one column. */
    @Query(
            value =
                    "SELECT public_usage_allowed FROM public_usage_policy WHERE organization_id = current_organization()",
            nativeQuery = true)
    @Nullable
    Boolean readPublicUsageAllowed();

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(
            value =
                    "INSERT INTO public_usage_policy (organization_id, version) VALUES (current_organization(), 0) ON CONFLICT (organization_id) DO NOTHING",
            nativeQuery = true)
    int insertIfMissing();
}
