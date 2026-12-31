package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import java.util.List;
import java.util.Optional;

/** Repository monitors by their own id, for the code of GitHub and GitLab. Shared code asks {@link RepositoryMonitors}. */
public interface RepositoryMonitorSources {
    /** A monitor by the id that a read of its workspace returned. */
    Optional<RepositoryToMonitor> find(long monitorId);

    /** Whether the monitor still exists, as the database holds it now. */
    boolean exists(long monitorId);

    /** The mirrored repositories that a monitor reads. */
    List<Long> sourceRepositoryIds(long monitorId);
}
