package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.ErasureLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * PostgreSQL transaction locks close the admission/erasure race across replicas.
 * https://www.postgresql.org/docs/current/explicit-locking.html#ADVISORY-LOCKS
 *
 * <p>It admits exact native identities for the whole instance. Content writers keep their own workspace predicates.
 * {@link IdentityRestrictionService} writes the restrictions that these answers read.
 */
@Component
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class PersonRemovals implements Removals, ErasureLocks {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final PlatformTransactionManager transactions;

    @Override
    public boolean isRemoved(long serverId, String subject, @Nullable String teamId) {
        return identityErased(serverId, subject, teamId);
    }

    private boolean identityErased(long serverId, String subject, @Nullable String teamId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT public.person_identity_erased(?,?,?)",
                Boolean.class,
                serverId,
                subject,
                Objects.requireNonNullElse(teamId, "")));
    }

    @Override
    public Set<UUID> held(Held kind, Collection<UUID> ids) {
        // Each statement of a READ COMMITTED transaction reads the newest state, so the caller's connection answers
        // too.
        // Only a caller with an older snapshot takes a second connection. Spring knows only a declared isolation: null
        // is
        // the connection's default.
        Integer isolation = TransactionSynchronizationManager.getCurrentTransactionIsolationLevel();
        if (isolation == null || isolation == TransactionDefinition.ISOLATION_READ_COMMITTED)
            return frozenRows(kind, ids);
        var fresh = new TransactionTemplate(transactions);
        fresh.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        fresh.setReadOnly(true);
        return Objects.requireNonNull(fresh.execute(status -> frozenRows(kind, ids)));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public Set<UUID> heldInSnapshot(Held kind, Collection<UUID> ids) {
        return frozenRows(kind, ids);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public Map<String, Set<PersonDataSelection.RowKey>> heldRows() {
        var held = new HashMap<String, Set<PersonDataSelection.RowKey>>();
        jdbc.query("""
            SELECT selections_json FROM person_data_request
            WHERE state IN ('ERASING','FAILED') AND selections_json IS NOT NULL
            """, row -> {
            Map<String, PersonDataSelection> selections = mapper.readValue(row.getString(1), new TypeReference<>() {});
            selections.forEach((store, selection) -> selection
                    .rows()
                    .forEach(key ->
                            held.computeIfAbsent(store, name -> new HashSet<>()).add(Removals.rowItself(key))));
        });
        return held;
    }

    /** The ids among {@code ids} that the selection of an active request names. */
    private Set<UUID> frozenRows(Held kind, Collection<UUID> ids) {
        if (ids.isEmpty()) return Set.of();
        // The column that holds the row's id in each store that a request selects it from.
        Map<String, String> stores = switch (kind) {
            case CHECK -> Map.of("review_check", "id");
            case TRIAL -> Map.of("trial", "id");
        };
        var names = List.copyOf(stores.keySet());
        // Each active request's selection is converted once for each store, not once for each id.
        return Set.copyOf(jdbc.query(
                """
            SELECT DISTINCT frozen_id.id FROM person_data_request request
            CROSS JOIN unnest(CAST(? AS text[]), CAST(? AS text[])) AS store(name, id_column)
            CROSS JOIN LATERAL jsonb_array_elements(
                COALESCE((request.selections_json::jsonb)->store.name->'rows', '[]'::jsonb)) AS frozen(row)
            JOIN unnest(CAST(? AS uuid[])) AS frozen_id(id)
                ON frozen.row->'columns'->>store.id_column = frozen_id.id::text
            WHERE request.state IN ('ERASING','FAILED') AND request.selections_json IS NOT NULL
            """,
                (rs, row) -> rs.getObject(1, UUID.class),
                new SqlArrayValue("text", names.toArray()),
                new SqlArrayValue("text", names.stream().map(stores::get).toArray()),
                new SqlArrayValue("uuid", ids.stream().distinct().toArray())));
    }

    @Override
    public Set<Long> removedAccounts(Collection<Long> accountIds) {
        if (accountIds.isEmpty()) return Set.of();
        return Set.copyOf(
                new NamedParameterJdbcTemplate(jdbc).queryForList("""
            SELECT DISTINCT a.id
            FROM account a
            LEFT JOIN identity i ON i.account_id=a.id
            WHERE a.id IN (:accountIds) AND (a.status IN ('DELETING','DELETED')
                OR public.person_identity_erased(i.server_id, i.provider_user_key, i.provider_team_id))
            """, Map.of("accountIds", accountIds), Long.class));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdForWrite(List<PersonIdentity> identities) {
        return holdIdentities(identities);
    }

    private boolean holdIdentities(List<PersonIdentity> identities) {
        requireFreshControlReads();
        lock(identities, true);
        for (var identity : identities) {
            if (identityErased(identity.serverId(), identity.subject(), identity.teamId())) {
                return false;
            }
        }
        return true;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void holdBeforeAdmission(List<PersonIdentity> identities) {
        lockBeforeAdmission(identities);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void holdAccountsBeforeAdmission(Collection<Long> accountIds) {
        lockBeforeAdmission(identitiesOf(accountIds));
    }

    private void lockBeforeAdmission(List<PersonIdentity> identities) {
        if (identities.isEmpty()) return;
        requireFreshControlReads();
        lock(identities, true);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdForAccount(long accountId, AccountWrite kind) {
        boolean requiresIdentity = kind == AccountWrite.CONTENT;
        String rowLock = switch (kind) {
            case CONTENT, RECORD -> "FOR SHARE";
            // The mode that erasure takes after its identity lock: a share lock that is upgraded later would deadlock
            // two concurrent writers of the row.
            case RECORD_UPDATE -> "FOR NO KEY UPDATE";
        };
        var identities = identitiesOf(List.of(accountId));
        if ((requiresIdentity && identities.isEmpty()) || !holdIdentities(identities)) return false;
        return jdbc
                .query(
                        "SELECT status = 'ACTIVE' OR (? AND status = 'UNCLAIMED') FROM account WHERE id=? " + rowLock,
                        (rs, row) -> rs.getBoolean(1),
                        requiresIdentity,
                        accountId)
                .stream()
                .anyMatch(Boolean::booleanValue);
    }

    private List<PersonIdentity> identitiesOf(Collection<Long> accountIds) {
        return jdbc.query(
                "SELECT i.server_id,i.provider_user_key,NULLIF(i.provider_team_id,'') FROM identity i JOIN"
                        + " account a ON a.id=i.account_id WHERE i.account_id = ANY(?) AND a.status IN"
                        + " ('ACTIVE','UNCLAIMED')",
                (rs, row) ->
                        new PersonIdentity(rs.getLong(1), Objects.requireNonNull(rs.getString(2)), rs.getString(3)),
                (Object) accountIds.toArray(Long[]::new));
    }

    /** Two administrators with valid tokens must not authorize each other's erasure concurrently. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lockAccountsAndReadEligibility(long administratorId, @Nullable Long personAccountId) {
        jdbc.queryForList(
                "SELECT id FROM account WHERE id IN (?, ?) ORDER BY id FOR NO KEY UPDATE",
                Long.class,
                administratorId,
                personAccountId);
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM account WHERE id=? AND status='ACTIVE' AND organization_admin)",
                Boolean.class,
                administratorId));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public @Nullable String lockStatus(long accountId) {
        return jdbc.queryForObject("SELECT status FROM account WHERE id=? FOR NO KEY UPDATE", String.class, accountId);
    }

    /**
     * Finishes the admitted writers before the removal checks its preview and writes its restrictions. Only a removal
     * takes the locks exclusively, so this is no part of {@link Removals}.
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void holdForErasure(List<PersonIdentity> identities) {
        requireFreshControlReads();
        lock(identities, false);
    }

    private void requireFreshControlReads() {
        // A repeatable-read snapshot can predate a control committed while this transaction waits
        // for the native lock. Never admit a writer from that old snapshot.
        if (!"read committed"
                .equals(jdbc.queryForObject("SELECT current_setting('transaction_isolation')", String.class))) {
            throw new IllegalStateException("Person data admission requires a READ_COMMITTED transaction");
        }
    }

    private record NativeKey(long serverId, String subject) {}

    private void lock(List<PersonIdentity> identities, boolean shared) {
        // A team-specific writer must wait for an erasure that covers the subject on the whole server.
        var nativeKeys = jdbc.query(
                """
                SELECT p.id,i.subject
                FROM jsonb_to_recordset(CAST(? AS jsonb)) AS i("serverId" bigint,subject text)
                JOIN integration_server p ON p.id=i."serverId"
                """,
                (rs, row) -> new NativeKey(rs.getLong(1), Objects.requireNonNull(rs.getString(2))),
                mapper.writeValueAsString(identities));
        if (nativeKeys.size() != identities.size())
            throw new IllegalStateException("Native admission requires existing exact provider keys");
        var keys = jdbc.query("""
            SELECT DISTINCT hashtextextended(
                jsonb_build_array(i."serverId",i.subject)::text,0) AS lock_key
            FROM jsonb_to_recordset(CAST(? AS jsonb))
                AS i("serverId" bigint,subject text)
            ORDER BY lock_key
            """, (rs, row) -> rs.getLong(1), mapper.writeValueAsString(nativeKeys));
        String function = shared ? "pg_advisory_xact_lock_shared" : "pg_advisory_xact_lock";
        for (long key : keys) {
            jdbc.query("SELECT " + function + "(?)", rs -> {}, key);
        }
    }
}
