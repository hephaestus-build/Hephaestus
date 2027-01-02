package de.tum.cit.aet.hephaestus.plans.programs;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/** Each call needs the workspace bound ({@code OwnerScope.ofWorkspaceJob}). Without it, the tables refuse the query. */
@Transactional(readOnly = true)
public interface ProgramRepository extends JpaRepository<Program, UUID> {
    List<Program> findByWorkspaceIdOrderByUpdatedAtDescIdAsc(long workspaceId);

    Optional<Program> findByWorkspaceIdAndId(long workspaceId, UUID id);

    /** In the order in which an erasure locks them. */
    @Query("SELECT p.id FROM Program p WHERE p.workspaceId = :workspaceId ORDER BY p.id")
    List<UUID> findIds(@Param("workspaceId") long workspaceId);

    /** Holds the program against every other change of it until the caller's transaction ends. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Program p WHERE p.workspaceId = :workspaceId AND p.id = :id")
    Optional<Program> lock(@Param("workspaceId") long workspaceId, @Param("id") UUID id);

    boolean existsByWorkspaceIdAndId(long workspaceId, UUID id);

    long countByWorkspaceId(long workspaceId);
}
