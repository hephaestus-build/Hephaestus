package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.collaborator;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface RepositoryCollaboratorRepository
        extends JpaRepository<RepositoryCollaborator, RepositoryCollaborator.Id> {
    @Query("SELECT c FROM RepositoryCollaborator c WHERE c.repository.id = :repositoryId AND c.user.id = :userId")
    Optional<RepositoryCollaborator> findByRepositoryIdAndUserId(
            @Param("repositoryId") Long repositoryId, @Param("userId") Long userId);

    List<RepositoryCollaborator> findByRepository_Id(Long repositoryId);

    @WorkspaceAgnostic("RepositoryReadAccess passes repository ids that it took from the workspace's monitored scope")
    @Query("""
            SELECT c.repository.id FROM RepositoryCollaborator c
            WHERE c.repository.id IN :repositoryIds
            AND c.user.serverId = :serverId
            AND c.user.nativeId IN :nativeIds
            AND c.permission IN :permissions
            GROUP BY c.repository.id
            HAVING COUNT(DISTINCT c.user.nativeId) = :readers
        """)
    List<Long> findReadByAll(
            @Param("repositoryIds") Collection<Long> repositoryIds,
            @Param("serverId") long serverId,
            @Param("nativeIds") Collection<Long> nativeIds,
            @Param("permissions") Collection<String> permissions,
            @Param("readers") long readers);
}
