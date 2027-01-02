package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import java.util.HashSet;
import java.util.Map;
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
 * @param linkedIssueSources sources that can report an unread issue for this item
 * @param ordinaryGaps for each source that can leave out the words of a person who refuses AI processing, a limitation
 *     code that the source also gives for another reason. A reader of a result sees that code in place of the refusal.
 *     A source that is not here reads as a part of the work.
 */
public record ItemEvidence(
        String recordSchemaResource,
        SourceKind recordSource,
        Set<SourceKind> itemSources,
        Set<SourceKind> linkedIssueSources,
        Map<SourceKind, String> ordinaryGaps) {
    public ItemEvidence {
        linkedIssueSources = Set.copyOf(linkedIssueSources);
        var sources = new HashSet<>(itemSources);
        sources.add(recordSource);
        itemSources = Set.copyOf(sources);
        ordinaryGaps = Map.copyOf(ordinaryGaps);
    }

    /** No source of the item reports an unread issue, or leaves out words of a person who refuses AI processing. */
    public ItemEvidence(String recordSchemaResource, SourceKind recordSource, Set<SourceKind> itemSources) {
        this(recordSchemaResource, recordSource, itemSources, Set.of(), Map.of());
    }

    /** The record is the only part of the item that a capture can read whole. */
    public static ItemEvidence record(String recordSchemaResource, SourceKind recordSource) {
        return new ItemEvidence(recordSchemaResource, recordSource, Set.of());
    }
}
