package de.tum.cit.aet.hephaestus.platform.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Owner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasureNotice;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExternalDelivery;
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

    /**
     * @param copies what the preview found. Later, the copies that wait for an administrator's answer, and the replies
     *     that Hephaestus still deletes
     * @param late the copies that appeared after the confirmation. The erasure asks about them at its end
     */
    public record Snapshot(PersonRequest request, List<ListedCopy> copies, Set<ExternalDelivery> late) {
        /** The copies that need the administrator's answer. */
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
        // Only how much there is, and where it is outside Hephaestus. The confirmation selects the rows.
        request.setCountsJson(mapper.writeValueAsString(registry.counts(selected)));
        request.setListedCopiesJson(ListedCopies.shown(mapper, registry, selected));
        requests.saveAndFlush(request);
        return previewed(request);
    }

    @Transactional(readOnly = true)
    public Snapshot get(UUID id) {
        PersonDataRequest r = require(id);
        if (r.getState() == PersonDataRequest.State.PREVIEW) return previewed(r);
        if (r.getSelectionsJson() == null) return new Snapshot(r, List.of(), Set.of());
        var unanswered = ListedCopies.unanswered(mapper, r);
        var copies = new ArrayList<ListedCopy>();
        for (var place : unanswered)
            copies.add(new ListedCopy(
                    place.workspaceId(),
                    place.locator(),
                    SlackReplyDeletion.namesMessage(place.locator())
                            ? CopyHandler.DELETE_FAILED
                            : CopyHandler.ADMINISTRATOR));
        var replies = selections(r).get(SlackReplyDeletion.STORE);
        if (replies != null)
            for (var reply : SlackReplyRows.messages(replies))
                if (!unanswered.contains(reply))
                    copies.add(new ListedCopy(reply.workspaceId(), reply.locator(), CopyHandler.HEPHAESTUS));
        // The steps start only after an answer for every place that was listed before, so each other one is later. The
        // confirmation already showed a reply that Hephaestus then could not delete.
        var late = r.getSelectedAgainAt() == null
                ? Set.<ExternalDelivery>of()
                : unanswered.stream()
                        .filter(place -> !SlackReplyDeletion.namesMessage(place.locator()))
                        .collect(Collectors.toUnmodifiableSet());
        return new Snapshot(r, copies, late);
    }

    private Snapshot previewed(PersonDataRequest r) {
        return new Snapshot(
                r,
                ListedCopies.shown(mapper, r).stream()
                        .map(copy -> new ListedCopy(copy.workspaceId(), copy.locator(), copy.handler()))
                        .toList(),
                Set.of());
    }

    /**
     * Only an active organization admin can approve a preview or resume a failed erasure. Later steps keep that approval
     * even if the administrator loses the role or the account. The administrator resolves the listed external copies:
     * all removed, or at least one not confirmed gone. The journal records which, so that recovery replays what really
     * happened. A resolution is one of the two, never both.
     */
    @Transactional
    public void requestErasure(
            UUID id, long administratorId, boolean externalCopiesRemoved, boolean externalCopiesUnconfirmed) {
        startErasure(id, administratorId, externalCopiesRemoved, externalCopiesUnconfirmed, null);
    }

    /** Replay can use only the decisions that name the same copies. The journal keeps their original outcomes. */
    @Transactional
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
        boolean resumes = r.getState() == PersonDataRequest.State.FAILED;
        // An answer covers the places that the page shows, and no others.
        var shown = resumes ? ListedCopies.unanswered(mapper, r) : previewed(r).externalDeliveries();
        if (!resolved && reviewedCopies == null && !shown.isEmpty())
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Use the un-deliver runbook to remove the listed copies. Then say whether you removed them all"
                            + " or could not confirm that every copy is gone.");
        if (externalCopiesUnconfirmed && !shown.isEmpty()) r.setCopiesUnconfirmed(true);
        if (!resumes) {
            confirm(r, administratorId, person, externalCopiesRemoved, externalCopiesUnconfirmed, reviewedCopies);
            return;
        }
        var frozen = selections(r);
        var rebuilt = PersonDataSelectionRebuild.rebuild(scopes, registry, mapper, r, person, frozen);
        var appeared = ListedCopies.appeared(registry, frozen, rebuilt);
        var proofs = ListedCopies.proofs(mapper, registry, rebuilt, shown);
        var open = reviewedCopies == null
                ? appeared
                : ListedCopies.notReviewed(ListedCopies.join(shown, appeared), proofs, reviewedCopies);
        r.setListedCopiesJson(ListedCopies.record(mapper, open));
        if (reviewedCopies != null && !open.isEmpty()) {
            r.setFailureCode(WAITING_FOR_ADMINISTRATOR);
            requests.saveAndFlush(r);
            return;
        }
        if (resolved)
            ScopedValue.where(ErasureJournal.ERASURE_REQUEST, id)
                    .run(() -> ErasureJournal.recordErasure(
                            journal,
                            UUID.randomUUID(),
                            person,
                            externalCopiesRemoved,
                            externalCopiesUnconfirmed,
                            answered(proofs, appeared)));
        r.startErasure(administratorId);
        registry.admit(rebuilt, scopes.forErasure(person));
        shipping.pendingErasureReply(id);
    }

    /**
     * Admits the erasure of a preview and selects the rows that it erases. What changed since the preview does not
     * matter: the same people are erased. A place outside Hephaestus that the page did not show waits for the end.
     */
    private void confirm(
            PersonDataRequest r,
            long administratorId,
            PersonScope previewed,
            boolean externalCopiesRemoved,
            boolean externalCopiesUnconfirmed,
            @Nullable Set<String> reviewedCopies) {
        var id = r.getId();
        var person = scopes.resolve(previewed.accountId(), previewed.identities());
        if (!Objects.equals(person.accountId(), previewed.accountId())
                || !person.identities().equals(previewed.identities()))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "The linked accounts changed. Create a new preview.");
        if (person.accountId() != null && requests.hasOtherErasure(id, person.accountId()))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "An erasure request already owns this account. Resume that request.");
        var selected = registry.select(scopes.forErasure(person));
        var proofs = ListedCopies.proofs(mapper, registry, selected, List.of());
        var open = reviewedCopies == null
                ? ListedCopies.notShown(mapper, registry, ListedCopies.shown(mapper, r), selected)
                : ListedCopies.notReviewed(List.copyOf(proofs.keySet()), proofs, reviewedCopies);
        r.setScopeJson(mapper.writeValueAsString(person));
        r.setSelectionsJson(mapper.writeValueAsString(selected));
        r.setCountsJson(mapper.writeValueAsString(registry.counts(selected)));
        r.setListedCopiesJson(ListedCopies.record(mapper, open));
        hold.suppress(
                person,
                id,
                externalCopiesRemoved,
                externalCopiesUnconfirmed,
                externalCopiesRemoved || externalCopiesUnconfirmed ? answered(proofs, open) : List.of());
        if (person.accountId() != null) accounts.startErasure(person.accountId());
        r.startErasure(administratorId);
        // A recovery erases again what the person already heard about.
        if (person.accountId() != null && reviewedCopies == null)
            r.setNoticeAddress(notice.addressOf(person.accountId()).orElse(null));
        registry.admit(selected, scopes.forErasure(person));
        if (reviewedCopies != null && !open.isEmpty()) r.fail(WAITING_FOR_ADMINISTRATOR);
    }

    /** The proofs of the places that the administrator answered for, without those that they have not seen. */
    private static List<String> answered(Map<ExternalDelivery, String> proofs, List<ExternalDelivery> notSeen) {
        return proofs.entrySet().stream()
                .filter(proof -> !notSeen.contains(proof.getKey()))
                .map(Map.Entry::getValue)
                .distinct()
                .toList();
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
        // Hephaestus deletes its own replies during the erasure; only the other copies stop a self-deletion here.
        var open = ListedCopies.notShown(mapper, registry, List.of(), selected);
        request.setListedCopiesJson(ListedCopies.record(mapper, open));
        request.startErasure(null);
        request.setNoticeAddress(noticeAddress);
        requests.saveAndFlush(request);
        hold.suppress(person, request.getId(), false, false, List.of());
        registry.admit(selected, scopes.forErasure(person));
        if (!open.isEmpty()) {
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
        var frozen = selections(request);
        var rebuilt = PersonDataSelectionRebuild.rebuild(scopes, registry, mapper, request, scope(request), frozen);
        var open = ListedCopies.join(
                ListedCopies.unanswered(mapper, request), ListedCopies.appeared(registry, frozen, rebuilt));
        request.setListedCopiesJson(ListedCopies.record(mapper, open));
        if (open.isEmpty()) request.startErasure(request.getAdministratorAccountId());
        else request.setFailureCode(WAITING_FOR_ADMINISTRATOR);
        requests.saveAndFlush(request);
    }
}
