package de.tum.cit.aet.hephaestus.context.commands.action;

import de.tum.cit.aet.hephaestus.platform.persistence.TimeOrderedIds;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
@RequiredArgsConstructor
class StoredIssueActions implements IssueActions, IssueRemovals {
    /** A removal ends at its expiry, not after a number of attempts. */
    private static final int REMOVAL_ATTEMPTS = 1_000;

    /** How long a request that left before its lease ended can still take to reach GitHub. */
    private static final Duration GRACE = Duration.ofSeconds(60);

    /** Matches no report, because SQL has no empty list. */
    private static final List<String> NO_REPORT = List.of("");

    private final IssueActionRepository actions;
    private final ObjectMapper mapper;

    @Override
    @Transactional(readOnly = true)
    public Optional<UUID> reportOf(UUID actionId) {
        return actions.reportOf(actionId).map(UUID::fromString);
    }

    @Override
    @Transactional(readOnly = true)
    public List<IssueAction> of(Collection<UUID> reports) {
        if (reports.isEmpty()) return List.of();
        return views(actions.ofReports(texts(reports)));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<IssueAction> lock(Collection<UUID> reports, @Nullable Long accountId) {
        if (reports.isEmpty() && accountId == null) return List.of();
        return views(actions.lock(reports.isEmpty() ? NO_REPORT : texts(reports), accountId));
    }

    @Override
    @Transactional
    public boolean keepPlace(ActionAttempt attempt, @Nullable String place) {
        return actions.keepPlace(attempt.id(), attempt.epoch(), place) == 1;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void keepPlace(ActionCheck check, String place) {
        actions.keepCheckedPlace(check.id(), place);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean replace(IssueAction action, JsonNode payload) {
        return actions.replace(action.id(), mapper.writeValueAsString(payload), GRACE.toSeconds()) == 1;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void remove(IssueAction action, String lane, JsonNode payload, String place, Duration within) {
        actions.remove(action.id(), removal(lane, payload, place, within), GRACE.toSeconds());
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void addRemoval(String key, String lane, JsonNode payload, String place, Duration within) {
        actions.addRemoval(
                TimeOrderedIds.next(),
                key,
                DeliveryKeys.fromIdempotencyKey("task", null, key),
                removal(lane, payload, place, within));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void forget(Collection<UUID> ids) {
        if (!ids.isEmpty()) actions.delete(ids);
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> placesOfRunningRemovals() {
        return actions.placesOfRunningRemovals();
    }

    @Override
    @Transactional(readOnly = true)
    public List<IssueAction> steps(int limit) {
        return views(actions.steps(limit));
    }

    @Override
    @Transactional(readOnly = true)
    public List<IssueAction> stepsAmong(Collection<UUID> ids) {
        return ids.isEmpty() ? List.of() : views(actions.stepsAmong(ids));
    }

    @Override
    @Transactional(readOnly = true)
    public long countSteps() {
        return actions.countSteps();
    }

    @Override
    @Transactional
    public List<UUID> announce(int limit) {
        return actions.announce(limit);
    }

    @Override
    @Transactional
    public Optional<IssueAction> finishStep(UUID id) {
        return actions.finishStep(id).map(StoredIssueActions::view);
    }

    private IssueActionRepository.Removal removal(String lane, JsonNode payload, String place, Duration within) {
        return new IssueActionRepository.Removal(
                lane, mapper.writeValueAsString(payload), place, REMOVAL_ATTEMPTS, within.toSeconds());
    }

    private static List<String> texts(Collection<UUID> ids) {
        return ids.stream().map(UUID::toString).toList();
    }

    private static List<IssueAction> views(List<IssueActionRepository.Row> rows) {
        return rows.stream().map(StoredIssueActions::view).toList();
    }

    private static IssueAction view(IssueActionRepository.Row row) {
        return new IssueAction(
                row.getId(),
                UUID.fromString(row.getReport()),
                row.getKey(),
                Wanted.valueOf(row.getWanted()),
                ActionState.valueOf(row.getState()),
                row.getMayExist(),
                row.getReason() == null ? null : ActionStopReason.valueOf(row.getReason()),
                row.getPlace(),
                row.getCreatedAt(),
                row.getEndedAt());
    }
}
