package de.tum.cit.aet.hephaestus.plans.programs;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Each call needs the workspace bound ({@code OwnerScope.ofWorkspaceJob}). Without it, the tables refuse the query. */
@Transactional(readOnly = true)
public interface ProgramPersonRepository extends JpaRepository<ProgramPerson, ProgramPerson.Id> {
    record Named(UUID programId, ProgramPerson.Role role, long accountId) {}

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.plans.programs.ProgramPersonRepository$Named(
            n.id.programId, n.id.role, n.id.accountId)
        FROM ProgramPerson n WHERE n.workspaceId = :workspaceId AND n.id.programId = :programId
        ORDER BY n.id.accountId
        """)
    List<Named> findOfProgram(@Param("workspaceId") long workspaceId, @Param("programId") UUID programId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        INSERT INTO plan_program_person(program_id, role, account_id, workspace_id, created_at)
        SELECT CAST(:programId AS uuid), CAST(:role AS varchar), account_id, :workspaceId, CAST(:now AS timestamptz)
        FROM unnest(CAST(:accountIds AS bigint[])) account_id
        ON CONFLICT (program_id, role, account_id) DO NOTHING
        """, nativeQuery = true)
    int insert(
            @Param("workspaceId") long workspaceId,
            @Param("programId") UUID programId,
            @Param("role") String role,
            @Param("accountIds") Long[] accountIds,
            @Param("now") Instant now);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        DELETE FROM plan_program_person WHERE workspace_id = :workspaceId AND program_id = :programId AND role = :role
          AND account_id <> ALL(CAST(:kept AS bigint[]))
        """, nativeQuery = true)
    int deleteAllBut(
            @Param("workspaceId") long workspaceId,
            @Param("programId") UUID programId,
            @Param("role") String role,
            @Param("kept") Long[] kept);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("""
        DELETE FROM ProgramPerson n
        WHERE n.workspaceId = :workspaceId AND n.id.programId = :programId AND n.id.role = :role
          AND n.id.accountId = :accountId
        """)
    int deleteOne(
            @Param("workspaceId") long workspaceId,
            @Param("programId") UUID programId,
            @Param("role") ProgramPerson.Role role,
            @Param("accountId") long accountId);

    /**
     * A native statement, so that Hibernate first writes the end of the membership. That write waits for an admin who
     * names the person at the same time.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        DELETE FROM plan_program_person
        WHERE workspace_id = :workspaceId AND account_id = :accountId AND role IN ('AUDIENCE', 'CONTACT')
        """, nativeQuery = true)
    int deleteDeparted(@Param("workspaceId") long workspaceId, @Param("accountId") long accountId);
}
