package de.tum.cit.aet.hephaestus.platform.privacy;

import static de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService.WAITING_FOR_ADMINISTRATOR;
import static de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService.notFound;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasureNotice;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasureReplyOutcome;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyUnresolved;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelectionIncomplete;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataStillRemoving;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.errors.JournalPendingException;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.sql.SQLException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTransientException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/** Runs the admitted erasure. Each step and its receipt share a transaction inside the copy fence. */
@RequiredArgsConstructor
@WorkspaceAgnostic("An admitted erasure spans all of the person's workspaces")
final class PersonDataRunner {
    private static final Logger log = LoggerFactory.getLogger(PersonDataService.class);

    /** A writer that never ends must not keep a pass and the copy fence busy for ever. A Resume starts to count again. */
    private static final int MAX_ROUNDS = 3;

    private final PersonDataScopeResolver scopes;
    private final PersonDataRegistry registry;
    private final PersonDataRequestRepository requests;
    private final PersonDataErasureHold hold;
    private final PlatformTransactionManager transactions;
    private final ObjectMapper mapper;
    private final JdbcTemplate jdbc;
    private final MeterRegistry meters;
    private final ErasureJournal shipping;
    private final PersonDataReplyDeletions replies;
    private final TextErasure textErasure;
    private final ErasureNotice notice;

    private record FrozenErasure(
            Map<String, PersonDataSelection> selections,
            PersonScope scope,
            Set<String> inventory,
            Instant requestedAt) {}

    private void requireJournalProof(UUID id, boolean recovery) {
        if (recovery) shipping.confirmRecoveryErasure(id);
        else if (shipping.erasurePending(id)) throw new JournalPendingException();
    }

    /**
     * @param recovery the proofs of the copies that the replayed decisions cover, or null outside a recovery run
     * @return whether the pass ended at the wait for open writes, before it selected the person's data again
     */
    boolean runSteps(UUID id, @Nullable Set<String> recovery) {
        requireJournalProof(id, recovery != null);
        TransactionTemplate tx = new TransactionTemplate(transactions);
        var waitsAgain = new AtomicBoolean();
        // The store whose call runs, so an event names a store only when the failure came from it.
        var activeStore = new AtomicReference<@Nullable String>();
        var failures = meters.counter(CoreMetrics.PERSON_DATA_ERASURE_FAILURES);
        try {
            // A recovery runs with no other writer, so it only selects again.
            if (recovery == null
                    && PersonDataOpenWrites.holdUp(id, requests, tx, jdbc, PersonDataOpenWrites.LIMIT, failures))
                return true;
            for (int round = 1; ; round++) {
                // Each round gives the copy fence back, so another person's erasure or a capture can go in between.
                var left = runRound(id, recovery, tx, activeStore, waitsAgain, failures);
                if (left.isEmpty()) return waitsAgain.get();
                if (round == MAX_ROUNDS) throw new PersonDataLeft(left);
            }
        } catch (JournalPendingException pending) {
            throw pending;
        } catch (RuntimeException exception) {
            @Nullable String store = activeStore.get();
            // The step is rolled back. Nothing failed, and a later pass continues from the store.
            if (exception instanceof PersonDataStillRemoving) {
                log.atInfo()
                        .addKeyValue("event.name", "person_data.erasure.removing")
                        .addKeyValue("person_data.request.id", id)
                        .addKeyValue("person_data.store", store)
                        .log("Person data erasure left for a later pass: a comment is still being sent or removed");
                return false;
            }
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
                if (exception instanceof PersonDataLeft left)
                    event = event.addKeyValue("person_data.left", left.rows());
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
                                                        ? "Person data erasure stopped; an organization admin must resume"
                                                                + " it"
                                                        : "Person data erasure pass cleanup failed; check the request"
                                                                + " state");
            }
        }
        return false;
    }

    /**
     * Erases these stores under one lease of the copy fence, and then looks for rows that are left. If there is none, it
     * completes the request, or stops it for the places that appeared after the confirmation.
     *
     * @return the number of rows left in each store that has some; empty also when the request waits or stopped
     */
    private Map<String, Integer> runRound(
            UUID id,
            @Nullable Set<String> recovery,
            TransactionTemplate tx,
            AtomicReference<@Nullable String> activeStore,
            AtomicBoolean waitsAgain,
            Counter failures) {
        var admission = hold.erase();
        try (admission) {
            // Another pass can commit a store receipt and a new fact while this pass waits for the lease.
            requireJournalProof(id, recovery != null);
            var admitted = tx.execute(status -> {
                PersonDataRequest r = lockAdmittedErasure(id);
                if (r == null) return null;
                var selected = selections(r).keySet();
                Set<String> stores = registry.names();
                // A store that this release does not register can be erased only by a release that does.
                if (!stores.containsAll(selected))
                    throw new IllegalStateException("Erasure contributor inventory changed");
                // All receipts can be present at the start of another pass if the last round left rows or the
                // server stopped after its last step. Select again before a store checks its selection in preparation.
                if (r.getSelectedAgainAt() == null || !selected.containsAll(stores) || hasAllReceipts(r, stores)) {
                    // A Resume while this pass waited for the lease starts a new wait, which the next pass begins.
                    if (recovery == null && r.getSelectedAgainAt() == null && PersonDataOpenWrites.waits(r, jdbc)) {
                        waitsAgain.set(true);
                        return null;
                    }
                    var frozen = selections(r);
                    var confirmed = ListedCopies.confirmed(mapper, registry, frozen, r);
                    var rebuilt = PersonDataSelectionRebuild.rebuild(scopes, registry, mapper, r, scope(r), frozen);
                    boolean covered = ListedCopies.confirmedAfterRebuild(
                            mapper, registry, confirmed, frozen, rebuilt, r, recovery);
                    // A recovery runs with no other writer, so each of its copies needs an answer first.
                    @Nullable
                    String late = ListedCopies.late(mapper, registry, r, frozen, recovery == null ? rebuilt : frozen);
                    boolean starts = PersonDataOpenWrites.selectedAgain(r, covered, late, jdbc, failures);
                    requests.saveAndFlush(r);
                    if (!starts) return null;
                }
                return new FrozenErasure(selections(r), scopes.forErasure(scope(r)), stores, r.getCreatedAt());
            });
            if (admitted == null) return Map.of();
            Map<String, PersonDataSelection> frozen = admitted.selections();
            Set<String> inventory = admitted.inventory();
            for (var store : registry.stores()) prepare(store, admitted, activeStore);
            // The search needs the original words. No source may disappear until all copies have been checked.
            textErasure.erase(id, admitted.scope());
            for (var store : registry.stores()) {
                Boolean proceed = tx.execute(status -> {
                    if (store.policy().locksWorkspaces()) {
                        // Workspace rows before the account rows, the order of every writer (#6803). The rows of the
                        // person name these workspaces, and they open only for the person.
                        activeStore.set(store.store());
                        scopes.bind(admitted.scope());
                        store.step()
                                .lockWorkspaces(Objects.requireNonNull(frozen.get(store.store())), admitted.scope());
                        activeStore.set(null);
                    } else {
                        // A store that holds its own workspaces meets a purge there. Every other store meets it at
                        // the administrator's. Never both: two passes would not keep the id order. Nothing to hold
                        // without an administrator: a purge does not update the account of the person being erased.
                        requests.administratorOfErasure(id).ifPresent(hold::holdWorkspacesOfAdministrator);
                    }
                    PersonDataRequest r = lockAdmittedErasure(id);
                    if (r == null) return false;
                    scopes.bind(admitted.scope());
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
                            var before = frozen.get(store.store());
                            // A pending delivery can still change the number of unconfirmed answers in its DM.
                            var lines = addReplies(r, frozen, scope(r), !sending);
                            // No page has shown them, so the erasure asks about them at its end.
                            if (!lines.isEmpty()) r.setListedCopiesJson(ListedCopies.withReplies(mapper, r, lines));
                            // A pass after a failure can find more replies. The step then counts again.
                            if (!Objects.equals(before, frozen.get(store.store()))
                                    && completed.remove(store.store()) != null)
                                r.setCompletedJson(mapper.writeValueAsString(completed));
                        }
                        activeStore.set(null);
                    }
                    if (store.policy().latePlaces()) {
                        activeStore.set(store.store());
                        addLateRows(r, frozen, store, admitted.scope(), completed.containsKey(store.store()));
                        activeStore.set(null);
                    }
                    var selection = Objects.requireNonNull(frozen.get(store.store()));
                    var previous = completed.get(store.store());
                    var erasing = store.policy().stillErases(selection, previous != null);
                    if (erasing != null) {
                        activeStore.set(store.store());
                        if (sending) {
                            // A recovery cannot determine the outcome of an interrupted send. The administrator checks
                            // it.
                            if (recovery == null) waitForReplies(r);
                            else {
                                r.fail(WAITING_FOR_ADMINISTRATOR);
                                requests.saveAndFlush(r);
                            }
                            activeStore.set(null);
                            return false;
                        }
                        long count = ScopedValue.where(ErasureJournal.ERASURE_REQUEST, id)
                                .call(() -> store.step().erase(erasing, admitted.scope()));
                        boolean reapplying = previous != null && store.policy().reapplies();
                        activeStore.set(null);
                        Instant erasedAt = PersonDataOpenWrites.databaseTime(jdbc);
                        // A live step adds to its receipt. A step that a Resume left unerased rows adds to its
                        // earlier count, which the Resume kept with the selection. A step that only re-applies its
                        // redaction keeps its receipt: it erased those rows already (#6208).
                        // The reply store counts all frozen replies each time.
                        long total = store.store().equals(SlackReplyDeletion.STORE)
                                ? count
                                : count + selection.erasedBefore() + (previous == null ? 0 : previous.count());
                        completed.put(
                                store.store(),
                                reapplying
                                        ? Objects.requireNonNull(previous)
                                        : new PersonDataStoreReceipt(
                                                total,
                                                erasedAt,
                                                r.getAdministratorAccountId(),
                                                selection.perOrganization()));
                        r.setCompletedJson(mapper.writeValueAsString(completed));
                        if (!selection.unerased().isEmpty()) {
                            // With the receipt, so no later pass erases or counts these rows again.
                            var stored = selections(r);
                            stored.put(
                                    store.store(),
                                    new PersonDataSelection(selection.rows(), selection.externalDeliveryRevision()));
                            r.setSelectionsJson(mapper.writeValueAsString(stored));
                        }
                        requests.saveAndFlush(r);
                    }
                    return true;
                });
                if (!Boolean.TRUE.equals(proceed)) return Map.of();
                requireJournalProof(id, recovery != null);
            }
            // After the stores, so a delete that Slack holds up keeps none of the person's data here. Before the last
            // transaction, which holds the request: an ask waits for an attempt that is ending.
            activeStore.set(SlackReplyDeletion.STORE);
            var deletes = replies.delete(frozen.get(SlackReplyDeletion.STORE), admitted.requestedAt());
            activeStore.set(null);
            return Objects.requireNonNull(tx.execute(status -> {
                PersonDataRequest r = requests.lock(id).orElseThrow(() -> notFound());
                if (r.getState() != PersonDataRequest.State.ERASING) return Map.of();
                if (!hasAllReceipts(r, inventory))
                    throw new IllegalStateException("Erasure store receipts are incomplete");
                var person = PersonDataSelectionRebuild.widened(scopes, scope(r));
                var left = new TreeMap<String, Integer>();
                for (var store : registry.stores()) {
                    int count = store.left(person).rows().size();
                    if (count > 0) left.put(store.store(), count);
                }
                if (left.isEmpty() && repliesAreLeft(r, deletes, recovery)) {
                    waitForReplies(r);
                } else if (left.isEmpty() && !ListedCopies.late(mapper, r).isEmpty()) {
                    // The data is gone. The hold and the request stay until an administrator answers for these places.
                    PersonDataOpenWrites.stopForCopy(r, failures);
                    requests.saveAndFlush(r);
                } else if (left.isEmpty()) {
                    hold.release(id);
                    Instant endedAt = Instant.now();
                    // A recovery runs no outbox, and it repeats an erasure that the person already heard about.
                    if (recovery == null && r.getNoticeAddress() != null)
                        notice.erasureEnded(
                                new ErasureNotice.Ended(id, r.getNoticeAddress(), endedAt, r.isCopiesUnconfirmed()));
                    r.complete(endedAt);
                    requests.saveAndFlush(r);
                }
                return left;
            }));
        }
    }

    /** The request looks again after {@link PersonDataReplyDeletions#CHECK_AGAIN}. A wait keeps its start. */
    void waitForReplies(PersonDataRequest r) {
        Instant now = PersonDataOpenWrites.databaseTime(jdbc);
        r.waitFor(
                PersonDataRequest.WaitingFor.SLACK_REPLY_DELETION, now, now.plus(PersonDataReplyDeletions.CHECK_AGAIN));
        requests.saveAndFlush(r);
    }

    /**
     * Whether the outbox can still delete a frozen reply. Each reply that it could not delete leaves the selection and
     * becomes a place for the administrator, unless a replayed decision covers it.
     */
    private boolean repliesAreLeft(
            PersonDataRequest r,
            Map<ExternalDelivery, ErasureReplyOutcome> deletes,
            @Nullable Set<String> reviewedInRecovery) {
        var selected = selections(r);
        var frozen = selected.get(SlackReplyDeletion.STORE);
        if (frozen == null) return false;
        var failed = frozen.rows().stream()
                .filter(row -> {
                    var outcome = deletes.get(SlackReplyRows.delivery(row));
                    return outcome != null && !outcome.removed();
                })
                .toList();
        if (!failed.isEmpty()) {
            selected.put(
                    SlackReplyDeletion.STORE,
                    new PersonDataSelection(
                            ListedCopies.without(frozen.rows(), failed), frozen.externalDeliveryRevision()));
            r.setSelectionsJson(mapper.writeValueAsString(selected));
            // The administrator can have answered for it after the restore point.
            var open = failed.stream()
                    .filter(row -> {
                        var reply = SlackReplyRows.delivery(row);
                        return reviewedInRecovery == null
                                || !reviewedInRecovery.contains(
                                        PersonDataReplyDeletions.reviewedReply(reply.workspaceId(), reply.locator()));
                    })
                    .toList();
            r.setListedCopiesJson(ListedCopies.withReplies(mapper, r, open));
            requests.saveAndFlush(r);
        }
        return SlackReplyRows.messages(frozen).stream().anyMatch(reply -> !deletes.containsKey(reply));
    }

    private boolean hasAllReceipts(PersonDataRequest request, Set<String> inventory) {
        return PersonDataStoreReceipt.read(mapper, request.getCompletedJson())
                .keySet()
                .equals(inventory);
    }

    private void prepare(
            PersonDataRegistry.Store store, FrozenErasure admitted, AtomicReference<@Nullable String> activeStore) {
        activeStore.set(store.store());
        store.step().prepare(Objects.requireNonNull(admitted.selections().get(store.store())), admitted.scope());
        activeStore.set(null);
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

    /**
     * Adds to the frozen replies each one whose send ended since, so that Hephaestus deletes it or lists it (#5842). A
     * reply that is frozen already keeps its locator: without a recorded DM, the rows name the conversation's DM of
     * now. An unconfirmed line whose count changed takes the place of its DM's earlier line.
     *
     * @param unconfirmed whether to add the lines of answers that Slack may hold without having confirmed them
     * @return the added unconfirmed lines, which no page has shown
     */
    List<PersonDataSelection.RowKey> addReplies(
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

    /**
     * Adds to the selection each row that names the person now and that no selection had, and keeps its place for the
     * administrator. The step then erases it with the others.
     */
    private void addLateRows(
            PersonDataRequest r,
            Map<String, PersonDataSelection> selected,
            PersonDataRegistry.Store store,
            PersonScope person,
            boolean receipt) {
        var frozen = Objects.requireNonNull(selected.get(store.store()));
        // The next round finds what came after the receipt.
        if (store.policy().stillErases(frozen, receipt) == null) return;
        var now = store.left(person);
        var fresh = ListedCopies.without(now.rows(), frozen.rows());
        if (fresh.isEmpty()) return;
        r.setListedCopiesJson(
                ListedCopies.late(mapper, registry, r, Map.of(store.store(), frozen), Map.of(store.store(), now)));
        selected.put(
                store.store(),
                new PersonDataSelection(
                        concat(frozen.rows(), fresh),
                        frozen.externalDeliveryRevision(),
                        frozen.unerased().isEmpty() ? List.of() : concat(frozen.unerased(), fresh),
                        frozen.erasedBefore()));
        r.setSelectionsJson(mapper.writeValueAsString(selected));
        r.setCountsJson(mapper.writeValueAsString(registry.counts(selected)));
    }

    private static List<PersonDataSelection.RowKey> concat(
            List<PersonDataSelection.RowKey> rows, List<PersonDataSelection.RowKey> more) {
        return Stream.concat(rows.stream(), more.stream()).toList();
    }

    PersonScope scope(PersonRequest r) {
        return mapper.readValue(Objects.requireNonNull(r.getScopeJson()), PersonScope.class);
    }

    /** The frozen selections. A request frozen before an upgrade that registered a store has none for it. */
    Map<String, PersonDataSelection> selections(PersonRequest r) {
        return mapper.readValue(
                Objects.requireNonNull(r.getSelectionsJson()),
                new TypeReference<Map<String, PersonDataSelection>>() {});
    }

    private @Nullable PersonDataRequest lockAdmittedErasure(UUID id) {
        var actor = requests.stepAdmission(id).orElse(null);
        if (actor == null) return null;
        var person = mapper.readValue(Objects.requireNonNull(actor.scopeJson()), PersonScope.class);
        if (actor.administratorAccountId() != null) {
            // A step needs the same locks as approval, but keeps the approval it already has.
            hold.locks().lockAccountsAndReadEligibility(actor.administratorAccountId(), person.accountId());
        } else if (person.accountId() != null) {
            // Erasing the administrator clears the reference too. Only a person with an account can self-delete.
            var accountStatus = hold.locks().lockStatus(person.accountId());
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
}
