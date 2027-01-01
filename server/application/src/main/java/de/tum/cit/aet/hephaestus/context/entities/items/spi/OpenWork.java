package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;

/**
 * Whether a person can open an item now, exactly as the Work pages decide it. Being an admin does not count.
 *
 * <p>The tool of the item can be asked, so never call it inside a transaction. No answer means no.
 */
public interface OpenWork {
    boolean opens(long workspaceId, PersonAct act, long itemId);
}
