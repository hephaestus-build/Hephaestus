package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import java.util.Set;

/**
 * Answers "will anything ever raise this event here?" — the question that separates a practice
 * which is merely quiet from one that is broken.
 *
 * <p>A event no <em>compiled</em> integration declares it raises is a build-time mistake and must
 * stop a boot. A event no <em>connected</em> integration raises is an ordinary fact about a
 * workspace still onboarding, and the bound practice is merely dormant. Conflating the two either
 * breaks every unconnected workspace or restores the silence this exists to remove.
 *
 * <p>A port so the practices module can ask without importing the integration framework or any
 * vendor.
 */
public interface ItemEventCoverage {
    /**
     * Every event some registered integration declares it raises, irrespective of any workspace's
     * connections. Empty for a event nothing can produce.
     */
    Set<ItemEventName> compiledCoverage();

    Set<ItemEventName> connectedCoverage(long workspaceId);

    Set<IntegrationKind> raisedBy(ItemEventName event);
}
