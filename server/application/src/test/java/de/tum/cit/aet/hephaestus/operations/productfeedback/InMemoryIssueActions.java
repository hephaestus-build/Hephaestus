package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionCheck;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionState;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.commands.action.IssueActions;
import de.tum.cit.aet.hephaestus.context.commands.action.IssueRemovals;
import de.tum.cit.aet.hephaestus.context.commands.action.Wanted;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** The issue actions of a unit test, without locks and leases: the database tests own those. */
final class InMemoryIssueActions implements IssueActions, IssueRemovals {
    private final Map<UUID, IssueAction> rows = new LinkedHashMap<>();
    /** What the columns {@code seen}, {@code write_started_at} and {@code restore_outcome} say of a row. */
    private final Map<UUID, Facts> facts = new HashMap<>();

    /** The rule of the column {@code mayExist} in {@code IssueActionRepository}. */
    private record Facts(boolean seen, boolean marked, boolean held) {
        static final Facts NONE = new Facts(false, false, false);

        boolean mayExist(@Nullable String place, @Nullable Instant endedAt) {
            return (place != null && (seen || (endedAt == null && marked))) || held;
        }
    }

    /** An action of the report. With a place, its issue may exist. */
    IssueAction add(UUID report, String key, Wanted wanted, ActionState state, @Nullable String place, Instant at) {
        boolean ended = state != ActionState.ADMITTED && state != ActionState.EXECUTING;
        var action = new IssueAction(
                UUID.randomUUID(),
                report,
                key,
                wanted,
                state,
                place != null,
                state == ActionState.DONE ? ActionStopReason.COMPLETED : null,
                place,
                at,
                ended ? at : null);
        rows.put(action.id(), action);
        facts.put(action.id(), new Facts(place != null, false, false));
        return action;
    }

    /** An action that a restore holds: its write may have run after the backup, which has no place for it. */
    IssueAction addHeld(UUID report, String key, Instant at) {
        var action = add(report, key, Wanted.PRESENT, ActionState.ADMITTED, null, at);
        return put(action, action.wanted(), action.state(), new Facts(false, false, true), null);
    }

    /** Ends an action, which keeps its place when the end names none. */
    IssueAction end(UUID id, ActionState state, ActionStopReason reason, @Nullable String place, Instant at) {
        var old = get(id);
        var before = facts.getOrDefault(id, Facts.NONE);
        var after = new Facts(
                before.seen() || state == ActionState.DONE || state == ActionState.UNCERTAIN, before.marked(), false);
        String kept = place == null ? old.place() : place;
        facts.put(id, after);
        rows.put(
                id,
                new IssueAction(
                        id,
                        old.report(),
                        old.key(),
                        old.wanted(),
                        state,
                        after.mayExist(kept, at),
                        reason,
                        kept,
                        old.createdAt(),
                        at));
        return get(id);
    }

    IssueAction get(UUID id) {
        return Objects.requireNonNull(rows.get(id));
    }

    /** The removals, oldest first. */
    List<IssueAction> removals() {
        return rows.values().stream()
                .filter(action -> action.wanted() == Wanted.GONE)
                .toList();
    }

    @Override
    public Optional<UUID> reportOf(UUID actionId) {
        return Optional.ofNullable(rows.get(actionId)).map(IssueAction::report);
    }

    @Override
    public List<IssueAction> of(Collection<UUID> reports) {
        return rows.values().stream()
                .filter(action -> reports.contains(action.report()))
                .toList();
    }

    @Override
    public List<IssueAction> lock(Collection<UUID> reports, @Nullable Long accountId) {
        return of(reports);
    }

    @Override
    public boolean keepPlace(ActionAttempt attempt, @Nullable String place) {
        var old = rows.get(attempt.id());
        if (old == null) return false;
        var before = facts.getOrDefault(old.id(), Facts.NONE);
        // The fence marks the write in the same transaction. A removal also keeps a place before its write.
        boolean marked = before.marked() || old.wanted() == Wanted.PRESENT;
        put(old, old.wanted(), old.state(), new Facts(before.seen(), marked, before.held()), place);
        return true;
    }

    @Override
    public void keepPlace(ActionCheck check, String place) {
        var old = rows.get(check.id());
        if (old != null) put(old, old.wanted(), old.state(), facts.getOrDefault(old.id(), Facts.NONE), place);
    }

    @Override
    public boolean replace(IssueAction action, JsonNode payload) {
        var old = rows.get(action.id());
        if (old == null || old.wanted() != Wanted.PRESENT || old.endedAt() != null) return false;
        var before = facts.getOrDefault(old.id(), Facts.NONE);
        put(
                old,
                old.wanted(),
                ActionState.ADMITTED,
                new Facts(before.seen() || before.marked(), false, before.held()),
                old.place());
        return true;
    }

    @Override
    public void remove(IssueAction action, String lane, JsonNode payload, String place, Duration within) {
        var old = rows.get(action.id());
        if (old == null) return;
        var before = facts.getOrDefault(old.id(), Facts.NONE);
        boolean seen = before.seen() || (old.endedAt() == null && before.marked()) || before.held();
        put(
                old,
                Wanted.GONE,
                ActionState.ADMITTED,
                new Facts(seen, false, false),
                Objects.requireNonNullElse(old.place(), place));
    }

    @Override
    public void addRemoval(String key, String lane, JsonNode payload, String place, Duration within) {
        if (rows.values().stream().noneMatch(action -> action.key().equals(key))) {
            var report = UUID.fromString(lane.split(":", -1)[1]);
            var action = new IssueAction(
                    UUID.randomUUID(),
                    report,
                    key,
                    Wanted.GONE,
                    ActionState.ADMITTED,
                    false,
                    null,
                    place,
                    Instant.now(),
                    null);
            rows.put(action.id(), action);
        }
    }

    private IssueAction put(IssueAction old, Wanted wanted, ActionState state, Facts after, @Nullable String place) {
        Instant endedAt = wanted == old.wanted() ? old.endedAt() : null;
        var action = new IssueAction(
                old.id(),
                old.report(),
                old.key(),
                wanted,
                state,
                after.mayExist(place, endedAt),
                wanted == old.wanted() ? old.reason() : null,
                place,
                old.createdAt(),
                endedAt);
        facts.put(old.id(), after);
        rows.put(old.id(), action);
        return action;
    }

    @Override
    public void forget(Collection<UUID> ids) {
        ids.forEach(rows::remove);
    }

    @Override
    public List<String> placesOfRunningRemovals() {
        var places = new ArrayList<String>();
        for (var action : removals()) {
            if (action.endedAt() == null) {
                places.add(Objects.requireNonNull(action.place()));
            }
        }
        return places;
    }

    @Override
    public List<IssueAction> steps(int limit) {
        return removals().stream()
                .filter(action -> action.endedAt() != null)
                .limit(limit)
                .toList()
                .reversed();
    }

    @Override
    public List<IssueAction> stepsAmong(Collection<UUID> ids) {
        return steps(Integer.MAX_VALUE).stream()
                .filter(step -> ids.contains(step.id()))
                .toList();
    }

    @Override
    public long countSteps() {
        return steps(Integer.MAX_VALUE).size();
    }

    @Override
    public List<UUID> announce(int limit) {
        throw new UnsupportedOperationException("The database owns the mail time");
    }

    @Override
    public Optional<IssueAction> finishStep(UUID id) {
        return stepsAmong(List.of(id)).stream().findFirst().map(step -> Objects.requireNonNull(rows.remove(step.id())));
    }
}
