package de.tum.cit.aet.hephaestus.context.commands.declared;

import java.util.Optional;

/**
 * Decides, right before a write to a tool starts, whether a proposed action is still wanted. The owner of the sessions
 * implements it, for example because news on the work arrived after the action was proposed.
 */
public interface ActionGate {
    default Optional<ScopedValue.Carrier> prepare(long workspaceId, String key) {
        return Optional.empty();
    }

    /**
     * Hephaestus asks before each start of a write, also before a new try after one that wrote nothing. It does not ask
     * while an earlier write waits for its proof. An action that prepares its texts first is asked for a second time, right
     * before it publishes them. The call runs in the transaction that saves the start, before any
     * other lock of the action, so the owner can lock the work first. If that transaction rolls back, nothing starts.
     *
     * <p>An exception says that the owner cannot decide now, for example while the workspace changes. Nothing is written,
     * and Hephaestus asks again later without spending an attempt.
     *
     * @param key the key under which the action was proposed. The server also takes actions back under keys of its own
     *     ({@link DeclaredActions#takesBack}), and the owner lets them start. An action whose own record the owner no
     *     longer has, for example after an erasure, does not start
     * @return false to end the action as {@link ActionOutcome#NOT_ATTEMPTED}. This transaction then rolls back with
     *     every change of the owner in it, and the owner learns the end through {@link ActionReceipts}
     */
    boolean mayStart(long workspaceId, String key);
}
