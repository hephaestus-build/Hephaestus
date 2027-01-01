package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.util.List;
import java.util.Map;

/** Reads the layout and the nodes that the sender selected on a board. */
public interface BoardIndexer extends SnapshotIndexer {
    List<FigJamSectionDTO> sections(byte[] normalized);

    /** An omitted node type has no count. */
    record Selection(SnapshotBoard board, Map<String, Map<String, Integer>> nodeTypes) {}

    Selection selection(byte[] normalized);
}
