package de.tum.cit.aet.hephaestus.connections.contract.outline;

import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Access;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Reads with the grant of one server. Only a job waits for a short limit inside a call. */
public interface OutlineContent {
    /**
     * Reads each page or fails, except for the bounded picker. A collection can move past the offset during the read.
     * Its absence does not prove a deletion.
     */
    Catalog catalog(Access access, CatalogMode mode);

    Deletion collectionDeleted(Access access, String id, Mode mode);

    Content text(Access access, Part part, String id, Mode mode);

    enum Part {
        DOCUMENTS,
        ARCHIVE,
        TREE,
        DOCUMENT,
        READABLE_DOCUMENT,
        MARKDOWN
    }

    sealed interface CatalogMode permits Mode, Person {}

    enum Mode implements CatalogMode {
        DELIVERY,
        JOB
    }
    /** Both requests return a wait immediately. Only the picker stops after five pages. */
    enum Person implements CatalogMode {
        PICKER,
        REGISTRATION
    }

    sealed interface Catalog permits Entries, Failed {}

    sealed interface Content permits Text, Absent, Failed {}

    record Entries(List<Entry> entries) implements Catalog {}

    record Entry(
            @Nullable String id,
            String origin,
            @Nullable String name,
            @Nullable String urlId,
            @Nullable String color,
            @Nullable String icon,
            @Nullable String description,
            @Nullable String permission,
            @Nullable Instant archivedAt,
            @Nullable Instant deletedAt) {}
    /** A missing document is absent. A missing export is a failure. */
    record Text(String value) implements Content {
        @Override
        public String toString() {
            return "Text[redacted]";
        }
    }

    enum Absent implements Content {
        INSTANCE
    }

    enum Deletion {
        YES,
        NO,
        UNKNOWN
    }

    record Failed(String reason, boolean temporary) implements Catalog, Content {}
}
