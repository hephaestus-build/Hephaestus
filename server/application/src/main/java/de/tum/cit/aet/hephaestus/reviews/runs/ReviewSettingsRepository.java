package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.reviews.requests.ReviewScopeMode;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface ReviewSettingsRepository extends JpaRepository<ReviewSettings, Long> {
    Optional<ReviewSettings> findByWorkspaceId(long workspaceId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from ReviewSettings s where s.workspaceId = :workspaceId")
    Optional<ReviewSettings> hold(@Param("workspaceId") long workspaceId);

    record Modes(ReviewScopeMode repositories, ReviewScopeMode people) {}

    /** A review or a roster can be read under a person or board binding. Only the two modes cross that boundary. */
    default Optional<Modes> modes(long workspaceId) {
        return scopeRow(workspaceId).map(row -> new Modes(row.getRepositories(), row.getPeople()));
    }

    interface ScopeRow {
        ReviewScopeMode getRepositories();

        ReviewScopeMode getPeople();
    }

    @Query(value = """
        SELECT s.repositories AS repositories, s.people AS people
        FROM public.workspace_review_scope(:workspaceId) s
        """, nativeQuery = true)
    Optional<ScopeRow> scopeRow(@Param("workspaceId") long workspaceId);
}
