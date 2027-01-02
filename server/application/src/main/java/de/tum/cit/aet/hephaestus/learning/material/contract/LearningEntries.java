package de.tum.cit.aet.hephaestus.learning.material.contract;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The published competencies and their material, as another module names them. The caller has bound the workspace. An
 * entry that is missing in an answer does not exist in the workspace, or nobody published it.
 */
public interface LearningEntries {
    /**
     * @param state an archived entry keeps its name where something names it already, and nothing new may name it
     * @param versionId the published version whose words the entry shows now
     * @param icon only a competency has an icon and a color
     * @param competencies the keys of the competencies in use that this material explains, or none for a competency
     * @param material the keys of the material in use of this competency, in its order, or none for material
     */
    record Entry(
            long id,
            String key,
            LearningKind kind,
            LearningState state,
            long versionId,
            String name,
            String summary,
            @Nullable String icon,
            @Nullable String color,
            List<String> competencies,
            List<String> material) {}

    /**
     * The words of an entry as they were when something named this version.
     *
     * @param state the state of the entry today
     * @param current whether the entry still shows these words
     */
    record Version(
            long id,
            long entryId,
            String key,
            LearningKind kind,
            LearningState state,
            int number,
            boolean current,
            String name,
            String summary,
            @Nullable String page) {}

    /** @param workspaceSlug the workspace that the competency belongs to */
    record CompetencyName(long id, String workspaceSlug, String key, String name) {}

    List<Entry> withKeys(long workspaceId, Collection<String> keys);

    List<Entry> withIds(long workspaceId, Collection<Long> ids);

    /** The entries that people see: the competencies in their order, then the material by its name. */
    List<Entry> inUse(long workspaceId);

    /** These published versions by their id, also those of an archived entry. A draft is missing. */
    Map<Long, Version> versions(long workspaceId, Collection<Long> versionIds);

    /**
     * The names that these competencies have now, by id, in every workspace of the bound organization. For a person who
     * reads their goals of all workspaces at once, so the caller has bound the person and no workspace.
     */
    Map<Long, CompetencyName> competencyNames(Collection<Long> ids);

    /** The competency with this key. Nobody can delete it until the transaction of the caller ends. */
    Optional<Entry> holdCompetency(long workspaceId, String key);
}
