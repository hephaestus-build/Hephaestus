package de.tum.cit.aet.hephaestus.profile.goals;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("The owner row policy scopes the goals to their account")
@Transactional(readOnly = true)
public interface LearningGoalRepository extends JpaRepository<LearningGoal, UUID> {
    List<LearningGoal> findByAccountIdOrderByCreatedAtAscIdAsc(long accountId);

    Optional<LearningGoal> findByIdAndAccountId(UUID id, long accountId);

    /** One change of a person's profile at a time. The key covers the goals, the preferences and the note. */
    @Query(
            value = "SELECT count(pg_advisory_xact_lock(hashtextextended('profile:' || CAST(:accountId AS text), 0)))",
            nativeQuery = true)
    long lockOwner(@Param("accountId") long accountId);
}
