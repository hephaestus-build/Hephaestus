package de.tum.cit.aet.hephaestus.organizations.workspaces;

import jakarta.persistence.LockModeType;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface EmergencyAccessRepository extends JpaRepository<EmergencyAccess, Long> {
    List<EmergencyAccess> findByWorkspaceIdOrderByStartedAtDesc(long workspaceId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    List<EmergencyAccess> findByWorkspaceIdAndInstanceAdminIdAndEndedAtIsNullOrderById(
            long workspaceId, long instanceAdminId);
}
