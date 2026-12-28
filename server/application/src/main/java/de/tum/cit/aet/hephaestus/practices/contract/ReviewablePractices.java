package de.tum.cit.aet.hephaestus.practices.contract;

import java.util.Map;
import java.util.Set;

public interface ReviewablePractices {
    /** Reads the named versions in the workspace. Omits missing versions and versions this release cannot read. */
    Map<Long, VersionContent> contents(long workspaceId, Set<Long> versionIds);
}
