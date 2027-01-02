package de.tum.cit.aet.hephaestus.plans.programs;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Each call needs the workspace bound ({@code OwnerScope.ofWorkspaceJob}). Without it, the tables refuse the query. */
@Transactional(readOnly = true)
interface ProgramVersionRepository extends JpaRepository<ProgramVersion, ProgramVersion.Id> {
    /** A version without its document. */
    record Published(
            int number, Instant publishedAt, @Nullable Long authorId) {}

    /** What a version called a step. */
    record StepName(String key, String name) {}

    Optional<ProgramVersion> findFirstByWorkspaceIdAndIdProgramIdOrderByIdNumberDesc(long workspaceId, UUID programId);

    Optional<ProgramVersion> findByWorkspaceIdAndIdProgramIdAndIdNumber(long workspaceId, UUID programId, int number);

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.plans.programs.ProgramVersionRepository$Published(
            v.id.number, v.publishedAt, v.authorId)
        FROM ProgramVersion v WHERE v.workspaceId = :workspaceId AND v.id.programId = :programId
        ORDER BY v.id.number DESC
        """)
    List<Published> findPublished(@Param("workspaceId") long workspaceId, @Param("programId") UUID programId);

    /** Every step that a version of the program published, each once. Its name never differs between two versions. */
    @NativeQuery("""
            SELECT DISTINCT step->>'key', step->>'name'
            FROM plan_program_version v CROSS JOIN LATERAL jsonb_array_elements(v.document->'steps') step
            WHERE v.workspace_id = :workspaceId AND v.program_id = :programId
            """)
    List<StepName> findStepNames(@Param("workspaceId") long workspaceId, @Param("programId") UUID programId);

    List<ProgramVersion> findByWorkspaceIdAndIdProgramId(long workspaceId, UUID programId);

    /** Takes words out of a version. The database refuses every other change of its document. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            UPDATE plan_program_version SET document = CAST(:document AS jsonb)
            WHERE workspace_id = :workspaceId AND program_id = :programId AND number = :number
            """)
    int erase(
            @Param("workspaceId") long workspaceId,
            @Param("programId") UUID programId,
            @Param("number") int number,
            @Param("document") String document);

    /** The programs of the workspace that were published at some time, also when they are withdrawn now. */
    @Query("SELECT DISTINCT v.id.programId FROM ProgramVersion v WHERE v.workspaceId = :workspaceId")
    List<UUID> findProgramsWithAVersion(@Param("workspaceId") long workspaceId);
}
