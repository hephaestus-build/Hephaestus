package de.tum.cit.aet.hephaestus.context.queries;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import java.util.Collection;
import java.util.Map;

/** The work that a person may see in a conversation or other shared view. */
@FunctionalInterface
public interface VisibleWork {
    /**
     * Items that another read found, as the reader may see them now. An item that they may not open is absent. One call
     * asks each tool once, so pass all items of an answer together.
     */
    Map<Long, AdmittedWorkItemDTO> shown(long workspaceId, PersonAct act, Collection<Long> ids);
}
