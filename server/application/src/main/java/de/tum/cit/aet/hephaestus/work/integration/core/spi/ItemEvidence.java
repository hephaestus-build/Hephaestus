package de.tum.cit.aet.hephaestus.work.integration.core.spi;

import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import java.util.HashSet;
import java.util.Set;

/**
 * What a capture of one item kind holds about the item itself.
 *
 * @param recordSchemaResource the schema of the kind's record
 * @param recordSource the source whose capture holds the record. Every practice's inputs carry the record, so every
 *     capture of an item reads this source, whatever its practices declare.
 * @param itemSources the record source and the parts of the item itself that a capture can read whole, such as files
 *     submitted with it. Other work that explains the item, such as a linked issue or the repository around a change,
 *     is context.
 */
public record ItemEvidence(String recordSchemaResource, SourceKind recordSource, Set<SourceKind> itemSources) {
    public ItemEvidence {
        var sources = new HashSet<>(itemSources);
        sources.add(recordSource);
        itemSources = Set.copyOf(sources);
    }

    /** The record is the only part of the item that a capture can read whole. */
    public static ItemEvidence record(String recordSchemaResource, SourceKind recordSource) {
        return new ItemEvidence(recordSchemaResource, recordSource, Set.of());
    }
}
