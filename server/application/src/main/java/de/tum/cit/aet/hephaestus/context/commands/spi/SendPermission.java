package de.tum.cit.aet.hephaestus.context.commands.spi;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionStopReason;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Whether a message may still leave, and why not. Each module that has a switch for what Hephaestus says implements
 * it and answers for its own switches. The outbox asks when a message is decided, and again in the transaction that
 * starts its write.
 */
public interface SendPermission {
    /**
     * @param direct whether only one person can read the message
     * @param findings whether the message carries a Finding of a Review
     */
    record Message(long workspaceId, long connectionId, boolean direct, boolean findings) {}

    /**
     * @param off why the message may not leave now, or null when it may
     * @param timesOff how often a switch that the message obeys was turned off. A message leaves only while the number
     *     is the one of its decision, so turning a switch on again releases nothing from before
     */
    record Answer(@Nullable ActionStopReason off, long timesOff) {
        public static final Answer FREE = new Answer(null, 0);

        /** The first reason counts. */
        public Answer and(Answer next) {
            return new Answer(off != null ? off : next.off, timesOff + next.timesOff);
        }

        public Optional<ActionStopReason> refusal() {
            return Optional.ofNullable(off);
        }
    }

    /** The switches as they are now. */
    Answer ask(Message message);

    /**
     * The same, and no switch changes until the running transaction ends. A change that runs at the same moment comes
     * before this answer or after the start of the write.
     */
    Answer hold(Message message);
}
