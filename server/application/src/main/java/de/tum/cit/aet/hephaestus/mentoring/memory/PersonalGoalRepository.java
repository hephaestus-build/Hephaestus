package de.tum.cit.aet.hephaestus.mentoring.memory;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

@WorkspaceAgnostic("The owner row policy scopes the personal goal to its account")
interface PersonalGoalRepository extends JpaRepository<PersonalGoal, Long> {
    @Query(
            value =
                    "SELECT count(pg_advisory_xact_lock(hashtextextended('personal-goal:' || CAST(:accountId AS text), 0)))",
            nativeQuery = true)
    long lockOwner(@Param("accountId") long accountId);

    @Modifying
    @Query("DELETE FROM PersonalGoal g WHERE g.accountId = :accountId")
    void deleteByAccountId(@Param("accountId") long accountId);

    /** The account's goal while it keeps its words. A forgotten goal has none. */
    Optional<KeptGoal> findByAccountIdAndWordsIsNotNull(long accountId);

    /** Only the id of a kept goal, never its words. A goal with words always has an id. */
    interface KeptGoal {
        UUID getGoalId();
    }
}
