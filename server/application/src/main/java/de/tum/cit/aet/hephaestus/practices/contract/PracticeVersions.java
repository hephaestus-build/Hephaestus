package de.tum.cit.aet.hephaestus.practices.contract;

import java.util.Map;
import java.util.Set;

/** Workspace reads for review jobs. */
public interface PracticeVersions {
    Map<Long, String> slugs(long workspaceId, Set<Long> practiceIds);
}
