package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewScopeMode;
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

@Transactional(readOnly = true)
public interface FeedbackBasisRepository extends JpaRepository<TextSource, UUID> {

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackBasisRepository$ReadRow(
            b.feedbackId, b.checkId, b.problemId, b.ordinal)
        FROM TextSource b WHERE b.workspaceId = :workspaceId AND b.feedbackId IN :feedbackIds
        ORDER BY b.feedbackId, b.ordinal, b.id
        """)
    List<ReadRow> findReadRows(long workspaceId, Collection<UUID> feedbackIds);

    record ReadRow(UUID feedbackId, UUID checkId, @Nullable UUID problemId, int ordinal) {}

    @Query("""
        SELECT DISTINCT s.problemId FROM TextSource b
        JOIN Finding s ON s.checkId = b.checkId AND s.workspaceId = b.workspaceId AND s.problemId IS NOT NULL
            AND (b.problemId IS NULL OR b.problemId = s.problemId)
        WHERE b.workspaceId = :workspaceId AND b.feedbackId = :feedbackId
        """)
    List<UUID> findProblemIds(long workspaceId, UUID feedbackId);

    /** The problems that a feedback states, in the order of their checks: the rows of {@link #findProblemIds}. */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackBasisRepository$StatedProblem(
            s.problemId, s.statement)
        FROM Finding s WHERE s.workspaceId = :workspaceId AND s.problemId IS NOT NULL AND EXISTS (
            SELECT 1 FROM TextSource b WHERE b.workspaceId = s.workspaceId AND b.feedbackId = :feedbackId
                AND b.checkId = s.checkId AND (b.problemId IS NULL OR b.problemId = s.problemId))
        ORDER BY s.checkId, s.position, s.problemId
        """)
    List<StatedProblem> findStatedProblems(long workspaceId, UUID feedbackId);

    record StatedProblem(UUID id, String summary) {}

    List<TextSource> findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(long workspaceId, UUID feedbackId);

    List<TextSource> findByWorkspaceIdAndCheckId(long workspaceId, UUID checkId);

    /**
     * The pieces among {@code feedbackIds} with nothing left to say. A mark ends a private piece, which has one text. On
     * reviewed work it ends only the copies that rest on the marked check, so such a piece ends with its last copy.
     */
    @Query(value = """
        SELECT DISTINCT b.feedback_id FROM text_source b
          JOIN check_mark m ON m.check_id = b.check_id AND m.workspace_id = b.workspace_id
          JOIN feedback f ON f.id = b.feedback_id AND f.workspace_id = b.workspace_id
         WHERE b.feedback_id IN (:feedbackIds) AND b.workspace_id = :workspaceId
           AND m.kind = 'INCORRECT' AND m.removed_at IS NULL
           AND (f.destination <> 'ON_WORK' OR NOT EXISTS (SELECT 1 FROM feedback_copy c
             WHERE c.workspace_id = b.workspace_id AND c.feedback_id = b.feedback_id AND NOT""" + FeedbackCopyRepository.RESTS_ON_INCORRECT_CHECK + "))", nativeQuery = true)
    List<UUID> incorrectFeedbackIds(
            @Param("workspaceId") long workspaceId, @Param("feedbackIds") Collection<UUID> feedbackIds);

    default boolean isIncorrect(long workspaceId, UUID feedbackId) {
        return !incorrectFeedbackIds(workspaceId, List.of(feedbackId)).isEmpty();
    }

    @Query(value = """
        SELECT EXISTS(SELECT 1 FROM check_mark m WHERE m.workspace_id=:workspaceId
          AND m.check_id IN (:checkIds) AND m.kind='INCORRECT' AND m.removed_at IS NULL)
        """, nativeQuery = true)
    boolean hasIncorrectChecks(@Param("workspaceId") long workspaceId, @Param("checkIds") Collection<UUID> checkIds);

    List<TextSource> findByWorkspaceIdAndFeedbackIdInOrderByOrdinalAsc(long workspaceId, Collection<UUID> feedbackIds);

    @Transactional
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

    @Transactional
    @WorkspaceAgnostic("Verified account absorption defers both owner-specific person-equality constraints")
    @Modifying
    @Query(
            value = "SET CONSTRAINTS" + " sfk_text_source_result_person,sfk_text_source_feedback_person" + " DEFERRED",
            nativeQuery = true)
    void deferDeveloperConstraints();

    @Transactional
    @WorkspaceAgnostic(
            "Verified account absorption validates both person-equality constraints before source" + " cleanup")
    @Modifying
    @Query(
            value = "SET CONSTRAINTS" + " sfk_text_source_result_person,sfk_text_source_feedback_person" + " IMMEDIATE",
            nativeQuery = true)
    void validateDeveloperConstraints();
}
