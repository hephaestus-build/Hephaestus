package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import java.util.Set;

/**
 * An item source that says itself who else wrote the work, or whose {@link #pin} fails for work that No AI leaves no
 * writer of. The work of any other source is its one writer's.
 */
public interface ItemWriterSource extends ItemSource {
    /**
     * Whether anybody but {@code writers} wrote a part of the pinned work. The AI choice of each of the writers refuses
     * its review. It fails with the answer of {@link #pin} where that fails for No AI, so that a refusal looks the same
     * for each choice.
     */
    boolean hasOtherWriters(ItemSnapshot pinned, Set<PersonIdentity> writers);
}
