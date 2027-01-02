package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.PointsOnWork.Point;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Answer;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Entry;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Intent;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends.Send;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.OnWork;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Picture;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Place;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.PlaceNews;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.RefusedRequests;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.RefusedRequests.Refusal;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Sessions;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.findings.contract.AdmittedFindings.Said;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

/**
 * The one way from a decision of a shared session to the tool. The session decides, the outbox carries it out, and
 * {@link SessionActions} asks again before the write and ends the send in the plan. A review and a plan send nothing.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class WorkDoor implements OnWork {
    /** The feedback of a board stands in the app, so no integration declares these two. */
    static final String BOARD_FEEDBACK = "BOARD_FEEDBACK";

    static final String NO_BOARD_FEEDBACK = "NO_BOARD_FEEDBACK";

    static final String HELD_BACK = "silent mode held this back, and what it held back is not sent later";

    /** Later, the reason that no review started may no longer be true, and nobody waits for it. */
    private static final Duration ANSWERABLE = Duration.ofMinutes(30);

    private final PointsOnWork points;
    private final ItemPlans plans;
    private final ItemSends sends;
    private final RefusedRequests refused;
    private final BoardFeedbackDoor boards;
    private final OwnerScope owners;
    private final Clock clock;
    private final SessionComments comments;
    private final SilentModeQuery silentMode;
    private final TransactionOperations transactions;

    /** The news that a comment asked for a review. */
    static String asked(String tool, String comment) {
        return "asked:" + tool + ":" + comment;
    }

    @Override
    public Optional<ScopedValue.Carrier> prepare(long workspaceId, long itemId) {
        return Optional.of(points.prepare(workspaceId, open(plans.picture(workspaceId, itemId))));
    }

    @Override
    @Transactional(readOnly = true)
    public View view(long workspaceId, long itemId, Picture plan) {
        var read = points.read(workspaceId, open(plan));
        Map<UUID, Finding> words = new LinkedHashMap<>();
        Map<EntryKey, String> blocked = new LinkedHashMap<>(read.refused());
        // The session has to see this before it writes: a text with one such finding is refused as a whole.
        read.allowed().forEach((key, point) -> {
            if (!silentMode.allowsSendFor(point.said().reviewedAt())) blocked.put(key, HELD_BACK);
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

    @Override
    public List<Offer> offers(long workspaceId, long itemId) {
        var offers = new ArrayList<>(comments.offers(workspaceId, itemId));
        var waiting = boards.waiting(workspaceId, itemId);
        if (waiting != null) offers.addAll(boardOffers(waiting));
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
                        .anyMatch(offer -> offer.operation().equals(Optional.of(Operation.REPLY)));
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
                .filter(refusal -> sends.find(workspaceId, refusal.id()).isEmpty())
                .toList();
    }

    /** The provider is asked before the transaction, so no transaction waits for it. */
    @Override
    public void answer(long workspaceId, long itemId, String request, boolean say) {
        var refusal = undecided(workspaceId, itemId, request);
        if (refusal == null) return;
        String text = "Hephaestus did not start a review: " + refusal.why();
        var place = say && answerable(refusal)
                ? comments.current(workspaceId, itemId, Optional.of(refusal.thread()), text, "")
                : Optional.<Current>empty();
        transactions.executeWithoutResult(status -> {
            owners.keepWorkspaceJob(workspaceId);
            long n = plans.hold(workspaceId, itemId);
            if (undecided(workspaceId, itemId, request) == null) return;
            String why;
            if (!answerable(refusal)) why = "the request is too old for an answer";
            else if (!say || !silentMode.allowsSendFor(refusal.at()))
                why = "Hephaestus may not comment on the work now";
            else if (place.isEmpty()) why = "Hephaestus cannot read the work now";
            else why = comments.answer(place.get(), refusal, text, n);
            if (why != null) refused.leave(workspaceId, itemId, refusal, why);
        });
    }

    private @Nullable Refusal undecided(long workspaceId, long itemId, String request) {
        return undecided(workspaceId, itemId).stream()
                .filter(one -> one.id().equals(request))
                .findFirst()
                .orElse(null);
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
        var before = sends.repeated(workspaceId, itemId, send.key());
        if (before.isPresent()) return before.get();
        return action.equals(BOARD_FEEDBACK) || action.equals(NO_BOARD_FEEDBACK)
                ? onBoard(workspaceId, itemId, send, action, inputs)
                : comments.send(workspaceId, itemId, send, action, inputs, model);
    }

    private Answer<Intent> no(long workspaceId, long itemId, Send send, String why) {
        return sends.notAllowed(workspaceId, itemId, send, why);
    }
}
