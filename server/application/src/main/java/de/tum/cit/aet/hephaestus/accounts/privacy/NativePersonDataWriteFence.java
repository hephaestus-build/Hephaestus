package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * PostgreSQL transaction locks close the admission/erasure race across replicas.
 * https://www.postgresql.org/docs/current/explicit-locking.html#ADVISORY-LOCKS
 *
 * <p>It admits exact native identities for the whole instance. Content writers keep their own workspace predicates.
 */
@Component
@RequiredArgsConstructor
public class NativePersonDataWriteFence implements PersonDataWriteFence {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final PersonProcessingSuppression suppression;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdForWrite(List<PersonIdentity> identities) {
        return holdIdentities(identities);
    }

    private boolean holdIdentities(List<PersonIdentity> identities) {
        requireFreshControlReads();
        lock(identities, true);
        for (var identity : identities) {
            if (suppression.isSuppressed(identity.providerId(), identity.subject(), identity.teamId())) {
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
    public boolean holdForAccountWrite(long accountId) {
        return holdForAccountWrite(accountId, true, "FOR SHARE");
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdForAccountRecordWrite(long accountId) {
        return holdForAccountWrite(accountId, false, "FOR SHARE");
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holdForAccountRecordUpdate(long accountId) {
        // The mode that erasure takes after its identity lock: a share lock that is upgraded later would deadlock
        // two concurrent writers of the row.
        return holdForAccountWrite(accountId, false, "FOR NO KEY UPDATE");
    }

    private boolean holdForAccountWrite(long accountId, boolean requiresIdentity, String rowLock) {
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
                "SELECT i.provider_id,i.provider_user_key,NULLIF(i.provider_team_id,'') FROM identity i JOIN"
                        + " account a ON a.id=i.account_id WHERE i.account_id = ANY(?) AND a.status IN"
                        + " ('ACTIVE','UNCLAIMED')",
                (rs, row) ->
                        new PersonIdentity(rs.getLong(1), Objects.requireNonNull(rs.getString(2)), rs.getString(3)),
                (Object) accountIds.toArray(Long[]::new));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void holdForErasure(List<PersonIdentity> identities) {
        requireFreshControlReads();
        lock(identities, false);
    }

    private void requireFreshControlReads() {
        // A repeatable-read snapshot can predate a control committed while this transaction waits
        // for the native lock. Never admit a writer from that old snapshot.
        if (!"read committed".equals(jdbc.queryForObject("SHOW transaction_isolation", String.class))) {
            throw new IllegalStateException("Person data admission requires a READ_COMMITTED transaction");
        }
    }

    private record NativeKey(String providerType, String providerOrigin, String subject) {}

    /**
     * An erasure also covers a team's other addresses ({@link TeamPersonAddresses}), so they share a second lock, with
     * no origin. The lock with the origin stays: a server of an earlier release takes only that one.
     */
    private static Stream<NativeKey> lockedKeys(NativeKey exact) {
        return IdentityProviderType.providerTeamIdFor(exact.providerType())
                        == IdentityProviderType.ProviderTeamId.OPTIONAL
                ? Stream.of(exact, new NativeKey(exact.providerType(), "", exact.subject()))
                : Stream.of(exact);
    }

    private void lock(List<PersonIdentity> identities, boolean shared) {
        // Team variants share only a lock, not a suppression decision. This also covers Outline's
        // canonical provider-wide subject control. Hash collisions can only add serialization.
        // Sort the actual lock keys, not their inputs, to keep one lock order even on collisions.
        // Equivalent provider rows share the same native lock, including rows registered after
        // preview. Otherwise a new alias could commit while erasure checks the old provider row.
        var nativeKeys = jdbc.query(
                """
                SELECT p.type,p.server_url,i.subject
                FROM jsonb_to_recordset(CAST(? AS jsonb)) AS i("providerId" bigint,subject text)
                JOIN identity_provider p ON p.id=i."providerId"
                """,
                (rs, row) -> new NativeKey(
                        Objects.requireNonNull(rs.getString(1)),
                        ScmOrigin.of(rs.getString(2))
                                .orElseThrow(() ->
                                        new IllegalStateException("Native admission requires a valid provider origin")),
                        Objects.requireNonNull(rs.getString(3))),
                mapper.writeValueAsString(identities));
        if (nativeKeys.size() != identities.size())
            throw new IllegalStateException("Native admission requires existing exact provider keys");
        var keys = jdbc.query(
                """
            SELECT DISTINCT hashtextextended(
                jsonb_build_array(i."providerType",i."providerOrigin",i.subject)::text,0) AS lock_key
            FROM jsonb_to_recordset(CAST(? AS jsonb))
                AS i("providerType" text,"providerOrigin" text,subject text)
            ORDER BY lock_key
            """,
                (rs, row) -> rs.getLong(1),
                mapper.writeValueAsString(nativeKeys.stream()
                        .flatMap(NativePersonDataWriteFence::lockedKeys)
                        .toList()));
        String function = shared ? "pg_advisory_xact_lock_shared" : "pg_advisory_xact_lock";
        for (long key : keys) {
            jdbc.query("SELECT " + function + "(?)", rs -> {}, key);
        }
    }
}
