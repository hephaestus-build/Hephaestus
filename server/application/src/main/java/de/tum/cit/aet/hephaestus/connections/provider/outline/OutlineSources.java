package de.tum.cit.aet.hephaestus.connections.provider.outline;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** The Outline connections of a workspace, without credentials. A row with settings for another tool grants no source. */
public interface OutlineSources {
    List<OutlineSource> findActive(long workspaceId);

    /** Includes uninstalled connections for identity and document projection. */
    Optional<OutlineSource> find(long workspaceId, long connectionId);

    /** The connections of every workspace to these origins, in any state, for the export and the erasure of a person. */
    List<OutlineSource> findAt(Collection<String> origins);
}
