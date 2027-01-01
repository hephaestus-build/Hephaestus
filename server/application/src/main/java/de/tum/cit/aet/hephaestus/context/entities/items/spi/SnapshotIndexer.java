package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.util.Optional;
import java.util.Set;

/**
 * Reads one normalizer's submitted documents into citable elements. It is the only part of a board review that knows the
 * tool a snapshot came from: the stored version, the review, its observations and their delivery see elements.
 */
public interface SnapshotIndexer {
    /** The item kinds whose snapshots this indexer reads. */
    Set<ItemKind> kinds();

    /** The normalizer and its version, such as {@code figma-selection/1}. */
    String normalizer();

    /**
     * The same bytes give the same elements in the same order. The caller never accepts elements that a client made.
     *
     * @throws SnapshotRefusedException when this indexer cannot read the whole document; nothing is then stored
     */
    SnapshotIndex index(byte[] normalized);

    /**
     * The board's structure for practice scripts, with the ids that {@link #index} gives, or empty when this normalizer
     * gives none.
     *
     * @throws SnapshotRefusedException when {@link #index} refuses the same bytes
     */
    default Optional<SnapshotBoard> board(byte[] normalized) {
        return Optional.empty();
    }
}
