package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Account;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionGate;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionName;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionReceipts;
import de.tum.cit.aet.hephaestus.context.commands.declared.DeclaredActions;
import de.tum.cit.aet.hephaestus.context.commands.declared.DeclaredActions.Address;
import de.tum.cit.aet.hephaestus.context.commands.declared.DeclaredActions.Proposal;
import de.tum.cit.aet.hephaestus.context.commands.declared.DeclaredActions.Proposed;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.PointsOnWork.Point;
import de.tum.cit.aet.hephaestus.mentoring.conversations.provenance.ProvenanceRecord;
import de.tum.cit.aet.hephaestus.mentoring.conversations.provenance.ProvenanceSigner;
import de.tum.cit.aet.hephaestus.mentoring.together.Answer;
import de.tum.cit.aet.hephaestus.mentoring.together.Entry;
import de.tum.cit.aet.hephaestus.mentoring.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.together.Intent;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemSends;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemSends.Send;
import de.tum.cit.aet.hephaestus.mentoring.together.OnWork;
import de.tum.cit.aet.hephaestus.mentoring.together.Picture;
import de.tum.cit.aet.hephaestus.mentoring.together.Place;
import de.tum.cit.aet.hephaestus.mentoring.together.PlaceNews;
import de.tum.cit.aet.hephaestus.mentoring.together.RefusedRequests;
import de.tum.cit.aet.hephaestus.mentoring.together.RefusedRequests.Refusal;
import de.tum.cit.aet.hephaestus.mentoring.together.Sessions;
import de.tum.cit.aet.hephaestus.mentoring.together.Touch;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.contract.AdmittedFindings.Said;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackReviews;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The one way from a decision of a shared session to the tool. The session decides, the outbox of the actions carries it
 * out, and the receipt ends it in the plan. A review and a plan send nothing.
 *
 * <p>What may be written is asked three times: when the session sends, before the first write, and before a prepared
 * text is published.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class WorkDoor implements OnWork, ActionGate, ActionReceipts {
    static final String COMMENT = "COMMENT";
    private static final String HEAD = "head";
    private static final String BASE = "base";
    private static final String REPLY_TO = "replyTo";
    /** The feedback of a board stands in the app, so no tool declares these two. */
    static final String BOARD_FEEDBACK = "BOARD_FEEDBACK";

    static final String NO_BOARD_FEEDBACK = "NO_BOARD_FEEDBACK";

    static final String HELD_BACK = "silent mode held this back, and what it held back is not sent later";

    /** Later, the reason that no review started may no longer be true, and nobody waits for it. */
    private static final Duration ANSWERABLE = Duration.ofMinutes(30);

    /** The server knows them, so no session is asked for them. */
    private static final Set<String> SERVER_INPUTS = Set.of(HEAD, BASE, REPLY_TO);

    private final PointsOnWork points;
    private final ItemPlans plans;
    private final ItemSends sends;
    private final RefusedRequests refused;
    private final DeclaredActions actions;
    private final FeedbackReviews reviews;
    private final SendVersions versions;
    private final ProvenanceSigner provenance;
    private final FeedbackDecisions decisions;
    private final BoardFeedbackDoor boards;
    private final OwnerScope owners;
    private final Clock clock;
    private final SessionComments comments;

    /** The news that a comment asked for a review. */
    static String asked(String tool, String comment) {
        return "asked:" + tool + ":" + comment;
    }

    @Override
    public Optional<ScopedValue.Carrier> prepare(long workspaceId, long itemId) {
        return Optional.of(points.prepare(workspaceId, open(plans.picture(workspaceId, itemId))));
    }

    @Override
    public Optional<ScopedValue.Carrier> prepare(long workspaceId, String key) {
        return sends.find(workspaceId, key)
                .filter(saved -> saved.kind() == Intent.Kind.TELL)
                .map(saved -> points.prepare(workspaceId, saved.covers()));
    }

    @Override
    @Transactional(readOnly = true)
    public View view(long workspaceId, long itemId, Picture plan) {
        var read = points.read(workspaceId, open(plan));
        Map<UUID, Finding> words = new LinkedHashMap<>();
        Map<EntryKey, String> blocked = new LinkedHashMap<>(read.refused());
        // The session has to see this before it writes: a text with one such finding is refused as a whole.
        read.allowed().forEach((key, point) -> {
            if (actions.heldBack(point.said().reviewedAt())) blocked.put(key, HELD_BACK);
            else words.put(key.problem(), finding(point));
        });
        return new View(words, blocked);
    }

    private static List<EntryKey> open(Picture plan) {
        return plan.entries().stream()
                .filter(entry -> entry.key().place() == Place.WORK)
                .filter(entry -> entry.state() == Entry.State.PLANNED || entry.owes())
                .map(Entry::key)
                .toList();
    }

    private static Finding finding(Point point) {
        Said said = point.said();
        return new Finding(
                point.practice(),
                point.commentAtPlace(),
                Objects.requireNonNullElse(said.severity(), ""),
                Objects.requireNonNull(said.statement()),
                said.explanation(),
                said.nextStep(),
                said.quotes().stream()
                        .map(quote -> new Quote(quote.path(), quote.line(), quote.text()))
                        .toList());
    }

    /** An action that needs a part of the tool that the plan does not name, such as a thread, is not offered yet. */
    @Override
    public List<Offer> offers(long workspaceId, long itemId) {
        if (comments.handles(workspaceId, itemId)) return comments.offers(workspaceId, itemId);
        List<Offer> offers = new ArrayList<>();
        var waiting = boards.waiting(workspaceId, itemId);
        if (waiting != null) offers.addAll(boardOffers(waiting));
        var address = actions.address(workspaceId, itemId).orElse(null);
        if (address == null) return offers;
        actions.offered(address.target(), address.tool(), Account.APP).stream()
                .filter(offer -> offer.inputs().stream()
                        .noneMatch(input -> input.required()
                                && input.type() == ActionDeclaration.Input.Type.PART
                                && !SERVER_INPUTS.contains(input.name())))
                .map(offer -> new Offer(
                        offer.name().value(),
                        offer.words(),
                        offer.inputs().stream()
                                .filter(input -> !SERVER_INPUTS.contains(input.name()))
                                .map(input -> new Input(input.name(), input.words(), input.required()))
                                .toList(),
                        offer.own().stream()
                                .map(own -> new Own(
                                        own.key(), own.name().value(), own.at(), Optional.empty(), Optional.empty()))
                                .toList()))
                .forEach(offers::add);
        return offers;
    }

    private static List<Offer> boardOffers(BoardFeedbackDoor.Waiting waiting) {
        var packet = new Input("packet", "Exactly " + waiting.review() + ":" + waiting.seen(), true);
        return List.of(
                new Offer(
                        BOARD_FEEDBACK,
                        "Give the feedback of the review of this board. Use kind tell and no covers. "
                                + waiting.rules()
                                + "\nThe packet: "
                                + waiting.packet(),
                        List.of(
                                packet,
                                new Input("text", "The feedback", true),
                                new Input("citations", "The ids of the checks, with commas between them", true)),
                        List.of()),
                new Offer(
                        NO_BOARD_FEEDBACK,
                        "Say nothing about the review of this board. Use kind tell and no covers.",
                        List.of(packet),
                        List.of()));
    }

    /**
     * What the session decided about the review of a board. The door holds the review, and the lock of a review comes
     * before the number of the item. So the door is asked first, and the receipt follows in the same transaction.
     */
    private Answer<Intent> onBoard(
            long workspaceId, long itemId, Send send, String action, Map<String, String> inputs) {
        if (send.kind() != Intent.Kind.TELL || !send.covers().isEmpty())
            return no(workspaceId, itemId, send, "the feedback of a board has kind tell and covers no entry");
        String[] packet = inputs.getOrDefault("packet", "").split(":", 2);
        UUID review = reviewOf(packet[0]);
        if (review == null || packet.length < 2)
            return no(workspaceId, itemId, send, "the input packet has to be exactly the one that the action names");
        long read = plans.picture(workspaceId, itemId).n();
        var answer = action.equals(NO_BOARD_FEEDBACK)
                ? boards.leave(workspaceId, itemId, review)
                : boards.write(
                        workspaceId,
                        itemId,
                        new BoardFeedbackDoor.Words(
                                UUID.nameUUIDFromBytes(send.key().getBytes(StandardCharsets.UTF_8)),
                                review,
                                packet[1],
                                send.text(),
                                Arrays.stream(inputs.getOrDefault("citations", "")
                                                .split("[\\s,\"\\[\\]]+"))
                                        .filter(id -> !id.isEmpty())
                                        .toList()));
        String refusal = refusal(answer);
        if (refusal != null) return no(workspaceId, itemId, send, refusal);
        // The packet shows that the decision rests on the present results, so older news of the item stops nothing.
        var decision = new Send(
                send.key(),
                send.by(),
                send.kind(),
                List.of(),
                List.of(),
                read,
                send.text(),
                List.of(),
                Map.of(),
                send.looked());
        // News that arrived just now undoes all of this, and the runtime asks again with the same key.
        if (!(sends.send(workspaceId, itemId, decision) instanceof Answer.Done<Intent>))
            throw new IllegalStateException("The plan of the board changed meanwhile");
        sends.receipt(workspaceId, itemId, send.key(), review.toString(), List.of());
        return sends.repeated(workspaceId, itemId, send.key()).orElseThrow();
    }

    private static @Nullable UUID reviewOf(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException _) {
            return null;
        }
    }

    private static @Nullable String refusal(BoardFeedbackDoor.Answer answer) {
        return switch (answer) {
            case DONE -> null;
            case NOT_WAITING -> "no feedback of this review is waited for";
            case CHANGED -> "the results of the board changed: read the packet again";
            case TEXT_INVALID -> "the text is empty, too long, or has a character that cannot be stored";
            case NO_CITATION -> "the text cites no check of the packet";
            case UNKNOWN_CITATION -> "the text cites a check that is not in the packet";
            case GRADE_WORD -> "the text grades the board or its work";
        };
    }

    @Override
    public Asked asked(long workspaceId, long itemId) {
        var open = undecided(workspaceId, itemId);
        boolean offered = open.stream().anyMatch(this::answerable)
                && offers(workspaceId, itemId).stream()
                        .anyMatch(offer -> offer.name().equals(COMMENT));
        return new Asked(
                open.stream()
                        .map(refusal -> new Request(refusal.id(), offered && answerable(refusal)))
                        .toList(),
                refused.readWith(workspaceId, itemId).orElse(null));
    }

    private boolean answerable(Refusal refusal) {
        return refusal.at().isAfter(clock.instant().minus(ANSWERABLE));
    }

    private List<Refusal> undecided(long workspaceId, long itemId) {
        return refused.open(workspaceId, itemId).stream()
                .filter(refusal -> sends.find(workspaceId, refusal.id()).isEmpty()
                        && sends.unanswered(workspaceId, itemId, refusal.thread()))
                .toList();
    }

    @Override
    @Transactional
    public void answer(long workspaceId, long itemId, String request, boolean say) {
        owners.keepWorkspaceJob(workspaceId);
        long n = plans.hold(workspaceId, itemId);
        var refusal = undecided(workspaceId, itemId).stream()
                .filter(one -> one.id().equals(request))
                .findFirst()
                .orElse(null);
        if (refusal == null) return;
        String why = "Hephaestus may not comment on the work now";
        if (!answerable(refusal)) {
            why = "the request is too old for an answer";
        } else if (say) {
            String text = "Hephaestus did not start a review: " + refusal.why();
            var send = new Send(
                    refusal.id(),
                    Sessions.shared(itemId),
                    Intent.Kind.TELL,
                    List.of(),
                    List.of(Touch.thread(refusal.thread())),
                    n,
                    text,
                    List.of(),
                    Map.of(),
                    Set.of());
            if (!(send(workspaceId, itemId, send, COMMENT, Map.of("text", text), null)
                    instanceof Answer.Refused<Intent> no)) return;
            why = Objects.requireNonNullElseGet(no.why(), () -> no.reason().name());
        }
        refused.leave(workspaceId, itemId, refusal, why);
    }

    @Override
    public Optional<PlaceNews> news(
            long workspaceId, long itemId, String thread, String question, Optional<String> since) {
        return comments.news(workspaceId, itemId, thread, question, since);
    }

    @Override
    public Optional<Current> current(long workspaceId, long itemId, Optional<String> thread, String text, String call) {
        return comments.current(workspaceId, itemId, thread, text, call);
    }

    @Override
    public Optional<Intent> receipt(long workspaceId, long itemId, String key) {
        return sends.hold(workspaceId, itemId, key)
                .filter(intent -> Sessions.shared(itemId).equals(intent.by()));
    }

    @Override
    @Transactional
    public Answer<Intent> say(
            long workspaceId,
            long itemId,
            Send send,
            String action,
            Map<String, String> inputs,
            @Nullable String model) {
        owners.keepWorkspaceJob(workspaceId);
        return send(workspaceId, itemId, send, action, inputs, model);
    }

    /** @param model the model that wrote the text; null for a fixed text and when it is not known */
    private Answer<Intent> send(
            long workspaceId,
            long itemId,
            Send send,
            String action,
            Map<String, String> inputs,
            @Nullable String model) {
        var before = sends.repeated(workspaceId, itemId, send.key());
        if (before.isPresent()) return before.get();
        if (action.equals(BOARD_FEEDBACK) || action.equals(NO_BOARD_FEEDBACK))
            return onBoard(workspaceId, itemId, send, action, inputs);
        if (comments.handles(workspaceId, itemId))
            return comments.send(workspaceId, itemId, send, action, inputs, model);
        var address = actions.address(workspaceId, itemId).orElse(null);
        if (address == null) return no(workspaceId, itemId, send, "Hephaestus cannot write on this work now");

        boolean changesOwn = inputs.values().stream().anyMatch(value -> isSend(workspaceId, itemId, value));
        if (send.kind() == Intent.Kind.TAKE_BACK && (send.covers().isEmpty() || !changesOwn))
            return no(workspaceId, itemId, send, "what is taken back is an entry and the comment that told it");

        List<Said> told = List.of();
        if (send.kind() == Intent.Kind.TELL) {
            var held = points.hold(workspaceId, send.covers());
            var refusal = held.refusal();
            if (refusal.isPresent()) return no(workspaceId, itemId, send, refusal.get());
            told = held.allowed().values().stream().map(Point::said).toList();
        }
        Said newest = told.stream().max(Comparator.comparing(Said::reviewedAt)).orElse(null);
        // Two texts can answer one comment. The second waits here, and then it sees the first. It can also be the same
        // text again.
        var _ = plans.hold(workspaceId, itemId);
        before = sends.repeated(workspaceId, itemId, send.key());
        if (before.isPresent()) return before.get();
        boolean commenting = action.equals(COMMENT);
        String request = commenting ? request(workspaceId, itemId, address, send, newest) : null;
        if (send.kind() == Intent.Kind.TELL && send.covers().isEmpty() && request == null)
            return no(
                    workspaceId,
                    itemId,
                    send,
                    "a text tells an entry of the plan, or it answers a person who asked and has no answer yet");

        Map<String, String> given = new LinkedHashMap<>(inputs);
        given.keySet().removeAll(SERVER_INPUTS);
        if (commenting) {
            var place = versions.of(workspaceId, itemId, newest == null ? null : newest.reviewId())
                    .orElse(null);
            if (place == null || place.head() == null)
                return no(workspaceId, itemId, send, "Hephaestus cannot read the work now");
            given.put(HEAD, place.head());
            if (place.base() != null) given.put(BASE, place.base());
            if (request != null) given.put(REPLY_TO, request);
        }
        var saved = sends.send(workspaceId, itemId, request == null ? send : answering(send, request));
        if (!(saved instanceof Answer.Done<Intent>)) return saved;
        Instant now = clock.instant();
        var proposed = actions.propose(new Proposal(
                address.target(),
                address.tool(),
                new ActionName(action),
                Account.APP,
                null,
                given,
                told.stream()
                        .flatMap(said -> said.quotes().stream())
                        .map(quote -> quote.text())
                        .distinct()
                        .toList(),
                text -> provenance
                        .sign(ProvenanceRecord.Kind.FEEDBACK, text, model, now)
                        .jws(),
                send.key(),
                cause(workspaceId, itemId, told, request)));
        return switch (proposed) {
            case Proposed.Accepted _ -> saved;
            case Proposed.Refused refused -> sends.refusedAtOnce(workspaceId, itemId, send.key(), refused.reason());
        };
    }

    /**
     * The time of what the text is about. Of more results it is the oldest, because silent mode can have held back the
     * text of that one. An answer to a person has the time of the request.
     */
    private Instant cause(long workspaceId, long itemId, List<Said> told, @Nullable String request) {
        return told.stream()
                .map(Said::reviewedAt)
                .min(Comparator.naturalOrder())
                .orElseGet(() -> refused.open(workspaceId, itemId).stream()
                        .filter(refusal -> refusal.thread().equals(request))
                        .map(Refusal::at)
                        .findFirst()
                        .orElseGet(clock::instant));
    }

    private Answer<Intent> no(long workspaceId, long itemId, Send send, String why) {
        return sends.notAllowed(workspaceId, itemId, send, why);
    }

    private boolean isSend(long workspaceId, long itemId, String value) {
        return value.length() <= DeclaredActions.MAX_KEY_LENGTH
                && sends.find(workspaceId, value)
                        .filter(saved -> saved.itemId() == itemId)
                        .isPresent();
    }

    /**
     * The comment that this text answers: a person asked for a review there, nothing answered it yet, and the session
     * did not decide that it gets no answer. It is the one
     * that asked for the review that the text tells, or one that the text depends on.
     */
    private @Nullable String request(long workspaceId, long itemId, Address address, Send send, @Nullable Said newest) {
        List<String> comments = new ArrayList<>();
        if (newest != null)
            reviews.target(workspaceId, newest.reviewId())
                    .flatMap(target -> target.command())
                    .map(ReviewRequest.CommentAnswer::commentId)
                    .ifPresent(id -> comments.add(Long.toString(id)));
        send.dependsOn().stream()
                .filter(ground -> ground.startsWith(Touch.THREAD))
                .map(ground -> ground.substring(Touch.THREAD.length()))
                .filter(comment -> {
                    String id = asked(address.tool().name(), comment);
                    return plans.has(workspaceId, itemId, id) && !refused.left(workspaceId, itemId, id);
                })
                .forEach(comments::add);
        return comments.stream()
                .filter(comment -> sends.unanswered(workspaceId, itemId, comment))
                .findFirst()
                .orElse(null);
    }

    private static Send answering(Send send, String comment) {
        String thread = Touch.thread(comment);
        if (send.dependsOn().contains(thread)) return send;
        List<String> grounds = new ArrayList<>(send.dependsOn());
        grounds.add(thread);
        return new Send(
                send.key(),
                send.by(),
                send.kind(),
                send.covers(),
                grounds,
                send.seen(),
                send.text(),
                send.notes(),
                send.words(),
                send.looked());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean mayStart(long workspaceId, String key) {
        // First of all locks. A purge reads which writes started while it holds the workspace, so none starts after
        // that.
        sends.holdWorkspace(workspaceId);
        owners.keepWorkspaceJob(workspaceId);
        var saved = sends.find(workspaceId, key).orElse(null);
        // An erasure or a purge deleted the send before its write started. What it takes back has a key of its own.
        if (saved == null) return DeclaredActions.takesBack(key);
        if (saved.kind() == Intent.Kind.TELL
                && points.hold(workspaceId, saved.covers()).refusal().isPresent()) return false;
        return sends.attempt(workspaceId, saved.itemId(), key).go();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void ended(Receipt receipt) {
        long workspaceId = receipt.workspaceId();
        String key = receipt.key();
        owners.keepWorkspaceJob(workspaceId);
        var saved = sends.find(workspaceId, key).orElse(null);
        if (saved == null) return;
        long itemId = saved.itemId();
        // A person can settle the send, or an erasure can delete it, until the plan is locked.
        var intent = sends.hold(workspaceId, itemId, key).orElse(null);
        if (intent == null) return;
        switch (receipt.outcome()) {
            case CONFIRMED ->
                sends.receipt(
                        workspaceId,
                        itemId,
                        key,
                        Objects.requireNonNullElse(receipt.nativeId(), key),
                        receipt.missing());
            case FAILED -> sends.failed(workspaceId, itemId, key, reason(receipt));
            case UNCERTAIN -> sends.uncertain(workspaceId, itemId, key);
            case NOT_ATTEMPTED -> sends.notAttempted(workspaceId, itemId, key, whyNot(workspaceId, intent, receipt));
            case PENDING, REMOVED, UNDONE -> {}
        }
        // The page of a review says that its work has feedback once the tool confirmed it.
        decisions.work(workspaceId, itemId);
    }

    private String whyNot(long workspaceId, Intent intent, Receipt receipt) {
        return (intent.kind() == Intent.Kind.TELL
                        ? points.read(workspaceId, intent.covers()).refusal()
                        : Optional.<String>empty())
                .orElseGet(() -> reason(receipt));
    }

    private static String reason(Receipt receipt) {
        return Objects.requireNonNullElse(receipt.reason(), "the tool gave no reason");
    }
}
