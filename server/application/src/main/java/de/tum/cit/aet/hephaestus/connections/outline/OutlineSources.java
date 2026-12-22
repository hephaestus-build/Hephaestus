package de.tum.cit.aet.hephaestus.connections.outline;

import java.util.List;
import java.util.Optional;
import org.springframework.modulith.NamedInterface;

/** The Outline connections of a workspace, without credentials. A row with settings for another tool grants no source. */
@NamedInterface(name = "api", propagate = false)
public interface OutlineSources {
    List<OutlineSource> findActive(long workspaceId);

    /** Includes uninstalled connections for identity and document projection. */
    Optional<OutlineSource> find(long workspaceId, long connectionId);
}
