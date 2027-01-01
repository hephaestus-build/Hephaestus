package de.tum.cit.aet.hephaestus.context.integrations.git.queries;

import de.tum.cit.aet.hephaestus.context.integrations.git.entities.Commit;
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
public interface GitContributorQuery extends Repository<Commit, Long> {
    /** One address, in lower case, and a user that a stored commit links to it. */
    interface AddressLink {
        String getSha();

        String getAddress();

        Long getUserId();
    }

    /** Every current account of these commits, with the address the commit holds. */
    @Query(value = """
        SELECT DISTINCT c.sha, lower(a.email) AS address, l.user_id AS "userId" FROM git.commit c
        JOIN git.commit_actor ca ON ca.commit_id=c.id
        JOIN git.actor a ON a.id=ca.actor_id
        JOIN git.actor_account l ON l.actor_id=a.id AND l.until IS NULL
        WHERE c.repository_id=:repositoryId AND c.sha=ANY(CAST(:shas AS text[])) AND l.user_id IS NOT NULL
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
            SELECT lower(a.email) AS address,l.user_id FROM git.actor a
            JOIN git.actor_account l ON l.actor_id=a.id AND l.until IS NULL
            WHERE lower(a.email)=ANY(CAST(:addresses AS text[])) AND l.user_id IS NOT NULL
            UNION
            SELECT LOWER(u.email), u.id FROM provider_user u
            WHERE u.server_id = :serverId AND LOWER(u.email) = ANY(CAST(:addresses AS text[]))
        ) o JOIN provider_user owner ON owner.id = o.user_id AND owner.server_id = :serverId
        """, nativeQuery = true)
    List<AddressOwner> addressOwners(@Param("serverId") long serverId, @Param("addresses") String[] addresses);

    @Query(value = "SELECT r.server_id FROM git.repository r WHERE r.id = :id", nativeQuery = true)
    long providerOf(@Param("id") long repositoryId);

    /** All spellings that can appear in a review, including a committer's name that differs from their profile. */
    @WorkspaceAgnostic("The person request already selected its accounts")
    @Query(value = """
                SELECT DISTINCT BTRIM(stored.name) FROM provider_user u
                LEFT JOIN git.actor_account l ON l.user_id=u.id AND l.until IS NULL
                LEFT JOIN git.actor c ON c.id=l.actor_id
                CROSS JOIN LATERAL (VALUES (u.login), (u.name), (c.name)) stored(name)
                WHERE u.id=ANY(CAST(:users AS bigint[])) AND BTRIM(stored.name)<>''
                """, nativeQuery = true)
    List<String> names(@Param("users") Long[] users);
}
