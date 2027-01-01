package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.context.access.spi.ItemSourceAccess;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import java.util.Map;
import java.util.Set;

/** The access to items that have a part with authors of its own, who can withhold that part. */
public interface PartlyWrittenItems extends ItemSourceAccess {
    /**
     * The ids of the items whose part that {@link #partlyWithheld} is about has the person as an author, by workspace.
     */
    Map<Long, Set<Long>> itemsPartlyWrittenBy(PersonScope person);
}
