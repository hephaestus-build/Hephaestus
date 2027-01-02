package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.context.connections.contract.SourceControlContract;

@SourceControlContract
public record MonitoredRepositoryRef(long repositoryItemId, long monitorId, String nameWithOwner) {
    public MonitoredRepositoryRef {
        if (repositoryItemId <= 0 || monitorId <= 0 || nameWithOwner.isBlank())
            throw new IllegalArgumentException("Invalid monitored repository reference");
    }
}
