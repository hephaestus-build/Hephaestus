package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.util.Map;
import java.util.Set;

/**
 * An item source that says itself who else wrote the work, or whose {@link #pin} fails for work that No AI leaves no
 * writer of. The work of any other source is its one writer's.
 */
public interface ItemWriterSource extends WorkPins {
    /**
     * Whether anybody but {@code writers} wrote a part of the pinned work. The AI choice of each of the writers refuses
     * its review. It fails with the answer of {@link #pin} where that fails for No AI, so that a refusal looks the same
     * for each choice.
     */
    boolean hasOtherWriters(ItemSnapshot pinned, Set<PersonIdentity> writers);

    /**
     * The state of the work as it is now, for a person who may read the work here. It does not ask anybody's AI choice:
     * what a person set for themselves is private (ADR 0125 decision 1), and this answer must not change with it. Work
     * that is gone, or whose connection ended, fails as {@link #pin} does.
     */
    Map<String, String> currentState(ItemRef item);
}
