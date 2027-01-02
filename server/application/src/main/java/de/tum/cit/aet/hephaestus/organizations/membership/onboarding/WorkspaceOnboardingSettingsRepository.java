package de.tum.cit.aet.hephaestus.organizations.membership.onboarding;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface WorkspaceOnboardingSettingsRepository extends JpaRepository<WorkspaceOnboardingSettings, Long> {
    Optional<WorkspaceOnboardingSettings> findByWorkspaceId(Long workspaceId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("DELETE FROM WorkspaceOnboardingSettings s WHERE s.workspaceId = :workspaceId")
    int deleteByWorkspaceId(Long workspaceId);
}
