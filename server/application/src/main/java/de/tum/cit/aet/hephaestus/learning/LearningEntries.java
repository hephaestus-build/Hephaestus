package de.tum.cit.aet.hephaestus.learning;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * The published outcomes, activities and resources, as another module names them. The caller has bound the workspace.
 * An entry that is missing in an answer does not exist in the workspace, or nobody published it.
 */
@NamedInterface(name = "entries", propagate = false)
public interface LearningEntries {
    /**
     * @param state an archived entry keeps its name where something names it already, and nothing new may name it
     * @param versionId the published version whose words the entry shows now
     * @param icon only a competency has an icon and a color
     * @param helpsWith the keys of the entries in use that this one helps with
     * @param helpedBy the keys of the entries in use that help with this one, in their order
     */
    @NamedInterface(name = "entries", propagate = false)
    record Entry(
            long id,
            String key,
            LearningType type,
            LearningState state,
            long versionId,
            String name,
            String summary,
            @Nullable String icon,
            @Nullable String color,
            List<String> helpsWith,
            List<String> helpedBy) {}

    /**
     * The words of an entry as they were when something named this version.
     *
     * @param state the state of the entry today
     * @param current whether the entry still shows these words
     * @param source only of a resource. A place in an item is not here: only the page of the entry opens it, with the
     *     access of its reader
     */
    @NamedInterface(name = "entries", propagate = false)
    record Version(
            long id,
            long entryId,
            String key,
            LearningType type,
            LearningState state,
            int number,
            boolean current,
            String name,
            String summary,
            @Nullable String page,
            @Nullable String doneWhen,
            @Nullable Integer minutes,
            @Nullable LearningSource source,
            @Nullable String webAddress) {}

    @NamedInterface(name = "entries", propagate = false)
    record OutcomeName(long id, String key, LearningType type, String name) {}

    List<Entry> withKeys(long workspaceId, Collection<String> keys);

    List<Entry> withIds(long workspaceId, Collection<Long> ids);

    /** The entries that people see: the competencies in their order, the learning outcomes, activities and resources. */
    List<Entry> inUse(long workspaceId);

    /** These published versions by their id, also those of an archived entry. A draft is missing. */
    Map<Long, Version> versions(long workspaceId, Collection<Long> versionIds);

    /**
     * The outcomes in use that evidence counts for, by the entry that a criterion or a Finding names: the outcome itself,
     * the outcomes that a named activity or resource helps with directly, and the competencies of each learning outcome
     * among them. Evidence never counts for an outcome that only an activity of a named resource helps with, because
     * nobody linked the two.
     */
    Map<Long, Set<Long>> outcomes(long workspaceId, Collection<Long> named);

    /**
     * The activities and resources to offer beside evidence that names these entries, the closest first: those of a
     * named practice, then those of its learning outcomes, then those of its competencies.
     */
    List<Entry> offers(long workspaceId, Collection<Long> named);

    /**
     * The names that these outcomes have now, by id, in every workspace of the bound organization. For a person who
     * reads their goals of all workspaces at once, so the caller has bound the person and no workspace.
     */
    Map<Long, OutcomeName> outcomeNames(Collection<Long> ids);

    /** The competency or learning outcome with this key. Nobody can delete it until the caller's transaction ends. */
    Optional<Entry> holdOutcome(long workspaceId, String key);
}
