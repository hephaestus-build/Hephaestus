package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.conversation.spi.PersonalConversationChange;
import de.tum.cit.aet.hephaestus.conversation.spi.PersonalConversationScopeChange;
import de.tum.cit.aet.hephaestus.core.privacy.spi.ConversationEntriesDeleted;
import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEvent.Disposition;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEvent.Reason;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorRequest.DeliveryFence;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorSourceRepository.OpenedRequest;
import de.tum.cit.aet.hephaestus.mentor.spi.Admission;
import de.tum.cit.aet.hephaestus.mentor.spi.AppQuestions;
import de.tum.cit.aet.hephaestus.mentor.spi.Audience;
import de.tum.cit.aet.hephaestus.mentor.spi.AuthorityScope;
import de.tum.cit.aet.hephaestus.mentor.spi.Binding;
import de.tum.cit.aet.hephaestus.mentor.spi.IngressEnvelope;
import de.tum.cit.aet.hephaestus.mentor.spi.IngressKind;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorIngress;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalModelAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalReadiness;
import de.tum.cit.aet.hephaestus.mentor.spi.Producer;
import de.tum.cit.aet.hephaestus.mentor.spi.ProviderEventKey;
import de.tum.cit.aet.hephaestus.mentor.spi.RequestRef;
import de.tum.cit.aet.hephaestus.mentor.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Admits verified provider events in the transport's receive transaction, and the app's questions in a transaction of
 * their own: database only, and the only writer of the mentor's sources, events and requests. A message's owner is the
 * account of its verified author, pinned on its source; an edit or a delete binds that stored owner.
 *
 * <p>An app question is dark until B10b wires the app routes: nothing answers an app request before the personal
 * message commit (B1). Its order: the person-data write fence, then personal-model readiness, which locks the account
 * before any mentor row, then the authority guards of the capture, then the account's owner row, which serializes the
 * person's asks and deletes, then the new rows. So a refused or busy ask writes nothing. A retry is found twice: before
 * readiness, so that another question with its id is refused and settled work is answered from its receipt whatever
 * the model can do now, and again under the owner row, which a concurrent first ask holds.
 *
 * <p>Inserts use {@code ON CONFLICT DO NOTHING}: a concurrent duplicate waits for the first admission and then changes
 * nothing, where a JPA insert would abort the caller's transaction. Lock order: the account's owner row, the source, its
 * request, for a new question the person's notice on the binding, then the authority guards of
 * {@link MentorAuthorization}, as the wire proof takes them. The owner row and the notice wait, bounded by the receive
 * transaction's {@code lock_timeout}; the source and the request are taken {@code NOWAIT}. A held lock fails the whole
 * receive transaction, and the provider's retry admits the event again.
 *
 * <p>A Stop or a delete fences the request's delivery even when the request has settled, so an answer that won the
 * terminal transition is still not sent after it. An edit of a settled request changes nothing (ADR 0158 decision 4).
 */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class MentorIntake implements MentorIngress, AppQuestions {
    static final Duration ANSWER_DEADLINE = Duration.ofHours(1);
    private static final double BUDGET_SECONDS = MentorAttempt.INTERACTIVE_BUDGET.toSeconds();
    /** An app question has no provider revision: it is never edited. */
    static final String APP_REVISION = "1";

    private final MentorSourceRepository rows;
    private final PersonDataWriteFence fence;
    private final OwnerScope owners;
    private final MentorAuthorization authorization;
    private final MentorAppQuestionRepository questions;
    private final MentorPlaceRepository places;
    private final MentorAccountAppPlaces accountPlaces;
    private final PersonalModelAdmission personalModel;
    private final MentorEffects effects;
    private final ApplicationEventPublisher events;
    private final PrivacyJournal journal;

    /**
     * Every route stays legacy, so intake stays dark. No route cuts over before the transport fence and the live ports
     * are wired (R5), and never before the release that registers the mentor stores in the person-data inventory: a
     * mentor row written earlier would be one that erasure does not reach.
     */
    @Override
    public Producer route(Binding binding, Audience audience) {
        return Producer.LEGACY;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Admission admit(IngressEnvelope envelope) {
        return admit(envelope, route(envelope.binding(), envelope.audience()));
    }

    /**
     * {@code producer} is pinned on a new source, and only a message's first event asks for it: a new message, or a
     * delete that arrives before it. A mutation of a source the mentor pinned is admitted whatever the route answers
     * now, so a rollback keeps fencing the requests it opened.
     */
    Admission admit(IngressEnvelope envelope, Producer producer) {
        if (envelope.eventKey().bindingId() != envelope.binding().connectionId()) {
            throw new IllegalArgumentException("The event key names another binding than the envelope.");
        }
        // Only a seal writes a sealed review's event (MentorReviewSealedIntake). A provider envelope never carries one.
        if (envelope.kind() == IngressKind.REVIEW_SEALED) {
            throw new IllegalArgumentException("A provider event cannot be a sealed review.");
        }
        UUID eventId = eventId(envelope.eventKey());
        Long author = envelope.actor().linkedAccountId();
        // An unlinked actor, a bot and the app itself have no account: the provider event row keeps the disposition.
        if (author == null) return new Admission.Admitted(eventId, null);
        long binding = envelope.binding().connectionId();
        String container = envelope.audience().containerId();
        String message = envelope.message().nativeMessageId();
        Long stored = rows.owner(binding, container, message);
        // A new question starts a source, and so does a delete that arrives first: its tombstone keeps a late copy of
        // the create from opening the question. An edit or a Stop of a message the mentor does not hold writes nothing.
        boolean deleted = envelope.kind() == IngressKind.MESSAGE_DELETED;
        boolean starts = producer == Producer.MENTOR && (envelope.kind() == IngressKind.MESSAGE || deleted);
        if (stored == null && !starts) return new Admission.Admitted(eventId, null);
        long owner = stored == null ? author : stored;
        if (!fence.holdForAccountWrite(owner)) return new Admission.Admitted(eventId, null);
        owners.ofJob(owner);
        var _ = rows.insertOwner(owner);
        var _ = rows.lockOwner(owner);
        if (stored == null) {
            var _ = rows.insertSource(new MentorSourceRepository.NewSource(
                    UUID.randomUUID(),
                    owner,
                    binding,
                    envelope.binding().workspaceId(),
                    container,
                    message,
                    producer.name(),
                    envelope.message().revision(),
                    (deleted ? MentorSource.State.DELETED : MentorSource.State.LIVE).name()));
        }
        var locked = rows.lockSource(owner, binding, container, message);
        if (locked.isEmpty() || Producer.valueOf(locked.get().getProducer()) == Producer.LEGACY) {
            return new Admission.Admitted(eventId, null);
        }
        Source source = Source.of(locked.get());
        @Nullable
        Request request = rows.lockRequest(source.id(), owner).map(Request::of).orElse(null);
        @Nullable UUID requestId = request == null ? null : request.id();
        // An edit or a delete names the message's author; a Stop names the person who stopped, who must be its owner.
        Change change = owner == author
                ? decide(envelope, source, request, owner)
                : Change.recorded(
                        envelope.kind() == IngressKind.CONTROL_STOP ? Reason.NOT_OWNER : Reason.AUTHOR_MISMATCH,
                        requestId);
        int inserted = rows.insertEvent(new MentorSourceRepository.NewEvent(
                eventId,
                owner,
                binding,
                envelope.eventKey().nativeEventId(),
                envelope.kind().name(),
                source.id(),
                // The event dedupes the delivery before its request exists; it is linked once the request is open.
                change.disposition() == Disposition.OPENED ? null : change.requestId(),
                change.disposition().name(),
                change.reason() == null ? null : change.reason().name(),
                envelope.sourceRef(),
                envelope.occurredAt(),
                envelope.receivedAt()));
        if (inserted == 0) return new Admission.Duplicate(eventId);
        return new Admission.Admitted(eventId, apply(envelope, eventId, source, request, change, owner));
    }

    /** Runs after the source and its request are locked; it captures authority only then, in the wire proof's order. */
    private Change decide(IngressEnvelope envelope, Source source, @Nullable Request request, long account) {
        if (source.state() == MentorSource.State.DELETED) {
            return Change.recorded(Reason.SOURCE_DELETED, request == null ? null : request.id());
        }
        boolean settled = request != null && request.state().settled();
        return switch (envelope.kind()) {
            case MESSAGE -> {
                if (request != null) yield Change.recorded(Reason.ALREADY_OPENED, request.id());
                boolean noticed = effects.holdNotice(account, envelope.binding());
                yield stamp(envelope, account)
                        .map(stamp -> new Change(Disposition.OPENED, null, UUID.randomUUID(), stamp, noticed))
                        .orElseGet(() -> Change.recorded(Reason.UNAUTHORIZED, null));
            }
            case MESSAGE_EDITED -> {
                if (!newer(envelope.message().revision(), source.revision())) {
                    yield Change.recorded(Reason.STALE_REVISION, request == null ? null : request.id());
                }
                if (request == null) yield Change.recorded(Reason.NO_REQUEST, null);
                if (settled) yield Change.recorded(Reason.REQUEST_SETTLED, request.id());
                yield stamp(envelope, account).isPresent()
                        ? new Change(Disposition.REVISED, null, request.id(), null, true)
                        : Change.recorded(Reason.UNAUTHORIZED, request.id());
            }
            case MESSAGE_DELETED, CONTROL_STOP -> {
                if (request == null) yield Change.recorded(Reason.NO_REQUEST, null);
                yield new Change(Disposition.FENCED, null, request.id(), null, true);
            }
            case REVIEW_SEALED -> throw new IllegalStateException("admit refuses a sealed review before any write");
        };
    }

    /**
     * A delete always leaves the tombstone; a newer edit raises the stored revision even when the request is settled. An
     * unauthorized edit of a live request keeps the admitted revision and fences the delivery of the old text.
     */
    private @Nullable RequestRef apply(
            IngressEnvelope envelope,
            UUID eventId,
            Source source,
            @Nullable Request request,
            Change change,
            long account) {
        if (change.reason() == Reason.AUTHOR_MISMATCH
                || change.reason() == Reason.NOT_OWNER
                || source.state() == MentorSource.State.DELETED) return null;
        if (envelope.kind() == IngressKind.MESSAGE_DELETED) {
            var _ = rows.markDeleted(source.id(), account);
        } else if (envelope.kind() == IngressKind.MESSAGE_EDITED
                && newer(envelope.message().revision(), source.revision())) {
            var _ = rows.raiseRevision(source.id(), account, envelope.message().revision());
            if (change.reason() == Reason.UNAUTHORIZED
                    && request != null
                    && !request.state().settled()) {
                var _ = rows.fenceDelivery(request.id(), account, DeliveryFence.SOURCE_EDITED.name());
            }
        }
        UUID id = change.requestId();
        if (id == null) return null;
        return switch (change.disposition()) {
            case OPENED -> {
                var opened = opened(id, account, source.id(), envelope, Objects.requireNonNull(change.stamp()));
                var _ = rows.openRequest(opened);
                var _ = rows.linkRequest(eventId, account, id);
                queueAttempt(account, id);
                effects.opened(
                        opened,
                        envelope.binding(),
                        envelope.actor().nativeActorId(),
                        envelope.message().nativeMessageId(),
                        change.noticed());
                yield new RequestRef(id, 1);
            }
            case REVISED -> {
                var _ = rows.revise(id, account, envelope.message().revision(), envelope.sourceRef());
                // The older version's attempt is fenced at its next check; this one answers the edit.
                queueAttempt(account, id);
                // The request is locked, so its next version is the locked one plus one.
                yield new RequestRef(id, Objects.requireNonNull(request).version() + 1);
            }
            case FENCED -> {
                DeliveryFence fence = envelope.kind() == IngressKind.CONTROL_STOP
                        ? DeliveryFence.STOPPED
                        : DeliveryFence.SOURCE_DELETED;
                var _ = rows.stop(id, account, fence.name());
                yield new RequestRef(id, Objects.requireNonNull(request).version());
            }
            case RECORDED -> null;
            case PENDING ->
                throw new IllegalStateException("Only a sealed review's event waits, and intake writes none");
        };
    }

    /** The request row was written or locked in this transaction, so the insert must find it. */
    private void queueAttempt(long account, UUID request) {
        int queued = rows.queueAttempt(UUID.randomUUID(), account, request, BUDGET_SECONDS);
        if (queued != 1) {
            throw new IllegalStateException("Mentor request " + request + " queued " + queued + " attempts");
        }
    }

    /**
     * Another transport or a stamp for another account opens no request. A busy guard is no refusal: it fails the
     * receive transaction, and the provider's retry admits the event again.
     */
    private Optional<ScopeStamp> stamp(IngressEnvelope envelope, long account) {
        if (envelope.audience().transport() != Transport.SLACK) return Optional.empty();
        var capture = authorization.captureSlack(envelope.actor(), envelope.binding(), envelope.audience());
        if (capture instanceof MentorAuthorization.Capture.Busy) {
            throw new CannotAcquireLockException("A writer holds a mentor authority guard");
        }
        return capture.stamped().filter(stamp -> stamp.accountId() == account);
    }

    private static OpenedRequest opened(
            UUID id, long account, UUID source, IngressEnvelope envelope, ScopeStamp scope) {
        Audience audience = envelope.audience();
        Authority authority = switch (scope.authority()) {
            case AuthorityScope.Personal() -> new Authority("PERSONAL", null, null, null, null, null);
            case AuthorityScope.Workspace(long workspace, long generation) ->
                new Authority("WORKSPACE", workspace, generation, null, null, null);
            case AuthorityScope.Slack slack ->
                new Authority(
                        "SLACK",
                        slack.workspaceId(),
                        null,
                        slack.bindingId(),
                        slack.bindingGeneration(),
                        slack.nativeActorId());
        };
        return new OpenedRequest(
                id,
                account,
                source,
                audience.transport().name(),
                audience.connectionId(),
                audience.containerId(),
                audience.threadRoot(),
                scope.accountGeneration(),
                scope.readerEpoch(),
                scope.consentEpoch(),
                authority.kind(),
                authority.workspace(),
                authority.workspaceGeneration(),
                authority.binding(),
                authority.bindingGeneration(),
                authority.actor(),
                envelope.receivedAt(),
                envelope.receivedAt().plus(ANSWER_DEADLINE),
                envelope.message().revision(),
                envelope.sourceRef());
    }

    @Override
    @Transactional
    public Ask ask(Question question) {
        long account = question.verifiedAccountId();
        @Nullable Long mount = question.mount();
        // The person's own conversation has no threads in 1.0.
        if (mount == null && question.parentQuestionId() != null)
            return new Ask.Rejected(Rejection.NOT_A_THREAD_PARENT);
        if (!fence.holdForAccountWrite(account)) return new Ask.Rejected(Rejection.PERSON_ERASED);
        owners.ofJob(account);
        String event = question.clientEventId().toString();
        Optional<MentorAppQuestionRepository.Asked> earlier = questions.asked(account, event);
        if (earlier.isPresent()) {
            // Another question with this id is refused, and settled work answers from its receipt, whatever the model
            // can do now. Only the same question, still running, needs the personal model below.
            Ask replayed = replay(earlier.get(), question);
            if (replayed instanceof Ask.Rejected || settled(earlier.get())) return replayed;
        }
        if (mount == null) {
            PersonalReadiness readiness = personalModel.status(account);
            if (readiness != PersonalReadiness.READY) return new Ask.Refused(readiness);
        }
        @Nullable UUID parent = question.parentQuestionId();
        Optional<UUID> existing = place(account, mount);
        if (parent != null && (existing.isEmpty() || !questions.isThreadParent(account, existing.get(), parent))) {
            return new Ask.Rejected(Rejection.NOT_A_THREAD_PARENT);
        }
        // The capture comes before the first write, so a refused or busy ask stores nothing, not even the owner row.
        ScopeStamp stamp;
        switch (authorization.captureApp(account, audience(existing.orElseGet(UUID::randomUUID), parent), mount)) {
            case MentorAuthorization.Capture.Busy _ -> {
                return new Ask.Busy();
            }
            case MentorAuthorization.Capture.Refused _ -> {
                return new Ask.Unavailable();
            }
            case MentorAuthorization.Capture.Stamped(var stamped) -> {
                if (stamped.accountId() != account || !names(stamped.authority(), mount)) return new Ask.Unavailable();
                stamp = stamped;
            }
        }
        var _ = rows.insertOwner(account);
        var _ = rows.lockOwner(account);
        // A concurrent first ask with this id, or of this place, may have committed while the owner row was free.
        earlier = questions.asked(account, event);
        if (earlier.isPresent()) return replay(earlier.get(), question);
        existing = place(account, mount);
        if (parent != null && (existing.isEmpty() || !questions.isThreadParent(account, existing.get(), parent))) {
            return new Ask.Rejected(Rejection.NOT_A_THREAD_PARENT);
        }
        UUID place = existing.orElseGet(UUID::randomUUID);
        Audience audience = audience(place, parent);
        if (existing.isEmpty()) {
            var _ = questions.insertPlace(place, account, mount);
        }
        long seq = places.nextSeq(account, place);
        UUID source = UUID.randomUUID();
        UUID request = UUID.randomUUID();
        UUID message = UUID.randomUUID();
        var _ = rows.insertAppSource(source, account, mount, place.toString(), event, APP_REVISION);
        Instant now = Instant.now();
        var _ = rows.openRequest(openedFromApp(request, account, source, audience, stamp, now, event));
        var _ = questions.insertQuestion(new MentorAppQuestionRepository.NewQuestion(
                message, account, place, event, request, parent, seq, question.text(), question.pageContext()));
        queueAttempt(account, request);
        if (mount == null) {
            events.publishEvent(
                    new PersonalConversationChange(account, request, PersonalConversationChange.Kind.ASKED));
        }
        return new Ask.Asked(request, message, place, false);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean stopPersonal(long verifiedAccountId, UUID requestId) {
        long account = verifiedAccountId;
        var _ = rows.boundPersonalStopLocks();
        if (!fence.holdForAccountWrite(account)) return false;
        owners.ofJob(account);
        if (rows.lockOwner(account).isEmpty()) return false;
        // The owner serializes Stop with deletes and commits; the source comes before the request.
        var request = rows.lockPersonalAppSource(account, requestId)
                .flatMap(source -> rows.lockRequest(source, account))
                .map(Request::of);
        if (request.isEmpty()) return false;
        if (!request.get().state().settled()) {
            var _ = rows.stop(requestId, account, DeliveryFence.STOPPED.name());
            events.publishEvent(
                    new PersonalConversationChange(account, requestId, PersonalConversationChange.Kind.TURN));
        }
        return true;
    }

    @Override
    @Transactional
    public boolean delete(long verifiedAccountId, @Nullable Long mount, UUID questionId) {
        long account = verifiedAccountId;
        if (!fence.holdForAccountWrite(account)) return false;
        owners.ofJob(account);
        if (rows.lockOwner(account).isEmpty()) return false;
        var found = questions.find(account, questionId).orElse(null);
        if (found == null
                || !found.kind().equals(MentorMessage.Kind.QUESTION.name())
                || !found.placeKind().equals(MentorPlace.Kind.APP.name())) return false;
        // A purge keeps the place under its original workspace id. Its owner can still delete from the account.
        if (mount == null
                ? !accountPlaces.includes(found.placeWorkspace())
                : !Objects.equals(found.placeWorkspace(), mount)) return false;
        List<MentorAppQuestionRepository.Withdrawn> withdrawn = questions.withdrawn(account, questionId);
        for (var question : withdrawn) {
            // The tombstone keeps a retry of the same client event id from asking again.
            var _ = rows.markDeleted(question.sourceId(), account);
            var _ = rows.stop(question.requestId(), account, DeliveryFence.SOURCE_DELETED.name());
        }
        List<UUID> requests = withdrawn.stream()
                .map(MentorAppQuestionRepository.Withdrawn::requestId)
                .toList();
        List<UUID> messages = questions.messageIds(account, requests);
        var _ = questions.deleteMessages(account, requests);
        record(ConversationEntriesDeleted.mentor(
                mount,
                messages,
                List.of(),
                withdrawn.stream()
                        .map(MentorAppQuestionRepository.Withdrawn::sourceId)
                        .toList(),
                requests));
        if (mount == null) raisePersonalScope(account);
        return true;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean deleteConversation(long verifiedAccountId, @Nullable Long mount) {
        long account = verifiedAccountId;
        if (!fence.holdForAccountWrite(account)) return false;
        owners.ofJob(account);
        // The owner row serializes the person's asks and deletes, so no question enters the place while it goes.
        if (rows.lockOwner(account).isEmpty()) return false;
        List<UUID> visible = mount == null
                ? List.of(accountPlaces.visible(account))
                : places.findInWorkspace(account, mount).stream().toList();
        boolean deleted = false;
        for (UUID place : visible) {
            deleted |= deletePlace(account, mount, place);
        }
        if (deleted && mount == null) raisePersonalScope(account);
        return deleted;
    }

    /** Under the owner lock: every open view of the person's own conversation reads it again at the new generation. */
    private void raisePersonalScope(long account) {
        var _ = rows.raisePersonalScopeEpoch(account);
        events.publishEvent(new PersonalConversationScopeChange(account));
    }

    private boolean deletePlace(long account, @Nullable Long mount, UUID place) {
        List<MentorAppQuestionRepository.Withdrawn> withdrawn = questions.withdrawnInPlace(account, place);
        for (var question : withdrawn) {
            var _ = rows.markDeleted(question.sourceId(), account);
            var _ = rows.stop(question.requestId(), account, DeliveryFence.SOURCE_DELETED.name());
        }
        List<UUID> messages = questions.messageIdsInPlace(account, place);
        boolean deleted = places.deleteOwn(account, place) > 0;
        record(ConversationEntriesDeleted.mentor(
                mount,
                messages,
                List.of(place),
                withdrawn.stream()
                        .map(MentorAppQuestionRepository.Withdrawn::sourceId)
                        .toList(),
                withdrawn.stream()
                        .map(MentorAppQuestionRepository.Withdrawn::requestId)
                        .toList()));
        return deleted;
    }

    /** Restores the source tombstones and request fences for the listed rows under recovery's owner binding. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void replayConversationDeletion(long account, List<UUID> sourceIds, List<UUID> requestIds) {
        for (UUID sourceId : sourceIds) {
            var _ = rows.markDeleted(sourceId, account);
        }
        if (requestIds.isEmpty()) return;
        // A replay runs again after a second restore; a request that it already stopped keeps its generation.
        for (UUID requestId : rows.notFenced(account, requestIds, DeliveryFence.SOURCE_DELETED.name())) {
            var _ = rows.stop(requestId, account, DeliveryFence.SOURCE_DELETED.name());
        }
    }

    /** Records the person's delete for erasure recovery, in the transaction that deletes, so a restore deletes it again. */
    private void record(ConversationEntriesDeleted deletion) {
        deletion.facts(ConversationEntriesDeleted.Reason.PERSON_DELETE)
                .forEach(refs -> journal.record(PrivacyJournalKind.CONVERSATION_ENTRIES_DELETED, refs));
    }

    private Optional<UUID> place(long account, @Nullable Long mount) {
        return mount == null ? places.findPersonal(account) : places.findInWorkspace(account, mount);
    }

    /** The app audience names the person's place, and a thread question its top-level question. */
    private static Audience audience(UUID place, @Nullable UUID parent) {
        return new Audience(Transport.APP, null, place.toString(), parent == null ? null : parent.toString());
    }

    /** Whether the stamp's scope is the mount's: the person's own scope, or the mount's workspace. */
    private static boolean names(AuthorityScope scope, @Nullable Long mount) {
        return switch (scope) {
            case AuthorityScope.Personal() -> mount == null;
            case AuthorityScope.Workspace(long workspace, long _) -> mount != null && workspace == mount;
            case AuthorityScope.Slack _ -> false;
        };
    }

    /** An earlier ask with this id: its question, unless it was another question or was deleted. */
    private static Ask replay(MentorAppQuestionRepository.Asked earlier, Question question) {
        @Nullable UUID request = earlier.requestId();
        @Nullable UUID asked = earlier.questionId();
        @Nullable UUID place = earlier.placeId();
        if (request == null
                || asked == null
                || place == null
                || earlier.sourceState().equals(MentorSource.State.DELETED.name())
                || !Objects.equals(earlier.placeWorkspace(), question.mount())
                || !question.text().equals(earlier.text())
                || !Objects.equals(earlier.parentId(), question.parentQuestionId())) {
            return new Ask.Rejected(Rejection.REQUEST_ID_REUSED);
        }
        return new Ask.Asked(request, asked, place, true);
    }

    /** Work that needs no model now: a settled request, a deleted question, or an id with no request. */
    private static boolean settled(MentorAppQuestionRepository.Asked earlier) {
        @Nullable String state = earlier.requestState();
        return state == null
                || earlier.sourceState().equals(MentorSource.State.DELETED.name())
                || MentorRequest.State.valueOf(state).settled();
    }

    private static OpenedRequest openedFromApp(
            UUID id, long account, UUID source, Audience audience, ScopeStamp stamp, Instant now, String event) {
        @Nullable Long workspace = null;
        @Nullable Long generation = null;
        String authority;
        switch (stamp.authority()) {
            case AuthorityScope.Personal() -> authority = "PERSONAL";
            case AuthorityScope.Workspace(long scoped, long scopedGeneration) -> {
                authority = "WORKSPACE";
                workspace = scoped;
                generation = scopedGeneration;
            }
            case AuthorityScope.Slack _ -> throw new IllegalStateException("An app capture stamps no Slack scope");
        }
        return new OpenedRequest(
                id,
                account,
                source,
                audience.transport().name(),
                null,
                audience.containerId(),
                audience.threadRoot(),
                stamp.accountGeneration(),
                stamp.readerEpoch(),
                stamp.consentEpoch(),
                authority,
                workspace,
                generation,
                null,
                null,
                null,
                now,
                now.plus(ANSWER_DEADLINE),
                APP_REVISION,
                event);
    }

    /** A provider revision is applied only when it is newer than the stored one. Slack revisions are decimal stamps. */
    private static boolean newer(String revision, String stored) {
        return new BigDecimal(revision).compareTo(new BigDecimal(stored)) > 0;
    }

    static UUID eventId(ProviderEventKey key) {
        return UUID.nameUUIDFromBytes(
                ("mentor-event:" + key.bindingId() + ":" + key.nativeEventId()).getBytes(StandardCharsets.UTF_8));
    }

    /** The scope columns of one {@code AuthorityScope}; the columns of another kind are NULL. */
    private record Authority(
            String kind,
            @Nullable Long workspace,
            @Nullable Long workspaceGeneration,
            @Nullable Long binding,
            @Nullable Long bindingGeneration,
            @Nullable String actor) {}

    private record Source(UUID id, MentorSource.State state, String revision) {
        static Source of(MentorSourceRepository.LockedSource row) {
            return new Source(row.getId(), MentorSource.State.valueOf(row.getState()), row.getRevision());
        }
    }

    private record Request(UUID id, MentorRequest.State state, int version) {
        static Request of(MentorSourceRepository.LockedRequest row) {
            return new Request(row.getId(), MentorRequest.State.valueOf(row.getState()), row.getVersion());
        }
    }

    private record Change(
            Disposition disposition,
            @Nullable Reason reason,
            @Nullable UUID requestId,
            @Nullable ScopeStamp stamp,
            boolean noticed) {
        static Change recorded(Reason reason, @Nullable UUID request) {
            return new Change(Disposition.RECORDED, reason, request, null, true);
        }
    }
}
