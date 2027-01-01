package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/** The rows behind many items of one source-control tool at once, under the rules of {@link ToolStoredWork}. */
public interface ToolStoredSources {
    /** The issues, changes and submitted reviews with these ids. */
    List<StoredSource> sources(Collection<Long> ids);

    /** The issue or the change with this number, if the tool did not delete it. */
    Optional<Long> numbered(long repositoryId, ItemKind kind, int number);

    /** The issues or the changes of a repository that the tool did not delete, the oldest first. */
    List<Long> live(long repositoryId, ItemKind kind);
}
