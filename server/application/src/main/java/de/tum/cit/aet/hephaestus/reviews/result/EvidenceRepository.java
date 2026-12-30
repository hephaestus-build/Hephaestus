package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.reviews.model.Evidence;
import de.tum.cit.aet.hephaestus.reviews.spi.RawObservationAccess;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.modulith.NamedInterface;

@RawObservationAccess
@NamedInterface(name = "result", propagate = false)
public interface EvidenceRepository extends JpaRepository<Evidence, UUID> {
    List<Evidence> findByWorkspaceIdAndResultIdInOrderByResultIdAscOrdinalAsc(
            long workspaceId, Collection<UUID> resultIds);

    /** The quotes that prove sightings of these problems, in any of their results. */
    List<Evidence> findByWorkspaceIdAndProblemIdInOrderByResultIdAscOrdinalAsc(
            long workspaceId, Collection<UUID> problemIds);

    /** Where one quote of a problem is: its result, its source and its path. It holds no text of the quote. */
    record ProblemQuote(
            UUID resultId, String source, @Nullable String path) {}

    /** The place of each quote that proves a problem in one of these results, also of a quote whose text ended. */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.reviews.result.EvidenceRepository$ProblemQuote(
            e.resultId, e.source, e.path)
        FROM Evidence e
        WHERE e.workspaceId = :workspaceId AND e.resultId IN :resultIds AND e.problemId IS NOT NULL
        ORDER BY e.resultId, e.ordinal
        """)
    List<ProblemQuote> findProblemQuotes(
            @Param("workspaceId") long workspaceId, @Param("resultIds") Collection<UUID> resultIds);

    /** Clears the words of every quote of these results, where they are and who wrote them. */
    @Modifying
    @Query(value = """
        UPDATE evidence SET quote = NULL, source_path = NULL, path = NULL, part_native_id = NULL,
            part_scope = NULL, part_label = NULL, writer_keys = NULL, writer_account_ids = NULL, call = NULL
        WHERE workspace_id = :workspaceId AND result_id = ANY(CAST(:resultIds AS uuid[]))
        """, nativeQuery = true)
    void clearWords(@Param("workspaceId") long workspaceId, @Param("resultIds") UUID[] resultIds);
}
