package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;

/**
 * What a capture of one item kind holds about the item itself.
 *
 * @param recordSchemaResource the schema of the kind's record
 * @param recordSource the source whose capture holds the record. Every practice's inputs carry the record, so every
 *     capture of an item reads this source, whatever its practices declare.
 */
public record ItemEvidence(String recordSchemaResource, SourceKind recordSource) {}
