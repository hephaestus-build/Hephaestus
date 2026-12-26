package de.tum.cit.aet.hephaestus.workspaces.instance;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

@WorkspaceAgnostic("One row for the whole instance: a CHECK allows only id = 1, and the row names no workspace")
interface PublicActivityChoiceRepository extends JpaRepository<PublicActivityChoice, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM PublicActivityChoice c WHERE c.id = :id")
    Optional<PublicActivityChoice> lockById(@Param("id") long id);

    @Modifying
    @Query(
            value = "INSERT INTO public_activity_policy (id, version) VALUES (1, 0) ON CONFLICT (id) DO NOTHING",
            nativeQuery = true)
    int insertUndecidedIfMissing();
}
