package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.commands.spi.IntegrationActions;
import de.tum.cit.aet.hephaestus.context.commands.spi.IntegrationActions.Offered;
import de.tum.cit.aet.hephaestus.context.commands.text.FeedbackTextPolicy;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionInput;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter.Finding;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.MessageId;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Cause;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.evidence.WorkTools;
import de.tum.cit.aet.hephaestus.context.queries.ObservedItems;
import de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationAddress;
import de.tum.cit.aet.hephaestus.mentoring.conversations.provenance.ProvenanceRecord;
import de.tum.cit.aet.hephaestus.mentoring.conversations.provenance.ProvenanceSigner;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Answer;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Intent;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.OnWork;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.OnWork.Current;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.OnWork.Input;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.OnWork.Offer;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.PersonalFeedback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.PlaceNews;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.RefusedRequests;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.SessionDeliveries;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Sessions;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Touch;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.runs.FeedbackReviews;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SessionComments implements PersonalFeedback.Delivery {
    private final IntegrationActions actions;
    private final ConnectionClients clients;
    private final ObservedItems items;
    private final ItemSends sends;
    private final PointsOnWork points;
    private final FeedbackReviews reviews;
    private final SessionDeliveries deliveries;
    private final ProvenanceSigner provenance;
    private final Clock clock;
    private final WorkTools tools;
    private final ConversationAddress conversation;
    private final SilentModeQuery silentMode;

    @Override
    public void startMessage(long workspace, long account, UUID receipt, long item, Instant at) {
        // An owner of the tool can export direct messages. So this names no work and holds no word of the session.
        String noun = items.noun(workspace, item);
        String article = "aeiou".indexOf(noun.charAt(0)) < 0 ? "a" : "an";
        String text = "I have feedback for you on %s %s. Read it in Hephaestus: %s"
                .formatted(article, noun, conversation.of(workspace, receipt));
        actions.startMessage(workspace, account, receipt, text, at);
    }

    boolean handles(long workspace, long item) {
        return items.selected(workspace, item)
                .filter(s -> actions.installed(s.provider()))
                .isPresent();
    }

    Optional<PlaceNews> news(long workspace, long item, String thread, String question, Optional<String> since) {
        var connection = items.selected(workspace, item)
                .filter(s -> actions.installed(s.provider()))
                .flatMap(ObservedItems.Selected::connection);
        if (connection.isEmpty()) return Optional.empty();
        var account = clients.open(new Receiver(workspace, connection.get()))
                .principal()
                .account();
        return tools.discussion(workspace, item)
                .map(found -> PlaceNews.of(
                        found.messages(), account, thread, items.onItem(workspace, item, thread), question, since));
    }

    Optional<Current> current(long workspace, long item, Optional<String> thread, String text, String call) {
        var selected = items.selected(workspace, item)
                .filter(s -> actions.installed(s.provider()))
                .orElse(null);
        if (selected == null || selected.connection().isEmpty()) return Optional.empty();
        var client = clients.open(new Receiver(workspace, selected.connection().orElseThrow()));
        if (!selected.provider().equals(client.principal().integration()))
            throw new SecurityException("Wrong integration");
        return actions.current(client, Long.toString(item), thread)
                .map(seen -> new Current(
                        client.principal(),
                        item,
                        thread,
                        seen,
                        actions.available(client),
                        tools.readableLinks(
                                workspace, item, client.principal().connection(), FeedbackTextPolicy.links(text)),
                        call));
    }

    List<Offer> offers(long ws, long item) {
        var current = current(ws, item, Optional.empty(), "", "").orElse(null);
        if (current == null) return List.of();
        var result = new ArrayList<Offer>();
        current.offers().stream()
                .filter(o -> o.operation() == Operation.COMMENT
                        || o.operation() == Operation.REPLY
                        || o.operation() == Operation.EDIT)
                .map(o -> new Offer(
                        o.name(),
                        o.instructions(),
                        inputs(o),
                        o.operation() != Operation.EDIT ? List.of() : own(current, o.name()),
                        Optional.of(o.operation()),
                        o.reach()))
                .forEach(result::add);
        correction(current).ifPresent(reply -> {
            var previous = own(current, reply.name());
            if (!previous.isEmpty())
                result.add(new Offer(
                        "correct", "Reply to correct an earlier comment on this work.", CORRECTION, previous));
        });
        return List.copyOf(result);
    }

    private static final List<Input> CORRECTION = List.of(
            new Input("text", "The corrected text.", true),
            new Input("originalKey", "The key of the comment to correct.", true),
            new Input("thread", "The thread of the original comment.", true));

    private static Optional<Offered> correction(Current current) {
        if (current.offers().stream()
                .anyMatch(o -> o.operation() == Operation.EDIT || o.name().equals("correct"))) return Optional.empty();
        return current.offers().stream()
                .filter(o -> o.operation() == Operation.REPLY)
                .findFirst();
    }

    private List<OnWork.Own> own(Current current, String editName) {
        var client = clients.open(
                new Receiver(current.owner().workspace(), current.owner().connection()));
        if (!client.principal().equals(current.owner())) return List.of();
        return actions.own(client, Long.toString(current.item()), editName, current.seen()).stream()
                .map(o -> new OnWork.Own(o.key(), o.name(), o.at(), o.thread(), Optional.of(o.text())))
                .toList();
    }

    record Comment(
            String receipt, String text, IntegrationActions.Original original, Intent intent, boolean removable) {}

    /** A live read of the shared session's own comments. A saved action does not prove that its text still stands. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public List<Comment> delivered(long workspace, long item) {
        try {
            return read(workspace, item);
        } catch (SecurityException unavailable) {
            // Nothing proves the text while the connection does not read, such as after a disconnect.
            return List.of();
        }
    }

    private List<Comment> read(long workspace, long item) {
        var current = current(workspace, item, Optional.empty(), "", "").orElse(null);
        if (current == null) return List.of();
        var client = clients.open(new Receiver(workspace, current.owner().connection()));
        if (!client.principal().equals(current.owner())) return List.of();
        var confirmed = sends.confirmed(workspace, item);
        var result = new ArrayList<Comment>();
        var reply = correction(current);
        for (var offer : current.offers()) {
            if (offer.operation() != Operation.EDIT
                    && reply.filter(offer::equals).isEmpty()) continue;
            for (var intent : confirmed) {
                var original = actions.confirmedMessage(
                                current.owner(), Long.toString(item), offer.name(), intent.key())
                        .orElse(null);
                if (original == null
                        || original.findings().isEmpty()
                        || !original.location().object().equals(intent.receipt())) continue;
                actions.preview(client, original, current.seen())
                        .ifPresent(text -> result.add(new Comment(
                                Objects.requireNonNull(intent.receipt()),
                                text,
                                original,
                                intent,
                                current.offers().stream()
                                        .anyMatch(action -> action.name()
                                                        .equals(original.source()
                                                                .action())
                                                && action.reversible()))));
            }
        }
        return result;
    }

    void withdraw(Comment comment, String decision) {
        var source = comment.original().source();
        var now = clock.instant();
        var withdrawal = new IntegrationActions.Source(
                source.owner(),
                new Cause(source.cause().receiver(), Optional.empty(), decision, now),
                source.authority(),
                decision,
                source.requireItem(),
                source.thread(),
                source.requireState(),
                source.action(),
                source.key(),
                true,
                source.findings());
        actions.enqueue(
                withdrawal,
                new ActionInput.Remove(new ActionInput.Address(source.requireItem(), source.thread()), source.key()),
                null,
                null,
                now.plus(Duration.ofMinutes(30)));
    }

    private static List<Input> inputs(Offered offer) {
        return switch (offer.operation()) {
            case REPLY ->
                List.of(
                        new Input("thread", "The thread that gets the answer.", true),
                        new Input("question", "The thread of the question, if it is another one.", false),
                        new Input("reach", "TOP or BOTH to show the answer outside its thread.", false),
                        new Input("message", "The message to answer.", true),
                        new Input("text", "The answer.", true));
            case EDIT ->
                List.of(
                        new Input("text", "The corrected text.", false),
                        new Input("originalKey", "The key of the comment to correct.", true),
                        new Input("thread", "The original thread.", false));
            case COMMENT ->
                List.of(
                        new Input("text", "The comment.", false),
                        new Input("place", "The place on the reviewed version.", false));
            default -> throw new IllegalArgumentException("Invalid comment action");
        };
    }

    Answer<Intent> send(
            long ws, long item, ItemSends.Send send, String name, Map<String, String> inputs, @Nullable String model) {
        if (!OnWork.CURRENT.isBound()) return refuse(ws, item, send);
        var current = OnWork.CURRENT.get();
        if (current.owner().workspace() != ws
                || current.item() != item
                || !Sessions.shared(item).equals(send.by())
                || !send.text().equals(inputs.getOrDefault("text", send.text()))
                || !current.thread().equals(Optional.ofNullable(inputs.get("thread")))) return refuse(ws, item, send);
        var descriptor = items.actionTarget(current.owner(), item).orElse(null);
        if (descriptor == null) return refuse(ws, item, send);
        var correcting = name.equals("correct") ? correction(current) : Optional.<Offered>empty();
        var offer = correcting.orElseGet(() -> current.offers().stream()
                .filter(o -> name.equals(o.name()))
                .findFirst()
                .orElse(null));
        if (offer == null
                || !Set.of(Operation.COMMENT, Operation.REPLY, Operation.EDIT).contains(offer.operation()))
            return refuse(ws, item, send);
        if (correcting.isPresent()
                && (send.kind() != Intent.Kind.TAKE_BACK || send.covers().isEmpty())) return refuse(ws, item, send);
        var declared = correcting.isPresent() ? CORRECTION : inputs(offer);
        if (declared.stream()
                        .anyMatch(i -> i.required()
                                && inputs.getOrDefault(i.name(), "").isBlank())
                || inputs.keySet().stream()
                        .anyMatch(
                                key -> declared.stream().noneMatch(i -> i.name().equals(key))))
            return refuse(ws, item, send);
        boolean withdrawal = send.kind() == Intent.Kind.TAKE_BACK;
        if (withdrawal && (send.covers().isEmpty() || (offer.operation() != Operation.EDIT && correcting.isEmpty())))
            return refuse(ws, item, send);
        var findings = new HashSet<Finding>();
        var pins = new HashMap<EntryKey, UUID>();
        var quotes = new ArrayList<String>();
        var now = clock.instant();
        var at = now;
        String cause = send.key();
        // The latest Review can have withdrawn the very finding that the correction must name.
        if (!withdrawal) {
            var held = points.hold(ws, send.covers());
            if (held.refusal().isPresent() || !held.allowed().keySet().containsAll(send.covers()))
                return refuse(ws, item, send);
            for (var entry : send.covers()) {
                var point = Objects.requireNonNull(held.allowed().get(entry));
                if (inputs.containsKey("place") && !point.commentAtPlace()) return refuse(ws, item, send);
                var said = point.said();
                if (!silentMode.allowsSendFor(said.reviewedAt()))
                    return sends.notAllowed(ws, item, send, WorkDoor.HELD_BACK);
                var target = reviews.target(ws, said.reviewId()).orElse(null);
                if (target == null
                        || said.findingId() == null
                        || target.itemId() != item
                        || target.itemVersion() == null
                        || !current.seen()
                                .version()
                                .equals(descriptor.providerVersion(new ItemVersion(target.itemVersion(), null))))
                    return refuse(ws, item, send);
                pins.put(entry, said.findingId());
                findings.add(new Finding(
                        said.checkId().toString(),
                        said.findingId().toString(),
                        current.seen().version()));
                if (said.reviewedAt().isBefore(at)) {
                    at = said.reviewedAt();
                    cause = said.reviewId().toString();
                }
                said.quotes().forEach(q -> quotes.add(q.text()));
            }
        }
        var action = offer;
        ActionInput.Reach reach;
        try {
            reach = ActionInput.Reach.valueOf(inputs.getOrDefault("reach", "THREAD"));
        } catch (IllegalArgumentException unknown) {
            return refuse(ws, item, send);
        }
        IntegrationActions.Original original = null;
        SessionDeliveries.Question addressed = null;
        if (offer.operation() == Operation.EDIT || correcting.isPresent()) {
            var key = Objects.requireNonNull(inputs.get("originalKey"));
            original = actions.confirmedMessage(current.owner(), Long.toString(item), offer.name(), key)
                    .orElse(null);
            if (original == null
                    || !(correcting.isPresent()
                                    ? Optional.of(original.location().object())
                                    : original.source().thread())
                            .equals(current.thread())
                    || !original.source()
                            .requireState()
                            .version()
                            .equals(current.seen().version())
                    || !original.source()
                            .requireState()
                            .audience()
                            .equals(current.seen().audience())
                    || (withdrawal
                            ? original.findings().isEmpty()
                            : !original.findings().equals(findings))
                    || sends.hold(ws, item, key)
                            .filter(i -> i.by().equals(send.by())
                                    && i.state() == Intent.State.CONFIRMED
                                    && i.covers().equals(send.covers()))
                            .isEmpty()) return refuse(ws, item, send);
            if (withdrawal) findings.addAll(original.findings());
            cause = original.source().cause().id();
            at = original.source().cause().at();
        } else if (offer.operation() == Operation.REPLY) {
            if (!send.key().startsWith("reply:")) return refuse(ws, item, send);
            UUID event;
            try {
                event = UUID.fromString(send.key().substring("reply:".length()));
            } catch (IllegalArgumentException invalid) {
                return refuse(ws, item, send);
            }
            if (!send.key().equals("reply:" + event)) return refuse(ws, item, send);
            var question = deliveries.question(
                    ws,
                    item,
                    current.owner().connection(),
                    event,
                    new MessageId(Objects.requireNonNull(inputs.get("message"))),
                    inputs.getOrDefault("question", current.thread().orElseThrow()),
                    current.seen().version());
            if (question.isEmpty()
                    || (reach != ActionInput.Reach.THREAD && !offer.reach().contains(reach)))
                return refuse(ws, item, send);
            var asked = question.orElseThrow();
            addressed = asked;
            cause = asked.cause();
            // The first addressed turn owns the answer, even after several edits to the question.
            if (asked.firstDelivery().isPresent()) {
                var edits = current.offers().stream()
                        .filter(o -> o.operation() == Operation.EDIT)
                        .toList();
                if (edits.size() != 1 || !send.covers().isEmpty()) return refuse(ws, item, send);
                action = edits.getFirst();
                var key = "reply:" + asked.firstDelivery().orElseThrow();
                original = actions.confirmedMessage(current.owner(), Long.toString(item), action.name(), key)
                        .orElse(null);
                // A correction stays where the answer is. Two places with two answers would contradict each other.
                if (original != null && !original.source().thread().equals(current.thread()))
                    return sends.notAllowed(
                            ws,
                            item,
                            send,
                            "You answered this question in thread "
                                    + original.source().thread().orElse("")
                                    + ". Give that thread to correct your answer there.");
                if (original == null
                        || !original.source()
                                .requireState()
                                .audience()
                                .equals(current.seen().audience())
                        || !original.findings().isEmpty()
                        || sends.hold(ws, item, key)
                                .filter(i -> i.by().equals(send.by())
                                        && i.state() == Intent.State.CONFIRMED
                                        && i.covers().isEmpty())
                                .isEmpty()) return refuse(ws, item, send);
            }
        } else if (findings.isEmpty()) return refuse(ws, item, send);
        StringBuilder text = new StringBuilder(send.text());
        for (var note : send.notes()) {
            if (!text.isEmpty()) text.append("\n\n");
            text.append(note.text());
        }
        var words = text.toString();
        if (words.isBlank() || words.length() > 60000) return refuse(ws, item, send);
        boolean reply = offer.operation() == Operation.REPLY && send.covers().isEmpty();
        var policy =
                reply ? FeedbackTextPolicy.forReply(current.readableLinks()) : FeedbackTextPolicy.suppliedBy(quotes);
        var blocked = policy.refusal(Map.of("comment", words));
        var admittedText = send;
        if (reply && addressed != null && blocked != null && blocked.rule() == FeedbackTextPolicy.Rule.LINK) {
            if (!addressed.refusedBefore(current.call())) {
                if (addressed.refusedCall().isEmpty()) deliveries.refused(ws, item, addressed.id(), current.call());
                var missing = FeedbackTextPolicy.links(words).stream()
                        .filter(link -> !current.readableLinks().contains(link))
                        .sorted()
                        .findFirst()
                        .orElseThrow();
                return sends.notAllowed(
                        ws,
                        item,
                        send,
                        "This link is not available to the readers of this thread: " + missing
                                + ". Cite work they can open or answer without the link.");
            }
            words = FeedbackTextPolicy.withoutUnreadableLinks(words, current.readableLinks());
            if (words.isBlank() || words.length() > 60000) return refuse(ws, item, send);
            blocked = policy.refusal(Map.of("comment", words));
            admittedText = new ItemSends.Send(
                    send.key(),
                    send.by(),
                    send.kind(),
                    send.covers(),
                    send.dependsOn(),
                    send.seen(),
                    words,
                    List.of(),
                    send.words(),
                    send.looked());
        }
        if (blocked != null) return sends.notAllowed(ws, item, send, blocked.repair());
        var proof = provenance
                .sign(ProvenanceRecord.Kind.FEEDBACK, words, model, now)
                .jws();
        var signed = Optional.of(proof);
        var address = new ActionInput.Address(Long.toString(item), current.thread());
        ActionInput input;
        if (original != null && action.operation() == Operation.EDIT) {
            input = new ActionInput.Edit(address, original.source().key(), original.location(), words, signed);
        } else if (offer.operation() == Operation.REPLY) input = new ActionInput.Reply(address, words, signed, reach);
        else input = new ActionInput.Comment(address, Optional.ofNullable(inputs.get("place")), words, signed);
        var source = new IntegrationActions.Source(
                current.owner(),
                new Cause(new Receiver(ws, current.owner().connection()), Optional.empty(), cause, at),
                "session",
                send.key(),
                address.item(),
                address.thread(),
                current.seen(),
                action.name(),
                send.key(),
                false,
                List.of(findings));
        var admitted = sends.send(ws, item, admittedText, pins);
        if (admitted instanceof Answer.Done<Intent>)
            actions.enqueue(source, input, null, null, now.plus(Duration.ofMinutes(30)));
        return admitted;
    }

    /**
     * Answers a comment that asked for a review and started none, in its own thread. The text is fixed, so no model wrote
     * it.
     *
     * @return why no answer goes out; null when it waits in the outbox
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public @Nullable String answer(Current current, RefusedRequests.Refusal refusal, String text, long read) {
        long ws = current.owner().workspace();
        var reply = current.offers().stream()
                .filter(offer -> offer.operation() == Operation.REPLY)
                .findFirst();
        if (reply.isEmpty()) return "Hephaestus may not comment on the work now";
        var now = clock.instant();
        var admitted = sends.send(
                ws,
                current.item(),
                new ItemSends.Send(
                        refusal.id(),
                        Sessions.shared(current.item()),
                        Intent.Kind.TELL,
                        List.of(),
                        List.of(Touch.thread(refusal.thread())),
                        read,
                        text,
                        List.of(),
                        Map.of(),
                        Set.of()));
        if (admitted instanceof Answer.Refused<Intent> no)
            return Objects.requireNonNullElseGet(no.why(), () -> no.reason().name());
        var address = new ActionInput.Address(Long.toString(current.item()), current.thread());
        actions.enqueue(
                new IntegrationActions.Source(
                        current.owner(),
                        new Cause(
                                new Receiver(ws, current.owner().connection()),
                                Optional.empty(),
                                refusal.id(),
                                refusal.at()),
                        "session",
                        refusal.id(),
                        address.item(),
                        address.thread(),
                        current.seen(),
                        reply.get().name(),
                        refusal.id(),
                        false,
                        List.of(Set.of())),
                new ActionInput.Reply(
                        address,
                        text,
                        Optional.of(provenance
                                .sign(ProvenanceRecord.Kind.FEEDBACK, text, null, now)
                                .jws())),
                null,
                null,
                now.plus(Duration.ofMinutes(30)));
        return null;
    }

    private Answer<Intent> refuse(long ws, long item, ItemSends.Send send) {
        return sends.notAllowed(ws, item, send, "Hephaestus cannot send this comment on the current version.");
    }
}
