package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.actions.declared.ActionDeclaration;
import de.tum.cit.aet.hephaestus.actions.declared.ActionDeclaration.Account;
import de.tum.cit.aet.hephaestus.actions.declared.ActionGate;
import de.tum.cit.aet.hephaestus.actions.declared.ActionName;
import de.tum.cit.aet.hephaestus.actions.declared.ActionReceipts;
import de.tum.cit.aet.hephaestus.actions.declared.DeclaredActions;
import de.tum.cit.aet.hephaestus.actions.declared.DeclaredActions.Address;
import de.tum.cit.aet.hephaestus.actions.declared.DeclaredActions.Proposal;
import de.tum.cit.aet.hephaestus.actions.declared.DeclaredActions.Proposed;
import de.tum.cit.aet.hephaestus.mentor.feedback.PointsOnWork.Point;
import de.tum.cit.aet.hephaestus.mentor.together.Answer;
import de.tum.cit.aet.hephaestus.mentor.together.Entry;
import de.tum.cit.aet.hephaestus.mentor.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentor.together.Intent;
import de.tum.cit.aet.hephaestus.mentor.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentor.together.ItemSends;
import de.tum.cit.aet.hephaestus.mentor.together.ItemSends.Send;
import de.tum.cit.aet.hephaestus.mentor.together.OnWork;
import de.tum.cit.aet.hephaestus.mentor.together.Picture;
import de.tum.cit.aet.hephaestus.mentor.together.Place;
import de.tum.cit.aet.hephaestus.mentor.together.RefusedRequests;
import de.tum.cit.aet.hephaestus.mentor.together.RefusedRequests.Refusal;
import de.tum.cit.aet.hephaestus.mentor.together.Sessions;
import de.tum.cit.aet.hephaestus.mentor.together.Touch;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.contract.AdmittedFindings.Said;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackReviews;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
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
 * The one way from a decision of a work session to the tool. The session decides, the outbox of the actions carries it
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
    private final FeedbackGate gate;
    private final FeedbackDecisions decisions;
    private final OwnerScope owners;
    private final Clock clock;

    /** The news that a comment asked for a review. */
    static String asked(String tool, String comment) {
        return "asked:" + tool + ":" + comment;
    }

    @Override
    @Transactional(readOnly = true)
    public View view(long workspaceId, long itemId, Picture plan) {
        var read = points.read(workspaceId, open(plan));
        Map<UUID, Finding> words = new LinkedHashMap<>();
        read.allowed().forEach((key, point) -> words.put(key.problem(), finding(point)));
        return new View(words, read.refused());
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
        var address = actions.address(workspaceId, itemId).orElse(null);
        if (address == null) return List.of();
        return actions.offered(address.target(), address.tool(), Account.APP).stream()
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
                                .map(own -> new Own(own.key(), own.name().value(), own.at()))
                                .toList()))
                .toList();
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
                    Sessions.work(itemId),
                    Intent.Kind.TELL,
                    List.of(),
                    List.of(Touch.thread(refusal.thread())),
                    n,
                    text,
                    List.of(),
                    Map.of());
            if (!(send(workspaceId, itemId, send, COMMENT, Map.of("text", text)) instanceof Answer.Refused<Intent> no))
                return;
            why = Objects.requireNonNullElseGet(no.why(), () -> no.reason().name());
        }
        refused.leave(workspaceId, itemId, refusal, why);
    }

    @Override
    public void refresh(long workspaceId, long itemId) {
        points.refresh(workspaceId, open(plans.picture(workspaceId, itemId)));
    }

    @Override
    @Transactional
    public Answer<Intent> say(long workspaceId, long itemId, Send send, String action, Map<String, String> inputs) {
        owners.keepWorkspaceJob(workspaceId);
        return send(workspaceId, itemId, send, action, inputs);
    }

    private Answer<Intent> send(long workspaceId, long itemId, Send send, String action, Map<String, String> inputs) {
        var before = sends.repeated(workspaceId, itemId, send.key());
        if (before.isPresent()) return before.get();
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
        boolean comments = action.equals(COMMENT);
        String request = comments ? request(workspaceId, itemId, address, send, newest) : null;
        if (send.kind() == Intent.Kind.TELL && send.covers().isEmpty() && request == null)
            return no(
                    workspaceId,
                    itemId,
                    send,
                    "a text tells an entry of the plan, or it answers a person who asked and has no answer yet");

        Map<String, String> given = new LinkedHashMap<>(inputs);
        given.keySet().removeAll(SERVER_INPUTS);
        if (comments) {
            var version = version(workspaceId, itemId, newest).orElse(null);
            if (version == null) return no(workspaceId, itemId, send, "Hephaestus cannot read the work now");
            given.put(HEAD, version.value());
            if (version.baseVersion() != null) given.put(BASE, version.baseVersion());
            if (request != null) given.put(REPLY_TO, request);
        }
        var saved = sends.send(workspaceId, itemId, request == null ? send : answering(send, request));
        if (!(saved instanceof Answer.Done<Intent>)) return saved;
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
                send.key(),
                newest == null ? clock.instant() : newest.reviewedAt()));
        return switch (proposed) {
            case Proposed.Accepted _ -> saved;
            case Proposed.Refused refused -> sends.refusedAtOnce(workspaceId, itemId, send.key(), refused.reason());
        };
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
                send.words());
    }

    /** The version that the text is about: the one that was reviewed, or the one that the work has now. */
    private Optional<ItemVersion> version(long workspaceId, long itemId, @Nullable Said newest) {
        if (newest == null) return gate.version(workspaceId, itemId);
        return reviews.target(workspaceId, newest.reviewId())
                .filter(target -> target.itemVersion() != null)
                .map(target -> new ItemVersion(Objects.requireNonNull(target.itemVersion()), target.baseVersion()));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean mayStart(long workspaceId, String key) {
        owners.keepWorkspaceJob(workspaceId);
        var saved = sends.find(workspaceId, key).orElse(null);
        // An erasure takes a text back under a key of its own.
        if (saved == null) return true;
        if (saved.intent().kind() == Intent.Kind.TELL
                && points.hold(workspaceId, saved.intent().covers()).refusal().isPresent()) return false;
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
            case NOT_ATTEMPTED ->
                sends.notAttempted(workspaceId, itemId, key, whyNot(workspaceId, saved.intent(), receipt));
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
