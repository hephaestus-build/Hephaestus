package de.tum.cit.aet.hephaestus.learning.contract;

import java.util.Collection;
import java.util.List;

/**
 * The published competencies and their material, as another module names them. The caller has bound the workspace. An
 * entry that is missing in an answer does not exist in the workspace, or nobody published it.
 */
public interface LearningEntries {
    /**
     * @param state an archived entry keeps its name where something names it already, and nothing new may name it
     * @param competencies the keys of the competencies in use that this material explains, or none for a competency
     */
    record Entry(
            long id,
            String key,
            LearningKind kind,
            LearningState state,
            String name,
            String summary,
            List<String> competencies) {}

    List<Entry> withKeys(long workspaceId, Collection<String> keys);

    List<Entry> withIds(long workspaceId, Collection<Long> ids);
}
