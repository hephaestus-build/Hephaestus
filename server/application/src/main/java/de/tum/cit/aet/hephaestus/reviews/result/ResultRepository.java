package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.reviews.model.EvidenceVersion;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.TeamAudience;
import de.tum.cit.aet.hephaestus.reviews.spi.RawObservationAccess;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEndReason;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.modulith.NamedInterface;
import org.springframework.transaction.annotation.Transactional;

@RawObservationAccess
@NamedInterface(name = "result", propagate = false)
public interface ResultRepository extends JpaRepository<Result, UUID>, ResultQueries {
    @Query(
            value =
                    "SELECT * FROM result WHERE workspace_id=:ws AND review_id=:review AND practice_id=:practice AND item_id=:item ORDER BY id",
            nativeQuery = true)
    List<Result> ofAssignment(long ws, UUID review, long practice, long item);

    @Query(value = """
        SELECT r.* FROM result r JOIN review_item m ON (m.workspace_id,m.review_id,m.practice_id,m.item_id)
          =(r.workspace_id,r.review_id,r.practice_id,r.item_id)
        WHERE r.workspace_id=:ws AND r.review_id=:review AND m.job_id=:job AND m.state='JUDGED'
          AND (m.detail->>'admissionAttempt')::integer <= :attempt ORDER BY r.practice_id,r.item_id,r.id
        """, nativeQuery = true)
    List<Result> ofJob(long ws, UUID review, UUID job, int attempt);

    /**
     * Candidates for the exact item's own trace. A request can have no results, and a result about the reader
     * can come from a review somebody else requested. The trace checks the selected review again.
     */
    @Query(value = """
        SELECT q.id FROM review q
        WHERE q.workspace_id=:workspaceId AND q.item_id=:itemId
          AND ((q.kind='ITEM' AND q.origin='REQUEST' AND q.requested_by_id=:account AND\s""" + TeamAudience.REVIEW_Q + """
            )
            OR EXISTS (SELECT 1 FROM result r WHERE r.workspace_id=q.workspace_id AND r.review_id=q.id
              AND r.item_id=:itemId AND r.person_account_id=:account AND\s""" + TeamAudience.RESULT + """
            ))
        ORDER BY q.created_at DESC,q.id DESC LIMIT 1
        """, nativeQuery = true)
    Optional<UUID> latestOwnTraceId(long workspaceId, long itemId, long account);

    /** A reused answer keeps its original review id. Only the practices admitted for this person may contribute. */
    @Query(value = """
        SELECT r.* FROM result r
        WHERE r.workspace_id=:workspaceId AND r.item_id=:itemId AND r.person_account_id=:account
        AND r.practice_id=ANY(CAST(:enabled AS bigint[]))
        AND (r.review_id=:reviewId OR EXISTS (
          SELECT 1 FROM review_item m WHERE m.workspace_id=r.workspace_id AND m.review_id=:reviewId
          AND m.item_id=r.item_id AND m.state='REUSED' AND m.result_id=r.id))
        AND\s""" + TeamAudience.RESULT + """
        ORDER BY r.recorded_at,r.id
        """, nativeQuery = true)
    List<Result> ownItemAnswers(long workspaceId, UUID reviewId, long itemId, long account, Long[] enabled);

    /** Whether the developer has a result in (after, through] that today's readers show. */
    @Query(value = """
        SELECT EXISTS(SELECT 1 FROM result r WHERE r.workspace_id=:workspaceId AND r.person_account_id=:developerId
          AND r.recorded_at>:after AND r.recorded_at<=:through AND\s""" + TeamAudience.RESULT + ")", nativeQuery = true)
    boolean existsShownOfDeveloperBetween(
            @Param("workspaceId") long workspaceId,
            @Param("developerId") long developerId,
            @Param("after") Instant after,
            @Param("through") Instant through);

    // Partly delivered feedback counts: the developer saw the copy that appeared, as their own pages show it.
    @Query(value = """
        SELECT DISTINCT ON (b.result_id) b.result_id AS resultId,f.body FROM text_source b JOIN feedback f
          ON f.id=b.feedback_id AND f.workspace_id=b.workspace_id
        WHERE b.workspace_id=:workspaceId AND b.result_id IN (:ids)
          AND (f.state='DELIVERED' OR (f.state IN ('FAILED','UNCONFIRMED') AND f.delivered_at IS NOT NULL))
          AND f.destination IN ('ON_WORK','CONVERSATION') AND f.body IS NOT NULL
          AND NOT COALESCE((SELECT d.action='WITHDRAW' FROM feedback_decision d WHERE d.workspace_id=f.workspace_id AND d.feedback_id=f.id AND d.action IN ('WITHDRAW','RESTORE') ORDER BY d.decided_at DESC,d.id::text DESC LIMIT 1),false)
        ORDER BY b.result_id,f.delivered_at DESC,f.id::text DESC
        """, nativeQuery = true)
    List<DeliveredGuidance> deliveredGuidance(long workspaceId, Collection<UUID> ids);

    interface DeliveredGuidance {
        UUID getResultId();

        String getBody();
    }

    /**
     * Results recorded before {@code cutoff} that no feedback cites and no running review reads, directly or through a
     * problem that a running scan compares. A completed review's references go with the result.
     */
    @Query(value = """
        SELECT r.id FROM result r WHERE r.workspace_id=:workspaceId AND r.recorded_at<=:cutoff
        AND NOT EXISTS(SELECT 1 FROM text_source b WHERE b.workspace_id=r.workspace_id AND b.result_id=r.id)
        AND NOT EXISTS(SELECT 1 FROM review_item i JOIN review v ON v.id=i.review_id AND v.workspace_id=i.workspace_id WHERE i.workspace_id=r.workspace_id AND i.result_id=r.id AND v.completed_at IS NULL)
        AND NOT EXISTS(SELECT 1 FROM review_item member JOIN review scan ON scan.id=member.review_id AND scan.workspace_id=member.workspace_id CROSS JOIN LATERAL jsonb_array_elements(COALESCE(member.detail->'problemComparison','[]'::jsonb)) comparison JOIN problem prior ON (prior.id=(comparison->>'problemId')::uuid OR prior.id=(comparison->>'previousProblemId')::uuid) AND prior.workspace_id=member.workspace_id WHERE prior.result_id=r.id AND prior.workspace_id=r.workspace_id AND scan.kind='SCAN' AND scan.completed_at IS NULL)
        ORDER BY r.id::text LIMIT :limit
        """, nativeQuery = true)
    List<UUID> expiredUnreferencedIds(long workspaceId, Instant cutoff, int limit);

    /** The results about these items, without those of migrated history. */
    @Query(
            "SELECT r.id FROM Result r WHERE r.workspaceId = :workspaceId AND r.itemId IN :itemIds AND r.evidenceVersion <> "
                    + EvidenceVersion.MIGRATED)
    List<UUID> findIdsOfItems(@Param("workspaceId") long workspaceId, @Param("itemIds") Collection<Long> itemIds);

    /** The ones among {@code ids} that are still stored. */
    @Query("SELECT r.id FROM Result r WHERE r.workspaceId = :workspaceId AND r.id IN :ids")
    List<UUID> findStoredIds(@Param("workspaceId") long workspaceId, @Param("ids") Collection<UUID> ids);

    /** The ones among {@code ids} that are stored with their words: a person's erasure clears migrated history. */
    @Query(
            value =
                    "SELECT id FROM result WHERE workspace_id = :workspaceId AND id = ANY(:ids) AND evidence_version <> "
                            + EvidenceVersion.MIGRATED,
            nativeQuery = true)
    Set<UUID> findIdsWithWords(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    /** The ones among {@code ids} that ended. */
    @Query("SELECT r.id FROM Result r WHERE r.workspaceId = :workspaceId AND r.id IN :ids AND r.endedAt IS NOT NULL")
    List<UUID> findEndedIds(@Param("workspaceId") long workspaceId, @Param("ids") Collection<UUID> ids);

    @Modifying
    @Query(value = """
        DELETE FROM result r WHERE r.workspace_id=:workspaceId AND r.id=ANY(CAST(:ids AS uuid[])) AND NOT EXISTS(
        SELECT 1 FROM text_source b WHERE b.workspace_id=r.workspace_id AND b.result_id=r.id)
        """, nativeQuery = true)
    int deleteWithoutFeedbackBasis(long workspaceId, UUID[] ids);

    /** The developer's newest result that today's routes show. */
    @Query(value = """
        SELECT r.* FROM result r WHERE r.workspace_id=:workspaceId AND r.person_account_id=:developerId AND\s""" + TeamAudience.RESULT + """
        ORDER BY r.recorded_at DESC, r.id DESC LIMIT 1
        """, nativeQuery = true)
    Optional<Result> findLatestShownOfDeveloper(
            @Param("workspaceId") long workspaceId, @Param("developerId") long developerId);

    Optional<Result> findByIdAndWorkspaceId(UUID id, long workspaceId);

    /** A result by id, as today's routes show it: a team review's result reads as unknown. */
    @Query(value = """
        SELECT r.* FROM result r WHERE r.id=:id AND r.workspace_id=:workspaceId AND\s""" + TeamAudience.RESULT, nativeQuery = true)
    Optional<Result> findShown(@Param("id") UUID id, @Param("workspaceId") long workspaceId);

    /** A finding visible in Practice reviews. With no teams, only operational results qualify. */
    @Query(value = """
        SELECT r.* FROM result r WHERE r.id=:id AND r.workspace_id=:workspaceId AND\s""" + TeamAudience.STAFF_RESULT, nativeQuery = true)
    Optional<Result> findForStaff(
            @Param("id") UUID id,
            @Param("workspaceId") long workspaceId,
            @Param("readableTeams") String readableTeams,
            @Param("endedReviews") String endedReviews);

    /** The ids among {@code ids} that {@link #findForStaff} finds. */
    @Query(value = """
        SELECT r.id FROM result r WHERE r.workspace_id=:workspaceId AND r.id=ANY(CAST(:ids AS uuid[])) AND\s""" + TeamAudience.STAFF_RESULT, nativeQuery = true)
    List<UUID> findIdsForStaff(
            @Param("workspaceId") long workspaceId,
            @Param("ids") UUID[] ids,
            @Param("readableTeams") String readableTeams,
            @Param("endedReviews") String endedReviews);

    List<Result> findByWorkspaceIdAndReviewIdOrderByRecordedAtAscIdAsc(long workspaceId, UUID reviewId);

    /** Whom the review's Not met results are about. A result can name nobody. */
    @Query(value = """
        SELECT r.person_account_id FROM result r
        WHERE r.workspace_id = :workspaceId AND r.review_id = :reviewId AND r.outcome = 'NOT_MET'
          AND r.person_account_id IS NOT NULL
        """, nativeQuery = true)
    List<Long> findPeopleOfNotMet(@Param("workspaceId") long workspaceId, @Param("reviewId") UUID reviewId);

    /** The item's results that {@link #findForStaff} finds, newest first. */
    @Query(value = """
        SELECT r.* FROM result r WHERE r.workspace_id=:workspaceId AND r.item_id=:itemId AND\s""" + TeamAudience.STAFF_RESULT + """
         ORDER BY r.recorded_at DESC, r.id DESC
        """, nativeQuery = true)
    List<Result> findOfItemForStaff(
            @Param("workspaceId") long workspaceId,
            @Param("itemId") long itemId,
            @Param("readableTeams") String readableTeams,
            @Param("endedReviews") String endedReviews);

    List<Result> findByWorkspaceIdAndItemIdAndEndedAtIsNull(long workspaceId, long itemId);

    /**
     * The current results without a person of {@code itemIds} that {@code reviewId} may show beside its own: those of
     * its own lineage, of a review with the same team, or of a review without a team when it has none.
     */
    @Query(value = """
        SELECT r.* FROM result r
        JOIN review source ON source.id=r.review_id AND source.workspace_id=r.workspace_id
        JOIN review reader ON reader.id=:reviewId AND reader.workspace_id=r.workspace_id
        WHERE r.workspace_id=:workspaceId AND r.item_id IN (:itemIds) AND r.ended_at IS NULL
          AND r.person_account_id IS NULL AND source.audience_team_id IS NOT DISTINCT FROM reader.audience_team_id
          AND r.lineage_setup_id IS NOT DISTINCT FROM reader.lineage_setup_id
        """, nativeQuery = true)
    List<Result> findCurrentWithoutPersonFor(
            @Param("workspaceId") long workspaceId,
            @Param("itemIds") Collection<Long> itemIds,
            @Param("reviewId") UUID reviewId);

    List<Result> findByWorkspaceIdAndIdIn(long workspaceId, Collection<UUID> ids);

    /** The results of {@code ids} that today's readers show: none of a team review. */
    @Query(value = """
        SELECT r.* FROM result r WHERE r.workspace_id=:workspaceId AND r.id IN (:ids) AND\s""" + TeamAudience.RESULT, nativeQuery = true)
    List<Result> findShownIn(@Param("workspaceId") long workspaceId, @Param("ids") Collection<UUID> ids);

    /** The results that a feedback rests on. */
    @Query(value = """
        SELECT r.* FROM result r WHERE r.workspace_id = :workspaceId AND r.id IN (
          SELECT b.result_id FROM text_source b WHERE b.workspace_id = :workspaceId AND b.feedback_id = :feedbackId)
        """, nativeQuery = true)
    List<Result> findBasisOfFeedback(@Param("workspaceId") long workspaceId, @Param("feedbackId") UUID feedbackId);

    /**
     * The later results that can close feedback on these practices: live, of the no-setup lineage, not migrated
     * history, and from a review that the work itself occasioned. {@code OpportunityBundler.opportunities} drops every other result, and checking one
     * reads the work behind it, so the query leaves them out.
     */
    @Transactional
    @Query(
            value = """
        SELECT r.* FROM result r JOIN review v ON v.workspace_id = r.workspace_id AND v.id = r.review_id
        WHERE r.workspace_id = :workspaceId AND r.person_account_id = ANY(:developerIds)
           AND r.practice_id = ANY(:practiceIds) AND r.recorded_at > :from AND r.recorded_at < :to
           AND r.ended_at IS NULL AND r.lineage_setup_id IS NULL AND v.origin NOT IN ('REQUEST','BACKFILL') AND\s""" + TeamAudience.REVIEW_V + """
           AND r.evidence_version <>""" + " " + EvidenceVersion.MIGRATED
                    + " ORDER BY r.recorded_at, r.id",
            nativeQuery = true)
    List<Result> findLaterOpportunities(
            @Param("workspaceId") long workspaceId,
            @Param("developerIds") Long[] developerIds,
            @Param("practiceIds") Long[] practiceIds,
            @Param("from") Instant from,
            @Param("to") Instant to);

    /**
     * The results that {@code reviewId} recorded and linked to {@code teamId}, with no person, when the team mentor
     * produces that review. A scan and a trial never qualify.
     */
    @Query(value = """
        SELECT r.* FROM team_result t
          JOIN result r ON r.id = t.result_id AND r.workspace_id = t.workspace_id
          JOIN review v ON v.id = r.review_id AND v.workspace_id = r.workspace_id
        WHERE t.workspace_id = :workspaceId AND t.team_id = :teamId AND r.review_id = :reviewId
          AND r.person_account_id IS NULL
          AND v.feedback_producer = 'TEAM' AND v.kind = 'ITEM'
        ORDER BY r.recorded_at, r.id
        """, nativeQuery = true)
    List<Result> findOfTeamReview(
            @Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId, @Param("reviewId") UUID reviewId);

    /**
     * The results that {@code reviewId} recorded for {@code accountId}, when the person's mentor produces that review. A
     * scan, a trial and a team review never qualify: a person's practice page never shows a team's content.
     */
    @Query(value = """
        SELECT r.* FROM result r
          JOIN review v ON v.id = r.review_id AND v.workspace_id = r.workspace_id
        WHERE r.workspace_id = :workspaceId AND r.review_id = :reviewId AND r.person_account_id = :accountId
          AND v.feedback_producer = 'MENTOR' AND v.kind = 'ITEM' AND\s""" + TeamAudience.RESULT + """
        ORDER BY r.recorded_at, r.id
        """, nativeQuery = true)
    List<Result> findOfOwnerReview(
            @Param("workspaceId") long workspaceId,
            @Param("reviewId") UUID reviewId,
            @Param("accountId") long accountId);

    String MARKED_INCORRECT = "EXISTS (SELECT 1 FROM result_mark m WHERE m.workspace_id = r.workspace_id"
            + " AND m.result_id = r.id AND m.kind = 'INCORRECT' AND m.removed_at IS NULL)";

    /**
     * The results among {@code ids} that a team review of {@code teamId} recorded on version {@code versionId} and
     * linked to the team, with no person or active incorrect mark. A rebuilt context must leave out observations
     * that the handoff would refuse again. A scan and a trial never qualify. The caller checks the reviewed item.
     */
    @Query(value = """
        SELECT r.* FROM team_result t
          JOIN result r ON r.id = t.result_id AND r.workspace_id = t.workspace_id
          JOIN review v ON v.id = r.review_id AND v.workspace_id = r.workspace_id
        WHERE t.workspace_id = :workspaceId AND t.team_id = :teamId AND r.id IN (:ids)
          AND r.item_version = :versionId AND r.person_account_id IS NULL
          AND v.audience = 'TEAM' AND v.audience_team_id = :teamId AND v.kind = 'ITEM'
          AND NOT (""" + MARKED_INCORRECT + ") ORDER BY r.recorded_at, r.id", nativeQuery = true)
    List<Result> findOfTeamVersion(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") UUID teamId,
            @Param("versionId") String versionId,
            @Param("ids") Collection<UUID> ids);

    /**
     * The latest review of the same item that the team mentor produced for {@code teamId} and that sealed before
     * {@code reviewId}. A scan and a trial in between are skipped.
     */
    @Query(value = """
        SELECT p.id AS id, p.sealed_at AS sealedAt FROM review c
          JOIN review p ON p.workspace_id = c.workspace_id AND p.item_id = c.item_id AND p.id <> c.id
        WHERE c.workspace_id = :workspaceId AND c.id = :reviewId AND c.sealed_at IS NOT NULL
          AND p.audience = 'TEAM' AND p.audience_team_id = :teamId
          AND p.feedback_producer = 'TEAM' AND p.kind = 'ITEM'
          AND p.sealed_at < c.sealed_at
        ORDER BY p.sealed_at DESC, p.id DESC
        LIMIT 1
        """, nativeQuery = true)
    Optional<SealedReview> findPreviousTeamReview(
            @Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId, @Param("reviewId") UUID reviewId);

    /** When the team mentor's review of {@code teamId} sealed; empty for another review or one not yet sealed. */
    @Query(value = """
        SELECT r.sealed_at FROM review r
        WHERE r.workspace_id = :workspaceId AND r.id = :reviewId AND r.sealed_at IS NOT NULL
          AND r.audience = 'TEAM' AND r.audience_team_id = :teamId
          AND r.feedback_producer = 'TEAM' AND r.kind = 'ITEM'
        """, nativeQuery = true)
    Optional<Instant> findTeamReviewSeal(
            @Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId, @Param("reviewId") UUID reviewId);

    interface SealedReview {
        UUID getId();

        Instant getSealedAt();
    }

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM Result r WHERE r.id = :id AND r.workspaceId = :workspaceId")
    Optional<Result> lockByIdAndWorkspaceId(@Param("id") UUID id, @Param("workspaceId") long workspaceId);

    /** Locks the results in id order, the order every deletion of results takes them in. */
    @Query(
            value = "SELECT r.id FROM result r WHERE r.workspace_id=:workspaceId AND r.id=ANY(CAST(:ids AS uuid[]))"
                    + " ORDER BY r.id FOR UPDATE",
            nativeQuery = true)
    List<UUID> lockInIdOrder(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    /**
     * Share-locks the results in id order, until the transaction ends. An end and a mark take {@code FOR NO KEY UPDATE},
     * which waits for this lock and not for {@code FOR KEY SHARE}.
     */
    @Query(
            value = "SELECT r.id FROM result r WHERE r.workspace_id=:workspaceId AND r.id=ANY(CAST(:ids AS uuid[]))"
                    + " ORDER BY r.id FOR SHARE",
            nativeQuery = true)
    List<UUID> shareInIdOrder(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    /** A migrated result {@code r} that holds no text any more, in the only shape that {@code guard_result_facts} admits. */
    String EMPTIED = "r.evidence_version = " + EvidenceVersion.MIGRATED
            + " AND coalesce(r.summary, '" + EvidenceVersion.CLEARED_SUMMARY + "') = '"
            + EvidenceVersion.CLEARED_SUMMARY + "'"
            + " AND r.explanation IS NULL AND r.example IS NULL AND r.facts IS NULL"
            + " AND r.evidence IS NOT DISTINCT FROM (CASE WHEN r.source_kinds IS NULL THEN "
            + EvidenceVersion.CLEARED_EVIDENCE + " END)";

    /** What decides whether each result stands, read after the caller locked it, past the loaded entities. */
    @Query(value = """
        SELECT r.id AS "id", r.end_reason AS "endReason",
          (""" + MARKED_INCORRECT + """
          ) AS "markedIncorrect",
          (""" + EMPTIED + """
          ) AS "emptied"
        FROM result r WHERE r.workspace_id = :workspaceId AND r.id = ANY(CAST(:ids AS uuid[]))
        """, nativeQuery = true)
    List<HeldState> heldStates(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    interface HeldState {
        UUID getId();

        @Nullable
        String getEndReason();

        boolean getMarkedIncorrect();

        boolean getEmptied();
    }

    /**
     * Locks the open results of the items in id order, before a writer that holds the items ends some of them. The order in
     * which an update meets its rows is not the id order in which a text's writer shares them.
     */
    @Query(
            value =
                    "SELECT r.id FROM result r WHERE r.workspace_id=:workspaceId AND r.item_id=ANY(CAST(:itemIds AS bigint[]))"
                            + " AND r.ended_at IS NULL ORDER BY r.id FOR NO KEY UPDATE",
            nativeQuery = true)
    List<UUID> lockOpenInIdOrder(@Param("workspaceId") long workspaceId, @Param("itemIds") Long... itemIds);

    /**
     * Locks every result of the item in id order, before an item review writes a newer one. That can give an identity to
     * a problem of an ended result ({@link ProblemLineageWriter}), and {@code touch_problem_parent} then changes the
     * result.
     */
    @Query(
            value = "SELECT r.id FROM result r WHERE r.workspace_id=:workspaceId AND r.item_id=:itemId"
                    + " ORDER BY r.id FOR NO KEY UPDATE",
            nativeQuery = true)
    List<UUID> lockOfItemInIdOrder(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    /** Share-locks the team's results, and those of the problems, in id order, until the transaction ends. */
    @Query(
            value = "SELECT r.id FROM result r WHERE r.workspace_id=:workspaceId AND (r.id=ANY(CAST(:ids AS uuid[]))"
                    + " OR r.id IN (SELECT p.result_id FROM problem p WHERE p.workspace_id=:workspaceId"
                    + " AND p.id=ANY(CAST(:problemIds AS uuid[]))))"
                    + " AND EXISTS (SELECT 1 FROM team_result l WHERE l.result_id=r.id"
                    + " AND l.workspace_id=:workspaceId AND l.team_id=:teamId)"
                    + " ORDER BY r.id FOR SHARE",
            nativeQuery = true)
    List<UUID> shareOfTeamInIdOrder(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") UUID teamId,
            @Param("ids") UUID[] ids,
            @Param("problemIds") UUID[] problemIds);

    /** The results among {@code ids} that no feedback cites, read after the caller locked them. */
    @Query(
            value = "SELECT r.id FROM result r WHERE r.workspace_id=:workspaceId AND r.id=ANY(CAST(:ids AS uuid[]))"
                    + " AND NOT EXISTS(SELECT 1 FROM text_source b WHERE b.workspace_id=r.workspace_id"
                    + " AND b.result_id=r.id) ORDER BY r.id",
            nativeQuery = true)
    List<UUID> withoutFeedbackBasis(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    /** The open result of the pair in {@code lineageSetupId}'s lineage: each lineage holds its own current claim. */
    @Query("""
        SELECT r FROM Result r
        WHERE r.workspaceId = :workspaceId AND r.practiceId = :practiceId
          AND r.itemId = :itemId AND r.endedAt IS NULL
          AND (r.developerId = :developerId OR (r.developerId IS NULL AND :developerId IS NULL))
          AND (r.lineageSetupId = :lineageSetupId OR (r.lineageSetupId IS NULL AND :lineageSetupId IS NULL))
        """)
    Optional<Result> findCurrentClaim(
            @Param("workspaceId") long workspaceId,
            @Param("practiceId") long practiceId,
            @Param("itemId") long itemId,
            @Param("developerId") @Nullable Long developerId,
            @Param("lineageSetupId") @Nullable UUID lineageSetupId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
        UPDATE Result r SET r.endedAt = CASE WHEN r.recordedAt > :at THEN r.recordedAt ELSE :at END,
            r.endReason = :reason
        WHERE r.workspaceId = :workspaceId AND r.itemId = :itemId AND r.endedAt IS NULL
          AND EXISTS (SELECT 1 FROM Review source WHERE source.id = r.reviewId
              AND source.workspaceId = r.workspaceId AND source.orderedAt <= :at)
        """)
    int endCurrent(
            @Param("workspaceId") long workspaceId,
            @Param("itemId") long itemId,
            @Param("reason") ResultEndReason reason,
            @Param("at") Instant at);

    /**
     * The earlier results that result {@code :resultId} can compare its problems with: of the same practice, item,
     * developer and lineage, and of a version that expects the same ({@code alikeVersionIds}, from {@code MeaningKeys}).
     * It needs no currentness: a push ends the earlier claim, and the comparison is about that version. A result that a
     * newer one outranked was never the previous decision, and a result with an active incorrect mark is no basis. A
     * comparison never crosses a team boundary, as reuse does not (ADR 0167 decision 3).
     */
    String EARLIER_COMPARABLE = """
        SELECT r.* FROM result r
        JOIN result n ON n.id = :resultId AND n.workspace_id = r.workspace_id
        JOIN review_practice prior_method ON prior_method.review_id = r.review_id
          AND prior_method.practice_id = r.practice_id AND prior_method.workspace_id = r.workspace_id
        JOIN review_practice requested_method ON requested_method.review_id = n.review_id
          AND requested_method.practice_id = r.practice_id AND requested_method.workspace_id = r.workspace_id
        JOIN review prior_review ON prior_review.id=r.review_id AND prior_review.workspace_id=r.workspace_id
        JOIN review requested_review ON requested_review.id=n.review_id AND requested_review.workspace_id=r.workspace_id
        WHERE r.workspace_id = :workspaceId AND r.practice_id = n.practice_id AND r.item_id = n.item_id
          AND r.practice_version_id IN (:alikeVersionIds) AND r.id <> n.id
          AND r.person_account_id IS NOT DISTINCT FROM n.person_account_id
          AND r.lineage_setup_id IS NOT DISTINCT FROM n.lineage_setup_id
          AND prior_review.kind = 'ITEM'
          AND prior_review.audience_team_id IS NOT DISTINCT FROM requested_review.audience_team_id
          AND r.end_reason IS DISTINCT FROM 'OUTRANKED'
          AND (prior_review.ordered_at < requested_review.ordered_at
            OR (prior_review.ordered_at = requested_review.ordered_at AND r.recorded_at < n.recorded_at))
          AND prior_method.method IS NOT NULL
          AND NOT EXISTS (SELECT 1 FROM result_mark m WHERE m.result_id = r.id
            AND m.workspace_id = r.workspace_id AND m.kind = 'INCORRECT' AND m.removed_at IS NULL)
        """;

    String NEWEST_COMPARABLE = " ORDER BY prior_review.ordered_at DESC, r.recorded_at DESC, r.id DESC LIMIT 1";

    /** The result that the seal compares a new result with: the newest earlier one, whatever model or engine measured it. */
    @Query(value = EARLIER_COMPARABLE + NEWEST_COMPARABLE, nativeQuery = true)
    Optional<Result> findPreviousComparable(
            @Param("workspaceId") long workspaceId,
            @Param("resultId") UUID resultId,
            @Param("alikeVersionIds") Collection<Long> alikeVersionIds);

    /**
     * The newest earlier result that a stored result can be read as compared with. Between two model methods only a
     * lineage row says that the seal compared them. Without one, nobody knows if their problems match, so they do not read as compared.
     */
    @Query(value = EARLIER_COMPARABLE + """
          AND ((prior_method.method->>'modelDigest' = requested_method.method->>'modelDigest'
              AND prior_method.method->>'epoch' = requested_method.method->>'epoch')
            OR EXISTS (SELECT 1 FROM problem_lineage l WHERE l.workspace_id = r.workspace_id
              AND l.result_id = n.id AND l.prior_result_id = r.id))
        """ + NEWEST_COMPARABLE, nativeQuery = true)
    Optional<Result> findRecordedComparable(
            @Param("workspaceId") long workspaceId,
            @Param("resultId") UUID resultId,
            @Param("alikeVersionIds") Collection<Long> alikeVersionIds);

    @Query(value = """
        SELECT r.* FROM result r
        JOIN review_practice prior_method ON prior_method.review_id = r.review_id
          AND prior_method.practice_id = r.practice_id AND prior_method.workspace_id = r.workspace_id
        JOIN review_practice requested_method ON requested_method.review_id = :reviewId
          AND requested_method.practice_id = r.practice_id AND requested_method.workspace_id = r.workspace_id
        JOIN review prior_review ON prior_review.id=r.review_id AND prior_review.workspace_id=r.workspace_id
        JOIN review requested_review ON requested_review.id=:reviewId AND requested_review.workspace_id=r.workspace_id
        WHERE r.workspace_id = :workspaceId AND r.practice_id = :practiceId AND r.item_id = :itemId
          AND r.practice_version_id IN (:alikeVersionIds)
          AND prior_review.audience_team_id IS NOT DISTINCT FROM requested_review.audience_team_id
          AND r.lineage_setup_id IS NOT DISTINCT FROM requested_review.lineage_setup_id
          AND ((prior_review.kind='ITEM' AND requested_review.kind='ITEM'
              AND prior_review.version_kind IS DISTINCT FROM 'SUBMITTED_VERSION'
              AND requested_review.version_kind IS DISTINCT FROM 'SUBMITTED_VERSION')
            OR r.item_version=:itemVersion)
          AND r.person_account_id IS NOT DISTINCT FROM :developerId
          AND r.ended_at IS NULL AND\s""" + Result.CAPTURED_PROOF_SQL + """
          AND prior_method.method IS NOT NULL
          AND prior_method.method->>'modelDigest' = requested_method.method->>'modelDigest'
          AND prior_method.method->>'engineBuild' = requested_method.method->>'engineBuild'
          AND prior_method.method->>'epoch' = requested_method.method->>'epoch'
          AND NOT EXISTS (SELECT 1 FROM result_mark m WHERE m.result_id = r.id
            AND m.workspace_id = r.workspace_id AND m.kind = 'INCORRECT' AND m.removed_at IS NULL)
        """, nativeQuery = true)
    Optional<Result> findReuseCandidate(
            @Param("workspaceId") long workspaceId,
            @Param("reviewId") UUID reviewId,
            @Param("practiceId") long practiceId,
            @Param("alikeVersionIds") Collection<Long> alikeVersionIds,
            @Param("itemId") long itemId,
            @Param("itemVersion") String itemVersion,
            @Param("developerId") @Nullable Long developerId);
}
