package de.tum.cit.aet.hephaestus.organizations.workspaces;

import jakarta.persistence.LockModeType;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface EmergencyAccessRepository extends JpaRepository<EmergencyAccess, Long> {
    List<EmergencyAccess> findByWorkspaceIdOrderByStartedAtDesc(long workspaceId);

    /** A purge keeps the workspace row, so no cascade removes the reasons that the admins wrote. */
    @Modifying
    @Transactional
    @Query("DELETE FROM EmergencyAccess access WHERE access.workspaceId = :workspaceId")
    void deleteAllByWorkspaceId(long workspaceId);

    interface Actor {
        long getId();

        String getName();
    }

    /** The people who used emergency access to this workspace and still have an account. */
    @Query(value = """
            SELECT account_id AS "id", name AS "name" FROM emergency_actors(:workspaceId)
            """, nativeQuery = true)
    List<Actor> actors(long workspaceId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<EmergencyAccess> findByWorkspaceIdAndInstanceAdminIdAndEndedAtIsNullOrderById(
            long workspaceId, long instanceAdminId);
}
