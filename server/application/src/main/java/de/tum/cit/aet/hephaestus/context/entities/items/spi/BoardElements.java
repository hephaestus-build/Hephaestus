package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * The elements of one pinned version of a board, for the review that names the element a citation cites (ADR 0165). The
 * module that stores boards implements it. It keeps its rows and its staged paths: a caller gets immutable spans and
 * identifiers, never a stored row.
 */
public interface BoardElements {
    /** The item kinds whose versions this reads. */
    Set<ItemKind> kinds();

    /** Whether this reads the versions of the item. */
    boolean supports(ItemRef item);

    /**
     * Every element of exactly this version of this board, while the version is available. It is empty when the version
     * is not available or belongs to another board, kind or workspace. Elements never change, so an element read here is
     * the one that the review saw.
     */
    List<ElementSpan> elements(long workspaceId, long boardId, ItemKind kind, UUID versionId);

    /** The key of the board's text that a cited source and path name, as the capture staged it. It reads nothing. */
    Optional<String> snapshotKey(String source, String path);

    /** One element, with the lines of the board's text that hold it. */
    record ElementSpan(String elementId, String kind, String label, int firstLine, int lastLine) {}
}
