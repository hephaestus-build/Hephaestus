package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.mentoring.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.together.People;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.check.CheckFreshness;
import de.tum.cit.aet.hephaestus.reviews.check.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.contract.AdmittedFindings;
import de.tum.cit.aet.hephaestus.reviews.contract.AdmittedFindings.Said;
import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.spi.Checks;
import de.tum.cit.aet.hephaestus.reviews.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Which points of a plan may be written on the work now, with their words. Each point rests on the newest review that
 * says something about its problem, and {@link FeedbackGate} decides as for every other feedback on the work.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PointsOnWork {
    private static final String AUTHOR = "AUTHOR";
    private static final String GONE = "the check is gone";

    private final AdmittedFindings findings;
    private final ReviewSnapshotQuery reviews;
    private final CheckRepository checks;
    private final CheckFreshness freshness;
    private final Checks stored;
    private final FeedbackGate gate;
    private final Removals removals;

    /** @param refused why each other point may not be written, in words that name no private cause */
    record Points(Map<EntryKey, Point> allowed, Map<EntryKey, String> refused) {
        Optional<String> refusal() {
            return refused.values().stream().findFirst();
        }
    }

    record Point(Said said, String practice, boolean commentAtPlace) {}

    /** One question to the gate: the points of one review for one person. */
    private record Group(UUID review, long account) {}

    /** Reads what may be written now. Nothing holds the answer. */
    @Transactional(readOnly = true)
    public Points read(long workspaceId, Collection<EntryKey> keys) {
        return decide(workspaceId, keys, findings.newest(workspaceId, problems(keys)), Map.of());
    }

    /**
     * As {@link #read}, and holds what the answer rests on until the transaction ends. It takes the people first, as
     * their removal does, then the settings, then the checks.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Points hold(long workspaceId, Collection<EntryKey> keys) {
        removals.holdAccountsBeforeAdmission(new TreeSet<>(
                keys.stream().map(key -> People.anyAccount(key.person())).toList()));
        var said = findings.newest(workspaceId, problems(keys));
        for (Group group : groups(keys, said).keySet()) {
            var review = reviews.find(workspaceId, group.review()).orElse(null);
            if (review != null && !gate.holdForWork(review, group.account())) {
                throw new IllegalStateException("The workspace or the person is changing now");
            }
        }
        var held = said.isEmpty()
                ? Map.<UUID, Checks.Held>of()
                : stored.hold(
                        workspaceId,
                        said.values().stream().map(Said::checkId).distinct().toList());
        return decide(workspaceId, keys, said, held);
    }

    /** Runs in no transaction, because it can ask the tool. */
    void refresh(long workspaceId, Collection<EntryKey> keys) {
        var ids = findings.newest(workspaceId, problems(keys)).values().stream()
                .map(Said::checkId)
                .distinct()
                .toList();
        if (!ids.isEmpty()) freshness.sync(workspaceId, checks.findByWorkspaceIdAndIdIn(workspaceId, ids));
    }

    /** The newest review of each problem. */
    @Transactional(readOnly = true)
    public Set<UUID> reviews(long workspaceId, Collection<UUID> problems) {
        return findings.newest(workspaceId, problems).values().stream()
                .map(Said::reviewId)
                .collect(Collectors.toSet());
    }

    private Points decide(
            long workspaceId, Collection<EntryKey> keys, Map<UUID, Said> said, Map<UUID, Checks.Held> held) {
        Map<EntryKey, Point> allowed = new LinkedHashMap<>();
        Map<EntryKey, String> refused = new LinkedHashMap<>();
        for (EntryKey key : keys) {
            String why = withoutWords(said.get(key.problem()), held);
            if (why != null) refused.put(key, why);
        }
        var open = keys.stream().filter(key -> !refused.containsKey(key)).toList();
        groups(open, said).forEach((group, points) -> {
            var review = reviews.find(workspaceId, group.review()).orElse(null);
            if (review == null) {
                points.forEach(key -> refused.put(key, "the review or the work is gone"));
                return;
            }
            var rows = checks
                    .findByWorkspaceIdAndIdIn(
                            workspaceId,
                            points.stream()
                                    .map(key -> checkOf(said, key))
                                    .distinct()
                                    .toList())
                    .stream()
                    .collect(Collectors.toMap(ReviewCheck::getId, Function.identity()));
            // One question for all of them. Only when it is refused does each point ask for itself.
            boolean together = refusal(review, group.account(), rows.values()) == null;
            Map<UUID, Optional<String>> alone = new LinkedHashMap<>();
            for (EntryKey key : points) {
                var row = rows.get(checkOf(said, key));
                String why = row == null
                        ? GONE
                        : together
                                ? null
                                : alone.computeIfAbsent(
                                                row.getId(),
                                                id -> Optional.ofNullable(
                                                        refusal(review, group.account(), List.of(row))))
                                        .orElse(null);
                if (why != null || row == null) refused.put(key, Objects.requireNonNullElse(why, GONE));
                else {
                    var practice = practice(review, row);
                    allowed.put(
                            key,
                            new Point(
                                    Objects.requireNonNull(said.get(key.problem())),
                                    practice.name(),
                                    practice.definition().commentAtPlace()));
                }
            }
        });
        return new Points(allowed, refused);
    }

    /** Why the newest review gives no words for the point. Null when it does. */
    private static @Nullable String withoutWords(@Nullable Said said, Map<UUID, Checks.Held> held) {
        if (said == null) return "the check is gone or marked as incorrect";
        if (!said.seen()) return "the newest review did not find it any more";
        if (said.statement() == null) return "the words of the review are gone";
        // Everybody who can read the work reads the comment, so only its author may be named there.
        if (!AUTHOR.equals(said.aboutRole())) return "it is not about the author of the work";
        var now = held.get(said.checkId());
        return now == null || now instanceof Checks.Held.Stands ? null : "the check changed or is gone";
    }

    private @Nullable String refusal(ReviewSnapshot review, long account, Collection<ReviewCheck> rows) {
        if (rows.isEmpty()) return GONE;
        var check = gate.evaluateComposition(review, account, List.copyOf(rows), FeedbackDestination.ON_WORK);
        var reason = check.reason();
        return check.allowed() || reason == null ? null : words(reason);
    }

    /** What the session of the work may know. A setting or an answer of a person reads as every other reason. */
    static String words(FeedbackStopReason reason) {
        return switch (reason) {
            case ITEM_GONE -> "the work is gone";
            case ITEM_CLOSED, ITEM_MERGED, ITEM_STATE_INELIGIBLE ->
                "the practice gives no feedback on work in this state";
            case FEEDBACK_OFF, FEEDBACK_ON_REQUEST, WORK_COPY_OFF, PRACTICE_STOPPED ->
                "the practice gives no feedback on the work";
            case INSTANCE_SILENCED, WORKSPACE_DISABLED, WORKSPACE_DELIVERY_PAUSED ->
                "the workspace sends no feedback now";
            case WORK_CHANGED, ISSUE_SNAPSHOT_CHANGED, SOURCE_BRANCH_MISSING -> "the work changed after the review";
            case UNCORROBORATED -> "Hephaestus could not check whether this version is still current";
            case PRACTICE_CHANGED -> "the practice changed after the review";
            case WORK_AND_PRACTICE_CHANGED, REVIEWED_VERSION_CHANGED -> "it is not proven that the check still holds";
            case CHECK_MARKED_INCORRECT -> "the check is marked as incorrect";
            default -> "it may not be written on the work now";
        };
    }

    private static PinnedPractice practice(ReviewSnapshot review, ReviewCheck check) {
        return review.practices().stream()
                .filter(practice -> practice.practiceId() == check.getPracticeId())
                .findFirst()
                .orElseThrow();
    }

    private static Map<Group, List<EntryKey>> groups(Collection<EntryKey> keys, Map<UUID, Said> said) {
        Map<Group, List<EntryKey>> groups = new LinkedHashMap<>();
        for (EntryKey key : keys) {
            var one = said.get(key.problem());
            if (one != null)
                groups.computeIfAbsent(
                                new Group(one.reviewId(), People.anyAccount(key.person())), group -> new ArrayList<>())
                        .add(key);
        }
        return groups;
    }

    private static UUID checkOf(Map<UUID, Said> said, EntryKey key) {
        return Objects.requireNonNull(said.get(key.problem())).checkId();
    }

    private static List<UUID> problems(Collection<EntryKey> keys) {
        return keys.stream().map(EntryKey::problem).distinct().toList();
    }
}
