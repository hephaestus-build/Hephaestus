package de.tum.cit.aet.hephaestus.plans.goals;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("The owner row policy scopes the goals to their account")
@Transactional(readOnly = true)
public interface GoalRepository extends JpaRepository<Goal, UUID> {
    List<Goal> findByAccountIdOrderByCreatedAtAscIdAsc(long accountId);

    Optional<Goal> findByIdAndAccountId(UUID id, long accountId);

    /** One change of a person's goals at a time. */
    @NativeQuery("SELECT count(pg_advisory_xact_lock(hashtextextended('goals:' || CAST(:accountId AS text), 0)))")
    long lockOwner(@Param("accountId") long accountId);
}
