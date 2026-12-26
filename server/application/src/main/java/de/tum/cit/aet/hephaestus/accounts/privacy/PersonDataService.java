package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExternalRemovals;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.HoldsWorkspaceRows;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyUnresolved;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelectionIncomplete;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.StillMatchingErasure;
import de.tum.cit.aet.hephaestus.platform.errors.JournalPendingException;
import de.tum.cit.aet.hephaestus.platform.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.micrometer.core.instrument.MeterRegistry;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.annotation.PostConstruct;
import java.sql.SQLException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTransientException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@WorkspaceAgnostic("Verified instance-admin rights requests span all of a person's workspaces")
public class PersonDataService implements AccountErasure {
    private static final Logger log = LoggerFactory.getLogger(PersonDataService.class);

    /** A copy outside Hephaestus stops the erasure until an administrator settles it and resumes. */
    static final String WAITING_FOR_ADMINISTRATOR = "EXTERNAL_COPIES_REQUIRE_REMOVAL";

    private final PersonDataScopeResolver scopes;
    private final PersonDataRegistry registry;
    private final PersonDataRequestRepository requests;
    private final PersonDataErasureHold hold;
    private final AccountDeletion accounts;
    private final PlatformTransactionManager transactions;
    private final ObjectMapper mapper;
    private final JdbcTemplate jdbc;
    private final MeterRegistry meters;
    private final PrivacyJournal journal;
    private final PrivacyJournalShipping shipping;
    private final PersonDataReplyDeletions replies;

    @PostConstruct
    void registerFailureCounter() {
        meters.counter(CoreMetrics.PERSON_DATA_ERASURE_FAILURES);
        meters.counter(CoreMetrics.PERSON_DATA_ERASURE_DEFERRALS);
    }

    /** Who acts on a copy outside Hephaestus that the erasure lists. */
    @Schema(name = "PersonDataCopyHandler")
    public enum CopyHandler {
        /** The administrator removes or resolves it: a provider comment, or a reply without a message to delete. */
        ADMINISTRATOR,
        /** Hephaestus deletes its own Slack reply during the erasure. */
        HEPHAESTUS,
        /** Hephaestus could not delete the reply, and the administrator has not resolved it yet. */
        DELETE_FAILED
    }

    /** One copy outside Hephaestus that may hold the person's words. */
    public record ListedCopy(long workspaceId, String locator, CopyHandler handler) {}

    public record Snapshot(PersonDataRequest request, List<ListedCopy> copies) {
        /** The copies that need the administrator's resolution before the erasure can go on. */
        public List<PersonDataContributor.ExternalDelivery> externalDeliveries() {
            return deliveries(copies);
        }

        static List<PersonDataContributor.ExternalDelivery> deliveries(List<ListedCopy> copies) {
            return PersonDataReplyDeletions.forAdministrator(copies).stream()
                    .map(copy -> new PersonDataContributor.ExternalDelivery(copy.workspaceId(), copy.locator()))
                    .toList();
        }
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public Snapshot preview(Long administratorId, @Nullable Long accountId, List<PersonIdentity> identities) {
        PersonScope scope = scopes.resolve(accountId, identities);
        PersonDataRequest request = new PersonDataRequest();
        request.setAdministratorAccountId(administratorId);
        request.setScopeJson(mapper.writeValueAsString(scope));
        requests.saveAndFlush(request);
        // The counts name the stores of the request and say whether it found any data. No answer gives a count.
        // A delivery shows only the rows that the account's own scope selects.
        var selected = registry.select(scopes.forErasure(scope));
        request.setSelectionsJson(mapper.writeValueAsString(selected));
        request.setCountsJson(mapper.writeValueAsString(registry.counts(selected)));
        requests.saveAndFlush(request);
        return new Snapshot(request, ListedCopies.shown(registry, replies, selected, null, null));
    }

    @Transactional(readOnly = true)
    public Snapshot get(UUID id) {
        PersonDataRequest r = require(id);
        return new Snapshot(
                r,
                r.getSelectionsJson() == null
                        ? List.of()
                        : ListedCopies.shown(registry, replies, selections(r), r.getId(), scope(r)));
    }

    /**
     * The preview's frozen records, in the caller's transaction, for the store tests. No route returns them: an
     * instance admin never downloads a person's data (ADR 0164).
     */
    JsonNode bundle(UUID id) {
        PersonDataRequest r = require(id);
        requirePreview(r);
        var selected = selections(r);
        requireUnchanged(r, selected);
        var frozenScope = scope(r);
        var bundle = mapper.createObjectNode();
        bundle.put("schemaVersion", "1.0");
        bundle.put("generatedAt", Instant.now().toString());
        bundle.set("scope", mapper.valueToTree(frozenScope));
        var stores = bundle.putObject("stores");
        for (var store : registry.stores())
            stores.set(
                    store.store(),
                    mapper.valueToTree(store.export(Objects.requireNonNull(selected.get(store.store())), frozenScope)));
        return bundle;
    }

    /**
     * Only an active instance admin can approve a preview or resume a failed erasure. Later steps keep that approval
     * even if the administrator loses the role or the account. The administrator resolves the listed external copies:
     * all removed, or at least one not confirmed gone. The journal records which, so that recovery replays what really
     * happened. A resolution is one of the two, never both.
     */
    @Transactional(noRollbackFor = {ExternalCopiesFoundOnResume.class, PersonDataCopyUnresolved.class})
    public void requestErasure(
            UUID id, long administratorId, boolean externalCopiesRemoved, boolean externalCopiesUnconfirmed) {
        startErasure(id, administratorId, externalCopiesRemoved, externalCopiesUnconfirmed, Caller.ADMINISTRATOR);
    }

    /**
     * Erasure recovery's {@link #requestErasure(UUID, long, boolean, boolean)}, with the administrator's replayed
     * resolution. The resolution also covers a copy that the rebuild finds, although no page may have shown it. A
     * removed copy's record may have ended only in this recovery, so the replay resolves only replies. A removed copy
     * resolves only by a replayed fact that names it.
     */
    @Transactional(noRollbackFor = {ExternalCopiesFoundOnResume.class, PersonDataCopyUnresolved.class})
    public void requestErasureInRecovery(
            UUID id, long administratorId, boolean externalCopiesRemoved, boolean externalCopiesUnconfirmed) {
        startErasure(id, administratorId, externalCopiesRemoved, externalCopiesUnconfirmed, Caller.RECOVERY);
    }

    /** Who starts or resumes an erasure. */
    private enum Caller {
        ADMINISTRATOR,
        RECOVERY
    }

    private void startErasure(
            UUID id,
            long administratorId,
            boolean externalCopiesRemoved,
            boolean externalCopiesUnconfirmed,
            Caller caller) {
        if (externalCopiesRemoved && externalCopiesUnconfirmed)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Confirm that the external copies are removed, or that one is not, not both.");
        boolean resolved = externalCopiesRemoved || externalCopiesUnconfirmed;
        // Acquire global admission, native keys and accounts before the request row.
        // The unlocked snapshot holds the scope that the request had when it was read; revalidate after locking.
        var admission = jdbc.query(
                "SELECT state,scope_json FROM person_data_request WHERE id=?",
                (rs, row) -> new ErasureAdmission(Objects.requireNonNull(rs.getString(1)), rs.getString(2)),
                id);
        if (admission.isEmpty()) throw notFound();
        var initial = admission.getFirst();
        if (initial.state().equals("COMPLETE") || initial.state().equals("ERASING")) {
            shipping.pendingErasureReply(id);
            return;
        }
        if (!initial.state().equals("PREVIEW") && !initial.state().equals("FAILED"))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This preview is no longer available.");
        PersonScope person = mapper.readValue(Objects.requireNonNull(initial.scopeJson()), PersonScope.class);
        if (Objects.equals(person.accountId(), administratorId))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Another instance admin must authorize this erasure.");
        hold.acquire(TeamPersonAddresses.heldForErasure(jdbc, person));
        if (!lockAccountsAndReadEligibility(administratorId, person.accountId()))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "An active instance admin must authorize erasure.");
        PersonDataRequest r = requests.lock(id).orElseThrow(() -> notFound());
        if (r.getState() == PersonDataRequest.State.COMPLETE || r.getState() == PersonDataRequest.State.ERASING) {
            shipping.pendingErasureReply(id);
            return;
        }
        if (r.getState() != PersonDataRequest.State.FAILED) requirePreview(r);
        if (!scope(r).equals(person))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The request scope changed. Create a new preview.");
        if (r.getState() == PersonDataRequest.State.FAILED) {
            try {
                var found = rebuildStopped(r, true);
                // A resolution that recovery replays covers a copy that the rebuild found.
                if (!found.isEmpty() && !(caller == Caller.RECOVERY && resolved)) {
                    requests.saveAndFlush(r);
                    throw new ExternalCopiesFoundOnResume(found);
                }
                // The resolution covers exactly the replies and removed copies that Hephaestus could not remove and
                // that the page showed. Both read the record before the resume reads any removal's outcome: a copy
                // whose removal ends only now was not shown, so the next pass lists it, also in a recovery that
                // replays a resolution.
                requireExternalRemoval(selections(r), id, scope(r), resolved);
            } catch (PersonDataCopyUnresolved unresolved) {
                // The erasure keeps waiting with its hold. Resume rebuilds the selection and names the copy again.
                r.setFailureCode(WAITING_FOR_ADMINISTRATOR);
                requests.saveAndFlush(r);
                ListedCopies.stopped(meters, id, unresolved);
                throw unresolved;
            }
            if (resolved) {
                if (caller == Caller.RECOVERY) replies.resolveReplies(id);
                else replies.resolve(id);
            }
            // A removal that ended at the wait bound may have removed its copy since: the resume reads its outcome now.
            for (var store : registry.stores())
                if (store instanceof ExternalRemovals source && selections(r).containsKey(store.store()))
                    replies.settleRemovals(
                            id,
                            source.externalRemovals(
                                    Objects.requireNonNull(selections(r).get(store.store())), scope(r)));
            // A resumed request records the administrator's resolution, also when an earlier attempt ended for a store.
            if (resolved) {
                ScopedValue.where(PrivacyJournalShipping.ERASURE_REQUEST, id).run(() -> {
                    Map<String, Object> refs = new HashMap<>();
                    if (person.accountId() != null) refs.put("accountId", person.accountId());
                    refs.put("identities", person.identities());
                    refs.put("externalCopiesRemoved", externalCopiesRemoved);
                    if (externalCopiesUnconfirmed) refs.put("externalCopiesUnconfirmed", true);
                    journal.record(PrivacyJournalKind.PERSON_ERASED, refs);
                });
            }
            r.startErasure(administratorId);
            shipping.pendingErasureReply(id);
            return;
        }
        var selected = selections(r);
        // Before the check: a copy that is posted after the preview then fails it, or is not in the record.
        r.setListedCopiesJson(ListedCopies.record(mapper, registry, replies, selected));
        requireUnchanged(r, selected);
        if (!addReplies(r, selected, person, true).isEmpty())
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The preview scope changed. Create a new preview.");
        @Nullable PersonDataCopyUnresolved unresolved = null;
        try {
            requireExternalRemoval(selected, null, null, resolved);
        } catch (PersonDataCopyUnresolved refusal) {
            // The erasure is admitted with its hold, and waits until an administrator settles the copy and resumes.
            unresolved = refusal;
        }
        if (person.accountId() != null) {
            Boolean busy = jdbc.queryForObject(
                    "SELECT EXISTS(SELECT 1 FROM person_data_request WHERE id<>? AND state"
                            + " IN ('ERASING','FAILED') AND scope_json IS NOT NULL AND"
                            + " (scope_json::jsonb)->>'accountId'=?)",
                    Boolean.class,
                    id,
                    person.accountId().toString());
            if (Boolean.TRUE.equals(busy))
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "An erasure request already owns this account. Resume that request.");
        }
        hold.suppress(person, id, externalCopiesRemoved, externalCopiesUnconfirmed);
        if (person.accountId() != null) accounts.startErasure(person.accountId());
        TeamPersonAddresses.unclaimedAccounts(jdbc, person).forEach(accounts::startErasureOnce);
        r.startErasure(administratorId);
        if (unresolved != null) {
            r.fail(WAITING_FOR_ADMINISTRATOR);
            ListedCopies.stopped(meters, id, unresolved);
        }
    }

    private record FrozenErasure(
            Map<String, PersonDataSelection> selections, PersonScope scope, Set<String> inventory) {}

    private record ErasureAdmission(String state, @Nullable String scopeJson) {}

    private boolean lockAccountsAndReadEligibility(long administratorId, @Nullable Long personAccountId) {
        // Lock in id order. Two administrators with valid tokens must not authorize each other's erasure concurrently.
        List<Boolean> eligible = jdbc.query(
                "SELECT id,(status='ACTIVE' AND app_role='APP_ADMIN') FROM account WHERE id"
                        + " IN (?,?) ORDER BY id FOR NO KEY UPDATE",
                (rs, row) -> rs.getLong(1) == administratorId && rs.getBoolean(2),
                administratorId,
                Objects.requireNonNullElse(personAccountId, -1L));
        return eligible.contains(true);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    @Nullable
    public PersonDataRequest admitAccountErasure(long accountId) {
        return admitAccount(accountId);
    }

    private @Nullable PersonDataRequest admitAccount(long accountId) {
        PersonScope held = scopes.resolve(accountId, List.of());
        hold.acquire(TeamPersonAddresses.heldForErasure(jdbc, held));
        var accountStatus =
                jdbc.queryForObject("SELECT status FROM account WHERE id=? FOR NO KEY UPDATE", String.class, accountId);
        var active = jdbc.query(
                """
                SELECT id FROM person_data_request WHERE state IN ('ERASING','FAILED')
                AND scope_json IS NOT NULL AND (scope_json::jsonb)->>'accountId'=?
                ORDER BY created_at FOR UPDATE
                """, (rs, row) -> Objects.requireNonNull(rs.getObject(1, UUID.class)), Long.toString(accountId));
        if (!active.isEmpty()) {
            var id = active.getFirst();
            shipping.pendingErasureReply(id);
            return require(id);
        }
        if ("DELETED".equals(accountStatus)) return null;

        // A writer that held one of the person's keys while the hold waited can have committed a first mirror row, and
        // a disconnected identity can have moved to another account. Resolve again under the hold, from the account
        // alone, and freeze that scope: the old key cannot enter the request, and the new row is in its selection.
        PersonScope person = scopes.resolve(accountId, List.of());
        if (!person.identities().equals(held.identities())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The connected accounts changed. Try again.");
        }

        var request = new PersonDataRequest();
        request.setScopeJson(mapper.writeValueAsString(person));
        var selected = registry.select(scopes.forErasure(person));
        request.setSelectionsJson(mapper.writeValueAsString(selected));
        request.setCountsJson(mapper.writeValueAsString(registry.counts(selected)));
        request.setListedCopiesJson(ListedCopies.record(mapper, registry, replies, selected));
        request.startErasure(null);
        requests.saveAndFlush(request);
        hold.suppress(person, request.getId(), false, false);
        TeamPersonAddresses.unclaimedAccounts(jdbc, person).forEach(accounts::startErasureOnce);
        // Hephaestus deletes its own replies during the erasure; only the other copies stop a self-deletion here.
        boolean waits;
        try {
            waits = !PersonDataReplyDeletions.forAdministrator(
                            ListedCopies.listed(registry, replies, selected, null, null))
                    .isEmpty();
        } catch (PersonDataCopyUnresolved unresolved) {
            // The member sees only that the deletion waits for an administrator. The request page names the copy.
            ListedCopies.stopped(meters, request.getId(), unresolved);
            waits = true;
        }
        if (waits) {
            request.fail(WAITING_FOR_ADMINISTRATOR);
            requests.saveAndFlush(request);
        }
        return request;
    }

    /** Resumes accepted deletion off the request thread. Older deletions may still need their first frozen request. */
    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void eraseForAccount(long accountId) {
        if (shipping.accountErasurePending(accountId)) throw new JournalPendingException();
        var tx = new TransactionTemplate(transactions);
        var request = tx.execute(status -> {
            var admitted = admitAccount(accountId);
            // A direct purge can admit an active account without going through the HTTP deletion admission.
            if (admitted != null) accounts.startErasureOnce(accountId);
            return admitted;
        });
        if (request == null) return;
        var id = request.getId();
        boolean waited = runSteps(id, null);
        var current = Objects.requireNonNull(tx.execute(status -> require(id)));
        // A request that waits, for example for Slack to delete its replies, continues on the erasure runner's passes.
        // One of them can already have ended this pass's wait for open writes, and work on the request now.
        if (current.getState() == PersonDataRequest.State.ERASING && (waited || current.getWaitingFor() != null))
            return;
        if (current.getState() != PersonDataRequest.State.COMPLETE) {
            throw new IllegalStateException("Account erasure has not completed");
        }
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void run(UUID id) {
        // A waiting request costs one query while a delete may still run; the copy fence stays free for captures.
        if (replies.stillDeleting(id)) {
            replies.postpone(id);
            return;
        }
        try {
            runSteps(id, null);
        } catch (JournalPendingException pending) {
            // The committed store receipt and its privacy facts will be retried independently.
        }
    }

    /**
     * The recovery role replays as an isolated process with the shipment schedule disabled. No outbox runs, so a frozen
     * reply that is not gone needs the replayed facts' {@code evidence}; without it the request waits for an
     * administrator.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void runRecovery(UUID id, PersonDataReplyDeletions.Evidence evidence) {
        runSteps(id, evidence);
    }

    private void requireJournalProof(UUID id, boolean recovery) {
        if (recovery) shipping.confirmRecoveryErasure(id);
        else if (shipping.erasurePending(id)) throw new JournalPendingException();
    }

    /**
     * {@code recovery} is null outside a recovery run.
     *
     * @return whether the pass ended at the wait for open writes, before it selected the person's data again
     */
    private boolean runSteps(UUID id, PersonDataReplyDeletions.@Nullable Evidence recovery) {
        requireJournalProof(id, recovery != null);
        TransactionTemplate tx = new TransactionTemplate(transactions);
        var waitsAgain = new AtomicBoolean();
        // The store whose call runs, so an event names a store only when the failure came from it.
        var activeStore = new AtomicReference<@Nullable String>();
        var failures = meters.counter(CoreMetrics.PERSON_DATA_ERASURE_FAILURES);
        try {
            // A recovery runs with no other writer, so it only selects again.
            if (recovery == null
                    && PersonDataOpenWrites.holdUp(id, requests, tx, jdbc, failures, hold.firstLookAtOpenWrites()))
                return true;
            var admission = hold.erase();
            try (admission) {
                // Another pass can commit a store receipt and a new fact while this pass waits for the lease.
                requireJournalProof(id, recovery != null);
                var admitted = tx.execute(status -> {
                    PersonDataRequest r = lockAdmittedErasure(id);
                    if (r == null) return null;
                    var selected = selections(r).keySet();
                    Set<String> stores = registry.stores().stream()
                            .map(PersonDataContributor::store)
                            .collect(Collectors.toUnmodifiableSet());
                    // A store that this release does not register can be erased only by a release that does.
                    if (selected.isEmpty() || !stores.containsAll(selected))
                        throw new IllegalStateException("Erasure contributor inventory changed");
                    var unselected = stores.stream()
                            .filter(store -> !selected.contains(store))
                            .sorted()
                            .toList();
                    if (!unselected.isEmpty()) {
                        // A store registered after the admission. The failure event names it, and Resume selects its
                        // rows.
                        activeStore.set(String.join(",", unselected));
                        throw new PersonDataSelectionIncomplete(
                                "A store registered after the admission has no selection");
                    }
                    if (r.getSelectedAgainAt() == null) {
                        // A Resume while this pass waited for the lease starts a new wait, which the next pass begins.
                        if (recovery == null && PersonDataOpenWrites.waits(r, jdbc)) {
                            waitsAgain.set(true);
                            return null;
                        }
                        // The rows that matched the person after the admission selected them (#6793).
                        var rebuilt = PersonDataSelectionRebuild.rebuild(
                                scopes, registry, mapper, r, scope(r), selections(r));
                        var found = ListedCopies.unrecorded(mapper, registry, replies, rebuilt, r, scope(r));
                        // A resolution that recovery replays covers a new copy.
                        boolean covered = recovery != null && recovery.resolution();
                        boolean starts =
                                PersonDataOpenWrites.selectedAgain(r, found.isEmpty() || covered, jdbc, failures);
                        requests.saveAndFlush(r);
                        if (!starts) return null;
                    }
                    return new FrozenErasure(selections(r), scopes.forErasure(scope(r)), stores);
                });
                if (admitted == null) return waitsAgain.get();
                Map<String, PersonDataSelection> frozen = admitted.selections();
                Set<String> inventory = admitted.inventory();
                for (var store : registry.stores()) {
                    activeStore.set(store.store());
                    var selection = Objects.requireNonNull(frozen.get(store.store()));
                    // Each removal is on the request from the commit of its preparation on, so a disconnect during
                    // an earlier store's wait cannot drop one unlisted.
                    if (store instanceof ExternalRemovals source)
                        source.prepareRemovals(
                                selection,
                                admitted.scope(),
                                removals -> replies.recordRemovals(id, store.store(), removals));
                    else store.prepareErasure(selection, admitted.scope());
                    activeStore.set(null);
                }
                for (var store : registry.stores()) {
                    // A writer that slipped past the preparation before the steps, such as a re-armed notice, gets its
                    // removal now, before the step reads what it waits for. It commits on its own connection wherever
                    // it runs. Until the step's read, the account's write fence keeps out every new writer of the
                    // person.
                    if (store instanceof ExternalRemovals source) {
                        activeStore.set(store.store());
                        source.prepareRemovals(
                                Objects.requireNonNull(frozen.get(store.store())),
                                admitted.scope(),
                                removals -> replies.recordRemovals(id, store.store(), removals));
                        activeStore.set(null);
                    }
                    // Before the step, which holds the account and the request: an ask waits for an attempt that is
                    // ending. The admission has committed, so no newer answer can follow. No outbox runs during a
                    // recovery.
                    if (recovery == null && store.store().equals(SlackReplyDeletion.STORE)) {
                        activeStore.set(store.store());
                        replies.record(id, Objects.requireNonNull(frozen.get(store.store())));
                        replies.remove(id);
                        activeStore.set(null);
                    }
                    Boolean proceed = tx.execute(status -> {
                        if (store instanceof HoldsWorkspaceRows rows) {
                            // Workspace rows before the account rows, the order of every writer (#6803).
                            activeStore.set(store.store());
                            rows.holdWorkspaceRows(Objects.requireNonNull(frozen.get(store.store())), admitted.scope());
                            activeStore.set(null);
                        } else {
                            // A store that holds its own workspaces meets a purge there. Every other store meets it at
                            // the administrator's. Never both: two passes would not keep the id order. Nothing to hold
                            // without an administrator: a purge does not update the account of the person being erased.
                            jdbc.query(
                                            "SELECT administrator_account_id FROM person_data_request WHERE id=? AND"
                                                    + " state='ERASING' AND administrator_account_id IS NOT NULL",
                                            (rs, row) -> rs.getLong(1),
                                            id)
                                    .forEach(hold::holdWorkspacesOfAdministrator);
                        }
                        PersonDataRequest r = lockAdmittedErasure(id);
                        if (r == null) return false;
                        var completed = PersonDataStoreReceipt.read(mapper, r.getCompletedJson());
                        if (!inventory.containsAll(completed.keySet()))
                            throw new IllegalStateException("Erasure contributor inventory changed");
                        boolean sending = false;
                        if (store.store().equals(SlackReplyDeletion.STORE)) {
                            activeStore.set(store.store());
                            // Before the replies: a send that ends in between has its answer among them.
                            sending = replies.sending(scope(r).accountId());
                            // A send that was under way at the admission ends only now. No outbox runs during a
                            // recovery.
                            if (recovery == null) {
                                int known = Objects.requireNonNull(frozen.get(store.store()))
                                        .rows()
                                        .size();
                                // Once the step has passed, no send is under way. A later step's redaction drops the
                                // outbox row of an answer that Slack refused, so nothing unconfirmed is added then.
                                boolean passed = completed.containsKey(store.store());
                                // While one is, its end can still change the count of its DM's line.
                                for (var line : addReplies(r, frozen, scope(r), !passed && !sending))
                                    replies.recordUnconfirmed(id, line);
                                // A pass after a failure can find more replies. The step then settles again, so that
                                // the journal names them too.
                                if (Objects.requireNonNull(frozen.get(store.store()))
                                                        .rows()
                                                        .size()
                                                > known
                                        && completed.remove(store.store()) != null)
                                    r.setCompletedJson(mapper.writeValueAsString(completed));
                            }
                            activeStore.set(null);
                        }
                        var selection = Objects.requireNonNull(frozen.get(store.store()));
                        var previous = completed.get(store.store());
                        var erasing = PersonDataStoreReceipt.stillErases(store, completed, selection);
                        if (erasing != null) {
                            activeStore.set(store.store());
                            if (store.store().equals(SlackReplyDeletion.STORE)) {
                                var frozenReplies = Objects.requireNonNull(frozen.get(store.store()));
                                var gate = replies.gate(id, frozenReplies, recovery);
                                // Only a running outbox ends a send, so a recovery leaves it to the administrator's
                                // Resume.
                                if (sending)
                                    gate = recovery == null
                                            ? PersonDataReplyDeletions.Gate.WAITING
                                            : PersonDataReplyDeletions.Gate.NEEDS_ADMINISTRATOR;
                                if (gate == PersonDataReplyDeletions.Gate.WAITING) {
                                    // The database clock, which every runtime shares.
                                    Instant now = Objects.requireNonNull(
                                                    jdbc.queryForObject("SELECT clock_timestamp()", Timestamp.class))
                                            .toInstant();
                                    r.waitFor(
                                            PersonDataRequest.WaitingFor.SLACK_REPLY_DELETION,
                                            now,
                                            now.plus(PersonDataReplyDeletions.CHECK_AGAIN));
                                    requests.saveAndFlush(r);
                                    activeStore.set(null);
                                    return false;
                                }
                                if (gate == PersonDataReplyDeletions.Gate.NEEDS_ADMINISTRATOR) {
                                    r.fail(WAITING_FOR_ADMINISTRATOR);
                                    requests.saveAndFlush(r);
                                    activeStore.set(null);
                                    return false;
                                }
                                // Each gate ends only its own wait, so a wait keeps its start across passes.
                                if (r.getWaitingFor() == PersonDataRequest.WaitingFor.SLACK_REPLY_DELETION)
                                    r.stopWaiting();
                                // The first pass that settles frozen replies records it for a later recovery (#5979).
                                if (recovery == null
                                        && !completed.containsKey(store.store())
                                        && !frozenReplies.rows().isEmpty())
                                    ScopedValue.where(PrivacyJournalShipping.ERASURE_REQUEST, id)
                                            .run(() -> replies.settled(id, scope(r)));
                            }
                            if (store instanceof ExternalRemovals source) {
                                var removed = source.externalRemovals(selection, scope(r));
                                var gate = replies.removalGate(id, store.store(), removed, recovery);
                                if (gate == PersonDataReplyDeletions.Gate.WAITING) {
                                    // The database clock, which every runtime shares.
                                    Instant now = Objects.requireNonNull(
                                                    jdbc.queryForObject("SELECT clock_timestamp()", Timestamp.class))
                                            .toInstant();
                                    r.waitFor(
                                            PersonDataRequest.WaitingFor.MENTOR_RETRACT,
                                            now,
                                            now.plus(
                                                    replies.removing(id, store.store())
                                                            ? PersonDataReplyDeletions.CHECK_AGAIN
                                                            : PersonDataExternalRemovals.CHECK_IDLE));
                                    requests.saveAndFlush(r);
                                    activeStore.set(null);
                                    return false;
                                }
                                if (gate == PersonDataReplyDeletions.Gate.NEEDS_ADMINISTRATOR) {
                                    r.fail(WAITING_FOR_ADMINISTRATOR);
                                    requests.saveAndFlush(r);
                                    activeStore.set(null);
                                    return false;
                                }
                                if (r.getWaitingFor() == PersonDataRequest.WaitingFor.MENTOR_RETRACT) r.stopWaiting();
                                // The first pass through the step records the removed copies for a later recovery.
                                if (recovery == null && !completed.containsKey(store.store()))
                                    ScopedValue.where(PrivacyJournalShipping.ERASURE_REQUEST, id)
                                            .run(() -> replies.settledRemovals(id, store.store(), scope(r)));
                            }
                            // A step that re-applies its redaction redacts only the rows that still name the person, on
                            // its first pass too: a row that a sync gave another author by now is no longer theirs.
                            boolean stillMatching = PersonDataStoreReceipt.reappliesOnRetry(store);
                            boolean reapplying = previous != null && stillMatching;
                            long count = ScopedValue.where(PrivacyJournalShipping.ERASURE_REQUEST, id)
                                    .call(() -> stillMatching
                                            ? StillMatchingErasure.class
                                                    .cast(store)
                                                    .eraseStillMatching(erasing, admitted.scope())
                                            : store.erase(erasing, admitted.scope()));
                            activeStore.set(null);
                            // The database clock, which every runtime shares.
                            Instant erasedAt = Objects.requireNonNull(
                                            jdbc.queryForObject("SELECT clock_timestamp()", Timestamp.class))
                                    .toInstant();
                            // A live step adds to its receipt. A step that a Resume left unerased rows adds to its
                            // earlier count, which the Resume kept with the selection. A step that only re-applies its
                            // redaction keeps its receipt: it erased those rows already (#6208).
                            long total = count + selection.erasedBefore() + (previous == null ? 0 : previous.count());
                            completed.put(
                                    store.store(),
                                    reapplying
                                            ? Objects.requireNonNull(previous)
                                            : new PersonDataStoreReceipt(
                                                    total, erasedAt, r.getAdministratorAccountId()));
                            r.setCompletedJson(mapper.writeValueAsString(completed));
                            if (!selection.unerased().isEmpty()) {
                                // With the receipt, so no later pass erases or counts these rows again.
                                var stored = selections(r);
                                stored.put(
                                        store.store(),
                                        new PersonDataSelection(
                                                selection.rows(), selection.externalDeliveryRevision()));
                                r.setSelectionsJson(mapper.writeValueAsString(stored));
                            }
                            requests.saveAndFlush(r);
                        }
                        return true;
                    });
                    if (!Boolean.TRUE.equals(proceed)) return false;
                    requireJournalProof(id, recovery != null);
                }
                tx.executeWithoutResult(status -> {
                    PersonDataRequest r = requests.lock(id).orElseThrow(() -> notFound());
                    if (r.getState() != PersonDataRequest.State.ERASING) return;
                    if (!PersonDataStoreReceipt.read(mapper, r.getCompletedJson())
                            .keySet()
                            .equals(inventory))
                        throw new IllegalStateException("Erasure store receipts are incomplete");
                    hold.release(id);
                    replies.forget(id);
                    r.complete(Instant.now());
                    requests.saveAndFlush(r);
                });
            }
        } catch (JournalPendingException pending) {
            throw pending;
        } catch (RuntimeException exception) {
            @Nullable String store = activeStore.get();
            // Another transaction, such as a workspace purge, held a row or a lock past the bound. The pass ends
            // without a failure, and a later one continues from the store.
            if (isLockTimeout(exception)) {
                meters.counter(CoreMetrics.PERSON_DATA_ERASURE_DEFERRALS).increment();
                var deferred = log.atWarn()
                        .addKeyValue("event.name", "person_data.erasure.deferred")
                        .addKeyValue("person_data.request.id", id);
                if (store == null)
                    deferred.log("Person data erasure left for a later pass: another transaction holds a row that the"
                            + " pass itself needs: the request, its accounts or a workspace of the administrator");
                else
                    deferred.addKeyValue("person_data.store", store)
                            .log("Person data erasure left for a later pass: another transaction holds a lock that the"
                                    + " store needs");
                return false;
            }
            boolean temporary = isTemporaryFailure(exception);
            PersonDataRequest.@Nullable State failureState = null;
            try {
                failureState = tx.execute(status -> {
                    var r = requests.lock(id).orElseThrow(() -> notFound());
                    if (r.getState() != PersonDataRequest.State.ERASING) return r.getState();
                    boolean retryPending = temporary && !"STORE_ERASURE_RETRY_PENDING".equals(r.getFailureCode());
                    if (retryPending) {
                        r.setFailureCode("STORE_ERASURE_RETRY_PENDING");
                        // A failed pass waits for nothing. Recovery counts only a request that still waits.
                        r.pauseWaiting();
                    } else
                        r.fail(
                                isSelectionIncomplete(exception)
                                        ? PersonDataSelectionIncomplete.FAILURE_CODE
                                        : exception instanceof PersonDataCopyUnresolved
                                                // Recovery does not resume it: an administrator settles the copy.
                                                ? WAITING_FOR_ADMINISTRATOR
                                                : "STORE_ERASURE_FAILED");
                    requests.saveAndFlush(r);
                    return r.getState();
                });
            } finally {
                boolean retry = failureState == PersonDataRequest.State.ERASING;
                boolean failed = failureState == null || failureState == PersonDataRequest.State.FAILED;
                if (failed)
                    meters.counter(CoreMetrics.PERSON_DATA_ERASURE_FAILURES).increment();
                var event = failed ? log.atError() : log.atWarn();
                if (store != null) event = event.addKeyValue("person_data.store", store);
                // A refusal names what the administrator must settle, such as a feedback copy and its delivery check.
                if (exception instanceof ResponseStatusException refused && refused.getReason() != null)
                    event = event.addKeyValue("person_data.refusal", refused.getReason());
                event.addKeyValue(
                                "event.name",
                                retry
                                        ? "person_data.erasure.retry_pending"
                                        : failed ? "person_data.erasure.failed" : "person_data.erasure.cleanup_failed")
                        .addKeyValue("person_data.request.id", id)
                        .addKeyValue("error.type", exception.getClass().getName())
                        .addKeyValue("person_data.failure_recorded", failureState != null)
                        .log(
                                failureState == null
                                        ? "Person data erasure status could not be recorded; check database"
                                                + " availability"
                                        : retry
                                                ? "Person data erasure will retry once after a temporary store failure"
                                                : failed
                                                        ? "Person data erasure stopped; an instance admin must resume"
                                                                + " it"
                                                        : "Person data erasure pass cleanup failed; check the request"
                                                                + " state");
            }
        }
        return false;
    }

    /** A store whose frozen selection lacks data stops with its own code: Resume rebuilds the selection. */
    private static boolean isSelectionIncomplete(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause())
            if (cause instanceof PersonDataSelectionIncomplete) return true;
        return false;
    }

    /** Whether a lock wait outlasted {@code lock_timeout} ({@code lock_not_available}). */
    private static boolean isLockTimeout(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause())
            if (cause instanceof SQLException sql && "55P03".equals(sql.getSQLState())) return true;
        return false;
    }

    private static boolean isTemporaryFailure(RuntimeException failure) {
        @Nullable Throwable cause = failure;
        while (cause != null) {
            if (cause instanceof TransientDataAccessException
                    || cause instanceof RecoverableDataAccessException
                    || cause instanceof DataAccessResourceFailureException
                    || cause instanceof CannotCreateTransactionException
                    || cause instanceof SQLTransientException
                    || cause instanceof SQLRecoverableException
                    || (cause instanceof SQLException sql
                            && sql.getSQLState() != null
                            && (sql.getSQLState().startsWith("08")
                                    || sql.getSQLState().startsWith("53")
                                    || sql.getSQLState().startsWith("57")))) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }

    @Transactional
    public void expirePreviews() {
        jdbc.update("UPDATE person_data_request SET"
                + " state='EXPIRED',scope_json=NULL,selections_json=NULL WHERE state='PREVIEW'"
                + " AND expires_at<CURRENT_TIMESTAMP");
    }

    /**
     * Rebuilds the scope and the selection of a stopped erasure, so data that matched the person after the admission is
     * erased too (#5258). A Resume and erasure recovery call it, in the transaction that locked the request.
     *
     * <p>Before the second selection, it compares with the record of the last confirmation, not with what the frozen
     * rows say now: a selected copy that was posted since is new too, because an open page can lack it (#6793). When it
     * finds one, the record takes the copies that the rebuilt selection lists, so the next Resume can confirm them.
     * After the second selection there is no record, and it compares with what the frozen rows say now.
     *
     * @param confirming whether a Resume calls it, by an administrator or by recovery. The record then takes that list
     *     also when nothing is new, for a request that an earlier release admitted without a record
     * @return the copies outside Hephaestus that the rebuild found and the request did not list. No confirmation covers
     *     them, so the erasure must wait for an administrator. The request keeps the rebuilt selection, which lists them.
     *     A reply that the rebuilt selection freezes for deletion is not among them: Hephaestus deletes it.
     */
    List<PersonDataContributor.ExternalDelivery> rebuildStopped(PersonDataRequest r, boolean confirming) {
        var shown = Snapshot.deliveries(ListedCopies.listed(registry, replies, selections(r), r.getId(), scope(r)));
        // A request that selected again, or that an earlier release admitted, has no record.
        var confirmed = Objects.requireNonNullElse(ListedCopies.recorded(mapper, r), shown);
        var rebuilt = PersonDataSelectionRebuild.rebuild(scopes, registry, mapper, r, scope(r), selections(r));
        var listed = Snapshot.deliveries(ListedCopies.listed(registry, replies, rebuilt, r.getId(), scope(r)));
        var found = listed.stream()
                .filter(delivery -> !confirmed.contains(delivery))
                .toList();
        if (r.getSelectedAgainAt() == null && (confirming || !found.isEmpty()))
            r.setListedCopiesJson(mapper.writeValueAsString(listed));
        return found;
    }

    /**
     * Adds to the frozen replies each one whose send ended since, so that Hephaestus deletes it or lists it (#5842). A
     * reply that is frozen already keeps its locator: without a recorded DM, the rows name the conversation's DM of
     * now. An unconfirmed line whose count changed takes the place of its DM's earlier line.
     *
     * @param unconfirmed whether to add the lines of answers that Slack may hold without having confirmed them
     * @return the added unconfirmed lines, which no page has shown
     */
    private List<PersonDataSelection.RowKey> addReplies(
            PersonDataRequest r, Map<String, PersonDataSelection> selected, PersonScope person, boolean unconfirmed) {
        var added = new ArrayList<PersonDataSelection.RowKey>();
        for (var store : registry.stores()) {
            if (!store.store().equals(SlackReplyDeletion.STORE)) continue;
            var frozen = Objects.requireNonNull(selected.get(store.store()));
            var known = frozen.rows().stream().map(SlackReplyRows::message).collect(Collectors.toSet());
            var fresh = new ArrayList<PersonDataSelection.RowKey>();
            for (var row : store.select(person).rows()) {
                boolean names = SlackReplyDeletion.namesMessage(SlackReplyRows.locator(row));
                if ((!names && !unconfirmed) || !known.add(SlackReplyRows.message(row))) continue;
                fresh.add(row);
                if (!names) added.add(row);
            }
            if (fresh.isEmpty()) continue;
            var rows = new ArrayList<>(SlackReplyRows.withoutReplaced(frozen.rows(), fresh));
            rows.addAll(fresh);
            selected.put(
                    store.store(),
                    new PersonDataSelection(
                            rows, frozen.externalDeliveryRevision(), frozen.unerased(), frozen.erasedBefore()));
            r.setSelectionsJson(mapper.writeValueAsString(selected));
            r.setCountsJson(mapper.writeValueAsString(registry.counts(selected)));
        }
        return added;
    }

    private void requireExternalRemoval(
            Map<String, PersonDataSelection> selected,
            @Nullable UUID request,
            @Nullable PersonScope scope,
            boolean resolved) {
        if (!resolved
                && !PersonDataReplyDeletions.forAdministrator(
                                ListedCopies.listed(registry, replies, selected, request, scope))
                        .isEmpty())
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Use the un-deliver runbook to remove the listed copies. Then say whether you removed them all"
                            + " or could not confirm that every copy is gone.");
    }

    private void requireUnchanged(PersonDataRequest r, Map<String, PersonDataSelection> selected) {
        PersonScope scope = scope(r);
        if (!scope.equals(scopes.resolve(scope.accountId(), scope.identities()))
                || !registry.unchanged(scopes.forErasure(scope), selected))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The preview scope changed. Create a new preview.");
    }

    PersonScope scope(PersonDataRequest r) {
        return mapper.readValue(Objects.requireNonNull(r.getScopeJson()), PersonScope.class);
    }

    Map<String, PersonDataSelection> selections(PersonDataRequest r) {
        Map<String, PersonDataSelection> selected = mapper.readValue(
                Objects.requireNonNull(r.getSelectionsJson()),
                new TypeReference<Map<String, PersonDataSelection>>() {});
        // A request frozen before an upgrade that registered a store has no keys for it. The journal then has no
        // recovery facts, and a live store erases its current matches without keys, so both take an empty selection. A
        // store whose selection must stay unchanged still fails the inventory check: its frozen keys are missing.
        String journalStore = CorePrivacyPersonDataCatalog.PRIVACY_JOURNAL;
        for (var store : registry.stores()) {
            if (!selected.containsKey(store.store())
                    && (store.store().equals(journalStore) || !store.selectionMustStayUnchanged())) {
                selected.put(store.store(), new PersonDataSelection(List.of()));
            }
        }
        return selected;
    }

    private @Nullable PersonDataRequest lockAdmittedErasure(UUID id) {
        var actors = jdbc.query(
                "SELECT administrator_account_id,scope_json FROM person_data_request WHERE"
                        + " id=? AND state='ERASING'",
                (rs, row) -> new StepAdmission(rs.getObject(1, Long.class), rs.getString(2)),
                id);
        if (actors.isEmpty()) return null;
        var actor = actors.getFirst();
        var person = mapper.readValue(Objects.requireNonNull(actor.scopeJson()), PersonScope.class);
        if (actor.administratorAccountId() != null) {
            // A step needs the same locks as approval, but keeps the approval it already has.
            lockAccountsAndReadEligibility(actor.administratorAccountId(), person.accountId());
        } else if (person.accountId() != null) {
            // Erasing the administrator clears the reference too. Only a person with an account can self-delete.
            var accountStatus = jdbc.queryForObject(
                    "SELECT status FROM account WHERE id=? FOR NO KEY UPDATE", String.class, person.accountId());
            if (!"DELETING".equals(accountStatus) && !"DELETED".equals(accountStatus))
                throw new IllegalStateException("Account deletion admission is no longer valid");
        }
        PersonDataRequest request = requests.lock(id).orElseThrow(() -> notFound());
        if (request.getState() != PersonDataRequest.State.ERASING) return null;
        if (!Objects.equals(request.getAdministratorAccountId(), actor.administratorAccountId())
                || !scope(request).equals(person)) throw new IllegalStateException("Erasure admission changed");
        scopes.bind(person);
        return request;
    }

    private record StepAdmission(
            @Nullable Long administratorAccountId, @Nullable String scopeJson) {}

    private PersonDataRequest require(UUID id) {
        return requests.findById(id).orElseThrow(() -> notFound());
    }

    private void requirePreview(PersonDataRequest r) {
        if (r.getState() != PersonDataRequest.State.PREVIEW || r.getExpiresAt().isBefore(Instant.now()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This preview is no longer available.");
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(
                HttpStatus.NOT_FOUND,
                "We could not find that request. It may have been deleted. Reload the page to see"
                        + " what is current.");
    }
}
