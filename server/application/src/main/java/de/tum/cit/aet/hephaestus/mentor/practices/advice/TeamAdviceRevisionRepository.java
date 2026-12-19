package de.tum.cit.aet.hephaestus.mentor.practices.advice;

import de.tum.cit.aet.hephaestus.reviews.practices.spi.RawObservationAccess;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** A project team's guidance revisions. */
@RawObservationAccess
public interface TeamAdviceRevisionRepository extends JpaRepository<TeamAdviceRevision, UUID> {

    Optional<TeamAdviceRevision> findByWorkspaceIdAndTeamIdAndId(long workspaceId, UUID teamId, UUID id);

    Optional<TeamAdviceRevision> findByWorkspaceIdAndAdviceIdAndNumber(long workspaceId, UUID adviceId, int number);

    /** A new revision, written in the transaction that holds its entry's lock. Every source is cited. */
    @Modifying
    @Query(
            value = "INSERT INTO team_advice_revision (id, workspace_id, team_id, advice_id, number, text, review_id,"
                    + " cited_count, source_count, written_at) VALUES (:id, :workspaceId, :teamId, :adviceId, :number,"
                    + " :text, :reviewId, :sourceCount, :sourceCount, clock_timestamp())",
            nativeQuery = true)
    int insertWritten(
            @Param("id") UUID id,
            @Param("workspaceId") long workspaceId,
            @Param("teamId") UUID teamId,
            @Param("adviceId") UUID adviceId,
            @Param("number") int number,
            @Param("text") String text,
            @Param("reviewId") UUID reviewId,
            @Param("sourceCount") int sourceCount);
}
