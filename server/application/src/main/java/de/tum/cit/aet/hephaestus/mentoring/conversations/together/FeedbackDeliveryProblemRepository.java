package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface FeedbackDeliveryProblemRepository extends Repository<FeedbackDeliveryProblem, FeedbackDeliveryProblem.Id> {
    @Transactional
    FeedbackDeliveryProblem save(FeedbackDeliveryProblem problem);

    @Query("""
            SELECT p FROM FeedbackDeliveryProblem p WHERE p.workspaceId = :workspaceId AND p.id.itemId = :itemId
            ORDER BY p.id.problemId
            """)
    List<FeedbackDeliveryProblem> of(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    /** As {@link #of} for a reader without the lock. It keeps no entity that a later step in the transaction would find. */
    @Query("""
            SELECT p.id.problemId AS id, p.state AS state, p.version AS version, p.revision AS revision,
                p.severity AS severity, p.findingVersionId AS findingVersionId
            FROM FeedbackDeliveryProblem p WHERE p.workspaceId = :workspaceId AND p.id.itemId = :itemId
            ORDER BY p.id.problemId
            """)
    List<Values> values(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    @Query("""
            SELECT p.id.problemId AS finding, p.findingVersionId AS version, p.reviewId AS review, p.saidAt AS saidAt,
                p.revision AS revision, p.severity AS severity, p.state AS state
            FROM FeedbackDeliveryProblem p WHERE p.workspaceId = :workspaceId AND p.id.itemId = :itemId
              AND p.id.problemId IN :findings
            """)
    List<Newest> newest(
            @Param("workspaceId") long workspaceId,
            @Param("itemId") long itemId,
            @Param("findings") Collection<UUID> findings);

    interface Newest {
        UUID getFinding();

        UUID getVersion();

        UUID getReview();

        Instant getSaidAt();

        String getRevision();

        @Nullable
        String getSeverity();

        Problem.State getState();
    }

    interface Values {
        UUID getId();

        Problem.State getState();

        int getVersion();

        String getRevision();

        @Nullable
        String getSeverity();

        UUID getFindingVersionId();
    }
}
