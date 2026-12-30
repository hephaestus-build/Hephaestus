package de.tum.cit.aet.hephaestus.operations.settings;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

@WorkspaceAgnostic("One choice for the instance (id = 1), in no workspace")
interface PublicUsageChoiceRepository extends JpaRepository<PublicUsageChoice, Long> {
    /** The singleton row under a write lock, for a short change of the public usage page. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM PublicUsageChoice s WHERE s.id = :id")
    Optional<PublicUsageChoice> lockById(@Param("id") long id);

    /** The saved switch of the public usage page, or null when no admin saved one; a plain read of one column. */
    @Query(value = "SELECT public_usage_allowed FROM public_usage_policy WHERE id = 1", nativeQuery = true)
    @Nullable
    Boolean readPublicUsageAllowed();

    @Modifying
    @Query(
            value = "INSERT INTO public_usage_policy (id, version) VALUES (1, 0) ON CONFLICT (id) DO NOTHING",
            nativeQuery = true)
    int insertSingletonIfMissing();
}
