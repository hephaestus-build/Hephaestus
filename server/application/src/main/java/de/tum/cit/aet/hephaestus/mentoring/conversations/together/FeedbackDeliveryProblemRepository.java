package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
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

    /** Clears what the row copied out of statements. The rest of the row stays. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            UPDATE feedback_delivery_problem SET places = '{}', names = '{}'
            WHERE workspace_id = :workspaceId AND item_id = ANY(CAST(:itemIds AS bigint[]))
              AND problem_id = ANY(CAST(:problemIds AS uuid[])) AND (places <> '{}' OR names <> '{}')
            """)
    int forgetWords(
            @Param("workspaceId") long workspaceId,
            @Param("itemIds") Long[] itemIds,
            @Param("problemIds") UUID[] problemIds);

    /** As {@link #of} for a reader without the lock. It keeps no entity that a later step in the transaction would find. */
    default List<Problem> read(long workspaceId, long itemId) {
        return values(workspaceId, itemId).stream()
                .map(row -> new Problem(
                        row.getId(),
                        row.getState(),
                        row.getVersion(),
                        row.getRevision(),
                        FeedbackDeliveryProblem.serious(row.getSeverity()),
                        row.getSeverity() == null,
                        Stream.of(row.getPlaces()).map(Where::parse).toList(),
                        List.of(row.getNames())))
                .toList();
    }

    @Query("""
            SELECT p.id.problemId AS id, p.state AS state, p.version AS version, p.revision AS revision,
                p.severity AS severity, p.places AS places, p.names AS names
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

        String[] getPlaces();

        String[] getNames();
    }
}
