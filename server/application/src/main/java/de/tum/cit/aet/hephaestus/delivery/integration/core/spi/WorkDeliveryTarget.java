package de.tum.cit.aet.hephaestus.delivery.integration.core.spi;

import java.util.Optional;

/** The provider's durable identity for a workspace item, from the local mirror. */
public interface WorkDeliveryTarget {
    Optional<String> find(long workspaceId, long itemId);
}
