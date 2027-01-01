package de.tum.cit.aet.hephaestus.context.commands.declared;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionReceipts.Receipt;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The rows of the proposed actions, as the outbox adapter of the declared actions changes them. */
@Component
@RequiredArgsConstructor
class ToolActionStore {
    private final ToolActionRows rows;
    private final DeclaredActionCatalog catalog;
    private final ObjectProvider<ActionReceipts> receipts;
    private final ObjectProvider<ActionGate> gates;

    /**
     * Whether the write of the action may start. The owner of the sessions decides first, because it locks the work.
     * An erased or ended row withdraws the outbox action.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean mayStart(long workspaceId, String key) {
        return wanted(workspaceId, key);
    }

    Optional<ScopedValue.Carrier> prepare(long workspaceId, String key) {
        return gates.stream()
                .flatMap(gate -> gate.prepare(workspaceId, key).stream())
                .findFirst();
    }

    private boolean wanted(long workspaceId, String key) {
        if (!gates.stream().allMatch(gate -> gate.mayStart(workspaceId, key))) return false;
        return rows.lock(workspaceId, key)
                .filter(action -> action.outcome == ActionOutcome.PENDING)
                .isPresent();
    }

    /** Keeps why the action does not happen, for the receipt that its end writes. */
    @Transactional
    public void note(long workspaceId, String key, String reason) {
        rows.lock(workspaceId, key).ifPresent(action -> action.reason = reason);
    }

    /** Whether an action that prepared its texts may publish them now. It asks what {@link #mayStart} asks. */
    @Transactional
    public boolean mayPublish(long workspaceId, String key) {
        return wanted(workspaceId, key);
    }

    /** Keeps how the tool names what the action wrote, when the outbox row cannot hold it. {@link #end} uses it. */
    @Transactional
    public void wrote(long workspaceId, String key, String nativeId) {
        rows.lock(workspaceId, key)
                .filter(action -> !action.outcome.ended())
                .ifPresent(action -> action.nativeId = nativeId);
    }

    /** Locks the row that {@link #end} changes. The row can be gone. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void hold(long workspaceId, String key) {
        rows.lock(workspaceId, key);
    }

    /**
     * Saves the outcome, marks the earlier action that this one removed or undid, and gives the receipt to the owner
     * of the sessions, all in the transaction that ends the outbox action.
     *
     * @param fallback the reason to record when no attempt left one and the action is not confirmed
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void end(long workspaceId, String key, ActionOutcome outcome, @Nullable String nativeId, String fallback) {
        ToolAction action = rows.lock(workspaceId, key).orElse(null);
        if (action == null || action.outcome.ended()) return;
        boolean confirmed = outcome == ActionOutcome.CONFIRMED;
        @Nullable String reason = confirmed ? null : action.reason == null ? fallback : action.reason;
        action.end(outcome, nativeId, reason, Instant.now());
        if (confirmed && action.targetKey != null) changeTarget(workspaceId, action);
        Receipt receipt = new Receipt(
                workspaceId,
                key,
                IntegrationKind.fromName(action.tool),
                new ActionName(action.name),
                outcome,
                action.nativeId,
                action.reason,
                confirmed
                        ? NativeParts.of(action.nativeId)
                                .map(NativeParts::missing)
                                .orElseGet(List::of)
                        : List.of());
        receipts.stream().forEach(owner -> owner.ended(receipt));
    }

    private void changeTarget(long workspaceId, ToolAction action) {
        ToolAction target =
                rows.lock(workspaceId, Objects.requireNonNull(action.targetKey)).orElse(null);
        if (target == null || target.outcome != ActionOutcome.CONFIRMED) return;
        var change = catalog.find(target.tool, target.name)
                .map(declared -> declared.declaration().change())
                .orElse(ActionDeclaration.Change.NONE);
        ActionName name = new ActionName(action.name);
        if (name.equals(change.remove())) {
            var parts = NativeParts.of(target.nativeId).orElse(null);
            var removed = NativeParts.of(action.nativeId).orElse(null);
            var left = parts == null || removed == null
                    ? null
                    : parts.without(removed.posted()).orElse(null);
            if (left == null) target.outcome = ActionOutcome.REMOVED;
            else target.nativeId = left.nativeId();
        } else if (name.equals(change.undo())) target.outcome = ActionOutcome.UNDONE;
    }
}
