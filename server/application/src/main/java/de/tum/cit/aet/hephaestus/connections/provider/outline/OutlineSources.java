package de.tum.cit.aet.hephaestus.connections.provider.outline;

import java.util.List;
import java.util.Optional;

/** The Outline connections of a workspace, without credentials. A row with settings for another tool grants no source. */
public interface OutlineSources {
    List<OutlineSource> findActive(long workspaceId);

    /** Includes uninstalled connections for identity and document projection. */
    Optional<OutlineSource> find(long workspaceId, long connectionId);
}
