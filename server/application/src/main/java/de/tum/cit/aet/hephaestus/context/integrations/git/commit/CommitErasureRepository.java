package de.tum.cit.aet.hephaestus.context.integrations.git.commit;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The statements that remove the email of an erased person from commit rows. They set marks. The triggers of
 * {@code git_commit} then remove what a mark stands for, and keep it removed. No mark names a co-author, so
 * {@link #deleteContributorsWithEmail} removes their row.
 */
@org.springframework.stereotype.Repository
@Transactional(readOnly = true)
interface CommitErasureRepository extends Repository<Commit, Long> {
    /**
     * An erasure leaves commit {@code c} if the email is there beside the link of a user who is not erased and has it on
     * their profile: there it is also theirs.
     */
    String NOT_ALSO_ANOTHERS = """
          AND NOT EXISTS (
            SELECT 1 FROM provider_user u
            WHERE u.server_id = :serverId AND lower(btrim(u.email)) = lower(btrim(:email))
              AND NOT public.person_identity_erased(u.server_id, u.provider_user_key, '')
              AND ((u.id = c.author_id AND lower(c.author_email) = lower(:email))
                   OR (u.id = c.committer_id AND lower(c.committer_email) = lower(:email))
                   OR EXISTS (SELECT 1 FROM commit_contributor cc
                              WHERE cc.commit_id = c.id AND cc.user_id = u.id AND lower(cc.email) = lower(:email))))
        """;

    /** An address, in lower case, that a user has at their provider. */
    interface UserAddress {
        long getServerId();

        String getAddress();
    }

    /** The addresses on the profiles of these users, and beside each link of a commit to them. */
    @WorkspaceAgnostic("An erasure reads the addresses of one person at their providers")
    @Query(value = """
        SELECT DISTINCT u.server_id AS "serverId", lower(btrim(held.address)) AS address FROM (
            SELECT id AS user_id, email AS address FROM provider_user WHERE id IN (:userIds)
            UNION ALL SELECT author_id, author_email FROM git_commit WHERE author_id IN (:userIds)
            UNION ALL SELECT committer_id, committer_email FROM git_commit WHERE committer_id IN (:userIds)
            UNION ALL SELECT user_id, email FROM commit_contributor WHERE user_id IN (:userIds)
        ) held JOIN provider_user u ON u.id = held.user_id
        WHERE btrim(held.address) <> ''
        """, nativeQuery = true)
    List<UserAddress> addressesOf(@Param("userIds") Collection<Long> userIds);

    /** Whether a user who is not erased has the address on their profile, or beside a link of a commit to them. */
    @WorkspaceAgnostic("An erasure asks who holds an address at a provider")
    @Query(value = """
        SELECT EXISTS (
            SELECT 1 FROM (
                SELECT id AS user_id FROM provider_user WHERE lower(btrim(email)) = lower(btrim(:address))
                UNION SELECT author_id FROM git_commit
                    WHERE author_id IS NOT NULL AND lower(author_email) = lower(:address)
                UNION SELECT committer_id FROM git_commit
                    WHERE committer_id IS NOT NULL AND lower(committer_email) = lower(:address)
                UNION SELECT user_id FROM commit_contributor
                    WHERE user_id IS NOT NULL AND lower(email) = lower(:address)
            ) held JOIN provider_user u ON u.id = held.user_id
            WHERE u.server_id = :serverId
              AND NOT public.person_identity_erased(u.server_id, u.provider_user_key, ''))
        """, nativeQuery = true)
    boolean heldBySomeoneNotErased(@Param("serverId") long serverId, @Param("address") String address);

    @WorkspaceAgnostic("A commit belongs to one shared repository and its host")
    @Query(value = "SELECT server_id FROM git_repository WHERE id = :repositoryId", nativeQuery = true)
    long serverOf(@Param("repositoryId") long repositoryId);

    /** The addresses, in lower case, of the places on the provider's commits that link nobody. */
    @WorkspaceAgnostic("An erasure looks for its addresses in the shared commits of one provider")
    @Query(value = """
        SELECT DISTINCT lower(held.address) FROM (
            SELECT repository_id, author_email AS address FROM git_commit WHERE author_id IS NULL
            UNION ALL SELECT repository_id, committer_email FROM git_commit WHERE committer_id IS NULL
            UNION ALL SELECT c.repository_id, cc.email FROM commit_contributor cc JOIN git_commit c ON c.id = cc.commit_id
                WHERE cc.user_id IS NULL
        ) held JOIN git_repository r ON r.id = held.repository_id
        WHERE r.server_id = :serverId AND held.address <> ''
        """, nativeQuery = true)
    List<String> unlinkedAddresses(@Param("serverId") long serverId);

    /** Commits after {@code after} from which an erasure takes the email. */
    @WorkspaceAgnostic("An erasure removes one person's email from the shared commits of one provider")
    @Query(value = """
        SELECT c.id FROM git_commit c JOIN git_repository r ON r.id = c.repository_id
        WHERE r.server_id = :serverId AND c.id > :after AND c.id <> :except
          AND (lower(c.author_email) = lower(:email) OR lower(c.committer_email) = lower(:email)
               OR c.id IN (SELECT cc.commit_id FROM commit_contributor cc WHERE lower(cc.email) = lower(:email)))
        """ + NOT_ALSO_ANOTHERS + """
        ORDER BY c.id
        LIMIT :limit
        """, nativeQuery = true)
    List<Long> findCommitsWithEmail(
            @Param("serverId") long serverId,
            @Param("email") String email,
            @Param("except") long except,
            @Param("after") long after,
            @Param("limit") int limit);

    /** Those of the commits from which an erasure still takes the email. Ask after the commits are locked. */
    @WorkspaceAgnostic("Keyed read of commits that an erasure has locked")
    @Query(value = """
        SELECT c.id FROM git_commit c JOIN git_repository r ON r.id = c.repository_id
        WHERE r.server_id = :serverId AND c.id IN (:commitIds)
          AND (lower(c.author_email) = lower(:email) OR lower(c.committer_email) = lower(:email)
               OR EXISTS (SELECT 1 FROM commit_contributor cc
                          WHERE cc.commit_id = c.id AND lower(cc.email) = lower(:email)))
        """ + NOT_ALSO_ANOTHERS + """
        ORDER BY c.id
        """, nativeQuery = true)
    List<Long> stillRemovable(
            @Param("serverId") long serverId, @Param("email") String email, @Param("commitIds") List<Long> commitIds);

    /**
     * A removed contributor row takes its queue row along, and the correction job locks the queue before the commit. An
     * array, because a step of an erasure can lock more commits than a statement can take parameters.
     */
    @WorkspaceAgnostic("Keyed lock of the queue rows of commits that an erasure changes")
    @Query(
            value = "SELECT id FROM commit_identity_resolution WHERE commit_id = ANY(CAST(:commitIds AS bigint[]))"
                    + " ORDER BY id FOR UPDATE",
            nativeQuery = true)
    List<Long> lockQuestions(@Param("commitIds") Long[] commitIds);

    /** An own statement, so that the next one reads what a writer stored while this one waited for it. */
    @WorkspaceAgnostic("Keyed lock of commits that an erasure changes")
    @Query(
            value =
                    "SELECT id FROM git_commit WHERE id = ANY(CAST(:commitIds AS bigint[])) ORDER BY id FOR NO KEY UPDATE",
            nativeQuery = true)
    List<Long> lockCommits(@Param("commitIds") Long[] commitIds);

    /**
     * Marks each place that holds the email, and records each link that this clears.
     * A contributor row decides about the author or the committer only if the commit itself holds no email for them.
     * Another email there is another person's, whose link stays.
     *
     * @return the number of cleared links
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Keyed update of commits that hold the email of an erased person")
    @Modifying
    @Query(value = """
        WITH place AS MATERIALIZED (
          SELECT c.id, c.author_id, c.committer_id,
                 COALESCE(lower(c.author_email) = lower(:email), held.author, false) AS author,
                 COALESCE(lower(c.committer_email) = lower(:email), held.committer, false) AS committer,
                 COALESCE(held.wrote, false) AS wrote
          FROM git_commit c
          LEFT JOIN (SELECT commit_id, bool_or(role = 'AUTHOR') AS author, bool_or(role = 'COMMITTER') AS committer,
                            bool_or(role <> 'COMMITTER') AS wrote
                     FROM commit_contributor WHERE commit_id IN (:commitIds) AND lower(email) = lower(:email)
                     GROUP BY commit_id) held ON held.commit_id = c.id
          WHERE c.id IN (:commitIds)),
        erased AS (
          UPDATE git_commit c
          SET authored_text_erased = c.authored_text_erased OR p.wrote,
              author_erased = c.author_erased OR p.author,
              committer_erased = c.committer_erased OR p.committer,
              updated_at = :changedAt
          FROM place p WHERE c.id = p.id
          RETURNING p.id, p.author, p.author_id, p.committer, p.committer_id)
        INSERT INTO commit_identity_change (target, row_id, old_user_id, new_user_id, outcome, changed_at)
        SELECT 'git_commit.author_id', id, author_id, CAST(NULL AS bigint), 'erased', CAST(:changedAt AS timestamptz)
        FROM erased WHERE author AND author_id IS NOT NULL
        UNION ALL
        SELECT 'git_commit.committer_id', id, committer_id, CAST(NULL AS bigint), 'erased',
               CAST(:changedAt AS timestamptz)
        FROM erased WHERE committer AND committer_id IS NOT NULL
        """, nativeQuery = true)
    int markPlacesOfEmail(
            @Param("commitIds") List<Long> commitIds,
            @Param("email") String email,
            @Param("changedAt") Instant changedAt);

    /**
     * As {@link #markPlacesOfEmail}, but only the places that link nobody, on the commit or on the contributor row of the
     * same role with this email.
     *
     * @return the number of commits with such a place
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Keyed update of commits that hold the email of an erased person")
    @Modifying
    @Query(value = """
        WITH held AS MATERIALIZED (
          SELECT commit_id,
                 bool_or(role = 'AUTHOR' AND user_id IS NULL) AS author,
                 bool_or(role = 'AUTHOR' AND user_id IS NOT NULL) AS author_linked,
                 bool_or(role = 'COMMITTER' AND user_id IS NULL) AS committer,
                 bool_or(role = 'COMMITTER' AND user_id IS NOT NULL) AS committer_linked,
                 bool_or(role <> 'COMMITTER' AND user_id IS NULL) AS wrote
          FROM commit_contributor WHERE commit_id IN (:commitIds) AND lower(email) = lower(:email)
          GROUP BY commit_id),
        place AS MATERIALIZED (
          SELECT c.id,
                 c.author_id IS NULL AND NOT COALESCE(held.author_linked, false)
                   AND COALESCE(lower(c.author_email) = lower(:email), held.author, false) AS author,
                 c.committer_id IS NULL AND NOT COALESCE(held.committer_linked, false)
                   AND COALESCE(lower(c.committer_email) = lower(:email), held.committer, false) AS committer,
                 COALESCE(held.wrote, false) AS wrote
          FROM git_commit c LEFT JOIN held ON held.commit_id = c.id
          WHERE c.id IN (:commitIds))
        UPDATE git_commit c
        SET authored_text_erased = c.authored_text_erased OR p.wrote,
            author_erased = c.author_erased OR p.author,
            committer_erased = c.committer_erased OR p.committer,
            updated_at = :changedAt
        FROM place p WHERE c.id = p.id AND (p.wrote OR p.author OR p.committer)
        """, nativeQuery = true)
    int markUnlinkedPlacesOfEmail(
            @Param("commitIds") List<Long> commitIds,
            @Param("email") String email,
            @Param("changedAt") Instant changedAt);

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Keyed removal of the unlinked contributor rows that hold the email of an erased person")
    @Modifying
    @Query(value = """
        DELETE FROM commit_contributor
        WHERE commit_id IN (:commitIds) AND lower(email) = lower(:email) AND user_id IS NULL
        """, nativeQuery = true)
    int deleteUnlinkedContributorsWithEmail(@Param("commitIds") List<Long> commitIds, @Param("email") String email);

    @Transactional(propagation = Propagation.MANDATORY)
    @WorkspaceAgnostic("Keyed removal of the contributor rows that hold the email of an erased person")
    @Modifying
    @Query(value = """
        DELETE FROM commit_contributor WHERE commit_id IN (:commitIds) AND lower(email) = lower(:email)
        """, nativeQuery = true)
    int deleteContributorsWithEmail(@Param("commitIds") List<Long> commitIds, @Param("email") String email);
}
