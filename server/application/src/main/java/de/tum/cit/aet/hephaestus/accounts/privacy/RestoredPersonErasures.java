package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyUnresolved;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelectionIncomplete;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredPeople;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The account side of the person step of an erasure recovery. An erasure that the restored database left unfinished
 * resumes, and an account that a replayed fact erased is erased again as its own deletion does: no administrator
 * decides.
 */
@Component
@Profile("erasure-recovery")
@ConditionalOnServerRole
@RequiredArgsConstructor
class RestoredPersonErasures {

    /** A delivered copy, or one whose provider write is unresolved, waits for an administrator. */
    static final String WAITING_FOR_ADMINISTRATOR = PersonDataService.WAITING_FOR_ADMINISTRATOR;

    private static final String STORE_FAILURE = "STORE_ERASURE_FAILED";

    /**
     * The stops that recovery resumes, as Resume would: a store failure, whose retry the restore lost, a frozen
     * selection that lacks data, and a write that did not end, which the restore did not bring back. A temporary store
     * failure keeps the erasure erasing for the next pass.
     */
    private static final Set<String> RESUMABLE =
            Set.of(STORE_FAILURE, PersonDataSelectionIncomplete.FAILURE_CODE, PersonDataOpenWrites.NOT_ENDED);

    private final PersonDataService service;
    private final PersonDataRequestRepository requests;
    private final JdbcTemplate jdbc;
    private final AccountDeletion accounts;
    private final TransactionTemplate transactions;
    private final PersonDataScopeResolver scopes;
    private final PersonDataRegistry registry;
    private final RestoredPeople people;

    /**
     * Whether the account is one that nobody ever signed in to, and each of its identities is one of the erased
     * person's. A backup from before the person linked an identity still holds such an account.
     */
    boolean isUnclaimedAccountOf(long accountId, List<PersonIdentity> person) {
        if (!people.neverClaimed(accountId)) return false;
        return atEveryAddress(person)
                .containsAll(jdbc.query(
                        """
                SELECT provider_id, provider_user_key, NULLIF(provider_team_id, '') FROM identity WHERE account_id = ?
                """,
                        (row, index) -> new PersonIdentity(
                                row.getLong(1), Objects.requireNonNull(row.getString(2)), row.getString(3)),
                        accountId));
    }

    private Set<PersonIdentity> atEveryAddress(List<PersonIdentity> person) {
        Set<PersonIdentity> addresses = new HashSet<>(person);
        for (var identity : person)
            for (long alias : IdentityRestrictionService.equivalentProviders(jdbc, identity.providerId()))
                addresses.add(new PersonIdentity(alias, identity.subject(), identity.teamId()));
        return addresses;
    }

    private record Erasing(UUID request, long accountId) {}

    /**
     * The account whose unfinished erasure holds the identity and no identity that the person lacks, or null. An
     * interrupted recovery can have erased the link already, and only this request still names the account. An erasure of
     * another person leaves the identity to the administrator.
     */
    @Nullable
    Long erasingAccount(PersonIdentity identity, List<PersonIdentity> person) {
        return jdbc
                .query(
                        """
                        SELECT q.id, ((q.scope_json::jsonb) ->> 'accountId')::bigint
                        FROM identity_restriction r JOIN person_data_request q ON q.id = r.active_request_id
                        WHERE r.provider_id = ? AND r.provider_user_key = ? AND r.provider_team_id = COALESCE(?, '')
                          AND r.kind = 'ERASED' AND (q.scope_json::jsonb) ->> 'accountId' IS NOT NULL
                        """,
                        (row, index) ->
                                new Erasing(Objects.requireNonNull(row.getObject(1, UUID.class)), row.getLong(2)),
                        identity.providerId(),
                        identity.subject(),
                        identity.teamId())
                .stream()
                .filter(erasing -> {
                    var erased = scopeIdentities(erasing.request());
                    return erased.contains(identity) && atEveryAddress(person).containsAll(erased);
                })
                .map(Erasing::accountId)
                .findFirst()
                .orElse(null);
    }

    private List<PersonIdentity> scopeIdentities(UUID request) {
        return jdbc.query(
                """
                SELECT (i.value ->> 'providerId')::bigint, i.value ->> 'subject', NULLIF(i.value ->> 'teamId', '')
                FROM person_data_request q, jsonb_array_elements((q.scope_json::jsonb) -> 'identities') i
                WHERE q.id = ?
                """,
                (row, index) ->
                        new PersonIdentity(row.getLong(1), Objects.requireNonNull(row.getString(2)), row.getString(3)),
                request);
    }

    boolean accountExists(long accountId) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM account WHERE id = ?)", Boolean.class, accountId));
    }

    /**
     * Whether recovery leaves the native identity as it is: it is restricted and no request is open for it, or the open
     * one is the account's own, which resumes on the account path. Only the request records the progress of an erasure. A
     * restriction that came from another address of the team has no request, and the data at this address can remain.
     */
    boolean identityDone(PersonIdentity identity, long accountId) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                """
                SELECT EXISTS(
                    SELECT 1 FROM identity_restriction r
                    LEFT JOIN person_data_request q ON q.id = r.active_request_id
                    WHERE r.provider_id = ? AND r.provider_user_key = ? AND r.provider_team_id = COALESCE(?, '')
                      AND r.kind = 'ERASED'
                      AND (r.active_request_id IS NULL
                           OR (q.scope_json IS NOT NULL AND (q.scope_json::jsonb) ->> 'accountId' = ?)))
                """,
                Boolean.class,
                identity.providerId(),
                identity.subject(),
                identity.teamId(),
                Long.toString(accountId)));
    }

    /**
     * The identities that still need the erasure of a person whose address the restored database lacks. The person's team
     * can be there under an earlier address, for example when the restore goes back to before a move.
     */
    List<PersonIdentity> unfinishedAtKnownAddresses(
            String providerType, String subject, @Nullable String teamId, @Nullable Long accountId) {
        return TeamPersonAddresses.known(jdbc, providerType, subject, PersonIdentity.providerTeamId(teamId), accountId)
                .stream()
                .filter(identity -> !identityDone(identity, Objects.requireNonNullElse(accountId, -1L)))
                .toList();
    }

    /** Whether the restored database has rows of the person at this address, so that a restriction alone is not enough. */
    boolean holdsRowsOf(PersonIdentity identity) {
        return Boolean.TRUE.equals(transactions.execute(
                status -> registry.select(scopes.resolve(null, List.of(identity))).values().stream()
                        .anyMatch(selection -> !selection.rows().isEmpty())));
    }

    /** Keeps a later sync from storing an erased person at an address that has no rows of them. */
    void restrict(List<PersonIdentity> identities) {
        transactions.executeWithoutResult(
                status -> identities.forEach(identity -> TeamPersonAddresses.restrict(jdbc, identity)));
    }

    /**
     * Admits the erasure of the account again: the identity hold, the request, the account in {@code DELETING} and every
     * token revoked. An unfinished request of the account is reused, and a stopped one resumes as {@link #resume} says.
     *
     * @return the request, or null when the restored database has no such account, or its erasure finished
     */
    @Nullable
    UUID admitAccount(long accountId) {
        return transactions.execute(status -> {
            if (!accountExists(accountId)) return null;
            PersonDataRequest admitted = service.admitAccountErasure(accountId);
            if (admitted == null) return null;
            PersonDataRequest request = requests.lock(admitted.getId()).orElseThrow();
            resumeStopped(request);
            accounts.startErasureOnce(accountId);
            return request.getId();
        });
    }

    /**
     * The erasures that the restored database left unfinished: one still erasing, and one stopped for a reason that
     * {@link #resume} resumes. Only a request created at or before the recovery point existed in the restored database.
     */
    List<UUID> unfinished(Instant restorePoint) {
        return Objects.requireNonNull(transactions.execute(status -> jdbc
                .queryForList(
                        """
                        SELECT id FROM person_data_request
                        WHERE (state = 'ERASING' OR (state = 'FAILED' AND failure_code IN (?, ?, ?)))
                          AND created_at <= ?
                        ORDER BY created_at
                        """,
                        UUID.class,
                        STORE_FAILURE,
                        PersonDataSelectionIncomplete.FAILURE_CODE,
                        PersonDataOpenWrites.NOT_ENDED,
                        Timestamp.from(restorePoint))
                .stream()
                .map(Objects::requireNonNull)
                .toList()));
    }

    /**
     * Resumes a stopped erasure as Resume does, with the same rebuild ({@link PersonDataService#rebuildStopped}): data
     * that matched the person after the admission is erased too. A copy outside Hephaestus that the rebuild found has no
     * confirmation, so the erasure waits for an administrator with its hold. So does a copy whose provider write is
     * unresolved: only a running server can check its delivery. Its new code keeps a later start from resuming it without
     * the administrator.
     */
    void resume(UUID id) {
        transactions.executeWithoutResult(
                status -> resumeStopped(requests.lock(id).orElseThrow()));
    }

    private void resumeStopped(PersonDataRequest request) {
        String stop = request.getFailureCode();
        if (request.getState() != PersonDataRequest.State.FAILED || stop == null || !RESUMABLE.contains(stop)) return;
        boolean found;
        try {
            found = !service.rebuildStopped(request, false).isEmpty();
        } catch (PersonDataCopyUnresolved unresolved) {
            found = true;
        }
        if (!found) request.startErasure(request.getAdministratorAccountId());
        else request.setFailureCode(WAITING_FOR_ADMINISTRATOR);
        requests.saveAndFlush(request);
    }
}
