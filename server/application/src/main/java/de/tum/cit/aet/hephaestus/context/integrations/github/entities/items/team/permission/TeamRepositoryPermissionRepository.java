package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.permission;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * Repository for team repository permission records.
 *
 * <p>Permissions are shared mirror rows with no {@code workspace_id} (ADR 0077). They are reached through their team.
 */
@Repository
@Transactional(readOnly = true)
public interface TeamRepositoryPermissionRepository
        extends JpaRepository<TeamRepositoryPermission, TeamRepositoryPermission.Id> {
    Optional<TeamRepositoryPermission> findByTeam_IdAndRepository_Id(Long teamId, Long repositoryId);
}
