package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import jakarta.persistence.LockModeType;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Lock;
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

    /** Serializes the account's check-in creates, so a repeated request id finds the first check-in. */
    @Query(
            value = "SELECT count(pg_advisory_xact_lock(hashtextextended('check-in:' || CAST(:account AS text), 0)))",
            nativeQuery = true)
    long lockCreates(@Param("account") long account);

    List<MentorCheckIn> findByAccountIdOrderByCreatedAtDescIdDesc(long accountId);

    Optional<MentorCheckIn> findByAccountIdAndRequestId(long accountId, UUID requestId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM MentorCheckIn c WHERE c.accountId = :account AND c.id = :id")
    Optional<MentorCheckIn> lockByAccountIdAndId(@Param("account") long account, @Param("id") UUID id);

    MentorCheckIn saveAndFlush(MentorCheckIn checkIn);

    /** The terms of the account's check-in, or none when it does not exist or another account owns it. */
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.mentor.runtime.MentorCheckInRepository$Terms(c.state, c.localTime, c.timeZone)
            FROM MentorCheckIn c WHERE c.accountId = :account AND c.id = :id
            """)
    Optional<Terms> findTerms(@Param("account") long account, @Param("id") UUID id);

    /** When a check-in is due, in the zone the person agreed it in, and whether it is in force. */
    record Terms(MentorCheckIn.State state, LocalTime localTime, String timeZone) {}
}
