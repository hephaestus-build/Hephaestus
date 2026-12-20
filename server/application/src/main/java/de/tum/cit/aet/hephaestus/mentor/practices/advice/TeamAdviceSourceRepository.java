package de.tum.cit.aet.hephaestus.mentor.practices.advice;

import de.tum.cit.aet.hephaestus.reviews.practices.spi.RawObservationAccess;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** The team observations behind each guidance revision, as references. */
@RawObservationAccess
public interface TeamAdviceSourceRepository extends JpaRepository<TeamAdviceSource, UUID> {

    List<TeamAdviceSource> findByWorkspaceIdAndRevisionIdIn(long workspaceId, Collection<UUID> revisionIds);

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.mentor.practices.advice.TeamAdviceSourceRepository$DecisionRef(
            d.revisionId, d.decisionId)
        FROM TeamAdviceDecisionSource d
        WHERE d.workspaceId = :workspaceId AND d.teamId = :teamId AND d.revisionId IN :revisionIds
        """)
    List<DecisionRef> findDecisionRefs(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") UUID teamId,
            @Param("revisionIds") Collection<UUID> revisionIds);

    record DecisionRef(UUID revisionId, UUID decisionId) {}

    /** The seal of each review that the revision's sources rest on, else its close; null for a review with neither. */
    @Query("""
            SELECT COALESCE(v.sealedAt, v.completedAt) FROM TeamAdviceSource s, Result r, Review v
            WHERE s.workspaceId = :workspaceId AND s.revisionId = :revisionId
              AND r.id = s.resultId AND r.workspaceId = s.workspaceId
              AND v.id = r.reviewId AND v.workspaceId = r.workspaceId
            """)
    List<@Nullable Instant> findReviewSeals(
            @Param("workspaceId") long workspaceId, @Param("revisionId") UUID revisionId);

    /**
     * The results among {@code ids} that exist, with the seal of their review, else its close, and the team that the
     * result is linked to.
     */
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.mentor.practices.advice.TeamAdviceSourceRepository$Observed(
              r.id, r.reviewId, r.practiceId, r.itemId, r.itemVersion, COALESCE(v.sealedAt, v.completedAt), t.teamId)
            FROM Result r
            JOIN Review v ON v.id = r.reviewId AND v.workspaceId = r.workspaceId
            LEFT JOIN TeamResult t ON t.resultId = r.id AND t.workspaceId = r.workspaceId
            WHERE r.workspaceId = :workspaceId AND r.id IN :ids
            """)
    List<Observed> findObserved(@Param("workspaceId") long workspaceId, @Param("ids") Collection<UUID> ids);

    /** {@code problemId} is empty for a source without a problem, so the statement never binds an untyped null. */
    @Modifying
    @Query(
            value = "INSERT INTO team_advice_source (id, workspace_id, team_id, revision_id, result_id, problem_id,"
                    + " version_id, cited, ordinal) VALUES (gen_random_uuid(), :workspaceId, :teamId, :revisionId,"
                    + " :resultId, CAST(NULLIF(:problemId, '') AS uuid), :versionId, true, :ordinal)",
            nativeQuery = true)
    int insertSource(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") UUID teamId,
            @Param("revisionId") UUID revisionId,
            @Param("resultId") UUID resultId,
            @Param("problemId") String problemId,
            @Param("versionId") UUID versionId,
            @Param("ordinal") int ordinal);

    @Modifying
    @Query(
            value = "INSERT INTO team_advice_decision_source (id, workspace_id, team_id, revision_id, decision_id)"
                    + " VALUES (gen_random_uuid(), :workspaceId, :teamId, :revisionId, :decisionId)",
            nativeQuery = true)
    int insertDecisionSource(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") UUID teamId,
            @Param("revisionId") UUID revisionId,
            @Param("decisionId") UUID decisionId);

    /** A source result as the writer checks it; {@code teamId} is null for a result that no team holds. */
    record Observed(
            UUID id,
            UUID reviewId,
            long practiceId,
            long itemId,
            @Nullable String itemVersion,
            @Nullable Instant sealed,
            @Nullable UUID teamId) {}
}
