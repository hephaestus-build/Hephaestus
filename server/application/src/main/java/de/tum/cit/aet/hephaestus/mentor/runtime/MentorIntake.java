package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEvent.Disposition;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEvent.Reason;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorRequest.DeliveryFence;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorSourceRepository.OpenedRequest;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorSourceRepository.TeamQuestion;
import de.tum.cit.aet.hephaestus.mentor.spi.Admission;
import de.tum.cit.aet.hephaestus.mentor.spi.Audience;
import de.tum.cit.aet.hephaestus.mentor.spi.AuthorityScope;
import de.tum.cit.aet.hephaestus.mentor.spi.Binding;
import de.tum.cit.aet.hephaestus.mentor.spi.IngressEnvelope;
import de.tum.cit.aet.hephaestus.mentor.spi.IngressKind;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorIngress;
import de.tum.cit.aet.hephaestus.mentor.spi.Producer;
import de.tum.cit.aet.hephaestus.mentor.spi.ProviderEventKey;
import de.tum.cit.aet.hephaestus.mentor.spi.RequestRef;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Admits verified provider events in the transport's receive transaction: database only, and the only writer of the
 * mentor's sources, events and requests. A message's owner is the account of its verified author, pinned on its
 * source; an edit or a delete binds that stored owner.
 *
 * <p>Inserts use {@code ON CONFLICT DO NOTHING}: a concurrent duplicate waits for the first admission and then changes
 * nothing, where a JPA insert would abort the caller's transaction. Lock order: the account's owner row, the source, its
 * request, for a new question the person's notice on the binding, then the authority guards of
 * {@link MentorAuthorization}, as the wire proof takes them. The owner row and the notice wait, bounded by the receive
 * transaction's {@code lock_timeout}; the source and the request are taken {@code NOWAIT}. A held lock fails the whole
 * receive transaction, and the provider's retry admits the event again.
 *
 * <p>A Stop or a delete fences the request's delivery even when the request has settled, so an answer that won the
 * terminal transition is still not sent after it. An edit of a settled request changes nothing (ADR 0158 decision 4),
 * except an edit that the transport's guard diverted: it fences the settled request's delivery too.
 *
 * <p>A member's question in a team review's discussion arrives through the app, in the transaction that stores it
 * ({@link #openTeamQuestion}). The team owns its rows, under the team's owner row. A person's question outside a
 * workspace arrives through the app too ({@link #openAppQuestion}), under the person's owner row.
 */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class MentorIntake implements MentorIngress {
    static final Duration ANSWER_DEADLINE = Duration.ofHours(1);
    private static final double BUDGET_SECONDS = MentorAttempt.INTERACTIVE_BUDGET.toSeconds();

    /** An app question has no provider revision: it is never edited. */
    static final String APP_REVISION = "1";

    /** The most questions that one member waits on in one team. The next one is refused until one of them ends. */
    public static final int TEAM_QUESTIONS_WAITING = 3;

    private final MentorSourceRepository rows;
    private final PersonDataWriteFence fence;
    private final OwnerScope owners;
    private final MentorAuthorization authorization;
    private final MentorEffects effects;
    private final MentorTeamAttempts teams;
    private final Clock clock;

    /** What {@link #openTeamQuestion} did. */
    public enum TeamOpening {
        OPENED,
        /** Nothing will answer the question. */
        REFUSED,
        /** The asker already waits for {@link #TEAM_QUESTIONS_WAITING} answers in the team. */
        TOO_MANY,
    }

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

    /**
     * Opens the request that answers a member's question in a team review's discussion (RV3b4), in the caller's
     * transaction. The team owns the request, so every current member reads its answer. The asker's stamp is on it, so
     * an ended account gets no answer, and the asker's erasure removes it. The source and the request name the asked
     * review, so the review's delete removes them.
     *
     * <p>Lock order: the asker's account row, which the caller holds shared and the stamp reads without a lock of its
     * own, then the team's owner row ({@link MentorTeamAttempts#holdOwner}). Under that row it first looks for the
     * request that the question already has, and only then counts the asker's waiting questions. A repeat beside its
     * first request therefore finds that request, also when the first one took the last place under the limit. The
     * inserts then hold the keys that they name, each {@code FOR KEY SHARE}: the account, the team and the review.
     *
     * @param thread the discussion's thread, the audience that the stamp and its recheck name
     * @param message the member's message, which the caller stores after this call
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public TeamOpening openTeamQuestion(ReviewScope.Team team, UUID review, UUID thread, UUID message, long asker) {
        var audience = new Audience(Transport.APP, null, thread.toString(), null);
        ScopeStamp stamp;
        switch (authorization.captureApp(asker, audience, null)) {
            case MentorAuthorization.Capture.Stamped(ScopeStamp stamped) -> stamp = stamped;
            case MentorAuthorization.Capture.Refused _ -> {
                return TeamOpening.REFUSED;
            }
            case MentorAuthorization.Capture.Busy _ ->
                throw new CannotAcquireLockException("A writer holds the asker's account");
        }
        if (!teams.holdOwner(team)) return TeamOpening.REFUSED;
        long workspace = team.workspaceId();
        var existing = rows.findTeamSource(workspace, team.teamId(), thread.toString(), message.toString());
        if (existing.isPresent()) return existing.get().getAsker() == asker ? TeamOpening.OPENED : TeamOpening.REFUSED;
        Instant now = clock.instant();
        if (rows.waitingTeamQuestions(workspace, team.teamId(), asker, now) >= TEAM_QUESTIONS_WAITING)
            return TeamOpening.TOO_MANY;
        var question = new TeamQuestion(
                UUID.randomUUID(),
                UUID.randomUUID(),
                asker,
                workspace,
                team.teamId(),
                review,
                thread.toString(),
                message.toString(),
                stamp.accountGeneration(),
                stamp.readerEpoch(),
                stamp.consentEpoch(),
                now,
                now.plus(ANSWER_DEADLINE),
                "team-message:" + message);
        if (rows.insertTeamSource(question) != 1
                || rows.openTeamRequest(question) != 1
                || rows.queueTeamAttempt(UUID.randomUUID(), question, BUDGET_SECONDS) != 1) {
            throw new IllegalStateException("The question " + message + " opened no request");
        }
        return TeamOpening.OPENED;
    }

    /**
     * Opens the source, the request and the attempt of a question that a person asks in the app outside a workspace, in
     * the caller's transaction ({@link MentorAppQuestions#ask}). The caller holds the person's fence and owner row, has
     * captured the stamp for {@link #appAudience} of the place, and stores the words after this call.
     *
     * @param clientEventId the client's id for the ask, the source's message, so a retry finds the question again
     * @return the request's id
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID openAppQuestion(long account, UUID place, String clientEventId, ScopeStamp stamp, Instant now) {
        UUID source = UUID.randomUUID();
        UUID request = UUID.randomUUID();
        if (rows.insertAppSource(source, account, place.toString(), clientEventId, APP_REVISION) != 1
                || rows.openRequest(appRequest(request, account, source, place, stamp, now, clientEventId)) != 1) {
            throw new IllegalStateException("The question " + clientEventId + " opened no request");
        }
        queueAttempt(account, request);
        return request;
    }

    /** The audience of a question outside a workspace: the person's own place in the app. */
    static Audience appAudience(UUID place) {
        return new Audience(Transport.APP, null, place.toString(), null);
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
                // The transport admits no diverted question; one that arrives anyway opens nothing.
                if (envelope.diverted()) yield Change.recorded(Reason.DIVERTED, null);
                boolean noticed = effects.holdNotice(
                        account, envelope.binding(), envelope.audience().containerId());
                yield stamp(envelope, account)
                        .map(stamp -> new Change(Disposition.OPENED, null, UUID.randomUUID(), stamp, noticed))
                        .orElseGet(() -> Change.recorded(Reason.UNAUTHORIZED, null));
            }
            case MESSAGE_EDITED -> {
                if (!newer(envelope.message().revision(), source.revision())) {
                    yield Change.recorded(Reason.STALE_REVISION, request == null ? null : request.id());
                }
                if (request == null) yield Change.recorded(Reason.NO_REQUEST, null);
                // The guard kept the new text from the mentor: the request keeps its question, and its answer to the
                // old text is fenced even when the request has settled. A person whose edit drew the crisis reply gets
                // no answer to the earlier text after it: the one exception to "an edit of a settled request changes
                // nothing" (ADR 0158 decision 4), as a Stop or a delete fences a settled request too.
                if (envelope.diverted()) yield Change.recorded(Reason.DIVERTED, request.id());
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
     * unauthorized edit of a live request, and a diverted edit of any request, keep the admitted revision and fence the
     * delivery of the old text.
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
            if (request != null
                    && (change.reason() == Reason.DIVERTED
                            || (change.reason() == Reason.UNAUTHORIZED
                                    && !request.state().settled()))) {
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
                // A deleted question takes the posts about it along. A Stop keeps an answer that was already posted.
                if (fence == DeliveryFence.SOURCE_DELETED) effects.retractQuestion(account, id);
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

    private static OpenedRequest appRequest(
            UUID id, long account, UUID source, UUID place, ScopeStamp stamp, Instant now, String clientEventId) {
        Audience audience = appAudience(place);
        return new OpenedRequest(
                id,
                account,
                source,
                audience.transport().name(),
                null,
                audience.containerId(),
                null,
                stamp.accountGeneration(),
                stamp.readerEpoch(),
                stamp.consentEpoch(),
                "PERSONAL",
                null,
                null,
                null,
                null,
                null,
                now,
                now.plus(ANSWER_DEADLINE),
                APP_REVISION,
                clientEventId);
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
