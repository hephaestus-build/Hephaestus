package de.tum.cit.aet.hephaestus.work.spi;

import java.util.Set;

/**
 * The repositories of a GitHub App installation that the workspace stopped before an upgrade. A stop outlives the
 * repository's monitor and its mirror.
 */
public interface StoppedRepositories {
    /** The repositories, by GitHub's own id, that the connection must not follow. */
    Set<Long> stopped(long workspaceId, long connectionId);
}
