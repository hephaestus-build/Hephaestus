package de.tum.cit.aet.hephaestus.context.integrations.git.privacy;

import de.tum.cit.aet.hephaestus.context.integrations.git.entities.Commit;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface CommitErasureRepository extends Repository<Commit, Long> {
    interface UserAddress {
        long getServerId();

        String getAddress();
    }

    @WorkspaceAgnostic("An erasure gathers addresses of the accounts in its person scope")
    @Query(value = """
        SELECT DISTINCT u.server_id AS "serverId", lower(btrim(held.address)) AS address FROM (
            SELECT id AS user_id, email AS address FROM provider_user WHERE id IN (:userIds)
            UNION ALL
            SELECT l.user_id, a.email FROM git.actor_account l JOIN git.actor a ON a.id=l.actor_id
            WHERE l.user_id IN (:userIds) AND l.until IS NULL
        ) held JOIN provider_user u ON u.id=held.user_id
        WHERE btrim(held.address) <> ''
        """, nativeQuery = true)
    List<UserAddress> addressesOf(@Param("userIds") Collection<Long> userIds);

    @WorkspaceAgnostic("An erasure checks who else holds one address on the same host")
    @Query(value = """
        SELECT EXISTS (
            SELECT FROM provider_user u WHERE u.server_id=:serverId
              AND NOT public.person_identity_erased(u.server_id, u.provider_user_key, '')
              AND (lower(btrim(u.email))=lower(btrim(:address)) OR EXISTS (
                  SELECT FROM git.actor_account l JOIN git.actor a ON a.id=l.actor_id
                  WHERE l.user_id=u.id AND l.until IS NULL AND lower(a.email)=lower(:address))))
        """, nativeQuery = true)
    boolean heldBySomeoneNotErased(@Param("serverId") long serverId, @Param("address") String address);

    @WorkspaceAgnostic("The sync checks the commit in its repository before it adds an unlinked co-author")
    @Query(value = """
        SELECT EXISTS (SELECT FROM git.commit WHERE repository_id=:repository AND sha=:sha AND text_erased)
        """, nativeQuery = true)
    boolean textErased(@Param("repository") long repository, @Param("sha") String sha);

    @WorkspaceAgnostic("A writer finds the server of the repository supplied by the sync")
    @Query(value = "SELECT server_id FROM git.repository WHERE id=:repositoryId", nativeQuery = true)
    long serverOf(@Param("repositoryId") long repositoryId);

    @WorkspaceAgnostic("An erasure compares its retained hashes with unlinked addresses on the same host")
    @Query(value = """
        SELECT DISTINCT lower(a.email) FROM git.actor a JOIN git.repository r ON r.id=a.repository_id
        WHERE r.server_id=:serverId AND a.email<>'' AND NOT EXISTS (
            SELECT FROM git.actor_account l WHERE l.actor_id=a.id AND l.until IS NULL AND l.user_id IS NOT NULL)
        """, nativeQuery = true)
    List<String> unlinkedAddresses(@Param("serverId") long serverId);

    @WorkspaceAgnostic("An erasure follows a single address across repositories of one host")
    @Query(value = """
        SELECT a.id FROM git.actor a JOIN git.repository r ON r.id=a.repository_id
        WHERE r.server_id=:serverId AND a.id>:after AND lower(a.email)=lower(:email)
          AND NOT EXISTS (SELECT FROM git.commit_actor ca WHERE ca.actor_id=a.id AND ca.commit_id=:except)
        ORDER BY a.id LIMIT :limit
        """, nativeQuery = true)
    List<Long> findActorsWithEmail(
            @Param("serverId") long serverId,
            @Param("email") String email,
            @Param("except") long except,
            @Param("after") long after,
            @Param("limit") int limit);

    @WorkspaceAgnostic("An erasure reads the actors of the selected commits")
    @Query(value = """
        SELECT DISTINCT actor_id FROM git.commit_actor WHERE commit_id=ANY(CAST(:commits AS bigint[]))
        """, nativeQuery = true)
    List<Long> actorsOf(@Param("commits") Long[] commits);

    @WorkspaceAgnostic("An erasure locks pending questions of the selected actors before the actors")
    @Query(value = """
        SELECT id FROM git.account_question WHERE actor_id=ANY(CAST(:actors AS bigint[])) ORDER BY id FOR UPDATE
        """, nativeQuery = true)
    List<Long> lockQuestions(@Param("actors") Long[] actors);

    @WorkspaceAgnostic("An erasure locks the actors selected by person or address")
    @Query(value = """
        SELECT id FROM git.actor WHERE id=ANY(CAST(:actors AS bigint[])) ORDER BY id FOR UPDATE
        """, nativeQuery = true)
    List<Long> lockActors(@Param("actors") Long[] actors);

    @WorkspaceAgnostic("An erasure locks the commits of its selected actors")
    @Query(value = """
        SELECT id FROM git.commit WHERE id IN (SELECT commit_id FROM git.commit_actor
            WHERE actor_id=ANY(CAST(:actors AS bigint[]))) ORDER BY id FOR UPDATE
        """, nativeQuery = true)
    List<Long> lockCommits(@Param("actors") Long[] actors);

    /** A current link can belong to a second person who also has this address. Check after the lock. */
    String NOT_ANOTHERS = """
        AND NOT EXISTS (
            SELECT FROM git.actor_account l JOIN provider_user u ON u.id=l.user_id
            WHERE l.until IS NULL AND btrim(u.email)<>''
              AND (l.actor_id=a.id OR EXISTS (
                  SELECT FROM git.commit_actor here JOIN git.commit_actor beside ON beside.commit_id=here.commit_id
                  JOIN git.actor other_actor ON other_actor.id=beside.actor_id
                  WHERE here.actor_id=a.id AND beside.actor_id=l.actor_id AND lower(other_actor.email)=lower(a.email)))
              AND lower(btrim(u.email))=lower(a.email)
              AND NOT public.person_identity_erased(u.server_id, u.provider_user_key, ''))
        """;

    @WorkspaceAgnostic("An erasure checks ownership of the address after locking the actors")
    @Query(value = """
        SELECT a.id FROM git.actor a JOIN git.repository r ON r.id=a.repository_id
        WHERE r.server_id=:serverId AND a.id IN (:actors) AND lower(a.email)=lower(:email)
          AND (NOT :unlinked OR NOT EXISTS (SELECT FROM git.actor_account l WHERE l.actor_id=a.id
              AND l.until IS NULL AND l.user_id IS NOT NULL))
        """ + NOT_ANOTHERS, nativeQuery = true)
    List<Long> removable(
            @Param("serverId") long serverId,
            @Param("email") String email,
            @Param("actors") List<Long> actors,
            @Param("unlinked") boolean unlinked);

    @WorkspaceAgnostic("The host identified an erased actor of this commit in the sync")
    @Query(value = """
        SELECT a.id FROM git.actor a JOIN git.commit_actor ca ON ca.actor_id=a.id
        WHERE ca.commit_id=:commit AND ((:author AND ca.role='AUTHOR') OR (:committer AND ca.role='COMMITTER'))
        """ + NOT_ANOTHERS, nativeQuery = true)
    List<Long> named(
            @Param("commit") long commit, @Param("author") boolean author, @Param("committer") boolean committer);

    @Modifying
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("The sync replaced this role in its repository and owns the lock on the former actor")
    @Query(value = """
        DELETE FROM git.actor a WHERE a.repository_id=:repository AND a.id=:actor
          AND NOT EXISTS (SELECT FROM git.commit_actor ca WHERE ca.actor_id=a.id)
        """, nativeQuery = true)
    void deleteDetachedActor(@Param("repository") long repository, @Param("actor") long actor);

    @Modifying
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("An erased author or co-author wrote this commit selected by the sync")
    @Query(value = """
        UPDATE git.commit SET text_erased=true WHERE id=:commit AND NOT text_erased
        """, nativeQuery = true)
    void eraseMessage(@Param("commit") long commit);

    @Modifying
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("An erasure clears actor data only for its locked actors")
    @Query(value = """
        WITH erased AS (
            UPDATE git.actor SET erased=true, name=NULL, email=NULL
            WHERE id=ANY(CAST(:actors AS bigint[])) RETURNING id
        ), messages AS (
            UPDATE git.commit SET text_erased=true WHERE NOT text_erased AND id IN (
                SELECT ca.commit_id FROM git.commit_actor ca JOIN erased e ON ca.actor_id=e.id
                WHERE ca.role<>'COMMITTER')
        ), questions AS (
            DELETE FROM git.account_question WHERE actor_id IN (SELECT id FROM erased)
        )
        DELETE FROM git.actor_account WHERE actor_id IN (SELECT id FROM erased)
        """, nativeQuery = true)
    int erase(@Param("actors") Long[] actors);

    @WorkspaceAgnostic("An erasure checks that its selected actors still belong to the same person")
    @Query(value = """
        SELECT a.id FROM git.actor a WHERE a.id=ANY(CAST(:actors AS bigint[])) AND NOT a.erased
          AND NOT EXISTS (SELECT FROM git.actor_account l WHERE l.actor_id=a.id AND l.until IS NULL
            AND l.user_id IS NOT NULL AND l.user_id<>ALL(CAST(:users AS bigint[])))
        """, nativeQuery = true)
    List<Long> stillTheirs(@Param("actors") Long[] actors, @Param("users") Long[] users);
}
