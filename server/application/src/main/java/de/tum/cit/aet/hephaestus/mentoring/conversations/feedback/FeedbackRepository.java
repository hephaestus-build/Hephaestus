package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackChecks;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackState;
import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.hibernate.jpa.HibernateHints;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

@Transactional(readOnly = true)
public interface FeedbackRepository extends JpaRepository<Feedback, UUID> {

    /** Workspaces with feedback past the retention: delivered by {@code cutoff}, or undelivered and created by it. */
    @WorkspaceAgnostic("Retention enumerates the workspaces first; each workspace erases in its own transaction")
    @Query(value = """
        SELECT DISTINCT workspace_id FROM feedback WHERE COALESCE(delivered_at, created_at) <= :cutoff
        ORDER BY workspace_id
        """, nativeQuery = true)
    List<Long> workspacesWithExpiredFeedback(@Param("cutoff") Instant cutoff);

    /**
     * Expired feedback after {@code after}, whose whole lineage can be erased now ({@link FeedbackLineageSql#EXPIRED}).
     */
    @Query(value = """
        SELECT f.id FROM feedback f WHERE f.workspace_id = :workspaceId AND f.id > :after
        AND COALESCE(f.delivered_at, f.created_at) <= :cutoff AND""" + FeedbackLineageSql.EXPIRED + """
        ORDER BY f.id LIMIT :limit
        """, nativeQuery = true)
    List<UUID> expiredIds(
            @Param("workspaceId") long workspaceId,
            @Param("cutoff") Instant cutoff,
            @Param("after") UUID after,
            @Param("limit") int limit);

    /** Which of these the rule of {@link #expiredIds} still selects. */
    @Query(value = """
        SELECT f.id FROM feedback f WHERE f.workspace_id = :workspaceId AND f.id = ANY(CAST(:ids AS uuid[]))
        AND""" + FeedbackLineageSql.EXPIRED + "ORDER BY f.id", nativeQuery = true)
    List<UUID> stillExpired(
            @Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids, @Param("cutoff") Instant cutoff);

    /** Every revision in the quiet-edit lineages of these, in id order ({@link FeedbackLineageSql}). */
    @Query(
            value = "SELECT f.id FROM feedback f WHERE f.workspace_id = :workspaceId AND f.id IN "
                    + FeedbackLineageSql.OF + "SELECT unnest(CAST(:ids AS uuid[]))" + FeedbackLineageSql.END
                    + " ORDER BY f.id",
            nativeQuery = true)
    List<UUID> lineageIds(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    /** Every row that the delete of these writes: these, and each row whose {@code replaces_id} it clears. */
    @Query(value = """
        SELECT f.id FROM feedback f WHERE f.workspace_id = :workspaceId
        AND (f.id = ANY(CAST(:ids AS uuid[])) OR f.replaces_id = ANY(CAST(:ids AS uuid[]))) ORDER BY f.id
        """, nativeQuery = true)
    List<UUID> writtenByDeleteOf(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    /** Locks these in id order, as every lock of several feedback rows. Returns those that still exist. */
    @Query(value = """
        SELECT f.id FROM feedback f WHERE f.workspace_id = :workspaceId AND f.id = ANY(CAST(:ids AS uuid[]))
        ORDER BY f.id FOR UPDATE
        """, nativeQuery = true)
    List<UUID> lockIds(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    /** The named feedback and the feedback whose basis cites one of these checks now. */
    @Query(value = """
        SELECT f.id FROM feedback f WHERE f.workspace_id = :workspaceId
        AND (f.id = ANY(CAST(:ids AS uuid[]))
            OR EXISTS(SELECT 1 FROM text_source b WHERE b.workspace_id = f.workspace_id AND b.feedback_id = f.id
                AND b.check_id = ANY(CAST(:checkIds AS uuid[]))))
        ORDER BY f.id
        """, nativeQuery = true)
    List<UUID> namedOrCitingChecks(
            @Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids, @Param("checkIds") UUID[] checkIds);

    /** The feedback whose basis cites one of these checks. */
    @Query(value = """
        SELECT DISTINCT f.id FROM feedback f JOIN text_source b ON b.feedback_id = f.id AND b.workspace_id = f.workspace_id
        WHERE f.workspace_id = :workspaceId AND b.check_id = ANY(CAST(:checkIds AS uuid[]))
        """, nativeQuery = true)
    List<UUID> idsBasedOn(@Param("workspaceId") long workspaceId, @Param("checkIds") UUID[] checkIds);

    interface Words {
        UUID getFeedbackId();

        String getWords();
    }

    /** Each text that Hephaestus wrote to somebody. Two fields do not make one quotation. */
    @Query(value = """
        SELECT id AS "feedbackId", body AS "words" FROM feedback WHERE workspace_id = :workspaceId AND body IS NOT NULL
        UNION ALL
        SELECT feedback_id, body FROM feedback_copy WHERE workspace_id = :workspaceId AND body IS NOT NULL
        """, nativeQuery = true)
    @QueryHints(@QueryHint(name = HibernateHints.HINT_FETCH_SIZE, value = "256"))
    Stream<Words> words(@Param("workspaceId") long workspaceId);

    @Query(value = "SELECT id FROM feedback WHERE workspace_id = :workspaceId ORDER BY id", nativeQuery = true)
    List<UUID> idsOfWorkspace(@Param("workspaceId") long workspaceId);

    Optional<Feedback> findByIdAndWorkspaceId(UUID id, long workspaceId);

    /** Which of {@code ids} a shared page may show. */
    @Query(value = """
        SELECT f.id FROM feedback f WHERE f.workspace_id=:workspaceId AND f.id IN (:ids) AND\s""" + FeedbackAudience.READABLE, nativeQuery = true)
    List<UUID> findReadableIds(@Param("workspaceId") long workspaceId, @Param("ids") Collection<UUID> ids);

    /** The developer, read without loading the row: a later lock then reads the row as the lock found it. */
    @Query("SELECT f.developerId FROM Feedback f WHERE f.id = :id AND f.workspaceId = :workspaceId")
    Optional<Long> developerOf(@Param("id") UUID id, @Param("workspaceId") long workspaceId);

    /** Accounts whose feedback shares a provider target. Only restore uses this list. */
    @Query("""
        SELECT DISTINCT f.developerId FROM Feedback f
        WHERE f.workspaceId = :workspaceId AND f.itemId IN :itemIds
        """)
    List<Long> restoreCandidateAccounts(long workspaceId, Collection<Long> itemIds);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT f FROM Feedback f WHERE f.id = :id AND f.workspaceId = :workspaceId")
    Optional<Feedback> lockByIdAndWorkspaceId(@Param("id") UUID id, @Param("workspaceId") long workspaceId);

    List<Feedback> findByWorkspaceIdAndIdIn(long workspaceId, Collection<UUID> ids);

    /** Serializes an edit's receipt handoff with withdrawal and other revision writes in one UUID order. */
    @Query(value = """
        WITH RECURSIVE family AS (
          SELECT f.id,f.replaces_id,f.destination,f.composition FROM feedback f WHERE f.workspace_id=:workspaceId AND f.id=:id
          UNION ALL
          SELECT prior.id,prior.replaces_id,prior.destination,prior.composition FROM family child
            JOIN feedback prior ON prior.id=child.replaces_id AND prior.workspace_id=:workspaceId
          WHERE child.destination='ON_WORK' AND child.composition->>'editOf'=child.replaces_id::text)
        SELECT f.id FROM feedback f JOIN family member ON member.id=f.id
        WHERE f.workspace_id=:workspaceId ORDER BY f.id FOR UPDATE OF f
        """, nativeQuery = true)
    List<UUID> lockCorrectionFamily(@Param("workspaceId") long workspaceId, @Param("id") UUID id);

    @Transactional
    @Modifying(flushAutomatically = true)
    @Query("UPDATE Feedback f SET f.composition=:composition WHERE f.workspaceId=:workspaceId AND f.id=:id")
    int updateComposition(
            @Param("workspaceId") long workspaceId, @Param("id") UUID id, @Param("composition") JsonNode composition);

    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        UPDATE Feedback f SET f.state = :state, f.stopReason = :reason,
            f.deliveredAt = :deliveredAt WHERE f.id = :id AND f.workspaceId = :workspaceId
        """)
    int updateDelivery(
            @Param("workspaceId") long workspaceId,
            @Param("id") UUID id,
            @Param("state") FeedbackState state,
            @Param("reason") @Nullable FeedbackStopReason reason,
            @Param("deliveredAt") @Nullable Instant deliveredAt);

    @Transactional
    @WorkspaceAgnostic("Verified account absorption moves the same person across all workspaces")
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Feedback f SET f.developerId = :claimedAccountId WHERE f.developerId =" + " :unclaimedAccountId")
    int absorbDeveloper(
            @Param("claimedAccountId") long claimedAccountId, @Param("unclaimedAccountId") long unclaimedAccountId);

    @Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Feedback f SET f.checks = :checks WHERE f.id = :id AND f.workspaceId =" + " :workspaceId")
    int updateChecks(
            @Param("workspaceId") long workspaceId,
            @Param("id") UUID id,
            @Param("checks") Map<FeedbackCheckStage, FeedbackChecks> checks);

    /** Whether another feedback of the review already has a posted copy, on the work or in a conversation. */
    @Query(value = """
        SELECT EXISTS(SELECT 1 FROM feedback WHERE workspace_id=:workspaceId AND review_id=:reviewId AND id<>:id
          AND destination<>'PRACTICE_PAGE' AND delivered_at IS NOT NULL)
        """, nativeQuery = true)
    boolean hasOtherPostedFeedback(
            @Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId, @Param("id") UUID id);

    /**
     * Seconds since the oldest feedback on the work that may be sent and has no posted copy, or null when none waits.
     * Feedback that ended unconfirmed because no read found its comment waits for nothing.
     */
    @WorkspaceAgnostic("Delivery freshness is one instance-wide age; it reads no content")
    @Query(value = """
        SELECT EXTRACT(EPOCH FROM now()-min(f.created_at)) FROM feedback f
         WHERE f.destination='ON_WORK' AND f.delivered_at IS NULL
           AND (f.state='READY' OR (f.state='UNCONFIRMED' AND EXISTS(SELECT 1 FROM feedback_copy c JOIN LATERAL public.comment_receipts(c.workspace_id,ARRAY[c.id]) cp ON cp.owner_id=c.feedback_id
             WHERE c.workspace_id=f.workspace_id AND c.feedback_id=f.id AND cp.state IN ('PLANNED','WRITE_STARTED'))))
        """, nativeQuery = true)
    @Nullable
    Double oldestWaitingOnWorkSeconds();
}
