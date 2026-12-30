package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewScopeMode;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeDeliveryStatus;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

@Transactional
public interface FeedbackBasisRepository extends JpaRepository<TextSource, UUID> {

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackBasisRepository$ReadRow(
            b.feedbackId, b.resultId, b.problemId, b.ordinal)
        FROM TextSource b WHERE b.workspaceId = :workspaceId AND b.feedbackId IN :feedbackIds
        ORDER BY b.feedbackId, b.ordinal, b.id
        """)
    List<ReadRow> findReadRows(long workspaceId, Collection<UUID> feedbackIds);

    record ReadRow(UUID feedbackId, UUID resultId, @Nullable UUID problemId, int ordinal) {}

    @Query("""
        SELECT DISTINCT s.problemId FROM TextSource b
        JOIN Sighting s ON s.resultId = b.resultId AND s.workspaceId = b.workspaceId AND s.seen = true
            AND (b.problemId IS NULL OR b.problemId = s.problemId)
        WHERE b.workspaceId = :workspaceId AND b.feedbackId = :feedbackId
        """)
    List<UUID> findProblemIds(long workspaceId, UUID feedbackId);

    /** The problems that a feedback states, in the order of their results: the rows of {@link #findProblemIds}. */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackBasisRepository$StatedProblem(
            s.problemId, s.statement)
        FROM Sighting s WHERE s.workspaceId = :workspaceId AND s.seen = true AND EXISTS (
            SELECT 1 FROM TextSource b WHERE b.workspaceId = s.workspaceId AND b.feedbackId = :feedbackId
                AND b.resultId = s.resultId AND (b.problemId IS NULL OR b.problemId = s.problemId))
        ORDER BY s.resultId, s.position, s.problemId
        """)
    List<StatedProblem> findStatedProblems(long workspaceId, UUID feedbackId);

    record StatedProblem(UUID id, String summary) {}

    List<TextSource> findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(long workspaceId, UUID feedbackId);

    List<TextSource> findByWorkspaceIdAndResultId(long workspaceId, UUID resultId);

    /**
     * The pieces among {@code feedbackIds} with nothing left to say. A mark ends a private piece, which has one text. On
     * reviewed work it ends only the copies that rest on the marked result, so such a piece ends with its last copy.
     */
    @Query(value = """
        SELECT DISTINCT b.feedback_id FROM text_source b
          JOIN result_mark m ON m.result_id = b.result_id AND m.workspace_id = b.workspace_id
          JOIN feedback f ON f.id = b.feedback_id AND f.workspace_id = b.workspace_id
         WHERE b.feedback_id IN (:feedbackIds) AND b.workspace_id = :workspaceId
           AND m.kind = 'INCORRECT' AND m.removed_at IS NULL
           AND (f.destination <> 'ON_WORK' OR NOT EXISTS (SELECT 1 FROM feedback_copy c
             WHERE c.workspace_id = b.workspace_id AND c.feedback_id = b.feedback_id AND NOT""" + FeedbackCopyRepository.RESTS_ON_INCORRECT_RESULT + "))", nativeQuery = true)
    List<UUID> incorrectFeedbackIds(
            @Param("workspaceId") long workspaceId, @Param("feedbackIds") Collection<UUID> feedbackIds);

    default boolean isIncorrect(long workspaceId, UUID feedbackId) {
        return !incorrectFeedbackIds(workspaceId, List.of(feedbackId)).isEmpty();
    }

    @Query(value = """
        SELECT EXISTS(SELECT 1 FROM result_mark m WHERE m.workspace_id=:workspaceId
          AND m.result_id IN (:resultIds) AND m.kind='INCORRECT' AND m.removed_at IS NULL)
        """, nativeQuery = true)
    boolean hasIncorrectResults(@Param("workspaceId") long workspaceId, @Param("resultIds") Collection<UUID> resultIds);

    List<TextSource> findByWorkspaceIdAndFeedbackIdInOrderByOrdinalAsc(long workspaceId, Collection<UUID> feedbackIds);

    @WorkspaceAgnostic("Verified account absorption moves the same person across all workspaces")
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value = "UPDATE text_source SET person_account_id = :claimedAccountId WHERE person_account_id"
                    + " = :unclaimedAccountId",
            nativeQuery = true)
    int absorbDeveloper(
            @Param("claimedAccountId") long claimedAccountId, @Param("unclaimedAccountId") long unclaimedAccountId);

    @Query(value = """
        SELECT s.delivery_status AS deliveryStatus,s.pause_count AS pauseCount,
          r.repositories AS repositoryScope,r.people AS peopleScope,m.review_selected AS selected,m.left_at AS leftAt,
          a.refuses_ai AS refusesAi,a.feedback_delivery_enabled AS deliveryEnabled
        FROM workspace w JOIN membership m ON m.workspace_id=w.id JOIN account_view a ON a.account_id=m.account_id
          CROSS JOIN LATERAL public.workspace_feedback_sending(w.id) s
          CROSS JOIN LATERAL public.workspace_review_scope(w.id) r
        WHERE w.id=:workspaceId AND a.account_id=:developerId
        """, nativeQuery = true)
    Optional<PolicyRow> policy(@Param("workspaceId") long workspaceId, @Param("developerId") long developerId);

    interface PolicyRow {
        PracticeDeliveryStatus getDeliveryStatus();

        long getPauseCount();

        ReviewScopeMode getRepositoryScope();

        ReviewScopeMode getPeopleScope();

        boolean getSelected();

        @Nullable
        Instant getLeftAt();

        boolean getRefusesAi();

        boolean getDeliveryEnabled();
    }

    /**
     * The problems whose feedback has a Disagree or Not applicable answer as of the cutoff, each with the newest such
     * answer. Feedback about each result that saw the problem counts. With a review, its own feedback does not count.
     *
     * <p>For a review, a Disagree that the developer took back still counts when it removed the comment, because the
     * review would post that comment again.
     */
    @Query(
            value = """
        SELECT DISTINCT ON (fresh.id) fresh.id AS problemId,
          CASE WHEN answer.resolution IN ('DISAGREE','NOT_APPLICABLE') THEN answer.resolution ELSE 'DISAGREE' END AS resolution
         FROM problem fresh
         JOIN sighting old ON old.problem_id=fresh.id AND old.workspace_id=fresh.workspace_id AND old.seen
         JOIN text_source b ON b.result_id=old.result_id AND b.workspace_id=old.workspace_id AND (b.problem_id IS NULL OR b.problem_id=old.problem_id)
         JOIN feedback f ON f.id=b.feedback_id AND f.workspace_id=b.workspace_id AND f.person_account_id=fresh.about_account_id AND f.delivered_at IS NOT NULL
           AND (CAST(:reviewId AS uuid) IS NULL OR f.review_id<>CAST(:reviewId AS uuid))
         JOIN LATERAL (SELECT r.resolution, r.created_at FROM feedback_response r WHERE r.feedback_id=f.id AND r.workspace_id=f.workspace_id
           AND r.created_at<:asOf
           ORDER BY r.created_at DESC,r.id::text DESC LIMIT 1) answer ON true
        WHERE fresh.workspace_id=:workspaceId AND fresh.id IN (:problemIds)
          AND fresh.about_account_id=:developerId
          AND (answer.resolution IN ('DISAGREE','NOT_APPLICABLE') OR (CAST(:reviewId AS uuid) IS NOT NULL
            AND EXISTS (SELECT 1 FROM feedback_response earlier WHERE earlier.workspace_id=f.workspace_id
              AND earlier.feedback_id=f.id AND earlier.resolution='DISAGREE' AND earlier.created_at<:asOf)
            AND EXISTS (SELECT 1 FROM text_source rests JOIN feedback_copy c ON c.feedback_id=rests.feedback_id
                AND c.workspace_id=rests.workspace_id
              WHERE rests.workspace_id=old.workspace_id AND rests.result_id=old.result_id AND c.removal_asked_at<:asOf
                AND EXISTS (SELECT 1 FROM\s""" + FeedbackCopyRepository.SUPPORT_OF_COPY + """
                 support WHERE support.result_id=old.result_id AND (support.problem_id IS NULL OR support.problem_id=old.problem_id)))))
          AND\s""" + FeedbackDisplayEvidence.COMMUNICATED + """
        ORDER BY fresh.id, answer.created_at DESC, answer.resolution
        """,
            nativeQuery = true)
    List<AnsweredProblem> findAnsweredProblems(
            @Param("workspaceId") long workspaceId,
            @Param("developerId") long developerId,
            @Param("problemIds") Collection<UUID> problemIds,
            @Param("asOf") Instant asOf,
            @Param("reviewId") @Nullable UUID reviewId);

    interface AnsweredProblem {
        UUID getProblemId();

        FeedbackResolution getResolution();
    }

    @WorkspaceAgnostic("Verified account absorption defers both owner-specific person-equality constraints")
    @Modifying
    @Query(
            value = "SET CONSTRAINTS" + " sfk_text_source_result_person,sfk_text_source_feedback_person" + " DEFERRED",
            nativeQuery = true)
    void deferDeveloperConstraints();

    @WorkspaceAgnostic(
            "Verified account absorption validates both person-equality constraints before source" + " cleanup")
    @Modifying
    @Query(
            value = "SET CONSTRAINTS" + " sfk_text_source_result_person,sfk_text_source_feedback_person" + " IMMEDIATE",
            nativeQuery = true)
    void validateDeveloperConstraints();
}
