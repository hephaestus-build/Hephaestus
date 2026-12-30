package de.tum.cit.aet.hephaestus.delivery.action.thread;

import de.tum.cit.aet.hephaestus.delivery.action.RestoreScopeRule;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionCheck;
import de.tum.cit.aet.hephaestus.delivery.action.ActionEnded;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionRef;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionState;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.delivery.action.ActionVariants;
import de.tum.cit.aet.hephaestus.delivery.action.CheckResult;
import de.tum.cit.aet.hephaestus.delivery.action.InactiveWorkspace;
import de.tum.cit.aet.hephaestus.delivery.action.ToolActionAdapter;
import de.tum.cit.aet.hephaestus.delivery.contract.MessageOwner;
import de.tum.cit.aet.hephaestus.delivery.spi.ThreadChange;
import de.tum.cit.aet.hephaestus.delivery.spi.ThreadResolutionWriter;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Resolves one thread on the work ({@link #KIND}). Each attempt reads the
 * thread back before it changes it, so an attempt whose write may have started is safe to repeat.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ThreadMessageAdapter implements ToolActionAdapter {
    /**
     * Resolves the provider thread of one posted note when the problems it cites are no longer present. An attempt reads
     * the thread before it writes.
     */
    public static final ActionKind KIND = ActionKind.readBack("WORK_THREAD", "task", RestoreScopeRule.NOT_NEEDED);

    private final ThreadMessages messages;
    private final MessageOwner.Threads owner;
    private final List<ThreadResolutionWriter> writers;
    private final ActiveConnections sources;
    private final ObjectMapper mapper;

    @Override
    public ActionKind kind() {
        return KIND;
    }

    @Override
    public ActionVariants variants() {
        return ActionVariants.one(ThreadMessages.Payload.class);
    }

    /** The additional proof in the write fence checks the ask and holds its row while the write starts. */
    @Override
    public boolean sourceIsCurrent(@Nullable Long workspaceId, JsonNode payload, boolean writeStarted) {
        return true;
    }

    @Override
    public InactiveWorkspace whileInactive(String idempotencyKey, JsonNode payload) {
        return InactiveWorkspace.WAITS;
    }

    @Override
    public boolean toolPaused(@Nullable Long workspaceId, JsonNode payload) {
        long workspace = Objects.requireNonNull(workspaceId);
        var ask = mapper.treeToValue(payload, ThreadMessages.Payload.class);
        return owner.connectionId(workspace, ask.resolutionId())
                .flatMap(id -> sources.findActive(workspace, id))
                .filter(source -> source.has(ConnectionProblemType.PROVIDER_SUSPENDED))
                .isPresent();
    }

    @Override
    public ActionResult execute(ActionAttempt attempt) {
        long workspace = Objects.requireNonNull(attempt.workspaceId());
        var ask = mapper.treeToValue(attempt.payload(), ThreadMessages.Payload.class);
        boolean pending = messages.pending(workspace, ask);
        var cancelled = new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
        if (!pending) return cancelled;
        var destination = owner.place(workspace, ask.resolutionId(), ask.generation(), false);
        if (!(destination instanceof MessageOwner.ThreadPlace place)) {
            if (destination != MessageOwner.Missing.OBSOLETE)
                messages.end(
                        workspace,
                        ask,
                        destination == MessageOwner.Missing.GONE ? MessageOwner.End.GONE : MessageOwner.End.UNAVAILABLE,
                        owner);
            return cancelled;
        }
        var writer = writerFor(place);
        if (writer == null) {
            messages.end(workspace, ask, MessageOwner.End.UNSUPPORTED, owner);
            return new ActionResult.Cancelled(ActionStopReason.NOT_CONFIGURED);
        }
        if (!connected(place, writer)) return new ActionResult.Retry(Duration.ofMinutes(1));
        String actor = writer.actor(place);
        if (actor == null) return new ActionResult.Retry(Duration.ofMinutes(1));
        // A short lease rolls the proof back too. Only a committed owner decision can end the action.
        var refusal = new AtomicReference<ActionResult>(new ActionResult.Abandoned());
        boolean begun = attempt.fence().beginWrite(() -> {
            var permission = messages.begin(ask, place, actor, owner);
            if (permission == MessageOwner.Permission.GO) return true;
            TransactionCallbacks.afterCommit(() -> refusal.set(
                    permission == MessageOwner.Permission.REPLAN
                            ? new ActionResult.Defer(Duration.ofSeconds(1))
                            : cancelled));
            return false;
        });
        if (!begun) return refusal.get();
        var current = owner.current(place);
        if (!(current instanceof MessageOwner.ThreadPlace now)
                || now.connectionId() != place.connectionId()
                || !connected(now, writer)) return new ActionResult.Reread(Duration.ofSeconds(30));
        // A withdrawal after the fence cannot stop the one provider call already in flight.
        var change = writer.resolveThread(now, now.address(), actor);
        return switch (change.outcome()) {
            case DONE -> new ActionResult.Done(null);
            case TRANSIENT -> new ActionResult.Reread(Duration.ofSeconds(30));
            case DEFERRED -> new ActionResult.NotWritten(Duration.ofMinutes(5));
            case TAKEN -> {
                owner.taken(workspace, ask.resolutionId());
                yield cancelled;
            }
            case REPLIED -> {
                messages.end(workspace, ask, MessageOwner.End.REPLIED, owner);
                yield cancelled;
            }
            case GONE -> {
                messages.end(workspace, ask, MessageOwner.End.GONE, owner);
                yield new ActionResult.Failed(ActionStopReason.ABSENT);
            }
            case NOT_OWNED, WRITTEN_BY_ANOTHER_ACCOUNT -> {
                messages.end(
                        workspace,
                        ask,
                        change.outcome() == ThreadChange.Outcome.NOT_OWNED
                                ? MessageOwner.End.UNSUPPORTED
                                : MessageOwner.End.WRITTEN_BY_ANOTHER_ACCOUNT,
                        owner);
                yield new ActionResult.Failed(ActionStopReason.REJECTED);
            }
        };
    }

    private @Nullable ThreadResolutionWriter writerFor(MessageOwner.ThreadPlace place) {
        var matching = writers.stream()
                .filter(writer -> writer.kind().name().equals(place.tool()))
                .toList();
        return matching.size() == 1 ? matching.getFirst() : null;
    }

    private boolean connected(MessageOwner.ThreadPlace place, ThreadResolutionWriter writer) {
        return sources.findActive(place.workspaceId(), place.connectionId())
                .filter(c -> c.connectionId() == place.connectionId()
                        && writer.kind().equals(c.kind())
                        && c.isAt(place.serverUrl())
                        && (place.providerAccountId() == null
                                || place.providerAccountId().equals(c.providerAccountId())))
                .isPresent();
    }

    @Override
    public CheckResult check(ActionCheck check) {
        long workspace = Objects.requireNonNull(check.workspaceId());
        var ask = mapper.treeToValue(check.payload(), ThreadMessages.Payload.class);
        boolean pending = messages.pending(workspace, ask);
        if (!pending) return new CheckResult.Absent();
        var destination = owner.place(workspace, ask.resolutionId(), ask.generation(), true);
        if (destination == MessageOwner.Missing.OBSOLETE) return new CheckResult.Absent();
        if (!(destination instanceof MessageOwner.ThreadPlace place)) return new CheckResult.Unknown();
        var writer = writerFor(place);
        if (writer == null || !connected(place, writer)) return new CheckResult.Unknown();
        var state = writer.readResolved(place, place.address());
        if (state == null) return new CheckResult.Unknown();
        return state ? new CheckResult.Found(null) : new CheckResult.Absent();
    }

    @Override
    public void holdOwner(ActionRef action) {
        messages.hold(
                Objects.requireNonNull(action.workspaceId()),
                ThreadMessages.Payload.from(action.idempotencyKey()).resolutionId(),
                owner);
    }

    @Override
    public void ended(ActionEnded ended) {
        messages.end(
                Objects.requireNonNull(ended.workspaceId()),
                ThreadMessages.Payload.from(ended.idempotencyKey()),
                ended.state() == ActionState.DONE ? MessageOwner.End.DONE : MessageOwner.End.FAILED,
                owner);
    }
}
