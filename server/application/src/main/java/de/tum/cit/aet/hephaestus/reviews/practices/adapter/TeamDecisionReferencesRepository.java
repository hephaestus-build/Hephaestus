package de.tum.cit.aet.hephaestus.reviews.practices.adapter;

import de.tum.cit.aet.hephaestus.reviews.practices.model.Problem;
import de.tum.cit.aet.hephaestus.reviews.practices.model.Result;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackProducer;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * The problems of a team's linked observations that have an identity, with the result and review that recorded them.
 * The producers parameter is always the team mentor and observations only. Each query leaves out a review with neither a
 * seal nor a close, and a scan or a trial, as {@code ResultRepository.findOfTeamReview} does: none of their problems is
 * citable.
 */
interface TeamDecisionReferencesRepository extends Repository<Problem, UUID> {
    /** A problem, its result, and the review that recorded the result: the producing review. */
    record Candidate(UUID problemId, String identity, String summary, Result result, UUID reviewId) {}

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.reviews.practices.adapter.TeamDecisionReferencesRepository$Candidate(
            p.id, p.identity, p.summary, s, r.id)
        FROM Problem p
          JOIN Result s ON s.id = p.resultId AND s.workspaceId = p.workspaceId
          JOIN TeamResult t ON t.resultId = s.id AND t.workspaceId = s.workspaceId
          JOIN Review r ON r.id = s.reviewId AND r.workspaceId = s.workspaceId
        WHERE p.workspaceId = :workspaceId AND p.id = :problemId AND t.teamId = :teamId AND p.identity IS NOT NULL
          AND r.feedbackProducer IN :producers AND (r.sealedAt IS NOT NULL OR r.completedAt IS NOT NULL)
          AND r.kind = de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewKind.ITEM
          AND r.origin <> de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewOrigin.TRIAL
        """)
    List<Candidate> findOfProblem(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") UUID teamId,
            @Param("problemId") UUID problemId,
            @Param("producers") Collection<FeedbackProducer> producers);

    /** The candidates on any of the versions with any of the identities; the caller matches each stored triple. */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.reviews.practices.adapter.TeamDecisionReferencesRepository$Candidate(
            p.id, p.identity, p.summary, s, r.id)
        FROM Problem p
          JOIN Result s ON s.id = p.resultId AND s.workspaceId = p.workspaceId
          JOIN TeamResult t ON t.resultId = s.id AND t.workspaceId = s.workspaceId
          JOIN Review r ON r.id = s.reviewId AND r.workspaceId = s.workspaceId
        WHERE p.workspaceId = :workspaceId AND t.teamId = :teamId AND s.itemVersion IN :versions
          AND p.identity IN :identities
          AND r.feedbackProducer IN :producers AND (r.sealedAt IS NOT NULL OR r.completedAt IS NOT NULL)
          AND r.kind = de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewKind.ITEM
          AND r.origin <> de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewOrigin.TRIAL
        ORDER BY s.recordedAt DESC, p.id
        """)
    List<Candidate> findOnVersions(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") UUID teamId,
            @Param("versions") Collection<String> versions,
            @Param("identities") Collection<String> identities,
            @Param("producers") Collection<FeedbackProducer> producers);
}
