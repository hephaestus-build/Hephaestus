package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.context.integrations.git.commit.Commit;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/**
 * Whom the commits of a repository name. Each read but {@link #addressOwners} is keyed by the id of the repository,
 * which the caller has already resolved within the workspace (ADR 0077).
 */
@Transactional(readOnly = true)
public interface ScmContributorQueryRepository extends Repository<Commit, Long> {
    /** One address, in lower case, and a user that a stored commit links to it. */
    interface AddressLink {
        String getSha();

        String getAddress();

        Long getUserId();
    }

    /** The links of these commits themselves. A person can be linked on the commit, on its contributor row, or on both. */
    @Query(value = """
        SELECT c.sha AS sha, LOWER(c.author_email) AS address, c.author_id AS "userId" FROM git.commit c
        WHERE c.repository_id = :repositoryId AND c.sha = ANY(CAST(:shas AS text[]))
          AND c.author_email IS NOT NULL AND c.author_id IS NOT NULL
        UNION
        SELECT c.sha, LOWER(c.committer_email), c.committer_id FROM git.commit c
        WHERE c.repository_id = :repositoryId AND c.sha = ANY(CAST(:shas AS text[]))
          AND c.committer_email IS NOT NULL AND c.committer_id IS NOT NULL
        UNION
        SELECT c.sha, LOWER(p.email), p.user_id FROM git.commit c JOIN commit_contributor p ON p.commit_id = c.id
        WHERE c.repository_id = :repositoryId AND c.sha = ANY(CAST(:shas AS text[])) AND p.user_id IS NOT NULL
        """, nativeQuery = true)
    List<AddressLink> commitLinks(@Param("repositoryId") long repositoryId, @Param("shas") String[] shas);

    /** One address, in lower case, and a user of the provider whose address it is. */
    interface AddressOwner {
        String getAddress();

        Long getUserId();
    }

    /**
     * The users of the provider that own these lower-case addresses: those that any stored commit links to the address,
     * and those whose profile holds it.
     */
    @WorkspaceAgnostic("An address names a person on the provider, and the caller reads only who it is")
    @Query(value = """
        SELECT o.address AS address, o.user_id AS "userId" FROM (
            SELECT LOWER(c.author_email) AS address, c.author_id AS user_id FROM git.commit c
            WHERE LOWER(c.author_email) = ANY(CAST(:addresses AS text[])) AND c.author_id IS NOT NULL
            UNION
            SELECT LOWER(c.committer_email), c.committer_id FROM git.commit c
            WHERE LOWER(c.committer_email) = ANY(CAST(:addresses AS text[])) AND c.committer_id IS NOT NULL
            UNION
            SELECT LOWER(p.email), p.user_id FROM commit_contributor p
            WHERE LOWER(p.email) = ANY(CAST(:addresses AS text[])) AND p.user_id IS NOT NULL
            UNION
            SELECT LOWER(u.email), u.id FROM provider_user u
            WHERE u.server_id = :serverId AND LOWER(u.email) = ANY(CAST(:addresses AS text[]))
        ) o JOIN provider_user owner ON owner.id = o.user_id AND owner.server_id = :serverId
        """, nativeQuery = true)
    List<AddressOwner> addressOwners(@Param("serverId") long serverId, @Param("addresses") String[] addresses);

    @Query(value = "SELECT r.server_id FROM git.repository r WHERE r.id = :id", nativeQuery = true)
    long providerOf(@Param("id") long repositoryId);
}
