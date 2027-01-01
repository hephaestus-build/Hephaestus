package de.tum.cit.aet.hephaestus.reviews.checks;

import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Answer;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Coverage;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Gap;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Place;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Proof;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Requirement;
import de.tum.cit.aet.hephaestus.reviews.checks.RunAnswers.Standing;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * Decides what a run changes: which answers come into force, which earlier Checks end, and what stays unchecked. The
 * caller holds the lock of the item, so nothing changes between the decision and its rows.
 */
final class Admission {
    private final RunAnswers run;
    private final long item;
    private final Instant orderedAt;
    private final Instant startedAt;
    private final List<Standing> standing;
    private final BiPredicate<Long, Place> later;

    private final List<Admitted> admitted = new ArrayList<>();
    private final List<End> ended = new ArrayList<>();
    private final List<Move> moved = new ArrayList<>();
    private final List<Unchecked> unchecked = new ArrayList<>();
    private final Map<Long, Integer> notSelected = new HashMap<>();
    private final Set<UUID> followed = new HashSet<>();
    private boolean askAgain;

    /** @param replaces the Check that ended for this one, or null */
    record Admitted(Answer answer, @Nullable UUID replaces, boolean history) {}

    record End(UUID check, String reason) {}

    /** The Check {@code from} goes on as {@code to} at the new place of the same text. */
    record Move(UUID from, UUID to, Place place) {}

    record Unchecked(
            long criterionId,
            Place place,
            @Nullable Requirement requirement,
            String reason,
            @Nullable UUID correctedCheckId) {}

    /** @param askAgain whether the run missed a correction although the work changed too, so the question stays open */
    record Decision(
            List<Admitted> admitted,
            List<End> ended,
            List<Move> moved,
            List<Unchecked> unchecked,
            Map<Long, Integer> notSelected,
            boolean askAgain) {}

    /**
     * @param startedAt when the run got the corrections in force
     * @param later whether a Review that was ordered after this one already decided about the place
     */
    Admission(
            RunAnswers run,
            long item,
            Instant orderedAt,
            Instant startedAt,
            List<Standing> standing,
            BiPredicate<Long, Place> later) {
        this.run = run;
        this.item = item;
        this.orderedAt = orderedAt;
        this.startedAt = startedAt;
        this.standing = List.copyOf(standing);
        this.later = later;
    }

    Decision decide() {
        var asked = new HashSet<Long>();
        for (var coverage : run.coverage()) {
            asked.add(coverage.criterionId());
            decide(coverage);
        }
        for (var old : standing)
            if (!asked.contains(old.criterionId()) && !old.orderedAt().isAfter(orderedAt))
                ended.add(new End(old.id(), "NO_LONGER_ASKED"));
        return new Decision(admitted, ended, moved, unchecked, notSelected, askAgain);
    }

    private void decide(Coverage coverage) {
        long criterion = coverage.criterionId();
        var own = standing.stream()
                .filter(one -> one.criterionId() == criterion)
                .collect(Collectors.groupingBy(Standing::place));
        var moves = coverage.complete() ? moves(coverage, own) : Map.<Place, Standing>of();
        for (var answer : run.answers())
            if (answer.criterionId() == criterion) {
                var before = before(answer, own, moves.get(answer.place()));
                if (before != null) followed.add(before.id());
                decide(answer, before);
            }
        var answered = run.answers().stream()
                .filter(one -> one.criterionId() == criterion)
                .map(Answer::place)
                .collect(Collectors.toSet());
        for (var place : answered) for (var old : own.getOrDefault(place, List.of())) leave(old, place);
        moves.forEach((place, old) -> {
            if (!answered.contains(place) && !late(criterion, place, old)) move(old, place);
        });
        for (var left : coverage.left()) {
            var old = own.getOrDefault(left.place(), List.of());
            if (left.reason() == Gap.NOT_SELECTED && old.isEmpty() && !moves.containsKey(left.place()))
                notSelected.merge(criterion, 1, Integer::sum);
            else
                unchecked.add(new Unchecked(
                        criterion, left.place(), null, left.reason().name(), null));
            for (var one : old)
                if (moved(one) && !late(criterion, left.place(), one)) ended.add(new End(one.id(), "SUBJECT_CHANGED"));
        }
        if (coverage.complete()) {
            var places = new HashSet<>(coverage.places());
            own.forEach((place, all) -> {
                if (places.contains(place) || moves.containsValue(all.getFirst())) return;
                for (var one : all) if (!late(criterion, place, one)) ended.add(new End(one.id(), "SUBJECT_CHANGED"));
            });
        }
    }

    /** The place has its answers, and none of them is about what the earlier one was measured against. */
    private void leave(Standing old, Place place) {
        if (followed.contains(old.id()) || late(old.criterionId(), place, old)) return;
        if (old.corrected() && !old.changed(run.digests(), item)) return;
        ended.add(new End(old.id(), "SUBJECT_CHANGED"));
    }

    private boolean moved(Standing old) {
        var spot = old.place().spot(item);
        return spot != null
                && Standing.differs(old.subjectDigest(), run.digests().get(spot));
    }

    private boolean late(long criterion, Place place, @Nullable Standing old) {
        return later.test(criterion, place) || (old != null && old.orderedAt().isAfter(orderedAt));
    }

    private static @Nullable Standing before(
            Answer answer, Map<Place, List<Standing>> own, @Nullable Standing movedHere) {
        var requirement = answer.requirement();
        return own.getOrDefault(answer.place(), List.of()).stream()
                .filter(one -> requirement == null
                        ? one.requirementKey() == null
                        : requirement.key().equals(one.requirementKey())
                                && Objects.equals(requirement.item(), one.requirementItem()))
                .findFirst()
                .orElse(requirement == null ? movedHere : null);
    }

    /** A place whose key is gone goes on at the one new place with the same text, if each is the only one. */
    private Map<Place, Standing> moves(Coverage coverage, Map<Place, List<Standing>> own) {
        var places = Set.copyOf(coverage.places());
        var gone = new HashMap<String, List<Standing>>();
        own.forEach((place, all) -> {
            var digest = all.getFirst().subjectDigest();
            if (!places.contains(place) && digest != null && all.size() == 1)
                gone.computeIfAbsent(digest, _ -> new ArrayList<>()).add(all.getFirst());
        });
        var fresh = new HashMap<String, List<Place>>();
        for (var place : places) {
            var spot = place.spot(item);
            var digest = spot == null ? null : run.digests().get(spot);
            if (digest != null && !own.containsKey(place))
                fresh.computeIfAbsent(digest, _ -> new ArrayList<>()).add(place);
        }
        var moves = new HashMap<Place, Standing>();
        gone.forEach((digest, old) -> {
            var here = fresh.getOrDefault(digest, List.of());
            if (old.size() == 1 && here.size() == 1) moves.put(here.getFirst(), old.getFirst());
        });
        return moves;
    }

    private void decide(Answer answer, @Nullable Standing before) {
        if (late(answer.criterionId(), answer.place(), before)) {
            admitted.add(new Admitted(answer, null, true));
        } else if (before != null && before.corrected() && stands(answer, before)) {
            var check = before.place().equals(answer.place()) ? before.id() : move(before, answer.place());
            unchecked.add(new Unchecked(
                    answer.criterionId(), answer.place(), answer.requirement(), "CORRECTION_STANDS", check));
        } else {
            if (before != null) ended.add(new End(before.id(), "REPLACED"));
            admitted.add(new Admitted(answer, before == null ? null : before.id(), false));
        }
    }

    /** A person's answer gives way only to work that changed, or to a place that this person did not go by. */
    private boolean stands(Answer answer, Standing correction) {
        boolean changed = correction.changed(run.digests(), item);
        // The run never saw a correction that came after its start, so its answer says nothing about it.
        if (correction.recordedAt().isAfter(startedAt)) {
            askAgain |= changed;
            return true;
        }
        return !changed && (answer.says(correction) || !citesMore(answer, correction));
    }

    private boolean citesMore(Answer answer, Standing correction) {
        return answer.evidence().stream()
                .map(Proof::cited)
                .filter(Objects::nonNull)
                .filter(cited -> !cited.equals(answer.place().spot(item)))
                .anyMatch(cited -> !correction.cited().contains(cited));
    }

    private UUID move(Standing old, Place place) {
        var id = UUID.randomUUID();
        ended.add(new End(old.id(), "REPLACED"));
        moved.add(new Move(old.id(), id, place));
        return id;
    }
}
