package de.tum.cit.aet.hephaestus.mentor.advice;

import de.tum.cit.aet.hephaestus.platform.runtime.ContinuingLifecycle;
import de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Whether the mentor keeps an entry of a team's guidance. */
@ContinuingLifecycle("A retired entry stays the one entry for its team and practice; the next revision reopens it.")
public enum AdviceState implements Lifecycle<AdviceState> {
    /** The entry shows its latest revision, unless its evidence is gone. */
    CURRENT,
    /** The mentor retired it with a reason. A later revision makes it current again. */
    RETIRED;

    private static final Map<AdviceState, Set<AdviceState>> LEGAL = Map.of(
            // CURRENT -> CURRENT is a new revision of a current entry.
            CURRENT, Set.of(CURRENT, RETIRED),
            RETIRED, Set.of(CURRENT));

    @Override
    public boolean canTransitionTo(AdviceState next) {
        return Objects.requireNonNull(LEGAL.get(this)).contains(next);
    }
}
