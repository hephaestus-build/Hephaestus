package de.tum.cit.aet.hephaestus.practices.contract;

import java.util.Map;
import java.util.Set;

/** Workspace reads for reviews. */
public interface PracticeVersions {
    Map<Long, String> slugs(long workspaceId, Set<Long> practiceIds);

    /** Unreadable versions are absent. An empty set means a readable version declares no sources. */
    Map<Long, Set<String>> declaredSources(long workspaceId, Set<Long> versionIds);
}
