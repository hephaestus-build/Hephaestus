package de.tum.cit.aet.hephaestus.connections.contract.outline;

import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Access;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Reads with the grant of one server. Only a job waits for a short limit inside a call. */
public interface OutlineContent {
    /**
     * Reads each page or fails, except for the bounded picker. A collection can move past the offset during the read.
     * Its absence does not prove a deletion.
     */
    Catalog catalog(Access access, CatalogMode mode);

    /** The authenticated subject of this exact grant, only when Outline confirms its team. */
    Optional<String> apiKeyOwner(Access access, Mode mode);

    /** An absent list was refused or incomplete and cannot prove that a prior row was removed. */
    Optional<List<Comment>> comments(Access access, String documentId, Mode mode);

    Optional<List<Revision>> revisions(Access access, String documentId, Mode mode);

    /**
     * Who can open a collection beside the permission of everybody: people directly, and groups without their members.
     * An absent answer was refused or incomplete. It proves no absence.
     */
    Optional<CollectionAccess> collectionAccess(Access access, String collectionId, Mode mode);

    /** The subjects of the members of a group. An absent answer was refused or incomplete. */
    Optional<List<String>> groupMembers(Access access, String groupId, Mode mode);

    record DocumentUser(String id, boolean guest) {}

    List<DocumentUser> listDocumentUsers(Access access, String documentId, @Nullable String userId, Mode mode);

    CollectionAccess listDocumentMemberships(Access access, String documentId, Mode mode);

    record CollectionAccess(List<PersonAccess> people, List<GroupAccess> groups) {}

    record PersonAccess(String subject, String permission) {}

    record GroupAccess(String id, String name, String permission) {}

    /** What Outline said about two revisions. {@link Absent} if it refused them. */
    sealed interface Compared permits Comparison, Absent, Failed {}

    record Comparison(String before, String after) implements Compared {
        @Override
        public String toString() {
            return "Comparison[redacted]";
        }
    }

    Compared compare(Access access, String document, UUID from, UUID to);

    record Revision(String id, Instant createdAt, String author) {}

    record Comment(
            String id,
            @Nullable String parent,
            String author,
            Instant createdAt,
            Instant updatedAt,
            String body,
            @Nullable String anchor,
            @Nullable Instant resolvedAt,
            @Nullable String resolver) {
        @Override
        public String toString() {
            return "Comment[redacted]";
        }
    }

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

    sealed interface Content permits Text, Absent, Failed, Listing, Document {}

    record Listing(List<Document> documents) implements Content {}

    record Document(
            @Nullable String id,
            @Nullable String collectionId,
            @Nullable String parentDocumentId,
            @Nullable String title,
            @Nullable String url,
            @Nullable String urlId,
            @Nullable Instant createdAt,
            @Nullable Instant updatedAt,
            @Nullable Instant publishedAt,
            @Nullable Instant archivedAt,
            @Nullable Instant deletedAt,
            @Nullable Author createdBy,
            @Nullable Author updatedBy,
            @Nullable List<String> collaboratorIds,
            @Nullable BigDecimal revision,
            @Nullable String text)
            implements Content {
        /** A published document that moves out of scope has no deletion or unpublication time. */
        public @Nullable Instant removalTime() {
            if (deletedAt != null) return deletedAt;
            return publishedAt == null ? updatedAt : null;
        }

        public @Nullable Long number() {
            if (revision == null || revision.signum() < 0) return null;
            try {
                return revision.longValueExact();
            } catch (ArithmeticException malformed) {
                return null;
            }
        }

        @Override
        public String toString() {
            return "Document[redacted]";
        }
    }

    record Author(@Nullable String id, @Nullable String name) {}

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

    enum Absent implements Content, Compared {
        INSTANCE
    }

    enum Deletion {
        YES,
        NO,
        UNKNOWN
    }

    record Failed(String reason, boolean temporary) implements Catalog, Content, Compared {}
}
