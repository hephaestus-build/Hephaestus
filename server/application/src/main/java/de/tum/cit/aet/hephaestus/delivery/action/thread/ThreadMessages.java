package de.tum.cit.aet.hephaestus.delivery.action.thread;

import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionRequest;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreScope;
import de.tum.cit.aet.hephaestus.delivery.contract.MessageOwner;
import de.tum.cit.aet.hephaestus.delivery.contract.Messages;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class ThreadMessages implements Messages.Threads {
    /** Each attempt reads the thread back first, so a repeated change is safe. */
    private static final int MAX_ATTEMPTS = 8;

    // The lane also orders actions that were queued before the upgrade.
    private static final String LANE = "feedback-thread:";
    private final ThreadMessageRows rows;
    private final AgentActions actions;
    private final ObjectMapper mapper;
    private final EntityManager entities;

    record Payload(UUID resolutionId, int generation) {
        // An ended action keeps only its key, including the direction after the generation.
        static Payload from(String key) {
            String[] parts = key.split(":", 4);
            return new Payload(UUID.fromString(parts[1]), Integer.parseInt(parts[2]));
        }
    }

    @Override
    public void holdAll(long workspaceId, List<UUID> ids) {
        if (!ids.isEmpty()) rows.holdAll(workspaceId, ids.toArray(UUID[]::new));
    }

    @Override
    public void erase(long workspaceId, List<UUID> ids) {
        if (!ids.isEmpty() && rows.erase(workspaceId, ids.toArray(UUID[]::new)) != ids.size())
            throw new IllegalStateException("A thread lost its message before erasure.");
    }

    @Override
    public Change want(long workspaceId, UUID id, long accountId, boolean resolve, boolean stopped) {
        var row = rows.lock(workspaceId, id).orElse(null);
        boolean created = row == null;
        if (row == null) {
            if (!resolve) return Change.UNCHANGED;
            row = new ThreadMessage(workspaceId, id);
        } else if (!resolve && row.resolveWritten && !Boolean.TRUE.equals(row.reopens)) {
            // GitLab does not identify who reopened a discussion. After a possible resolve we cannot
            // distinguish our own reopen from a person's, so we can only withdraw the pending resolve.
            if (stopped || !row.pending() || !row.resolved()) return Change.UNCHANGED;
            row.generation++;
            actions.withdraw(workspaceId, LANE + id);
            return Change.WITHDRAWN;
        } else if (!stopped && resolve == row.resolved()) {
            return row.pending() ? Change.WAITING : Change.UNCHANGED;
        }
        row.ask(resolve);
        if (created) entities.persist(row);
        String lane = LANE + id;
        actions.withdraw(workspaceId, lane);
        actions.enqueue(ActionRequest.keyedByIdempotency(
                ActionKind.WORK_THREAD,
                workspaceId,
                lane,
                lane + ":" + row.generation + ":" + (resolve ? "RESOLVE" : "REOPEN"),
                mapper.valueToTree(new Payload(id, row.generation)),
                new ActionRequest.Options(accountId, MAX_ATTEMPTS, null, null, RestoreScope.NotNeeded.INSTANCE)));
        return Change.NEW;
    }

    @Override
    public boolean withdrawUnstarted(long workspaceId, UUID id) {
        var row = rows.lock(workspaceId, id).orElseThrow();
        if (!row.pending() || !row.resolved() || row.actor != null || row.resolveWritten) return false;
        row.wanted = null;
        row.generation++;
        actions.withdraw(workspaceId, LANE + id);
        return true;
    }

    @Override
    public Attribution attribute(long workspaceId, UUID id, boolean resolved, @Nullable String actor) {
        var row = rows.lock(workspaceId, id).orElseThrow();
        boolean resembles = row.actor != null && resolved == row.resolved();
        boolean ours = resembles && actor != null && actor.equals(row.actor);
        return new Attribution(ours, row.resolved(), resembles && !ours ? row.provider : null);
    }

    @Override
    public boolean current(long workspaceId, UUID id, int generation) {
        return rows.lock(workspaceId, id).filter(row -> row.current(generation)).isPresent();
    }

    @Transactional(readOnly = true)
    public @Nullable Boolean pending(long workspaceId, Payload ask) {
        return rows.findByWorkspaceIdAndId(workspaceId, ask.resolutionId())
                .filter(row -> row.current(ask.generation()))
                .map(ThreadMessage::resolved)
                .orElse(null);
    }

    public MessageOwner.Permission begin(
            Payload ask,
            MessageOwner.ThreadPlace place,
            boolean reopens,
            String actor,
            boolean resolve,
            MessageOwner.Threads owner) {
        long workspaceId = place.workspaceId();
        var permission = owner.mayGo(workspaceId, ask.resolutionId(), place, resolve, ask.generation());
        if (permission != MessageOwner.Permission.GO) return permission;
        var row = rows.lock(workspaceId, ask.resolutionId()).orElseThrow();
        if (!row.current(ask.generation()) || resolve != row.resolved()) return MessageOwner.Permission.STOP;
        row.begin(place.tool(), reopens, actor);
        return MessageOwner.Permission.GO;
    }

    public void hold(long workspaceId, UUID id, MessageOwner.Threads owner) {
        owner.hold(workspaceId, id);
        rows.lock(workspaceId, id);
    }

    @Transactional
    public void end(long workspaceId, Payload ask, MessageOwner.End end, MessageOwner.Threads owner) {
        UUID id = ask.resolutionId();
        if (!owner.hold(workspaceId, id)) return;
        var row = rows.lock(workspaceId, id).orElse(null);
        if (row == null || !row.current(ask.generation())) return;
        if (end == MessageOwner.End.DONE) row.confirm();
        owner.ended(workspaceId, id, row.resolved(), end);
    }
}
