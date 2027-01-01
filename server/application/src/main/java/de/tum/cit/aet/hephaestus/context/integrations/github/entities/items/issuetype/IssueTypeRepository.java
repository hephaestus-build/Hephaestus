package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuetype;

import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Transactional(readOnly = true)
public interface IssueTypeRepository extends JpaRepository<IssueType, Long> {
    /** The organization's row for one provider type id; the same id on another instance is another row. */
    Optional<IssueType> findByOrganizationIdAndNativeId(Long organizationId, String nativeId);

    /**
     * Find all issue types for an organization (including disabled).
     * Used for cleanup of deleted issue types during sync.
     */
    @Query("""
        SELECT it
        FROM IssueType it
        WHERE it.organization.id = :organizationId
        ORDER BY it.name ASC
        """)
    List<IssueType> findAllByOrganizationId(@Param("organizationId") Long organizationId);

    /**
     * The enabled type of this name in the nearest parent group of the organization, on the same provider instance.
     * GitLab makes each subgroup its own organization without issue types of its own: the sync records them for the
     * workspace's group. A sibling group, or a group of the same path on another instance, never answers.
     * <p>
     * The organization is read in the query, so a caller never dereferences a detached lazy organization proxy.
     * {@link Pageable} with size 1 gives "first" semantics.
     */
    @Query("""
        SELECT it
        FROM IssueType it, Organization o
        WHERE o.id = :organizationId
        AND lower(it.name) = lower(:name)
        AND it.isEnabled = true
        AND it.organization.serverId = o.serverId
        AND SUBSTRING(o.login, 1, LENGTH(it.organization.login) + 1) = CONCAT(it.organization.login, '/')
        ORDER BY LENGTH(it.organization.login) DESC
        """)
    List<IssueType> findInParentGroupsByName(
            @Param("organizationId") Long organizationId, @Param("name") String name, Pageable pageable);

    default Optional<IssueType> findInNearestParentGroupByName(Long organizationId, String name) {
        return findInParentGroupsByName(organizationId, name, Pageable.ofSize(1)).stream()
                .findFirst();
    }
}
