package de.tum.cit.aet.hephaestus.context.integrations.git.entities;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** A correction ends a dated account link and starts its replacement at the same instant. */
@Repository
@Transactional(readOnly = true)
public interface GitActorAccountRepository extends JpaRepository<GitActorAccount, Long> {
    @WorkspaceAgnostic("The sync links a locked actor to an account on the server of its repository")
    @Modifying
    @Transactional
    @Query(value = """
        WITH candidate AS (
            SELECT u.id, r.server_id FROM git.actor a JOIN git.repository r ON r.id=a.repository_id
            JOIN provider_user u ON u.server_id=r.server_id
            WHERE a.repository_id=:repository AND a.id=:actor AND NOT a.erased
              AND u.id=:userId AND NOT public.scm_user_erased(u.id)
        ), ended AS (
            UPDATE git.actor_account l SET until=GREATEST(since, statement_timestamp())
            FROM candidate c WHERE l.actor_id=:actor AND l.until IS NULL AND :host
                AND (l.source='PROFILE' OR l.user_id IS DISTINCT FROM c.id)
            RETURNING until
        )
        INSERT INTO git.actor_account(actor_id, server_id, user_id, source, since)
        SELECT :actor, server_id, id, CASE WHEN :host THEN 'HOST' ELSE 'PROFILE' END,
               COALESCE((SELECT until FROM ended), statement_timestamp()) FROM candidate
        ON CONFLICT (actor_id) WHERE until IS NULL DO NOTHING
        """, nativeQuery = true)
    void link(
            @Param("repository") long repository,
            @Param("actor") long actor,
            @Param("userId") long userId,
            @Param("host") boolean host);

    @WorkspaceAgnostic("The merge request identifies an account for one email in its repository")
    @Modifying
    @Transactional
    @Query(value = """
            INSERT INTO git.actor_account (actor_id, server_id, user_id, source, since)
            SELECT a.id, r.server_id, u.id, 'HOST', statement_timestamp() FROM git.actor a
            JOIN git.repository r ON r.id = a.repository_id
            JOIN provider_user u ON u.server_id = r.server_id AND u.id = :userId
            WHERE a.repository_id = :repository AND lower(a.email) = lower(:email) AND NOT public.scm_user_erased(u.id)
            ORDER BY a.id
            ON CONFLICT (actor_id) WHERE until IS NULL DO NOTHING
            """, nativeQuery = true)
    int backfill(@Param("repository") long repository, @Param("email") String email, @Param("userId") long userId);

    /** End each previous link before inserting its replacement, including an explicit no-account answer. */
    @WorkspaceAgnostic("The provider answered for one email within one repository")
    @Modifying
    @Transactional
    @Query(value = """
        WITH target AS MATERIALIZED (
            SELECT a.id, r.server_id, current_link.id AS old_id, GREATEST(current_link.since, :changedAt) AS at_time
            FROM git.actor a JOIN git.repository r ON r.id = a.repository_id
            LEFT JOIN git.actor_account current_link ON current_link.actor_id = a.id AND current_link.until IS NULL
            WHERE a.repository_id = :repositoryId AND a.email = :email
              AND (:newUserId = 0 OR EXISTS (SELECT FROM provider_user u WHERE u.id = :newUserId
                   AND u.server_id = r.server_id AND NOT public.scm_user_erased(u.id)))
              AND (current_link.source IS DISTINCT FROM 'HOST'
                   OR current_link.user_id IS DISTINCT FROM NULLIF(CAST(:newUserId AS bigint), 0))
        ), ended AS (
            UPDATE git.actor_account l SET until = t.at_time FROM target t WHERE l.id = t.old_id
            RETURNING l.id
        )
        INSERT INTO git.actor_account (actor_id, server_id, user_id, source, since)
        SELECT t.id, t.server_id, NULLIF(CAST(:newUserId AS bigint), 0), 'HOST', t.at_time FROM target t
        WHERE t.old_id IS NULL OR t.old_id IN (SELECT id FROM ended)
        ORDER BY t.id
        """, nativeQuery = true)
    int answer(
            @Param("repositoryId") long repositoryId,
            @Param("email") String email,
            @Param("newUserId") long newUserId,
            @Param("changedAt") Instant changedAt);

    @WorkspaceAgnostic("Retention ends only the history of links that are no longer current")
    @Modifying
    @Transactional
    @Query("DELETE FROM GitActorAccount c WHERE c.until < :before")
    int deleteOlderThan(@Param("before") Instant before);
}
