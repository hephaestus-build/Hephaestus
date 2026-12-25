package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.workspaces.settings.PracticeDeliveryStatus;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeMode;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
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

    /** Keep a call's other inputs apart from the citations that decide a piece's order, digest and marks. */
    @Modifying
    @Query(value = """
        INSERT INTO text_source (workspace_id, composed_id, source_kind, read_id, source_revision)
        SELECT :workspaceId, :piece, 'WORK_ITEM', CAST(:item AS varchar), CAST(:version AS text)
        UNION ALL
        SELECT :workspaceId, :piece, 'FEEDBACK', CAST(t.id AS varchar), NULL
          FROM unnest(CAST(:texts AS uuid[])) AS t(id)
        UNION ALL
        SELECT :workspaceId, :piece, 'RESULT', CAST(r.id AS varchar), NULL
          FROM unnest(CAST(:results AS uuid[])) AS r(id)
          WHERE NOT EXISTS (SELECT 1 FROM text_source b WHERE b.workspace_id = :workspaceId
                            AND b.feedback_id = :piece AND b.result_id = r.id)
        """, nativeQuery = true)
    void bindComposition(
            @Param("workspaceId") long workspaceId,
            @Param("piece") UUID piece,
            @Param("item") long item,
            @Param("version") @Nullable String version,
            @Param("results") UUID[] results,
            @Param("texts") UUID[] texts);

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackBasisRepository$ReadRow(
            b.feedbackId, b.resultId, b.problemId, b.ordinal)
        FROM TextSource b WHERE b.workspaceId = :workspaceId AND b.feedbackId IN :feedbackIds
        ORDER BY b.feedbackId, b.ordinal, b.id
        """)
    List<ReadRow> findReadRows(long workspaceId, Collection<UUID> feedbackIds);

    record ReadRow(UUID feedbackId, UUID resultId, @Nullable UUID problemId, int ordinal) {}

    @Query("""
        SELECT DISTINCT p.id FROM TextSource b
        JOIN Problem p ON p.resultId = b.resultId AND p.workspaceId = b.workspaceId
            AND (b.problemId IS NULL OR b.problemId = p.id)
        WHERE b.workspaceId = :workspaceId AND b.feedbackId = :feedbackId
        """)
    List<UUID> findProblemIds(long workspaceId, UUID feedbackId);

    /** The problems that a feedback states, in the order of their results: the rows of {@link #findProblemIds}. */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackBasisRepository$StatedProblem(p.id, p.summary)
        FROM Problem p WHERE p.workspaceId = :workspaceId AND EXISTS (
            SELECT 1 FROM TextSource b WHERE b.workspaceId = p.workspaceId AND b.feedbackId = :feedbackId
                AND b.resultId = p.resultId AND (b.problemId IS NULL OR b.problemId = p.id))
        ORDER BY p.resultId, p.position, p.id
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

    // The immutable trace keeps delivery intent after a later withholding. Missing traces conservatively use an
    // allowance.
    @Query(value = """
        SELECT f.id AS feedbackId, f.destination AS destination, b.result_id AS resultId,
          COALESCE(jsonb_array_length(r.checks -> 'feedbackComposition' -> (f.id::text) -> 'copies') > 0, true)
            AS delivering
        FROM feedback f JOIN text_source b ON b.feedback_id=f.id AND b.workspace_id=f.workspace_id
          JOIN review r ON r.id=f.review_id AND r.workspace_id=f.workspace_id
        WHERE f.workspace_id=:workspaceId AND f.review_id=:reviewId AND f.person_account_id=:developerId
          AND f.destination IN ('PRACTICE_PAGE','CONVERSATION') AND b.result_id IN (:resultIds)
        """, nativeQuery = true)
    List<PrivateDecisionRow> findPrivateDecisions(
            @Param("workspaceId") long workspaceId,
            @Param("reviewId") UUID reviewId,
            @Param("developerId") long developerId,
            @Param("resultIds") Collection<UUID> resultIds);

    interface PrivateDecisionRow {
        UUID getFeedbackId();

        FeedbackDestination getDestination();

        UUID getResultId();

        boolean getDelivering();
    }

    List<TextSource> findByWorkspaceIdAndFeedbackIdInOrderByOrdinalAsc(long workspaceId, Collection<UUID> feedbackIds);

    @Query(value = """
        SELECT i.id AS id, i.kind AS kind, i.source_id AS sourceId, i.parent_id AS parentId,
            i.path AS path, i.removed_at AS removedAt
        FROM item i WHERE i.workspace_id = :workspaceId AND i.id IN (:itemIds)
        """, nativeQuery = true)
    List<ItemRow> findItems(@Param("workspaceId") long workspaceId, @Param("itemIds") Collection<Long> itemIds);

    interface ItemRow {
        long getId();

        String getKind();

        @Nullable
        Long getSourceId();

        @Nullable
        Long getParentId();

        @Nullable
        String getPath();

        @Nullable
        Instant getRemovedAt();
    }

    @WorkspaceAgnostic("Verified account absorption moves the same person across all workspaces")
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value = "UPDATE text_source SET person_account_id = :claimedAccountId WHERE person_account_id"
                    + " = :unclaimedAccountId",
            nativeQuery = true)
    int absorbDeveloper(
            @Param("claimedAccountId") long claimedAccountId, @Param("unclaimedAccountId") long unclaimedAccountId);

    @Query(value = """
        SELECT w.practice_delivery_status AS deliveryStatus,w.practice_rollout_revision AS rolloutRevision,
          w.review_scope_repositories AS repositoryScope,w.review_scope_people AS peopleScope,m.review_selected AS selected,m.left_at AS leftAt,
          a.ai_choice AS aiChoice,a.feedback_delivery_enabled AS deliveryEnabled,
          w.practice_deliver_to_merged AS deliverToMerged
        FROM workspace w JOIN membership m ON m.workspace_id=w.id JOIN account a ON a.id=m.account_id
        WHERE w.id=:workspaceId AND a.id=:developerId
        """, nativeQuery = true)
    Optional<PolicyRow> policy(@Param("workspaceId") long workspaceId, @Param("developerId") long developerId);

    interface PolicyRow {
        PracticeDeliveryStatus getDeliveryStatus();

        long getRolloutRevision();

        ReviewScopeMode getRepositoryScope();

        ReviewScopeMode getPeopleScope();

        boolean getSelected();

        @Nullable
        Instant getLeftAt();

        @Nullable
        AiChoice getAiChoice();

        boolean getDeliveryEnabled();

        /** The workspace's "Post feedback after merge" choice; null inherits the instance default. */
        @Nullable
        Boolean getDeliverToMerged();
    }

    /**
     * The problems whose matching feedback has a Disagree or Not applicable answer as of the cutoff, each with the newest
     * such answer. With a review, its own feedback does not count, and a problem matches by its key alone. Without a
     * review, an answer to feedback about the problem itself also counts, and such a problem needs no key.
     *
     * <p>For a review, a Disagree that the developer took back still counts when it removed the comment, because the
     * review would post that comment again.
     */
    @Query(
            value = """
        SELECT DISTINCT ON (fresh.id) fresh.id AS problemId,
          CASE WHEN answer.resolution IN ('DISAGREE','NOT_APPLICABLE') THEN answer.resolution ELSE 'DISAGREE' END AS resolution
         FROM problem fresh JOIN result current_result ON current_result.id=fresh.result_id AND current_result.workspace_id=fresh.workspace_id
         JOIN result prior ON prior.workspace_id=current_result.workspace_id AND prior.practice_id=current_result.practice_id
           AND prior.item_id=current_result.item_id AND prior.person_account_id=current_result.person_account_id
         JOIN problem old ON old.result_id=prior.id AND old.workspace_id=prior.workspace_id
           AND (old.key=fresh.key OR (CAST(:reviewId AS uuid) IS NULL AND old.id=fresh.id))
         JOIN text_source b ON b.result_id=prior.id AND b.workspace_id=prior.workspace_id AND (b.problem_id IS NULL OR b.problem_id=old.id)
         JOIN feedback f ON f.id=b.feedback_id AND f.workspace_id=b.workspace_id AND f.person_account_id=current_result.person_account_id AND f.delivered_at IS NOT NULL
           AND (CAST(:reviewId AS uuid) IS NULL OR f.review_id<>CAST(:reviewId AS uuid))
         JOIN LATERAL (SELECT r.resolution, r.created_at FROM feedback_response r WHERE r.feedback_id=f.id AND r.workspace_id=f.workspace_id
           AND r.created_at<:asOf
           ORDER BY r.created_at DESC,r.id::text DESC LIMIT 1) answer ON true
        WHERE fresh.workspace_id=:workspaceId AND fresh.id IN (:problemIds)
          AND current_result.person_account_id=:developerId
          AND (answer.resolution IN ('DISAGREE','NOT_APPLICABLE') OR (CAST(:reviewId AS uuid) IS NOT NULL
            AND EXISTS (SELECT 1 FROM feedback_response earlier WHERE earlier.workspace_id=f.workspace_id
              AND earlier.feedback_id=f.id AND earlier.resolution='DISAGREE' AND earlier.created_at<:asOf)
            AND EXISTS (SELECT 1 FROM text_source rests JOIN feedback_copy c ON c.feedback_id=rests.feedback_id
                AND c.workspace_id=rests.workspace_id
              WHERE rests.workspace_id=prior.workspace_id AND rests.result_id=prior.id AND c.removal_asked_at<:asOf
                AND EXISTS (SELECT 1 FROM\s""" + FeedbackCopyRepository.SUPPORT_OF_COPY + """
                 support WHERE support.result_id=prior.id AND (support.problem_id IS NULL OR support.problem_id=old.id)))))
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
