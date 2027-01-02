package de.tum.cit.aet.hephaestus.context.commands.action;

import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * Carries out one {@link ActionKind}. The executor calls it with no transaction active, and the adapter calls the
 * provider only after {@link ActionAttempt.Fence#beginWrite()} accepted.
 *
 * <p>An adapter whose provider can read back finds an earlier attempt's effect by its marker when
 * {@link ActionAttempt#writeStarted()} is set, before it writes again. An {@link ActionKind#atMostOnce()} kind never
 * sees a started write: the executor ends such an action {@link ActionState#UNCERTAIN} instead. An action past its
 * expiry is taken again only when its write may have started, so such an attempt reads back and does not write again.
 */
public interface ActionAdapter {
    ActionKind kind();

    ActionResult execute(ActionAttempt attempt);

    /**
     * What happens to an action while its workspace is not active. The executor asks before {@link #execute}, again in
     * the write fence, and after an attempt that wrote nothing.
     */
    InactiveWorkspace whileInactive(String idempotencyKey, JsonNode payload);

    /**
     * Whether the source still permits the write that starts now. It runs in the transaction that records the start,
     * before the action is locked, so it reads what is current at that moment. It locks the domain row until that
     * transaction commits, where the domain has one. Returning false withdraws the action.
     *
     * <p>There is no default: an adapter that needs no answer here returns true and says what decides instead.
     *
     * @param writeStarted whether an earlier write of this action may have reached the provider, also one of this
     *     attempt. An adapter that then only reads back behind the fence returns true. An adapter that proved the
     *     earlier write absent, and writes again, checks as for a first write.
     */
    boolean sourceIsCurrent(@Nullable Long workspaceId, JsonNode payload, boolean writeStarted);

    /**
     * Why an admin's switch stops the write that starts now, or null when none does. The executor asks it directly after
     * {@link #sourceIsCurrent} returned true, in the same transaction, and ends the action with the reason. The switch
     * does not change until that transaction ends.
     *
     * <p>There is no default: an adapter whose actions obey no switch says so.
     */
    @Nullable
    ActionStopReason switchedOff(@Nullable Long workspaceId, JsonNode payload, boolean writeStarted);

    /**
     * Reads back the effect of a {@link RestoreTreatment#CHECK} action. It runs with no transaction active,
     * holds no fence and makes no writes. Only a complete read may return {@link CheckResult.Absent}.
     * Return {@link CheckResult.WithFollowUp} when the settle must record data from the read.
     */
    CheckResult check(ActionCheck check);

    /**
     * Locks the domain row that {@link #ended} changes, before the end locks the action, so that a domain change that
     * holds the row and then writes an action never meets an end in a cycle. It takes its locks in the order of {@code
     * docs/contributor/transactions.mdx}, and it calls no provider. The row can be gone.
     *
     * <p>There is no default: an adapter whose end changes no domain row says so.
     */
    void holdOwner(ActionRef action);

    /**
     * Ends the domain row of an action that ended, in the same transaction, whoever ended it: an attempt, expiry or
     * the reaper. It writes to the database only, and never calls a provider. That transaction already holds the row of
     * {@link #holdOwner}, so a step in a transaction of its own would wait for that row until the lock times out.
     */
    void ended(ActionEnded ended);
}
