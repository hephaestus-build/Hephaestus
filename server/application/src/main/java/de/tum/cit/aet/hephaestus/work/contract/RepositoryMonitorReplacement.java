package de.tum.cit.aet.hephaestus.work.contract;

public interface RepositoryMonitorReplacement {
    /**
     * Run in the caller's transaction before removal deletes the old monitor's review scope.
     * The remaining monitor covers what either monitor covered. If the scope omits the old monitor, it stays unchanged.
     */
    void beforeReplacement(long workspaceId, long fromMonitorId, long toMonitorId);
}
