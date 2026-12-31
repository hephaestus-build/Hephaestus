package de.tum.cit.aet.hephaestus.work.integrations.github.repository.collaborator;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Repository for repository collaborator records.
 *
 * <p>Collaborators are shared mirror rows of a repository. Reads key on the repository, except
 * {@code findCollaboratingUsersByOrganizationAndPermissions}, which names its own reason.
 */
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
            AND c.user.providerId = :providerId
            AND c.user.nativeId IN :nativeIds
            AND c.permission IN :permissions
            GROUP BY c.repository.id
            HAVING COUNT(DISTINCT c.user.nativeId) = :readers
        """)
    List<Long> findReadByAll(
            @Param("repositoryIds") Collection<Long> repositoryIds,
            @Param("providerId") long providerId,
            @Param("nativeIds") Collection<Long> nativeIds,
            @Param("permissions") Collection<RepositoryCollaborator.Permission> permissions,
            @Param("readers") long readers);

    /**
     * The people who collaborate with {@code permissions} on the organization's repositories. An erased person is left
     * out, as from every roster (#6185).
     */
    @WorkspaceAgnostic(
            "GitLab team sync reads the collaborators of one organization's shared repositories, taken from the sync")
    @Query("""
            SELECT DISTINCT u FROM RepositoryCollaborator c
            JOIN c.user u
            WHERE c.repository.organization.login = :orgLogin
            AND c.repository.organization.nativeId = :orgNativeId
            AND c.repository.organization.providerId = :providerId
            AND c.repository.providerId = :providerId
            AND u.providerId = :providerId
            AND c.permission IN :permissions
            AND FUNCTION('person_identity_erased', u.providerId, CAST(u.nativeId AS String), '') = FALSE
        """)
    List<User> findCollaboratingUsersByOrganizationAndPermissions(
            @Param("orgLogin") String orgLogin,
            @Param("orgNativeId") long orgNativeId,
            @Param("providerId") long providerId,
            @Param("permissions") List<RepositoryCollaborator.Permission> permissions);
}
