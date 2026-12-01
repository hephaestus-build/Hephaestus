package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The SQL of a person's agreed check-ins, which are account-owned under row-level security. */
@WorkspaceAgnostic("A check-in belongs to the account and has no workspace; row-level security scopes it")
public interface MentorCheckInRepository extends Repository<MentorCheckIn, UUID> {
    /** The check-ins that follow up the goal; their occurrences go with them. Returns the check-ins deleted. */
    @Modifying
    @Query(value = "DELETE FROM mentor_check_in WHERE account_id = :account AND goal_id = :goal", nativeQuery = true)
    int deleteAboutGoal(@Param("account") long account, @Param("goal") UUID goal);
}
