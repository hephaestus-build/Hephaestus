package de.tum.cit.aet.hephaestus.reviews.checks.reviewoutput;

import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckMarkKind;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Severity;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface ReviewCheckListRepository extends Repository<ReviewCheck, UUID> {
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.reviews.checks.reviewoutput.ReviewCheckListRepository$MarkTime(
            m.checkId, m.kind, m.createdAt)
        FROM CheckMark m WHERE m.workspaceId = :workspaceId AND m.checkId IN :ids AND m.removedAt IS NULL
        """)
    List<MarkTime> markTimes(long workspaceId, Collection<UUID> ids);

    record MarkTime(UUID checkId, CheckMarkKind kind, Instant createdAt) {}

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.reviews.checks.reviewoutput.ReviewCheckListRepository$ProblemCount(
            s.checkId, COUNT(s))
        FROM Finding s WHERE s.workspaceId = :workspaceId AND s.checkId IN :ids AND s.problemId IS NOT NULL
        GROUP BY s.checkId
        """)
    List<ProblemCount> problemCounts(long workspaceId, Collection<UUID> ids);

    record ProblemCount(UUID checkId, long count) {}

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.reviews.checks.reviewoutput.ReviewCheckListRepository$ProblemSummary(
            s.checkId, s.problemId, s.severity, s.statement)
        FROM Finding s WHERE s.workspaceId = :workspaceId AND s.checkId IN :ids AND s.problemId IS NOT NULL
        ORDER BY s.checkId, s.position
        """)
    List<ProblemSummary> problemSummaries(long workspaceId, Collection<UUID> ids);

    /** @param statement null when an erasure took the words of a problem of migrated history */
    record ProblemSummary(
            UUID checkId,
            UUID id,
            Severity severity,
            @Nullable String statement) {}
}
