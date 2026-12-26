package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionCheck;
import de.tum.cit.aet.hephaestus.delivery.action.ActionState;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.delivery.action.IssueActions;
import de.tum.cit.aet.hephaestus.delivery.action.IssueRemovals;
import de.tum.cit.aet.hephaestus.delivery.action.Wanted;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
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

    /** An action of the report that holds this place. */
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
        return action;
    }

    /** An action that a restore holds: its write may have run after the backup, which has no place for it. */
    IssueAction addHeld(UUID report, String key, Instant at) {
        var action = add(report, key, Wanted.PRESENT, ActionState.ADMITTED, null, at);
        rows.put(action.id(), copy(action, action.wanted(), action.state(), true, null));
        return get(action.id());
    }

    /** Ends an action, which keeps its place when the end names none. */
    IssueAction end(UUID id, ActionState state, ActionStopReason reason, @Nullable String place, Instant at) {
        var old = get(id);
        rows.put(
                id,
                new IssueAction(
                        id,
                        old.report(),
                        old.key(),
                        old.wanted(),
                        state,
                        old.mayExist() || place != null,
                        reason,
                        place == null ? old.place() : place,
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
        return keep(attempt.id(), place);
    }

    @Override
    public void keepPlace(ActionCheck check, String place) {
        keep(check.id(), place);
    }

    private boolean keep(UUID id, @Nullable String place) {
        return rows.computeIfPresent(
                        id,
                        (_, old) -> copy(
                                old,
                                old.wanted(),
                                old.state(),
                                old.mayExist() || (place != null && old.wanted() == Wanted.PRESENT),
                                place))
                != null;
    }

    @Override
    public boolean replace(IssueAction action, JsonNode payload) {
        var old = rows.get(action.id());
        if (old == null || old.wanted() != Wanted.PRESENT || old.endedAt() != null) return false;
        rows.put(old.id(), copy(old, old.wanted(), ActionState.ADMITTED, old.mayExist(), old.place()));
        return true;
    }

    @Override
    public void remove(IssueAction action, String lane, JsonNode payload, String place, Duration within) {
        rows.computeIfPresent(
                action.id(),
                (_, old) -> copy(
                        old,
                        Wanted.GONE,
                        ActionState.ADMITTED,
                        old.mayExist(),
                        Objects.requireNonNullElse(old.place(), place)));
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

    private static IssueAction copy(
            IssueAction old, Wanted wanted, ActionState state, boolean mayExist, @Nullable String place) {
        return new IssueAction(
                old.id(),
                old.report(),
                old.key(),
                wanted,
                state,
                mayExist,
                wanted == old.wanted() ? old.reason() : null,
                place,
                old.createdAt(),
                wanted == old.wanted() ? old.endedAt() : null);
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
