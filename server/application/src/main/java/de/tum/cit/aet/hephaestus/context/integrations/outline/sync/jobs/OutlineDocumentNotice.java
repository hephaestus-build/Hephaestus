package de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * What an Outline delivery says about a document: where it is and when it changed. The delivery that Hephaestus keeps has
 * no title, author or text, so whoever needs one of them asks Outline.
 *
 * @param updatedAt orders the delivery against the mirrored document. Without it, the delivery proves no state.
 */
public record OutlineDocumentNotice(
        @Nullable String collectionId,
        @Nullable Instant updatedAt,
        @Nullable Instant archivedAt) {}
