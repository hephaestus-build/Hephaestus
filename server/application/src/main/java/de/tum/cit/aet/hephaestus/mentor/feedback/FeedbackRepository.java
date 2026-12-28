package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackChecks;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.review.TeamAudience;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

@Transactional
public interface FeedbackRepository extends JpaRepository<Feedback, UUID>, JpaSpecificationExecutor<Feedback> {

    @WorkspaceAgnostic("Counts deferred mark restorations across the instance without names or content")
    @Query(value = """
        SELECT COUNT(*) FROM feedback
        WHERE destination = 'ON_WORK' AND jsonb_extract_path_text(composition, :flag) = 'true'
        """, nativeQuery = true)
    long countAwaitingMarkRestoration(String flag);

    @Query(value = """
        SELECT id FROM feedback WHERE workspace_id = :workspaceId
        AND destination = 'ON_WORK' AND jsonb_extract_path_text(composition, :flag) = 'true'
        ORDER BY id
        """, nativeQuery = true)
    List<UUID> awaitingMarkRestoration(long workspaceId, String flag);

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

    /** The named feedback and the feedback whose basis cites one of these results now. */
    @Query(value = """
        SELECT f.id FROM feedback f WHERE f.workspace_id = :workspaceId
        AND (f.id = ANY(CAST(:ids AS uuid[]))
            OR EXISTS(SELECT 1 FROM text_source b WHERE b.workspace_id = f.workspace_id AND b.feedback_id = f.id
                AND b.result_id = ANY(CAST(:resultIds AS uuid[]))))
        ORDER BY f.id
        """, nativeQuery = true)
    List<UUID> namedOrCitingResults(
            @Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids, @Param("resultIds") UUID[] resultIds);

    /** The feedback whose basis cites one of these results. */
    @Query(value = """
        SELECT DISTINCT f.id FROM feedback f JOIN text_source b ON b.feedback_id = f.id AND b.workspace_id = f.workspace_id
        WHERE f.workspace_id = :workspaceId AND b.result_id = ANY(CAST(:resultIds AS uuid[]))
        """, nativeQuery = true)
    List<UUID> idsBasedOn(@Param("workspaceId") long workspaceId, @Param("resultIds") UUID[] resultIds);

    @Query(value = "SELECT id FROM feedback WHERE workspace_id = :workspaceId ORDER BY id", nativeQuery = true)
    List<UUID> idsOfWorkspace(@Param("workspaceId") long workspaceId);

    Optional<Feedback> findByIdAndWorkspaceId(UUID id, long workspaceId);

    @Modifying
    @Query("""
        UPDATE Feedback f SET f.seenAt = :seenAt
        WHERE f.workspaceId = :workspaceId AND f.developerId = :accountId AND f.id IN :ids AND f.seenAt IS NULL
        """)
    void markSeen(long workspaceId, long accountId, Collection<UUID> ids, Instant seenAt);

    /** Feedback by id, as today's routes show it: a team review's feedback reads as unknown. */
    default Optional<Feedback> findShown(UUID id, long workspaceId) {
        return findShownByIds(List.of(id), workspaceId).stream().findFirst();
    }

    /** {@link #findShown} of many ids in one read. */
    @Query(value = """
        SELECT f.* FROM feedback f WHERE f.id IN (:ids) AND f.workspace_id=:workspaceId AND\s""" + FeedbackAudience.SHOWN, nativeQuery = true)
    List<Feedback> findShownByIds(@Param("ids") Collection<UUID> ids, @Param("workspaceId") long workspaceId);

    /** Whether the quiet-edit lineage of {@code id} began at or before {@code cutoff}; null when the row is gone. */
    @Query(
            value = "SELECT (" + FeedbackVisibilitySql.LINEAGE_START + ") <= :cutoff FROM feedback f"
                    + " WHERE f.workspace_id = :workspaceId AND f.id = :id",
            nativeQuery = true)
    @Nullable
    Boolean lineageStartedBy(
            @Param("workspaceId") long workspaceId, @Param("id") UUID id, @Param("cutoff") Instant cutoff);

    /** Which of {@code ids} today's readers show: none of a team review, or resting on a team result. */
    @Query(value = """
        SELECT f.id FROM feedback f WHERE f.workspace_id=:workspaceId AND f.id IN (:ids) AND\s""" + TeamAudience.FEEDBACK, nativeQuery = true)
    List<UUID> findShownIds(@Param("workspaceId") long workspaceId, @Param("ids") Collection<UUID> ids);

    /**
     * Feedback by id, as a reader of {@code readableTeams} ({@code TeamReaders.parameter}) reads it.
     * Feedback of a team review of another team reads as unknown. Feedback of an ended submitted version reads as
     * gone (410) through {@code TeamContent.require}.
     */
    @Query(value = """
        SELECT f.* FROM feedback f WHERE f.id=:id AND f.workspace_id=:workspaceId AND\s""" + FeedbackAudience.READABLE, nativeQuery = true)
    Optional<Feedback> findReadable(
            @Param("id") UUID id,
            @Param("workspaceId") long workspaceId,
            @Param("readableTeams") String readableTeams,
            @Param("endedReviews") String endedReviews);

    /** Which of {@code ids} a reader of {@code readableTeams} reads. */
    @Query(value = """
        SELECT f.id FROM feedback f WHERE f.workspace_id=:workspaceId AND f.id IN (:ids) AND\s""" + FeedbackAudience.READABLE, nativeQuery = true)
    List<UUID> findReadableIds(
            @Param("workspaceId") long workspaceId,
            @Param("ids") Collection<UUID> ids,
            @Param("readableTeams") String readableTeams,
            @Param("endedReviews") String endedReviews);

    /** The developer, read without loading the row: a later lock then reads the row as the lock found it. */
    @Query("SELECT f.developerId FROM Feedback f WHERE f.id = :id AND f.workspaceId = :workspaceId")
    Optional<Long> developerOf(@Param("id") UUID id, @Param("workspaceId") long workspaceId);

    List<Feedback> findByWorkspaceIdAndReviewIdOrderByCreatedAtAscIdAsc(long workspaceId, UUID reviewId);

    /**
     * Every developer's delivered pieces on one work item from reviews other than {@code reviewId}, newest first: the
     * work is one destination.
     */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository$OnWorkPiece(f.id, f.reviewId)
        FROM Feedback f
        WHERE f.workspaceId = :workspaceId
          AND f.destination = de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination.ON_WORK
          AND f.itemId = :itemId AND f.reviewId <> :reviewId AND f.deliveredAt IS NOT NULL
          AND\s""" + TeamAudience.JPQL_FEEDBACK + """
        ORDER BY f.createdAt DESC, f.id DESC
        """)
    List<OnWorkPiece> findDeliveredOnWorkOfOtherReviews(
            @Param("workspaceId") long workspaceId, @Param("itemId") long itemId, @Param("reviewId") UUID reviewId);

    record OnWorkPiece(UUID id, UUID reviewId) {}

    /** Accounts whose feedback shares a provider target. Only restore uses this list. */
    @Query("""
        SELECT DISTINCT f.developerId FROM Feedback f
        WHERE f.workspaceId = :workspaceId AND f.itemId IN :itemIds
        """)
    List<Long> restoreCandidateAccounts(long workspaceId, Collection<Long> itemIds);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT f FROM Feedback f WHERE f.id = :id AND f.workspaceId = :workspaceId")
    Optional<Feedback> lockByIdAndWorkspaceId(@Param("id") UUID id, @Param("workspaceId") long workspaceId);

    String SHOWN_TO_RECIPIENT = """
        FROM feedback f WHERE f.id = :feedbackId AND f.workspace_id = :workspaceId
          AND f.person_account_id = :developerId AND f.delivered_at IS NOT NULL AND\s""" + FeedbackAudience.SHOWN;

    @Query(value = "SELECT EXISTS (SELECT 1 " + SHOWN_TO_RECIPIENT + ")", nativeQuery = true)
    boolean isShownToRecipient(long workspaceId, long developerId, UUID feedbackId);

    /** Returns the state as the lock found it, even when the caller already loaded the entity. */
    @Query(value = "SELECT f.state " + SHOWN_TO_RECIPIENT + " FOR UPDATE OF f", nativeQuery = true)
    Optional<String> lockShownState(long workspaceId, long developerId, UUID feedbackId);

    /** Conflicts with the lock that a withdrawal takes before it records the decision. */
    @Query(value = """
        SELECT f.id FROM feedback f WHERE f.workspace_id = :workspaceId AND f.id IN (:ids)
        ORDER BY f.id FOR SHARE
        """, nativeQuery = true)
    List<UUID> shareByIds(@Param("workspaceId") long workspaceId, @Param("ids") Collection<UUID> ids);

    /** Locks the rows in one id order, so two readers locking overlapping sets cannot deadlock. */
    @Query(value = """
        SELECT f.* FROM feedback f WHERE f.workspace_id = :workspaceId AND f.id IN (:ids)
        ORDER BY f.id FOR UPDATE
        """, nativeQuery = true)
    List<Feedback> lockAllByIdInAndWorkspaceId(
            @Param("ids") Collection<UUID> ids, @Param("workspaceId") long workspaceId);

    List<Feedback> findByWorkspaceIdAndIdIn(long workspaceId, Collection<UUID> ids);

    List<Feedback> findByWorkspaceIdAndDeveloperIdAndDestinationAndStateOrderByCreatedAtDescIdDesc(
            long workspaceId, long developerId, FeedbackDestination destination, FeedbackState state);

    /**
     * The newest on-work feedback of each of these reviews and the person, such as one that composition withheld under
     * its own ID. A row withheld for a reason in {@code actionable} comes before every other row of its review, so a
     * hidden reason never masks it.
     */
    @Query(value = """
        SELECT DISTINCT ON (f.review_id) f.* FROM feedback f
        WHERE f.workspace_id = :workspaceId AND f.review_id IN (:reviewIds)
          AND f.person_account_id = :developerId AND f.destination = 'ON_WORK'
        ORDER BY f.review_id, COALESCE(f.stop_reason IN (:actionable), false) DESC, f.created_at DESC, f.id DESC
        """, nativeQuery = true)
    List<Feedback> findNewestOnWork(
            @Param("workspaceId") long workspaceId,
            @Param("reviewIds") Collection<UUID> reviewIds,
            @Param("developerId") long developerId,
            @Param("actionable") Collection<String> actionable);

    /**
     * For each of {@code replacedIds}, the on-work feedback whose send superseded its copies: of the same copy lane,
     * which names the work and the person, with the highest send generation above the highest of theirs. A withheld copy
     * keeps the generation of an earlier send, so the copies of one feedback can carry several. Each copy's write marker
     * records the lane and the generation of the send that planned it, and outlives the send itself.
     */
    @Query(value = """
        WITH replaced AS (
          SELECT DISTINCT ON (c.feedback_id) c.feedback_id AS replaced_id,
                 substring(cp.write_marker from 'lane=([^ ]+) ') AS lane,
                 CAST(substring(cp.write_marker from ' gen=([0-9]+) ') AS integer) AS generation
          FROM feedback_copy c JOIN LATERAL public.comment_receipts(c.workspace_id,ARRAY[c.id]) cp ON cp.owner_id=c.feedback_id WHERE c.workspace_id = :workspaceId AND c.feedback_id IN (:replacedIds)
            AND cp.write_marker ~ ' lane=[^ ]+ gen=[0-9]+ ' ORDER BY c.feedback_id, generation DESC)
        SELECT DISTINCT ON (replaced.replaced_id) replaced.replaced_id AS "replacedId", f.id AS "supersedingId"
        FROM replaced, feedback f JOIN feedback_copy c ON c.workspace_id = f.workspace_id AND c.feedback_id = f.id JOIN LATERAL public.comment_receipts(c.workspace_id,ARRAY[c.id]) cp ON cp.owner_id=c.feedback_id
        WHERE f.workspace_id = :workspaceId AND f.person_account_id = :developerId AND f.destination = 'ON_WORK'
          AND f.id <> replaced.replaced_id AND substring(cp.write_marker from 'lane=([^ ]+) ') = replaced.lane
          AND CAST(substring(cp.write_marker from ' gen=([0-9]+) ') AS integer) > replaced.generation
          AND\s""" + FeedbackAudience.SHOWN + """
        ORDER BY replaced.replaced_id, CAST(substring(cp.write_marker from ' gen=([0-9]+) ') AS integer) DESC, f.id DESC
        """, nativeQuery = true)
    List<Superseded> findSuperseded(
            @Param("workspaceId") long workspaceId,
            @Param("replacedIds") Collection<UUID> replacedIds,
            @Param("developerId") long developerId);

    interface Superseded {
        UUID getReplacedId();

        UUID getSupersedingId();
    }

    /** The on-work feedback whose send superseded the copies of {@code replacedId} ({@link #findSuperseded}). */
    default Optional<Feedback> findSuperseding(long workspaceId, UUID replacedId, long developerId) {
        return findSuperseded(workspaceId, List.of(replacedId), developerId).stream()
                .findFirst()
                .flatMap(found -> findByIdAndWorkspaceId(found.getSupersedingId(), workspaceId));
    }

    /**
     * The newest edit of each of these on-work feedback: the feedback that replaces it on the same provider objects.
     */
    @Query(value = """
        SELECT DISTINCT ON (f.replaces_id) f.* FROM feedback f
        WHERE f.workspace_id = :workspaceId AND f.replaces_id IN (:ids)
          AND f.destination = 'ON_WORK' AND f.composition->>'editOf' = f.replaces_id::text
        ORDER BY f.replaces_id, f.created_at DESC, f.id DESC
        """, nativeQuery = true)
    List<Feedback> findNewestEdits(@Param("workspaceId") long workspaceId, @Param("ids") Collection<UUID> ids);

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

    @Modifying(flushAutomatically = true)
    @Query("UPDATE Feedback f SET f.composition=:composition WHERE f.workspaceId=:workspaceId AND f.id=:id")
    int updateComposition(
            @Param("workspaceId") long workspaceId, @Param("id") UUID id, @Param("composition") JsonNode composition);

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

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        UPDATE Feedback f SET f.state = :delivered, f.deliveredAt = :readAt
         WHERE f.id = :id AND f.workspaceId = :workspaceId AND f.developerId = :developerId
           AND f.destination = :destination AND f.state = :ready AND f.deliveredAt IS NULL
        """)
    int recordFirstRead(
            @Param("workspaceId") long workspaceId,
            @Param("id") UUID id,
            @Param("developerId") long developerId,
            @Param("readAt") Instant readAt,
            @Param("destination") FeedbackDestination destination,
            @Param("ready") FeedbackState ready,
            @Param("delivered") FeedbackState delivered);

    /**
     * The practice-page feedback of these people that their page reads: the current feedback, and each replaced one
     * that the page keeps for its answer.
     */
    @Query(value = """
        SELECT f.* FROM feedback f WHERE f.workspace_id = :workspaceId AND f.person_account_id IN (:developerIds)
          AND f.destination = 'PRACTICE_PAGE'
          AND (f.state IN ('READY','DELIVERED') OR (\s""" + KEPT_FOR_ITS_ANSWER + """
          )) AND\s""" + FeedbackAudience.SHOWN + """
        ORDER BY f.created_at DESC, f.id DESC
        """, nativeQuery = true)
    List<Feedback> findReadablePracticePage(
            @Param("workspaceId") long workspaceId, @Param("developerIds") Collection<Long> developerIds);

    interface HomePosition {
        UUID getId();
        Instant getCreatedAt();
    }

    @Query(value = """
        SELECT f.id, f.created_at AS createdAt FROM feedback f
        WHERE f.workspace_id = :workspaceId AND f.person_account_id = :accountId
          AND ((f.destination = 'PRACTICE_PAGE' AND
                  (f.state IN ('READY', 'DELIVERED') OR f.state = 'REPLACED' AND f.delivered_at IS NOT NULL))
            OR (f.destination = 'ON_WORK' AND f.delivered_at IS NOT NULL
                  AND f.state IN ('DELIVERED', 'REPLACED', 'UNCONFIRMED', 'FAILED')))
          AND (CAST(:before AS timestamptz) IS NULL OR (f.created_at, f.id) < (:before, :beforeId))
          AND (NOT :unseen OR (f.seen_at IS NULL AND f.state <> 'REPLACED' AND NOT EXISTS (
              SELECT FROM LATERAL (\s""" + FeedbackVisibilitySql.LATEST + """
              ) decision WHERE decision.action = 'WITHDRAW')))
          AND\s""" + FeedbackAudience.SHOWN + """
        ORDER BY f.created_at DESC, f.id DESC
        LIMIT :limit
        """, nativeQuery = true)
    List<HomePosition> findHomePositions(
            long workspaceId,
            long accountId,
            @Nullable Instant before,
            @Nullable UUID beforeId,
            boolean unseen,
            int limit);

    /** A replaced feedback {@code f} that the practice page keeps for the answer given before its replacement came. */
    String KEPT_FOR_ITS_ANSWER = """
        f.state = 'REPLACED' AND EXISTS (
          SELECT 1 FROM feedback successor
          JOIN LATERAL (
            SELECT r.resolution, r.created_at FROM feedback_response r
            WHERE r.workspace_id = f.workspace_id AND r.feedback_id = f.id
              AND r.created_at < successor.created_at
            ORDER BY r.created_at DESC, r.id DESC LIMIT 1
          ) answer ON answer.resolution IN ('ADDRESSED','NOT_APPLICABLE')
          WHERE successor.workspace_id = f.workspace_id AND successor.replaces_id = f.id)
        """;

    /** Which of these feedback the practice page keeps for its answer ({@link #KEPT_FOR_ITS_ANSWER}). */
    @Query(value = """
        SELECT f.id FROM feedback f WHERE f.workspace_id = :workspaceId AND f.id IN (:ids)
          AND f.destination = 'PRACTICE_PAGE' AND\s""" + KEPT_FOR_ITS_ANSWER + """
          AND\s""" + FeedbackAudience.SHOWN, nativeQuery = true)
    List<UUID> findKeptForItsAnswer(@Param("workspaceId") long workspaceId, @Param("ids") Collection<UUID> ids);

    /**
     * The practice-page feedback of the person, current or replaced, whose review is about one of these items. With {@code
     * withLiveCopies}, also about each work where the person has a copy in any state: a copy keeps its card while a send
     * of it runs, while it offers a command, and while the page shows why its newest command was refused, and the card
     * service decides that from its rows. The read locks nothing, so it holds no replaced feedback.
     */
    @Query(value = """
        SELECT f.* FROM feedback f
        WHERE f.workspace_id = :workspaceId AND f.person_account_id = :developerId
          AND f.destination = 'PRACTICE_PAGE' AND f.state IN ('READY','DELIVERED','REPLACED')
          AND (f.reviewed_item_id = ANY(CAST(:itemIds AS bigint[]))
            OR (CAST(:withLiveCopies AS boolean) AND f.reviewed_item_id IN (
                SELECT w.reviewed_item_id FROM feedback w
                JOIN feedback_copy c ON c.workspace_id = w.workspace_id AND c.feedback_id = w.id
                WHERE w.workspace_id = :workspaceId AND w.person_account_id = :developerId
                  AND w.destination = 'ON_WORK')))
          AND\s""" + FeedbackAudience.SHOWN + """
        ORDER BY f.created_at DESC, f.id DESC
        """, nativeQuery = true)
    List<Feedback> findPracticePageOnTheSameWork(
            @Param("workspaceId") long workspaceId,
            @Param("developerId") long developerId,
            @Param("itemIds") Long[] itemIds,
            @Param("withLiveCopies") boolean withLiveCopies);

    /**
     * The person's newest card about the practice. A card that waited when an admin stopped the practice is never sent,
     * so it does not stand in the way of a new one after the resume.
     */
    @Query(value = """
        SELECT f.* FROM feedback f WHERE f.workspace_id = :workspaceId AND f.person_account_id = :developerId
          AND f.destination = 'PRACTICE_PAGE' AND f.state IN ('READY','DELIVERED')
          AND EXISTS(SELECT 1 FROM text_source b JOIN result r ON r.id = b.result_id AND r.workspace_id = b.workspace_id
            WHERE b.feedback_id = f.id AND b.workspace_id = f.workspace_id AND r.practice_id = :practiceId
              AND (f.delivered_at IS NOT NULL OR CAST(:stoppedAt AS timestamptz) IS NULL OR f.created_at > :stoppedAt))
          AND\s""" + FeedbackAudience.SHOWN + """
        ORDER BY f.created_at DESC, f.id DESC LIMIT 1
        """, nativeQuery = true)
    List<Feedback> findLatestPracticePage(
            @Param("workspaceId") long workspaceId,
            @Param("developerId") long developerId,
            @Param("practiceId") long practiceId,
            @Param("stoppedAt") @Nullable Instant stoppedAt);

    @WorkspaceAgnostic("Verified account absorption moves the same person across all workspaces")
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Feedback f SET f.developerId = :claimedAccountId WHERE f.developerId =" + " :unclaimedAccountId")
    int absorbDeveloper(
            @Param("claimedAccountId") long claimedAccountId, @Param("unclaimedAccountId") long unclaimedAccountId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Feedback f SET f.checks = :checks WHERE f.id = :id AND f.workspaceId =" + " :workspaceId")
    int updateChecks(
            @Param("workspaceId") long workspaceId,
            @Param("id") UUID id,
            @Param("checks") Map<FeedbackCheckStage, FeedbackChecks> checks);

    @Modifying(flushAutomatically = true)
    @Query("UPDATE Feedback f SET f.replacesId = :previous WHERE f.id = :id AND f.workspaceId =" + " :workspaceId")
    int recordReplacement(
            @Param("workspaceId") long workspaceId, @Param("id") UUID id, @Param("previous") UUID previous);

    @Query(value = """
        SELECT f.* FROM feedback f WHERE f.workspace_id=:workspaceId AND f.item_id=:itemId AND f.person_account_id=:developerId
         AND f.destination='ON_WORK' AND EXISTS(SELECT 1 FROM feedback_copy c JOIN LATERAL public.comment_receipts(c.workspace_id,ARRAY[c.id]) cp ON cp.owner_id=c.feedback_id WHERE c.feedback_id=f.id AND c.workspace_id=f.workspace_id
           AND c.kind='SUMMARY' AND cp.state='POSTED' AND cp.posted_at IS NOT NULL)
         ORDER BY f.delivered_at DESC NULLS LAST,f.created_at DESC,f.id::text DESC LIMIT 1
        """, nativeQuery = true)
    Optional<Feedback> findLastConfirmedSummary(
            @Param("workspaceId") long workspaceId,
            @Param("itemId") long itemId,
            @Param("developerId") long developerId);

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

    @Query(value = """
        SELECT f.* FROM feedback f WHERE f.workspace_id=:workspaceId AND f.destination='CONVERSATION' AND f.state='READY' AND f.created_at<:cutoff
          AND NOT EXISTS(SELECT 1 FROM feedback_copy c WHERE c.workspace_id=f.workspace_id AND c.feedback_id=f.id AND (c.chat_write_started_at IS NOT NULL OR c.chat_posted_at IS NOT NULL))
        """, nativeQuery = true)
    List<Feedback> findExpiredConversation(@Param("workspaceId") long workspaceId, @Param("cutoff") Instant cutoff);

    @WorkspaceAgnostic("System-wide expiry discovers workspaces; every mutation remains tenant-scoped")
    @Query(value = """
        SELECT DISTINCT f.workspace_id FROM feedback f WHERE f.destination='CONVERSATION' AND f.state='READY' AND f.created_at<:cutoff
          AND NOT EXISTS(SELECT 1 FROM feedback_copy c WHERE c.workspace_id=f.workspace_id AND c.feedback_id=f.id AND (c.chat_write_started_at IS NOT NULL OR c.chat_posted_at IS NOT NULL))
        """, nativeQuery = true)
    List<Long> expiredConversationWorkspaces(@Param("cutoff") Instant cutoff);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
        UPDATE feedback SET state='WITHHELD',stop_reason='CONVERSATION_EXPIRED' WHERE workspace_id=:workspaceId AND id=:id
          AND destination='CONVERSATION' AND state='READY' AND created_at<:cutoff
          AND NOT EXISTS(SELECT 1 FROM feedback_copy c WHERE c.workspace_id=feedback.workspace_id AND c.feedback_id=feedback.id
            AND (c.chat_write_started_at IS NOT NULL OR c.chat_posted_at IS NOT NULL))
        """, nativeQuery = true)
    int expireConversation(
            @Param("workspaceId") long workspaceId, @Param("id") UUID id, @Param("cutoff") Instant cutoff);
}
