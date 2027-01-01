package de.tum.cit.aet.hephaestus.reviews.reviewoutput;

import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface ReviewResultListRepository extends Repository<Result, UUID> {
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.reviews.reviewoutput.ReviewResultListRepository$MarkTime(
            m.resultId, m.kind, m.createdAt)
        FROM ResultMark m WHERE m.workspaceId = :workspaceId AND m.resultId IN :ids AND m.removedAt IS NULL
        """)
    List<MarkTime> markTimes(long workspaceId, Collection<UUID> ids);

    record MarkTime(UUID resultId, ResultMarkKind kind, Instant createdAt) {}

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.reviews.reviewoutput.ReviewResultListRepository$ProblemCount(
            s.resultId, COUNT(s))
        FROM Finding s WHERE s.workspaceId = :workspaceId AND s.resultId IN :ids AND s.problemId IS NOT NULL
        GROUP BY s.resultId
        """)
    List<ProblemCount> problemCounts(long workspaceId, Collection<UUID> ids);

    record ProblemCount(UUID resultId, long count) {}

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.reviews.reviewoutput.ReviewResultListRepository$ProblemSummary(
            s.resultId, s.problemId, s.severity, s.statement)
        FROM Finding s WHERE s.workspaceId = :workspaceId AND s.resultId IN :ids AND s.problemId IS NOT NULL
        ORDER BY s.resultId, s.position
        """)
    List<ProblemSummary> problemSummaries(long workspaceId, Collection<UUID> ids);

    /** @param statement null when an erasure took the words of a problem of migrated history */
    record ProblemSummary(
            UUID resultId,
            UUID id,
            Severity severity,
            @Nullable String statement) {}
}
