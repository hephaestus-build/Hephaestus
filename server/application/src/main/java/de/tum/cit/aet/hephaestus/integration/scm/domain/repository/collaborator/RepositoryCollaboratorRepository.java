package de.tum.cit.aet.hephaestus.integration.scm.domain.repository.collaborator;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Repository for repository collaborator records.
 *
 * <p>Collaborators are shared mirror rows of a repository. Reads key on the repository, except
 * {@code findCollaboratingUsersByOrgLoginAndPermissions}, which names its own reason.
 */
public interface RepositoryCollaboratorRepository
        extends JpaRepository<RepositoryCollaborator, RepositoryCollaborator.Id> {
    @Query("SELECT c FROM RepositoryCollaborator c WHERE c.repository.id = :repositoryId AND c.user.id = :userId")
    Optional<RepositoryCollaborator> findByRepositoryIdAndUserId(
            @Param("repositoryId") Long repositoryId, @Param("userId") Long userId);

    List<RepositoryCollaborator> findByRepository_Id(Long repositoryId);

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
            AND c.repository.provider.id = :providerId
            AND c.permission IN :permissions
            AND FUNCTION('person_identity_erased', u.provider.id, CAST(u.nativeId AS String), '') = FALSE
        """)
    List<User> findCollaboratingUsersByOrgLoginAndPermissions(
            @Param("orgLogin") String orgLogin,
            @Param("providerId") Long providerId,
            @Param("permissions") List<RepositoryCollaborator.Permission> permissions);
}
