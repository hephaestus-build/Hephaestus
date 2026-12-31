package de.tum.cit.aet.hephaestus.mentoring.runtime;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface SessionRecordRepository extends JpaRepository<SessionRecord, String> {
    /** Records the session before its first event leaves. A repetition changes nothing. */
    @Modifying
    @Query(value = """
            INSERT INTO session (address, workspace_id, account_id, state, created_at)
            VALUES (:address, :workspaceId, :accountId, 'OPEN', :createdAt)
            ON CONFLICT (address) DO NOTHING
            """, nativeQuery = true)
    int record(
            @Param("address") String address,
            @Param("workspaceId") long workspaceId,
            @Param("accountId") @Nullable Long accountId,
            @Param("createdAt") Instant createdAt);

    boolean existsByWorkspaceIdAndAddress(long workspaceId, String address);

    @WorkspaceAgnostic("The owner row policy scopes the sessions to their person, in every workspace")
    List<SessionRecord> findByAccountIdOrderByAddress(long accountId);

    @Modifying
    @WorkspaceAgnostic("The owner row policy scopes the sessions to their person, in every workspace")
    @Query("DELETE FROM SessionRecord s WHERE s.accountId = :accountId")
    void deleteByAccountId(@Param("accountId") long accountId);

    /** The addresses of the Mentors, also of the people who left. */
    @Query("SELECT s.address FROM SessionRecord s WHERE s.workspaceId = :workspaceId AND s.accountId IS NOT NULL"
            + " ORDER BY s.address")
    List<String> findMentors(@Param("workspaceId") long workspaceId);

    /** The addresses of all sessions, also of the people who left. */
    @Query("SELECT s.address FROM SessionRecord s WHERE s.workspaceId = :workspaceId ORDER BY s.address")
    List<String> findAddresses(@Param("workspaceId") long workspaceId);

    /** The people whose Mentors are among these sessions. */
    @Query("SELECT s.accountId FROM SessionRecord s WHERE s.workspaceId = :workspaceId AND s.address IN :addresses"
            + " AND s.accountId IS NOT NULL ORDER BY s.accountId")
    List<Long> findPeople(@Param("workspaceId") long workspaceId, @Param("addresses") Collection<String> addresses);

    Optional<SessionRecord> findByWorkspaceIdAndAddress(long workspaceId, String address);

    /** Adds this time to what each of these sessions must still end. It leaves out a row that somebody else holds. */
    @Modifying
    @Query(value = """
            UPDATE session SET copies_gone_from = least(copies_gone_from, :from),
                copies_gone_to = greatest(copies_gone_to, :to)
            WHERE workspace_id = :workspaceId AND address IN (SELECT s.address FROM session s
                WHERE s.workspace_id = :workspaceId AND s.address = ANY(:addresses)
                ORDER BY s.address FOR UPDATE SKIP LOCKED)
            """, nativeQuery = true)
    void markCopies(
            @Param("workspaceId") long workspaceId,
            @Param("addresses") String[] addresses,
            @Param("from") Instant from,
            @Param("to") Instant to);

    @Modifying
    @Query(value = """
            UPDATE session SET copies_gone_from = least(copies_gone_from, :from),
                copies_gone_to = greatest(copies_gone_to, :to)
            WHERE workspace_id = :workspaceId AND address = :address
            """, nativeQuery = true)
    void markCopiesOf(
            @Param("workspaceId") long workspaceId,
            @Param("address") String address,
            @Param("from") Instant from,
            @Param("to") Instant to);

    /** The session has ended what it copied in this time. A longer time that came meanwhile stays. */
    @Modifying
    @Query(
            "UPDATE SessionRecord s SET s.copiesGoneFrom = NULL, s.copiesGoneTo = NULL WHERE s.workspaceId = :workspaceId"
                    + " AND s.address = :address AND s.copiesGoneFrom = :from AND s.copiesGoneTo = :to")
    void confirmCopies(
            @Param("workspaceId") long workspaceId,
            @Param("address") String address,
            @Param("from") Instant from,
            @Param("to") Instant to);

    /** Removes the rows of a workspace that is purged, and names each store that they stood for. */
    @Query(
            value = "SELECT address FROM public.take_sessions('WORKSPACE_PURGE', :workspaceId, CAST(NULL AS bigint))"
                    + " ORDER BY address",
            nativeQuery = true)
    List<String> takeOfWorkspace(@Param("workspaceId") long workspaceId);

    /**
     * Removes the rows of the absorbed account, and names the workspace of each. The account that stays then has a row
     * for each of these workspaces, also when only the absorbed account had a session there.
     */
    @WorkspaceAgnostic("A verified account claim moves the sessions of that person across all their workspaces")
    @Query(
            value = "SELECT workspace_id FROM public.take_sessions('ACCOUNT_ABSORB', :absorbed, :claimed)"
                    + " ORDER BY workspace_id",
            nativeQuery = true)
    List<Long> takeOfAbsorbed(@Param("absorbed") long absorbed, @Param("claimed") long claimed);
}
