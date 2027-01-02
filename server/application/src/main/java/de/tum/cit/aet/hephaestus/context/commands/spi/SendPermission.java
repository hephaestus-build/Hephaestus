package de.tum.cit.aet.hephaestus.context.commands.spi;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionStopReason;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * Whether a message may still leave, and why not. Each module that has a switch for what Hephaestus says implements
 * it and answers for its own switches. The outbox asks when a message is decided, and again in the transaction that
 * starts its write.
 */
public interface SendPermission {
    /** The switches that can keep a message back. */
    @RequiredArgsConstructor
    enum Off {
        ORGANIZATION(ActionStopReason.OFF_FOR_ORGANIZATION),
        WORKSPACE(ActionStopReason.OFF_FOR_WORKSPACE),
        CONNECTION(ActionStopReason.OFF_FOR_CONNECTION),
        REVIEWS(ActionStopReason.REVIEWS_OFF);

        private final ActionStopReason reason;

        /** Why the action then ends. */
        public ActionStopReason reason() {
            return reason;
        }
    }

    /**
     * @param direct whether only one person can read the message
     * @param findings whether the message carries a Finding of a Review
     */
    record Message(long workspaceId, long connectionId, boolean direct, boolean findings) {}

    /**
     * @param off which switch keeps the message back now, or null when it may
     * @param timesOff how often a switch that the message obeys was turned off. A message leaves only while the number
     *     is the one of its decision, so turning a switch on again releases nothing from before
     */
    record Answer(@Nullable Off off, long timesOff) {
        public static final Answer FREE = new Answer(null, 0);

        /** The first reason counts. */
        public Answer and(Answer next) {
            return new Answer(off != null ? off : next.off, timesOff + next.timesOff);
        }

        public Optional<ActionStopReason> refusal() {
            return Optional.ofNullable(off).map(Off::reason);
        }
    }

    /** The switches as they are now. */
    Answer ask(Message message);

    /**
     * The same, and no switch changes until the running transaction ends. A change that runs at the same moment comes
     * before this answer or after the start of the write.
     */
    Answer hold(Message message);

    /** What all of {@code modules} say together. */
    static Answer ask(List<SendPermission> modules, Message message) {
        return modules.stream().map(module -> module.ask(message)).reduce(Answer.FREE, Answer::and);
    }

    /** {@link #hold(Message)} by all of {@code modules} together. */
    static Answer hold(List<SendPermission> modules, Message message) {
        return modules.stream().map(module -> module.hold(message)).reduce(Answer.FREE, Answer::and);
    }
}
