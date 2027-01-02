package de.tum.cit.aet.hephaestus.accounts.signin.audit;

import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditExport;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Insert-mostly repository for {@link AuthEvent}. The table is append-only at the SQL-grant
 * level in non-test environments; this repository never exposes update / delete beyond what
 * {@link JpaRepository} provides (those methods are simply never called on the auth path).
 */
@Repository
@WorkspaceAgnostic(
        "Auth audit events are account/system-scoped; workspace is an optional reference, not a tenant scope")
@Transactional(readOnly = true)
public interface AuthEventRepository extends JpaRepository<StoredAuthEvent, AuthEvent.Id>, AuditExport, SignInErasure {
    @Override
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    @WorkspaceAgnostic("Account erasure removes a person from the audit entries of every workspace")
    @Query(value = """
        SELECT account_id FROM auth_event WHERE account_id = ANY(CAST(:accountIds AS bigint[]))
        UNION
        SELECT acting_account_id FROM auth_event WHERE acting_account_id = ANY(CAST(:accountIds AS bigint[]))
        ORDER BY 1
        """, nativeQuery = true)
    List<Long> findActors(@Param("accountIds") Long[] accountIds);

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
            UPDATE auth_event SET ip_inet = NULL, user_agent = NULL, details = NULL,
                account_id = CASE WHEN account_id = :accountId THEN NULL ELSE account_id END,
                acting_account_id = CASE WHEN acting_account_id = :accountId THEN NULL ELSE acting_account_id END
             WHERE account_id = :accountId OR acting_account_id = :accountId
        """, nativeQuery = true)
    int redactAuthEvents(@Param("accountId") Long accountId);

    @Override
    default List<Entry> portableEvents(long accountId, Instant since) {
        return findByAccountSince(accountId, since).stream()
                // Operator-authored impersonation events are excluded under Art. 20(4).
                .filter(e -> e.getEventType() != AuthEvent.EventType.IMPERSONATION_BEGIN
                        && e.getEventType() != AuthEvent.EventType.IMPERSONATION_END)
                .map(e -> new Entry(
                        e.getId() != null ? e.getId().getOccurredAt() : null,
                        e.getEventType() != null ? e.getEventType().name() : null,
                        e.getResult() != null ? e.getResult().name() : null,
                        e.getIpInet(),
                        e.getUserAgent()))
                .toList();
    }

    /**
     * Auth events about the given account at or after {@code since}, newest first. Backs the GDPR
     * data-export's 12-month auth-event window. Uses the
     * {@code ix_auth_event_account_occurred (account_id, occurred_at DESC)} partial index.
     */
    @Query("""
            SELECT e FROM AuthEvent e
            WHERE e.accountId = :accountId AND e.id.occurredAt >= :since
            ORDER BY e.id.occurredAt DESC, e.id.id DESC
        """)
    List<StoredAuthEvent> findByAccountSince(@Param("accountId") Long accountId, @Param("since") Instant since);

    /**
     * Admin audit viewer: auth events newest-first, optionally narrowed by subject account and/or
     * event type (both null = unfiltered). Backs the read-only {@code GET /admin/audit} viewer.
     *
     * <p>Reads by keyset on {@code occurred_at DESC, id DESC}, backed by the {@code ix_auth_event_occurred}
     * index, so a deep page costs the same as the first. A null {@code cursorAt} reads the first page.
     */
    @Query("""
            SELECT e FROM AuthEvent e
            WHERE (:accountId IS NULL OR e.accountId = :accountId)
              AND (:actingAccountId IS NULL OR e.actingAccountId = :actingAccountId)
              AND (:eventTypes IS NULL OR e.eventType IN :eventTypes)
              AND (:results IS NULL OR e.result IN :results)
              AND (CAST(:from AS Instant) IS NULL OR e.id.occurredAt >= :from)
              AND (CAST(:to AS Instant) IS NULL OR e.id.occurredAt < :to)
              AND (CAST(:cursorAt AS Instant) IS NULL OR e.id.occurredAt < :cursorAt
                   OR (e.id.occurredAt = :cursorAt AND e.id.id < :cursorId))
            ORDER BY e.id.occurredAt DESC, e.id.id DESC
        """)
    List<StoredAuthEvent> findForAdmin(
            @Param("accountId") @Nullable Long accountId,
            @Param("actingAccountId") @Nullable Long actingAccountId,
            @Param("eventTypes") @Nullable List<AuthEvent.EventType> eventTypes,
            @Param("results") @Nullable List<AuthEvent.Result> results,
            @Param("from") @Nullable Instant from,
            @Param("to") @Nullable Instant to,
            @Param("cursorAt") @Nullable Instant cursorAt,
            @Param("cursorId") @Nullable Long cursorId,
            Pageable pageable);

    /** How many auth events the admin audit viewer's filter matches. */
    @Query("""
            SELECT count(e) FROM AuthEvent e
            WHERE (:accountId IS NULL OR e.accountId = :accountId)
              AND (:actingAccountId IS NULL OR e.actingAccountId = :actingAccountId)
              AND (:eventTypes IS NULL OR e.eventType IN :eventTypes)
              AND (:results IS NULL OR e.result IN :results)
              AND (CAST(:from AS Instant) IS NULL OR e.id.occurredAt >= :from)
              AND (CAST(:to AS Instant) IS NULL OR e.id.occurredAt < :to)
        """)
    long countForAdmin(
            @Param("accountId") @Nullable Long accountId,
            @Param("actingAccountId") @Nullable Long actingAccountId,
            @Param("eventTypes") @Nullable List<AuthEvent.EventType> eventTypes,
            @Param("results") @Nullable List<AuthEvent.Result> results,
            @Param("from") @Nullable Instant from,
            @Param("to") @Nullable Instant to);

    /** The stops that a restore turned on. They name no organization, and the database returns them to an active instance admin only. */
    @Query(value = "SELECT * FROM public.restore_stop_events(:actor)", nativeQuery = true)
    List<StoredAuthEvent> restoreStops(@Param("actor") long actor);

    /** Creates the next months and drops the expired ones. Raises an error when pg_partman skipped the table. */
    @Transactional
    @Query(value = "SELECT 1 FROM (SELECT maintain_auth_event_partitions()) maintained", nativeQuery = true)
    int maintainPartitions();
}
