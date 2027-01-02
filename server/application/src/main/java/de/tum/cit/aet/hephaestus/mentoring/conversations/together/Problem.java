package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import de.tum.cit.aet.hephaestus.platform.runtime.ContinuingLifecycle;
import de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * What the plan last learned about one point of the item: a problem, or something that the person did well.
 *
 * @param id the lasting id of its Finding
 * @param serious severity MAJOR or CRITICAL: a private telling never closes its entry on the work, and a person's
 *     quiet time does not delay it
 * @param strength something that the person did well. It never starts a text: it stands beside another point, or answers the
 *     person
 * @param where where it is, as the newest review saw it
 * @param names the names in it, of a function, a column or a heading; with {@code where} they show whether a text is
 *     about it
 */
public record Problem(
        UUID id,
        State state,
        int version,
        String revision,
        boolean serious,
        boolean strength,
        List<Where> where,
        List<String> names) {
    @ContinuingLifecycle("A later review, or a decision about a dispute, can find that the problem is there after all.")
    public enum State implements Lifecycle<State> {
        OPEN,
        /** Not seen at a later revision. */
        REPAIRED,
        /** It was never right. */
        WITHDRAWN,
        /** The place that it is about changed or is gone, and no review judged it again. So nobody knows. */
        LAPSED;

        private static final Map<State, Set<State>> LEGAL = Map.of(
                OPEN, Set.of(REPAIRED, WITHDRAWN, LAPSED),
                REPAIRED, Set.of(OPEN, WITHDRAWN),
                WITHDRAWN, Set.of(OPEN),
                LAPSED, Set.of(OPEN, REPAIRED, WITHDRAWN));

        /** Whether what was said about it still needs words. What was right when it was told needs none. */
        boolean owesWords() {
            return this == OPEN || this == WITHDRAWN;
        }

        @Override
        public boolean canTransitionTo(State next) {
            return Objects.requireNonNull(LEGAL.get(this)).contains(next);
        }
    }
}
