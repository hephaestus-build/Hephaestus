package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ConstraintMode;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.Fetch;
import org.hibernate.annotations.FetchMode;
import org.hibernate.annotations.UpdateTimestamp;
import org.jspecify.annotations.Nullable;

/**
 * A local copy of one Outline document. Workspace-scoped and tied to the {@code connectionId} of the install it
 * came from. The mirror is what the agent reads — a sandbox run never calls Outline.
 */
@Entity
@Table(
        name = "document",
        schema = "outline",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_outline_document",
                        columnNames = {"workspace_id", "connection_id", "document_id"}))
@Getter
@Setter
@NoArgsConstructor
public class OutlineDocument {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "item_id")
    private @Nullable Long itemId;

    /**
     * Optimistic-lock guard. A webhook refresh and a mid-flight reconcile can write the same row concurrently;
     * without a version column the loser's full-column save would silently clobber the winner. A losing write is
     * retried once against the row's current version.
     */
    @Version
    @ColumnDefault("0")
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "workspace_id", updatable = false, nullable = false)
    private Long workspaceId;

    @Column(name = "connection_id", updatable = false, nullable = false)
    private Long connectionId;

    /** Outline document id (UUID). */
    @Column(name = "document_id", updatable = false, nullable = false, length = 64)
    private String documentId;

    /** Outline collection id (UUID) the document belongs to. */
    @Column(name = "collection_id", nullable = false, length = 64)
    private String collectionId;

    /** Collection slug, used to lay the document out under a stable directory. */
    @Column(name = "collection_slug", length = 512)
    private @Nullable String collectionSlug;

    /** Parent document id (UUID) for a nested document, or {@code null} at the collection root. */
    @Column(name = "parent_document_id", length = 64)
    private @Nullable String parentDocumentId;

    @Column(name = "title", length = 1024)
    private @Nullable String title;

    /** Document slug, used as the materialized file name. */
    @Column(name = "slug", length = 512)
    private @Nullable String slug;

    @Column(name = "body_markdown", columnDefinition = "text")
    private @Nullable String bodyMarkdown;

    /** Hash of the exported body; lets a sync skip re-exporting an unchanged document. */
    @Column(name = "content_hash", length = 64)
    private @Nullable String contentHash;

    @Column(name = "reader_registration")
    private @Nullable Long readerRegistration;

    @Column(name = "reader_generation")
    private @Nullable Long readerGeneration;

    /** Present only when the same response supplied the Markdown. */
    @Column(name = "outline_revision")
    private @Nullable Long outlineRevision;

    /** The revision for which the whole list of comments was stored. SQL writes it with the comments. */
    @Column(name = "comments_revision", insertable = false, updatable = false)
    @Setter(AccessLevel.NONE)
    private @Nullable Long commentsRevision;

    /** The revision for which the whole list of saved revisions was stored. SQL writes it with that list. */
    @Column(name = "revisions_revision", insertable = false, updatable = false)
    @Setter(AccessLevel.NONE)
    private @Nullable Long revisionsRevision;

    /** When a sync last asked for both lists, also without an answer. It decides whose turn is next. */
    @Column(name = "activity_tried_at", insertable = false, updatable = false)
    @Setter(AccessLevel.NONE)
    private @Nullable Instant activityTriedAt;

    @Column(name = "published_at")
    private @Nullable Instant publishedAt;

    /** Upstream {@code updatedAt}; the incremental cursor a sync diffs against. */
    @Column(name = "outline_updated_at")
    private @Nullable Instant outlineUpdatedAt;

    /** Upstream {@code createdAt} — the document-age half of the up-to-dateness signal. */
    @Column(name = "outline_created_at")
    private @Nullable Instant outlineCreatedAt;

    /** Middle editors also control consent. A set keeps the ids of unchanged people through a sync. */
    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(
            schema = "outline",
            name = "document_collaborator",
            joinColumns = {
                @JoinColumn(name = "workspace_id", referencedColumnName = "workspace_id"),
                @JoinColumn(name = "connection_id", referencedColumnName = "connection_id"),
                @JoinColumn(name = "document_id", referencedColumnName = "id")
            },
            // The baseline names it sfk_outline_document_collaborator_document and deletes with the document.
            foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
    @Column(name = "collaborator_subject", length = 64, nullable = false)
    @Fetch(FetchMode.SUBSELECT)
    @Setter(AccessLevel.NONE)
    private Set<String> collaboratorSubjects = new LinkedHashSet<>();

    public void setCollaboratorSubjects(Collection<String> subjects) {
        collaboratorSubjects.retainAll(subjects);
        collaboratorSubjects.addAll(subjects);
    }

    /**
     * Outline user id (UUID) of the document's creator — authorship substrate. Subjects join
     * {@code identity_link} lazily at projection time; no member id is stamped here.
     *
     * <p>Self-service account deletion severs identity links. Instance-admin person erasure clears
     * this subject and its display-name snapshot and removes the selected local content copies.
     * Sync can mirror records that remain upstream; permanent exact-identity controls exclude them
     * from further AI processing.
     */
    @Column(name = "created_by_subject", length = 64)
    private @Nullable String createdBySubject;

    /** Creator display name (fallback when the subject has no linked account). */
    @Column(name = "created_by_name", length = 255)
    private @Nullable String createdByName;

    /** Outline user id (UUID) of the last editor — authorship substrate, same lazy-join contract. */
    @Column(name = "updated_by_subject", length = 64)
    private @Nullable String updatedBySubject;

    /** Last editor display name. */
    @Column(name = "updated_by_name", length = 255)
    private @Nullable String updatedByName;

    /** Set when the document no longer exists upstream; the body is dropped and a placeholder is served. */
    @Column(name = "deleted_at")
    private @Nullable Instant deletedAt;

    /**
     * Set when the document is archived in Outline — soft and recoverable, unlike {@link #deletedAt}: the
     * body, hash, and author/collaborator fields are all KEPT. Cleared the moment the document is seen live
     * again (a normal {@code documents.list}/{@code collections.documents} enumeration, both of which exclude
     * archived documents by default, or an {@code documents.unarchive} refresh).
     */
    @Column(name = "archived_at")
    private @Nullable Instant archivedAt;

    /** When the document body was last exported from Outline into the mirror. */
    @Column(name = "last_materialized_at")
    private @Nullable Instant lastMaterializedAt;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /** A delivery or metadata change cannot grant the next version the previous listing's audience. */
    public void withdrawListing() {
        readerRegistration = null;
        readerGeneration = null;
    }

    /** Whether the document has been tombstoned (removed upstream). */
    public boolean isDeleted() {
        return deletedAt != null;
    }

    /** Whether the document is archived in Outline (soft, recoverable — content is still present). */
    public boolean isArchived() {
        return archivedAt != null;
    }
}
