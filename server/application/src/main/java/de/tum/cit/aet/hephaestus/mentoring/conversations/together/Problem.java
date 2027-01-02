package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * What the plan last learned about one problem of the item.
 *
 * @param serious severity MAJOR or CRITICAL: a private telling never closes its entry on the work, and a person's
 *     quiet time does not delay it
 * @param where where it is, as the newest review saw it
 * @param names the names in it, of a function, a column or a heading; with {@code where} they show whether a text is
 *     about it
 */
public record Problem(
        UUID id,
        State state,
        int version,
        String revision,
        boolean personal,
        boolean serious,
        List<Where> where,
        List<String> names) {
    public enum State implements Lifecycle<State> {
        OPEN,
        /** Not seen at a later revision. */
        REPAIRED,
        /** Not seen at the same revision. */
        WITHDRAWN;

        private static final Map<State, Set<State>> LEGAL = Map.of(
                OPEN, Set.of(REPAIRED, WITHDRAWN),
                REPAIRED, Set.of(OPEN, WITHDRAWN),
                WITHDRAWN, Set.of());

        @Override
        public boolean canTransitionTo(State next) {
            return Objects.requireNonNull(LEGAL.get(this)).contains(next);
        }
    }
}
