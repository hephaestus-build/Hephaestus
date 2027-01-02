package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackGate.Question;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans.Newest;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.People;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Problem;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingWords;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.StoppedFindings;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Which points of a plan may be written on the work now, with their words. Each point rests on the newest version of its
 * Finding, and {@link FeedbackGate} decides.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PointsOnWork {
    private static final String NOT_NOW = "it may not be written on the work now";
    private static final String GONE = "the words of the review are gone";

    private final ItemPlans plans;
    private final FindingWords words;
    private final StoppedFindings stopped;
    private final ProductItemQuery work;
    private final FeedbackGate gate;
    private final Removals removals;

    /** @param refused why each other point may not be written, in words that name no private cause */
    record Points(Map<EntryKey, Point> allowed, Map<EntryKey, String> refused) {
        Optional<String> refusal() {
            return refused.values().stream().findFirst();
        }
    }

    record Point(Newest newest, FindingWords.Words words) {}

    /** Reads what may be written now. Nothing holds the answer. */
    @Transactional(readOnly = true)
    public Points read(long workspaceId, long itemId, Collection<EntryKey> keys) {
        return decide(workspaceId, itemId, keys, newest(workspaceId, itemId, keys));
    }

    /**
     * As {@link #read}, and holds the people and the settings until the transaction ends, the people first, as their
     * removal does. The lock of the plan holds the Findings: what changes them is news that stops the send.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Points hold(long workspaceId, long itemId, Collection<EntryKey> keys) {
        removals.holdAccountsBeforeAdmission(new TreeSet<>(
                keys.stream().map(key -> People.anyAccount(key.person())).toList()));
        var newest = newest(workspaceId, itemId, keys);
        for (EntryKey key : keys) {
            var point = newest.get(key.problem());
            if (point != null && !gate.hold(question(workspaceId, itemId, key, point))) {
                throw new IllegalStateException("The workspace or the person is changing now");
            }
        }
        return decide(workspaceId, itemId, keys, newest);
    }

    private Map<UUID, Newest> newest(long workspaceId, long itemId, Collection<EntryKey> keys) {
        return plans.newest(
                workspaceId,
                itemId,
                keys.stream().map(EntryKey::problem).distinct().toList());
    }

    private Points decide(long workspaceId, long itemId, Collection<EntryKey> keys, Map<UUID, Newest> newest) {
        Map<EntryKey, Point> allowed = new LinkedHashMap<>();
        Map<EntryKey, String> refused = new LinkedHashMap<>();
        var versions = newest.values().stream().map(Newest::version).toList();
        var said = words.of(workspaceId, versions);
        var off = stopped.among(workspaceId, versions);
        // The gate asks about the author. Another person who wrote a part of the change can keep the work from AI too.
        boolean readable = work.readableByAi(workspaceId, Set.of(itemId)).contains(itemId);
        // The points of one review for one person have one answer.
        Map<Question, Optional<FeedbackStopReason>> answers = new HashMap<>();
        for (EntryKey key : keys) {
            var point = newest.get(key.problem());
            var text = point == null ? null : said.get(point.version());
            String why = withoutWords(point, text);
            if (why == null && point != null && (!readable || off.contains(point.version()))) why = NOT_NOW;
            if (why == null && point != null) {
                why = answers.computeIfAbsent(
                                question(workspaceId, itemId, key, point),
                                question -> Optional.ofNullable(gate.refusal(question)))
                        .map(PointsOnWork::words)
                        .orElse(null);
            }
            if (why != null || point == null || text == null) refused.put(key, why == null ? GONE : why);
            else allowed.put(key, new Point(point, text));
        }
        return new Points(allowed, refused);
    }

    /** Why the newest version gives no words for the point. Null when it does. */
    private static @Nullable String withoutWords(@Nullable Newest point, FindingWords.@Nullable Words text) {
        if (point != null && point.state() != Problem.State.OPEN) return "the newest review did not find it any more";
        return point == null || text == null ? GONE : null;
    }

    private static Question question(long workspaceId, long itemId, EntryKey key, Newest point) {
        return new Question(workspaceId, point.review(), itemId, point.revision(), People.anyAccount(key.person()));
    }

    /** What the session of the work may know. A setting or an answer of a person reads as every other reason. */
    static String words(FeedbackStopReason reason) {
        return switch (reason) {
            case ITEM_GONE -> "the work is gone";
            case ITEM_CLOSED, ITEM_MERGED, ITEM_STATE_INELIGIBLE -> "the work in this state takes no comment";
            case INSTANCE_SILENCED, WORKSPACE_DISABLED, WORKSPACE_DELIVERY_PAUSED ->
                "the workspace sends no feedback now";
            case WORK_CHANGED -> "the work changed after the review";
            case UNCORROBORATED -> "Hephaestus could not check whether this version is still current";
            default -> NOT_NOW;
        };
    }
}
