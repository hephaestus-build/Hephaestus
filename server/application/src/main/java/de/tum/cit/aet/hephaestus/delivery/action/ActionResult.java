package de.tum.cit.aet.hephaestus.delivery.action;

import java.time.Duration;
import org.jspecify.annotations.Nullable;

/** What one attempt found out. The executor records it with a compare-and-set on the attempt's lease. */
public sealed interface ActionResult {

    /** The provider confirmed the effect. */
    record Done(@Nullable String readbackRef, @Nullable String providerObjectId) implements ActionResult {
        public Done(@Nullable String readbackRef) {
            this(readbackRef, readbackRef);
        }
    }

    /**
     * The provider proved that it holds nothing from this attempt, and a later attempt may succeed. The action waits
     * {@code after} and runs again, or ends at its last attempt: {@link ActionStopReason#ATTEMPTS_EXHAUSTED}, or {@link
     * ActionState#UNCERTAIN} when an earlier attempt may have written.
     */
    record Retry(Duration after) implements ActionResult {}

    /**
     * No call of this attempt changed anything: the provider refused its one write, as a rate limit does, or the write
     * never left. The attempt does not count. An attempt whose earlier call went out answers {@link Defer}.
     */
    record NotWritten(Duration after) implements ActionResult {}

    /**
     * Not now: a pace, or a workspace that is not active. The attempt does not count. When a write may have reached the
     * provider, the action keeps its fence, and the attempt after the wait reads back first.
     */
    record Defer(Duration after) implements ActionResult {}

    /**
     * The provider paused the access to the tool that the action writes to. It waits as after {@link Defer}, and the
     * wait does not use up the time in which its first write may start, nor that of the actions behind it in its lane.
     */
    record ToolPaused(Duration after) implements ActionResult {}

    /**
     * The write may have reached the provider, and the provider can be read back. The action keeps its fence and is
     * taken again after {@code after}; that attempt reads back by the action's marker before it writes again. At its
     * last attempt the action ends {@link ActionState#UNCERTAIN}.
     */
    record Reread(Duration after) implements ActionResult {}

    /**
     * A complete read proves that the effect of an earlier write does not exist, so the action may write again. {@link
     * MessageRule} accepts it only for the kinds where such a read is a proof. For any other kind it is a {@link Reread}.
     *
     * @param counts whether the read spends the attempt
     */
    record Absent(Duration after, boolean counts) implements ActionResult {}

    /** The effect may exist. Nothing will send it again. */
    record Uncertain(ActionStopReason reason) implements ActionResult {}

    /** The provider refused, or nobody can receive it. Nothing was written. */
    record Failed(ActionStopReason reason) implements ActionResult {}

    /** Nothing was written, and nothing should be. */
    record Cancelled(ActionStopReason reason, @Nullable Enum<?> decision) implements ActionResult {
        public Cancelled(ActionStopReason reason) {
            this(reason, null);
        }
    }

    /** The fence refused: another holder or a cancellation owns the action now. The executor writes nothing. */
    record Abandoned() implements ActionResult {}
}
