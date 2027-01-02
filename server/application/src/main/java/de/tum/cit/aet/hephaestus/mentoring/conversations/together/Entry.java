package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import de.tum.cit.aet.hephaestus.platform.runtime.ContinuingLifecycle;
import de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * One line of the feedback plan as a session reads it.
 *
 * @param elsewhere closed because the same person is told in the other place; it opens again if that text never comes
 */
public record Entry(
        EntryKey key,
        State state,
        @Nullable String held,
        @Nullable String receipt,
        boolean owes,
        boolean tookBack,
        boolean unsure,
        boolean elsewhere,
        @Nullable String reason,
        @Nullable Because because) {
    /** A reason in the work for which a problem is left out of a place. What a person prefers is no such reason. */
    public enum Because {
        FIXED,
        SAID_THERE,
        /** Wrong after a look at the code. */
        WRONG,
    }

    @ContinuingLifecycle("A closed entry can be planned again, and what was said can be taken back.")
    public enum State implements Lifecycle<State> {
        PLANNED,
        SAYING,
        SAID,
        CLOSED;

        private static final Map<State, Set<State>> LEGAL = Map.of(
                PLANNED, Set.of(SAYING, CLOSED),
                SAYING, Set.of(PLANNED, SAID, CLOSED),
                SAID, Set.of(SAYING),
                CLOSED, Set.of(PLANNED, SAYING));

        @Override
        public boolean canTransitionTo(State next) {
            return Objects.requireNonNull(LEGAL.get(this)).contains(next);
        }
    }
}
