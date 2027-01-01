package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEvent;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEventLogger;
import de.tum.cit.aet.hephaestus.platform.privacy.ExportRunner;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRegistry;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataScopeResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Frozen;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

/**
 * Answers an access request in the person's own data exports. The instance admin never receives
 * the records: only the person downloads them. The request stores no copy, so each download renders the rows that the
 * preview froze and that the person's current scope still selects, as they are then.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@WorkspaceAgnostic("An access request spans all of the person's workspaces, as its preview does")
class PersonDataDelivery {
    private final PersonDataService personData;
    private final PersonDataScopeResolver scopes;
    private final PersonDataRegistry registry;
    private final ExportRunner exports;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final OwnerScope owners;
    private final Removals removals;
    private final AuthEventLogger audit;

    /** A delivery as its person's list shows it. */
    record Delivery(UUID id, Instant deliveredAt, Instant expiresAt) {}

    /**
     * Delivers an open preview to the account that it names. The scope must be the account's own: an identity that the
     * account does not hold would hand another person's data to it. A repeated delivery changes nothing.
     *
     * <p>Each successful call stages one audit event in this transaction, which names the request and says whether this
     * call delivered it. A delivery never commits without the event that records it as the first.
     */
    @Transactional
    public void deliver(UUID id, long actingAccountId) {
        var r = personData.lockForDelivery(id).orElseThrow(PersonDataDelivery::notFound);
        if (!open(r)) throw conflict("This preview is no longer available. Preview the person again.");
        var frozenScope = personData.scope(r);
        Long accountId = frozenScope.accountId();
        if (accountId == null)
            throw conflict("This preview names no account, so Hephaestus has no one to deliver the records to."
                    + " Preview the account.");
        if (!active(accountId)) throw conflict("This account cannot sign in, so it cannot download the records.");
        if (currentScope(frozenScope, accountId).isEmpty())
            throw conflict("The preview names an identity that the account does not hold. Preview the account alone.");
        boolean first = r.deliver(Instant.now());
        if (!audit.event(AuthEvent.EventType.PERSON_DATA_EXPORTED, AuthEvent.Result.SUCCESS)
                .actingAccount(actingAccountId)
                .details("{\"request\":\"" + id + "\",\"first\":" + first + "}")
                .recordInCurrentTransaction())
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "The audit trail is unavailable. Try again in a moment.");
    }

    /** The person's open deliveries, newest first: only those that a download would render. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<Delivery> deliveries(PersonAct act) {
        long accountId = owners.fromPrincipal(act);
        if (!active(accountId)) return List.of();
        var ids = jdbc.queryForList(
                "SELECT id FROM person_data_request WHERE state='PREVIEW' AND delivered_at IS NOT NULL"
                        + " AND scope_json IS NOT NULL AND (scope_json::jsonb)->>'accountId'=?"
                        + " ORDER BY delivered_at DESC LIMIT 20",
                UUID.class,
                Long.toString(accountId));
        var open = ids.stream()
                .flatMap(id -> personData.findDelivery(Objects.requireNonNull(id)).stream())
                .filter(PersonDataDelivery::delivered)
                .toList();
        if (open.isEmpty()) return List.of();
        // Every listed request names this account, so one resolution of its scope serves them all.
        var current = scopes.resolve(accountId, List.of());
        return open.stream()
                .filter(r -> holds(personData.scope(r), accountId, current))
                .map(r -> new Delivery(r.getId(), Objects.requireNonNull(r.getDeliveredAt()), r.getExpiresAt()))
                .toList();
    }

    /**
     * The delivered records as they are now, or empty when {@code id} delivers nothing to the person. One snapshot
     * reads the request, the person's current scope and every store.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Optional<byte[]> render(UUID id, PersonAct act) {
        long accountId = owners.fromPrincipal(act);
        PersonRequest r = personData.findDelivery(id).orElse(null);
        if (r == null || !delivered(r) || !active(accountId)) return Optional.empty();
        var frozenScope = personData.scope(r);
        var current = currentScope(frozenScope, accountId).orElse(null);
        if (current == null) return Optional.empty();
        var frozen = personData.selections(r);
        var visible = new HashMap<>(frozen);
        for (var store : registry.stores()) {
            // A store that the preview did not freeze shows nothing: its rows may all be newer than the preview.
            var keys = frozen.getOrDefault(store.store(), new PersonDataSelection(List.of()));
            Set<PersonDataSelection.RowKey> stillSelected =
                    Set.copyOf(store.select(current).rows());
            var selection = new PersonDataSelection(
                    keys.rows().stream().filter(stillSelected::contains).toList(), keys.externalDeliveryRevision());
            visible.put(store.store(), selection);
        }
        var file = exports.render(new Frozen(frozenScope, visible), Objects.requireNonNull(r.getDeliveredAt()));
        return Optional.of(mapper.writeValueAsBytes(file));
    }

    /**
     * The account's current scope, when it still holds every identity of the preview. Resolving it binds the account as
     * the owner of the rows that the stores read (ADR 0127).
     */
    private Optional<PersonScope> currentScope(PersonScope frozenScope, long accountId) {
        if (!Objects.equals(frozenScope.accountId(), accountId)) return Optional.empty();
        var current = scopes.resolve(accountId, List.of());
        return holds(frozenScope, accountId, current) ? Optional.of(current) : Optional.empty();
    }

    /** Whether {@code current}, the account's scope now, still holds every identity of {@code frozenScope}. */
    private static boolean holds(PersonScope frozenScope, long accountId, PersonScope current) {
        return Objects.equals(frozenScope.accountId(), accountId)
                && Set.copyOf(current.identities()).containsAll(frozenScope.identities());
    }

    private boolean active(long accountId) {
        return removals.removedAccounts(List.of(accountId)).isEmpty()
                && Boolean.TRUE.equals(jdbc
                        .query(
                                "SELECT status='ACTIVE' FROM account WHERE id=?",
                                (rs, row) -> rs.getBoolean(1),
                                accountId)
                        .stream()
                        .findFirst()
                        .orElse(false));
    }

    private static boolean open(PersonRequest r) {
        return r.getState() == PersonDataRequest.State.PREVIEW
                && r.getScopeJson() != null
                && !r.getExpiresAt().isBefore(Instant.now());
    }

    private static boolean delivered(PersonRequest r) {
        return r.getDeliveredAt() != null && open(r);
    }

    private static ResponseStatusException conflict(String reason) {
        return new ResponseStatusException(HttpStatus.CONFLICT, reason);
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(
                HttpStatus.NOT_FOUND,
                "We could not find that request. It may have been deleted. Reload the page to see what is current.");
    }
}
