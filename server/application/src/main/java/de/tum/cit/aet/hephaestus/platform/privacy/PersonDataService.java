package de.tum.cit.aet.hephaestus.platform.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Owner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasureNotice;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyUnresolved;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackReplyDeletion;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.errors.JournalPendingException;
import io.micrometer.core.instrument.MeterRegistry;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.annotation.PostConstruct;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

@Service
@ConditionalOnServerRole
@WorkspaceAgnostic("Verified instance-admin rights requests span all of a person's workspaces")
public class PersonDataService implements AccountErasure {
    /** A copy outside Hephaestus stops the erasure until an administrator settles it and resumes. */
    public static final String WAITING_FOR_ADMINISTRATOR = "EXTERNAL_COPIES_REQUIRE_REMOVAL";

    private final PersonDataScopeResolver scopes;
    private final PersonDataRegistry registry;
    private final PersonDataRequestRepository requests;
    private final PersonDataErasureHold hold;
    private final AccountDeletion accounts;
    private final PlatformTransactionManager transactions;
    private final ObjectMapper mapper;
    private final MeterRegistry meters;
    private final PrivacyJournal journal;
    private final ErasureJournal shipping;
    private final PersonDataReplyDeletions replies;
    private final ErasureNotice notice;

    private final PersonDataRunner runner;

    public PersonDataService(
            PersonDataScopeResolver scopes,
            PersonDataRegistry registry,
            PersonDataRequestRepository requests,
            PersonDataErasureHold hold,
            AccountDeletion accounts,
            PlatformTransactionManager transactions,
            ObjectMapper mapper,
            JdbcTemplate jdbc,
            MeterRegistry meters,
            PrivacyJournal journal,
            ErasureJournal shipping,
            PersonDataReplyDeletions replies,
            TextErasure textErasure,
            ErasureNotice notice) {
        this.scopes = scopes;
        this.registry = registry;
        this.requests = requests;
        this.hold = hold;
        this.accounts = accounts;
        this.transactions = transactions;
        this.mapper = mapper;
        this.meters = meters;
        this.journal = journal;
        this.shipping = shipping;
        this.replies = replies;
        this.notice = notice;
        this.runner = new PersonDataRunner(
                scopes,
                registry,
                requests,
                hold,
                transactions,
                mapper,
                jdbc,
                meters,
                shipping,
                replies,
                textErasure,
                notice);
    }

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

    /** @param late the copies that appeared after the confirmation. The erasure asks about them at its end */
    public record Snapshot(PersonRequest request, List<ListedCopy> copies, Set<ExternalDelivery> late) {
        /** The copies that need the administrator's resolution before the erasure can go on. */
        public List<ExternalDelivery> externalDeliveries() {
            return deliveries(copies);
        }

        static List<ExternalDelivery> deliveries(List<ListedCopy> copies) {
            return copies.stream()
                    .filter(copy -> copy.handler() != CopyHandler.HEPHAESTUS)
                    .map(copy -> new ExternalDelivery(copy.workspaceId(), copy.locator()))
                    .toList();
        }
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public Snapshot preview(Long administratorId, @Nullable Long accountId, List<PersonIdentity> identities) {
        PersonScope scope = scopes.resolve(accountId, identities);
        PersonDataRequest request = requests.create();
        request.setAdministratorAccountId(administratorId);
        request.setScopeJson(mapper.writeValueAsString(scope));
        requests.saveAndFlush(request);
        // A delivery shows only the rows that the account's own scope selects.
        var selected = registry.select(scopes.forErasure(scope));
        request.setSelectionsJson(mapper.writeValueAsString(selected));
        request.setCountsJson(mapper.writeValueAsString(registry.counts(selected)));
        requests.saveAndFlush(request);
        return new Snapshot(request, ListedCopies.shown(registry, selected), Set.of());
    }

    @Transactional(readOnly = true)
    public Snapshot get(UUID id) {
        PersonDataRequest r = require(id);
        if (r.getSelectionsJson() == null) return new Snapshot(r, List.of(), Set.of());
        var copies = new ArrayList<>(ListedCopies.shown(registry, selections(r)));
        var late = Set.copyOf(ListedCopies.late(mapper, r));
        var listed = Snapshot.deliveries(copies);
        // A place keeps the address that it had before the erasure deleted the work.
        for (var place : late)
            if (!listed.contains(place))
                copies.add(new ListedCopy(
                        place.workspaceId(),
                        place.locator(),
                        SlackReplyDeletion.namesMessage(place.locator())
                                ? CopyHandler.DELETE_FAILED
                                : CopyHandler.ADMINISTRATOR));
        // The confirmation already showed a reply that Hephaestus then could not delete.
        return new Snapshot(
                r,
                copies,
                late.stream()
                        .filter(place -> !SlackReplyDeletion.namesMessage(place.locator()))
                        .collect(Collectors.toUnmodifiableSet()));
    }

    /**
     * Only an active organization admin can approve a preview or resume a failed erasure. Later steps keep that approval
     * even if the administrator loses the role or the account. The administrator resolves the listed external copies:
     * all removed, or at least one not confirmed gone. The journal records which, so that recovery replays what really
     * happened. A resolution is one of the two, never both.
     */
    @Transactional(noRollbackFor = {ExternalCopiesFoundOnResume.class, PersonDataCopyUnresolved.class})
    public void requestErasure(
            UUID id, long administratorId, boolean externalCopiesRemoved, boolean externalCopiesUnconfirmed) {
        startErasure(id, administratorId, externalCopiesRemoved, externalCopiesUnconfirmed, null);
    }

    /** Replay can use only the decisions that name the same copies. The journal keeps their original outcomes. */
    @Transactional(noRollbackFor = {ExternalCopiesFoundOnResume.class, PersonDataCopyUnresolved.class})
    public void requestErasureInRecovery(UUID id, long administratorId, Set<String> reviewedCopies) {
        startErasure(id, administratorId, false, false, reviewedCopies);
    }

    private void startErasure(
            UUID id,
            long administratorId,
            boolean externalCopiesRemoved,
            boolean externalCopiesUnconfirmed,
            @Nullable Set<String> reviewedCopies) {
        if (externalCopiesRemoved && externalCopiesUnconfirmed)
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Confirm that the external copies are removed, or that one is not, not both.");
        boolean resolved = externalCopiesRemoved || externalCopiesUnconfirmed;
        // Acquire global admission, native keys and accounts before the request row.
        // The unlocked snapshot holds the scope that the request had when it was read; revalidate after locking.
        var initial = requests.admission(id).orElseThrow(() -> notFound());
        if (initial.state().equals("COMPLETE") || initial.state().equals("ERASING")) {
            shipping.pendingErasureReply(id);
            return;
        }
        if (!initial.state().equals("PREVIEW") && !initial.state().equals("FAILED"))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This preview is no longer available.");
        PersonScope person = mapper.readValue(Objects.requireNonNull(initial.scopeJson()), PersonScope.class);
        if (Objects.equals(person.accountId(), administratorId))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Another organization admin must authorize this erasure.");
        hold.acquire(person.identities());
        if (!hold.locks().lockAccountsAndReadEligibility(administratorId, person.accountId()))
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "An active organization admin must authorize erasure.");
        PersonDataRequest r = requests.lock(id).orElseThrow(() -> notFound());
        if (r.getState() == PersonDataRequest.State.COMPLETE || r.getState() == PersonDataRequest.State.ERASING) {
            shipping.pendingErasureReply(id);
            return;
        }
        if (r.getState() != PersonDataRequest.State.FAILED) requirePreview(r);
        if (!scope(r).equals(person))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The request scope changed. Create a new preview.");
        if (r.getState() == PersonDataRequest.State.FAILED) {
            List<String> proofs;
            List<ExternalDelivery> late;
            Set<ExternalDelivery> answered;
            try {
                var resume = rebuildStopped(r, true);
                var found = resume.found();
                var selected = selections(r);
                var listedForAdministrator = resume.listing().deliveries();
                // No store lists a reply that Hephaestus could not delete, so the decision names it from the record.
                late = ListedCopies.late(mapper, r);
                var lateReplies = ListedCopies.replyProofs(late);
                proofs = Stream.concat(
                                resume.listing().proofs(mapper, selected).values().stream(),
                                lateReplies.values().stream())
                        .distinct()
                        .toList();
                answered = Stream.concat(listedForAdministrator.stream(), lateReplies.keySet().stream())
                        .collect(Collectors.toUnmodifiableSet());
                if (reviewedCopies != null) {
                    if (!reviewedCopies.containsAll(proofs)) {
                        r.setFailureCode(WAITING_FOR_ADMINISTRATOR);
                        requests.saveAndFlush(r);
                        return;
                    }
                } else if (!found.isEmpty()) {
                    // The request keeps the copies that were found, so a later rebuild does not find them new. The code
                    // leaves them to the administrator, also in a recovery without a replayed resolution.
                    r.setFailureCode(WAITING_FOR_ADMINISTRATOR);
                    requests.saveAndFlush(r);
                    throw new ExternalCopiesFoundOnResume(found);
                }
                // A resolution covers the copies that the request showed to the administrator.
                var toRemove = Stream.concat(listedForAdministrator.stream(), late.stream())
                        .toList();
                requireExternalRemoval(toRemove, resolved || reviewedCopies != null);
                if (externalCopiesUnconfirmed && !toRemove.isEmpty()) r.setCopiesUnconfirmed(true);
            } catch (PersonDataCopyUnresolved unresolved) {
                // The erasure keeps waiting with its hold. Resume rebuilds the selection and names the copy again.
                r.setFailureCode(WAITING_FOR_ADMINISTRATOR);
                requests.saveAndFlush(r);
                ListedCopies.stopped(meters, id, unresolved);
                throw unresolved;
            }
            // A replayed decision covers only the copies that the rows still list, and the Slack replies.
            if (r.getSelectedAgainAt() != null && (resolved || answered.containsAll(late))) r.setListedCopiesJson(null);
            if (resolved)
                ScopedValue.where(ErasureJournal.ERASURE_REQUEST, id)
                        .run(() -> ErasureJournal.recordErasure(
                                journal,
                                UUID.randomUUID(),
                                person,
                                externalCopiesRemoved,
                                externalCopiesUnconfirmed,
                                proofs));
            r.startErasure(administratorId);
            registry.admit(selections(r), scopes.forErasure(person));
            shipping.pendingErasureReply(id);
            return;
        }
        var selected = selections(r);
        // Before the check: a copy that is posted after the preview then fails it, or is not in the record.
        r.setListedCopiesJson(ListedCopies.record(mapper, registry, selected));
        requireUnchanged(r, selected);
        if (!runner.addReplies(r, selected, person, true).isEmpty())
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The preview scope changed. Create a new preview.");
        @Nullable PersonDataCopyUnresolved unresolved = null;
        List<String> proofs = List.of();
        boolean needsReview = false;
        try {
            var listing = ListedCopies.listed(registry, selected);
            requireExternalRemoval(listing.deliveries(), resolved || reviewedCopies != null);
            r.setCopiesUnconfirmed(
                    externalCopiesUnconfirmed && !listing.deliveries().isEmpty());
            proofs = List.copyOf(listing.proofs(mapper, selected).values());
            needsReview = reviewedCopies != null && !reviewedCopies.containsAll(proofs);
        } catch (PersonDataCopyUnresolved refusal) {
            // The erasure is admitted with its hold, and waits until an administrator settles the copy and resumes.
            unresolved = refusal;
        }
        if (person.accountId() != null) {
            if (requests.hasOtherErasure(id, person.accountId()))
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "An erasure request already owns this account. Resume that request.");
        }
        hold.suppress(person, id, externalCopiesRemoved, externalCopiesUnconfirmed, resolved ? proofs : List.of());
        if (person.accountId() != null) accounts.startErasure(person.accountId());
        r.startErasure(administratorId);
        // A recovery erases again what the person already heard about.
        if (person.accountId() != null && reviewedCopies == null)
            r.setNoticeAddress(notice.addressOf(person.accountId()).orElse(null));
        registry.admit(selected, scopes.forErasure(person));
        if (needsReview || unresolved != null) r.fail(WAITING_FOR_ADMINISTRATOR);
        if (unresolved != null) ListedCopies.stopped(meters, id, unresolved);
    }

    /** The deletion that a person asks for themselves. They hear when it ended, if this instance can tell them. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Nullable
    public PersonRequest admitOwnErasure(long accountId) {
        return admitAccount(accountId, notice.addressOf(accountId).orElse(null));
    }

    /** An erasure that nobody asks for now, such as one that a recovery repeats. */
    @Transactional(propagation = Propagation.MANDATORY)
    @Nullable
    public PersonRequest admitAccountErasure(long accountId) {
        return admitAccount(accountId, null);
    }

    private @Nullable PersonDataRequest admitAccount(long accountId, @Nullable String noticeAddress) {
        PersonScope held = scopes.resolve(accountId, List.of());
        hold.acquire(held.identities());
        var accountStatus = hold.locks().lockStatus(accountId);
        var active = requests.lockActive(accountId);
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
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The linked accounts changed. Try again.");
        }

        var request = requests.create();
        request.setScopeJson(mapper.writeValueAsString(person));
        var selected = registry.select(scopes.forErasure(person));
        request.setSelectionsJson(mapper.writeValueAsString(selected));
        request.setCountsJson(mapper.writeValueAsString(registry.counts(selected)));
        request.setListedCopiesJson(ListedCopies.record(mapper, registry, selected));
        request.startErasure(null);
        request.setNoticeAddress(noticeAddress);
        requests.saveAndFlush(request);
        hold.suppress(person, request.getId(), false, false, List.of());
        registry.admit(selected, scopes.forErasure(person));
        // Hephaestus deletes its own replies during the erasure; only the other copies stop a self-deletion here.
        boolean waits;
        try {
            waits = !ListedCopies.listed(registry, selected).deliveries().isEmpty();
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

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void eraseReferences(long accountId) {
        registry.owner(Owner.DELIVERY).eraseActions(accountId);
        for (var owner : ErasureOrder.REFERENCES) registry.owner(owner).eraseReferences(accountId);
    }

    /** Resumes accepted deletion off the request thread. Older deletions may still need their first frozen request. */
    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void eraseForAccount(long accountId) {
        if (shipping.accountErasurePending(accountId)) throw new JournalPendingException();
        var tx = new TransactionTemplate(transactions);
        var request = tx.execute(status -> {
            var admitted = admitAccount(accountId, null);
            // A direct purge can admit an active account without going through the HTTP deletion admission.
            if (admitted != null) accounts.startErasureOnce(accountId);
            return admitted;
        });
        if (request == null) return;
        var id = request.getId();
        boolean waited = runner.runSteps(id, null);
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
        // Check for running deletes before taking the copy fence so captures can continue.
        if (restsForReplies(id)) return;
        try {
            runner.runSteps(id, null);
        } catch (JournalPendingException pending) {
            // The committed store receipt and its privacy facts will be retried independently.
        }
    }

    /** Sets the next check of a request that waits only for the outbox to delete its replies. */
    private boolean restsForReplies(UUID id) {
        return Boolean.TRUE.equals(new TransactionTemplate(transactions).execute(status -> {
            var r = requests.lock(id).orElseThrow(() -> notFound());
            if (r.getState() != PersonDataRequest.State.ERASING
                    || r.getWaitingFor() != PersonDataRequest.WaitingFor.SLACK_REPLY_DELETION
                    || !replies.stillDeleting(selections(r).get(SlackReplyDeletion.STORE))) return false;
            runner.waitForReplies(r);
            return true;
        }));
    }

    /**
     * The recovery role replays as an isolated process with the shipment schedule disabled. No outbox runs, so an
     * erasure with Slack replies ends its stores here and waits. The server then deletes the replies.
     *
     * @param reviewedCopies the proofs of the copies that an administrator answered for in the original timeline
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void runRecovery(UUID id, Set<String> reviewedCopies) {
        runner.runSteps(id, reviewedCopies);
    }

    @Transactional
    public void expirePreviews() {
        requests.expirePreviews();
    }

    /**
     * Rebuilds the scope and the selection of a stopped erasure, so data that matched the person after the admission is
     * erased too (#5258). A Resume and erasure recovery call it, in the transaction that locked the request.
     *
     * <p>Before the second selection, it compares with the record of the last confirmation, not with what the frozen
     * rows say now: a selected copy that was posted since is new too, because an open page can lack it (#6793). When it
     * finds one, the record takes the copies that the rebuilt selection lists, so the next Resume can confirm them.
     * Without a record, as after the second selection, it compares with what the frozen rows say now, and with the lines
     * of unconfirmed answers that the reply store froze ({@link ListedCopies#added}). The request keeps the rebuilt
     * rows, so a line that is new now is a frozen one for the next Resume.
     *
     * @param confirming whether a Resume calls it, by an administrator or by recovery. The record then takes that list
     *     also when nothing is new, for a request that an earlier release admitted without a record
     * @return the copies outside Hephaestus that the rebuild found and that do not count as shown. No confirmation
     *     covers them, so the erasure must wait for an administrator. The request keeps the rebuilt selection, which
     *     lists them.
     *     A reply that the rebuilt selection freezes for deletion is not among them: Hephaestus deletes it.
     */
    private Resume rebuildStopped(PersonDataRequest r, boolean confirming) {
        var frozen = selections(r);
        // The frozen rows can name a comment that was still being sent. Only the rebuilt ones tell whether it waits.
        var shown = Snapshot.deliveries(ListedCopies.shown(registry, frozen));
        // A request that selected again, or that an earlier release admitted, has no record.
        var recorded = ListedCopies.recorded(mapper, r);
        var rebuilt = PersonDataSelectionRebuild.rebuild(scopes, registry, mapper, r, scope(r), frozen);
        var listing = ListedCopies.listed(registry, rebuilt);
        var listed = listing.deliveries();
        var found = recorded == null
                ? ListedCopies.added(shown, frozen, listed, rebuilt)
                : listed.stream()
                        .filter(delivery -> !recorded.contains(delivery))
                        .toList();
        if (!listed.isEmpty()) {
            var before = listing.proofs(mapper, frozen);
            var after = listing.proofs(mapper, rebuilt);
            var added = found;
            found = listed.stream()
                    .filter(copy -> added.contains(copy) || !Objects.equals(before.get(copy), after.get(copy)))
                    .toList();
        }
        if (r.getSelectedAgainAt() == null && (confirming || !found.isEmpty()))
            r.setListedCopiesJson(mapper.writeValueAsString(listed));
        return new Resume(listing, found);
    }

    private record Resume(ListedCopies.Listing listing, List<ExternalDelivery> found) {}

    private static void requireExternalRemoval(List<ExternalDelivery> listed, boolean resolved) {
        if (!resolved && !listed.isEmpty())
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

    public PersonScope scope(PersonRequest r) {
        return runner.scope(r);
    }

    public Map<String, PersonDataSelection> selections(PersonRequest r) {
        return runner.selections(r);
    }

    private PersonDataRequest require(UUID id) {
        return requests.findById(id).orElseThrow(() -> notFound());
    }

    private void requirePreview(PersonDataRequest r) {
        if (r.getState() != PersonDataRequest.State.PREVIEW || r.getExpiresAt().isBefore(Instant.now()))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This preview is no longer available.");
    }

    static ResponseStatusException notFound() {
        return new ResponseStatusException(
                HttpStatus.NOT_FOUND,
                "We could not find that request. It may have been deleted. Reload the page to see"
                        + " what is current.");
    }

    public List<UUID> interruptedFor(List<PersonIdentity> identities) {
        return requests.findInterruptedForPerson(null, mapper.writeValueAsString(identities));
    }

    /** Rebuilds the selection under the request lock before recovery can resume a stopped erasure. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void resumeInRecovery(UUID id, Set<String> resumable) {
        var request = requests.lock(id).orElseThrow();
        String stop = request.getFailureCode();
        if (request.getState() != PersonDataRequest.State.FAILED || stop == null || !resumable.contains(stop)) return;
        boolean found;
        try {
            found = !rebuildStopped(request, false).found().isEmpty();
        } catch (PersonDataCopyUnresolved unresolved) {
            found = true;
        }
        if (!found) request.startErasure(request.getAdministratorAccountId());
        else request.setFailureCode(WAITING_FOR_ADMINISTRATOR);
        requests.saveAndFlush(request);
    }
}
