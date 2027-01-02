package de.tum.cit.aet.hephaestus.mentoring.sessions;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface SessionRecordRepository extends JpaRepository<SessionRecord, String> {
    /** The items of both times together. An empty {@code items} names every item, as null does in the row. */
    String ITEMS = """
            CASE WHEN copies_gone_from IS NULL THEN NULLIF(CAST(:items AS text[]), '{}')
                WHEN copies_gone_items IS NULL OR cardinality(CAST(:items AS text[])) = 0 THEN NULL
                ELSE ARRAY(SELECT DISTINCT unnest(copies_gone_items || CAST(:items AS text[])) ORDER BY 1) END
            """;

    /** Records the session before its first event leaves. A repetition changes nothing. */
    @Transactional(propagation = Propagation.MANDATORY)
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

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            UPDATE session SET model_wait = :id, model_wait_until = CASE WHEN :budget THEN
                (date_trunc('month', now() AT TIME ZONE 'UTC') + interval '1 month') AT TIME ZONE 'UTC' END
            WHERE workspace_id = :workspaceId AND address = :address AND state = 'OPEN'
            """, nativeQuery = true)
    int waitForModel(
            @Param("workspaceId") long workspaceId,
            @Param("address") String address,
            @Param("id") UUID id,
            @Param("budget") boolean budget);

    interface Waiting {
        String getAddress();

        UUID getModelWait();
    }

    @Query(
            "SELECT s.address AS address, s.modelWait AS modelWait FROM SessionRecord s WHERE s.workspaceId = :workspaceId"
                    + " AND s.modelWait IS NOT NULL AND s.state = OPEN ORDER BY s.address")
    List<Waiting> waiting(@Param("workspaceId") long workspaceId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("UPDATE SessionRecord s SET s.modelWait = NULL, s.modelWaitUntil = NULL"
            + " WHERE s.workspaceId = :workspaceId AND s.address = :address AND s.modelWait = :id")
    void resumed(@Param("workspaceId") long workspaceId, @Param("address") String address, @Param("id") UUID id);

    boolean existsByWorkspaceIdAndAddress(long workspaceId, String address);

    @WorkspaceAgnostic("The owner row policy scopes the sessions to their person, in every workspace")
    List<SessionRecord> findByAccountIdOrderByAddress(long accountId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @WorkspaceAgnostic("The owner row policy scopes the sessions to their person, in every workspace")
    @Query("DELETE FROM SessionRecord s WHERE s.accountId = :accountId")
    void deleteByAccountId(@Param("accountId") long accountId);

    /** The addresses of personal sessions, also of the people who left. */
    @Query("SELECT s.address FROM SessionRecord s WHERE s.workspaceId = :workspaceId AND s.accountId IS NOT NULL"
            + " ORDER BY s.address")
    List<String> findPersonalSessions(@Param("workspaceId") long workspaceId);

    /** The addresses of all sessions, also of the people who left. */
    @Query("SELECT s.address FROM SessionRecord s WHERE s.workspaceId = :workspaceId ORDER BY s.address")
    List<String> findAddresses(@Param("workspaceId") long workspaceId);

    /** The people who have a personal session in the workspace, also those who left. */
    @Query("SELECT s.accountId FROM SessionRecord s WHERE s.workspaceId = :workspaceId AND s.accountId IS NOT NULL"
            + " ORDER BY s.accountId")
    List<Long> findPeople(@Param("workspaceId") long workspaceId);

    /** The version of the row, which stays the same until the end of the transaction. Each write makes a new one. */
    @Query(value = """
            SELECT CAST(xmin AS text) FROM session WHERE workspace_id = :workspaceId AND address = :address FOR SHARE
            """, nativeQuery = true)
    Optional<String> holdVersion(@Param("workspaceId") long workspaceId, @Param("address") String address);

    Optional<SessionRecord> findByWorkspaceIdAndAddress(long workspaceId, String address);

    /** Adds this time to what each of these sessions must still end. It leaves out a row that somebody else holds. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            UPDATE session SET copies_gone_from = least(copies_gone_from, :from),
                copies_gone_to = greatest(copies_gone_to, :to), copies_gone_items =
            """ + ITEMS + """
            WHERE workspace_id = :workspaceId AND address IN (SELECT s.address FROM session s
                WHERE s.workspace_id = :workspaceId AND s.address = ANY(:addresses)
                ORDER BY s.address FOR UPDATE SKIP LOCKED)
            """, nativeQuery = true)
    void markCopies(
            @Param("workspaceId") long workspaceId,
            @Param("addresses") String[] addresses,
            @Param("from") Instant from,
            @Param("to") Instant to,
            @Param("items") String[] items);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            UPDATE session SET copies_gone_from = least(copies_gone_from, :from),
                copies_gone_to = greatest(copies_gone_to, :to), copies_gone_items =
            """ + ITEMS + """
            WHERE workspace_id = :workspaceId AND address = :address
            """, nativeQuery = true)
    void markCopiesOf(
            @Param("workspaceId") long workspaceId,
            @Param("address") String address,
            @Param("from") Instant from,
            @Param("to") Instant to,
            @Param("items") String[] items);

    /** The session has ended what it copied in this time. A longer time that came meanwhile stays. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            UPDATE session SET copies_gone_from = NULL, copies_gone_to = NULL, copies_gone_items = NULL
            WHERE workspace_id = :workspaceId AND address = :address AND copies_gone_from = :from AND copies_gone_to = :to
                AND copies_gone_items IS NOT DISTINCT FROM NULLIF(CAST(:items AS text[]), '{}')
            """, nativeQuery = true)
    void confirmCopies(
            @Param("workspaceId") long workspaceId,
            @Param("address") String address,
            @Param("from") Instant from,
            @Param("to") Instant to,
            @Param("items") String[] items);

    /** What the sessions of this person must still end, as one text. It is another text after each change. */
    @WorkspaceAgnostic("The owner row policy scopes the sessions to their person, in every workspace")
    @Query(value = """
            SELECT COALESCE(string_agg(concat_ws(' ', address, copies_gone_from, copies_gone_to,
                CAST(copies_gone_items AS text)), ';' ORDER BY address), '')
            FROM session WHERE account_id = :accountId
            """, nativeQuery = true)
    String copiesGone(@Param("accountId") long accountId);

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
