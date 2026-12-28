package de.tum.cit.aet.hephaestus.practices.contract;

import java.util.Map;
import java.util.Set;

/** Workspace reads for review jobs and steps. */
public interface PracticeVersions {
    Map<Long, VersionFacts> versions(long workspaceId, Set<Long> versionIds);

    Map<Long, String> slugs(long workspaceId, Set<Long> practiceIds);
}
