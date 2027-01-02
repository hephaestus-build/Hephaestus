package de.tum.cit.aet.hephaestus.reviews.evidence;

import de.tum.cit.aet.hephaestus.reviews.evidence.model.Evidence;
import de.tum.cit.aet.hephaestus.reviews.review.spi.RawCheckAccess;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.modulith.NamedInterface;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@RawCheckAccess
@NamedInterface(name = "check", propagate = false)
@Transactional(readOnly = true)
public interface EvidenceRepository extends JpaRepository<Evidence, UUID> {
    List<Evidence> findByWorkspaceIdAndCheckIdInOrderByCheckIdAscOrdinalAsc(
            long workspaceId, Collection<UUID> checkIds);

    /** The quotes that prove findings of these problems, in any of their checks. */
    List<Evidence> findByWorkspaceIdAndProblemIdInOrderByCheckIdAscOrdinalAsc(
            long workspaceId, Collection<UUID> problemIds);

    /** Where one quote of a problem is: its check, its source and its path. It holds no text of the quote. */
    record ProblemQuote(
            UUID checkId, String source, @Nullable String path) {}

    /** The place of each quote that proves a problem in one of these checks, also of a quote whose text ended. */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.reviews.evidence.EvidenceRepository$ProblemQuote(
            e.checkId, e.source, e.path)
        FROM Evidence e
        WHERE e.workspaceId = :workspaceId AND e.checkId IN :checkIds AND e.problemId IS NOT NULL
        ORDER BY e.checkId, e.ordinal
        """)
    List<ProblemQuote> findProblemQuotes(
            @Param("workspaceId") long workspaceId, @Param("checkIds") Collection<UUID> checkIds);

    /** Clears the words of every quote of these checks, where they are and who wrote them. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        UPDATE evidence SET quote = NULL, source_path = NULL, path = NULL, part_native_id = NULL,
            part_scope = NULL, part_label = NULL, writer_keys = NULL, writer_account_ids = NULL, call = NULL
        WHERE workspace_id = :workspaceId AND check_id = ANY(CAST(:checkIds AS uuid[]))
        """, nativeQuery = true)
    void clearWords(@Param("workspaceId") long workspaceId, @Param("checkIds") UUID[] checkIds);
}
