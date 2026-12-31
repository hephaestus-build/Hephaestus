package de.tum.cit.aet.hephaestus.work.integrations.outline.domain;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.tum.cit.aet.hephaestus.workspaces.resource.ResourceReaders;
import jakarta.persistence.Column;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

/**
 * One Outline collection a workspace admin chose to mirror. A row exists only for collections that
 * were deliberately added through the admin surface; the rest of the Outline instance is never read.
 *
 * <p>Carries the human-facing catalog fields (name, urlId, color, icon) captured server-side
 * at registration so the admin table renders real names, the mirror lifecycle
 * ({@link MirrorState}), and the per-collection sync bookkeeping: {@link SyncStatus#PENDING}
 * until one clean full pass finishes, and {@code documentsSyncedAt} for stalest-first scheduling.
 * {@code documentsSyncedAt} advances only on a clean pass; a budget-exhausted or failed pass leaves it
 * untouched so nothing is skipped.
 */
@Entity
@Table(
        name = "outline_collection",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_outline_collection",
                        columnNames = {"workspace_id", "connection_id", "collection_id"}))
@Getter
@Setter
@NoArgsConstructor
public class OutlineCollection {

    /** Admin-facing mirror lifecycle. PAUSED freezes sync but keeps the mirrored documents. */
    public enum MirrorState {
        ENABLED,
        PAUSED,
        /** Deleted in Outline, which cannot restore it. Its documents are cleared, and only a removal ends this state. */
        DELETED,
    }

    /** Whether a clean full pass has completed since registration (or since the last reset). */
    public enum SyncStatus {
        PENDING,
        COMPLETE,
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * Optimistic-lock guard. The admin PATCH (state ENABLED/PAUSED) and a sync pass's bookkeeping write can
     * race the SAME row — a registration or PAUSED→ENABLED resume kicks a sync off the request thread — and
     * a full-column save from the loser would otherwise clobber the winner's field. A catalog write that loses
     * its retry stops the pass because it may withdraw access.
     */
    @Version
    @ColumnDefault("0")
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "workspace_id", nullable = false)
    private Long workspaceId;

    @Column(name = "connection_id", nullable = false)
    private Long connectionId;

    /** Outline collection id (UUID). */
    @Column(name = "collection_id", nullable = false, length = 64)
    private String collectionId;

    /** Collection name as shown in Outline, refreshed on every catalog touch. */
    @Column(name = "name", length = 1024)
    private @Nullable String name;

    /** Outline url id (the short slug in collection URLs). */
    @Column(name = "url_id", length = 512)
    private @Nullable String urlId;

    @Column(name = "color", length = 32)
    private @Nullable String color;

    @Column(name = "icon", length = 64)
    private @Nullable String icon;

    /** Collection description as shown in Outline, refreshed on every catalog touch (truncated on write). */
    @Column(name = "description", length = 2048)
    private @Nullable String description;

    /** When Outline archived the collection. Null means that it is not archived, or that no read has told yet. */
    @Column(name = "archived_at")
    private @Nullable Instant archivedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 16)
    @Setter(AccessLevel.NONE)
    private MirrorState state = MirrorState.ENABLED;

    @Enumerated(EnumType.STRING)
    @Column(name = "sync_status", nullable = false, length = 16)
    private SyncStatus syncStatus = SyncStatus.PENDING;

    /** When the last clean pass finished; {@code NULLS FIRST} ordering makes never-synced collections go first. */
    @Column(name = "documents_synced_at")
    private @Nullable Instant documentsSyncedAt;

    /** Who on the provider can see this resource, as far as Hephaestus has proven it. */
    @Embedded
    @Setter(AccessLevel.NONE)
    private ResourceReaders readers = new ResourceReaders();

    /** The key owner who could list the stamped documents in this generation. */
    @Column(name = "reader_subject", length = 64)
    @Setter(AccessLevel.NONE)
    private @Nullable String readerSubject;

    @Column(name = "reader_lifecycle")
    @Setter(AccessLevel.NONE)
    private @Nullable Long readerLifecycle;

    @Column(name = "reader_credential")
    @Setter(AccessLevel.NONE)
    private @Nullable Long readerCredential;

    /**
     * Why people can open the collection, as Outline listed it at {@link #accessSourcesListedAt}. It explains access and
     * never grants it. Empty until a complete list, and after each change of the state.
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "access_sources", columnDefinition = "jsonb")
    @Setter(AccessLevel.NONE)
    private @Nullable AccessSources accessSources;

    @Column(name = "access_sources_listed_at")
    @Setter(AccessLevel.NONE)
    private @Nullable Instant accessSourcesListedAt;

    /** The database checks this shape. Each key is always written, also with the value null. */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record AccessSources(
            @Nullable String everyone, List<GroupAccessSource> groups, List<PersonAccessSource> people) {}

    public record GroupAccessSource(String id, String name, String permission) {}

    /** One entry for each way that a person has. A direct permission has no group. */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record PersonAccessSource(
            String subject, @Nullable String group, String permission) {}

    /**
     * Replaces the list, only for the selection that was listed and while it is enabled.
     *
     * @throws IllegalArgumentException for a blank subject, a group that the list does not name, or a subject that
     *     occurs twice for one group
     */
    public boolean recordAccessSources(Selection listed, AccessSources accessSources, Instant listedAt) {
        if (!isEnabled() || !selection().equals(listed)) return false;
        var groups = new HashSet<String>();
        for (var group : accessSources.groups()) {
            if (group.id().isBlank() || !groups.add(group.id()))
                throw new IllegalArgumentException("A group of an Outline access list is blank or repeated");
        }
        var seen = new HashSet<PersonAccessSource>();
        for (var person : accessSources.people()) {
            if (person.subject().isBlank()
                    || (person.group() != null && !groups.contains(person.group()))
                    || !seen.add(new PersonAccessSource(person.subject(), person.group(), "")))
                throw new IllegalArgumentException("A person of an Outline access list is invalid or repeated");
        }
        this.accessSources = accessSources;
        this.accessSourcesListedAt = listedAt;
        return true;
    }

    public boolean confirmReader(Selection observed, String subject, long lifecycle, long credential) {
        if (!isEnabled()
                || !selection().equals(observed)
                || readers.getReadersSyncedAt() == null
                || subject.isBlank()
                || subject.length() > 64) return false;
        // A pending collection can finish under a later grant. It cannot inherit documents listed by the old one.
        if (readerLifecycle != null
                && (!subject.equals(readerSubject)
                        || readerLifecycle != lifecycle
                        || readerCredential == null
                        || readerCredential != credential)) return false;
        readerSubject = subject;
        readerLifecycle = lifecycle;
        readerCredential = credential;
        return true;
    }

    /** Last sync failure for this collection (admin-visible); cleared on the next clean pass. */
    @Column(name = "last_sync_error", length = 2048)
    private @Nullable String lastSyncError;

    /**
     * Coverage counter: how many documents upstream reported for this collection
     * ({@code documents.list} ∪ document tree) at the last enumeration — clean or budget-exhausted.
     * Together with the mirrored-live row count this answers "how much of the wiki do we hold?".
     */
    @Column(name = "documents_upstream")
    private @Nullable Integer documentsUpstream;

    /** Exports the last pass skipped because the shared budget ran out; 0 on a clean pass. */
    @Column(name = "exports_skipped_for_budget")
    private @Nullable Integer exportsSkippedForBudget;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public boolean isEnabled() {
        return state == MirrorState.ENABLED;
    }

    public void setState(MirrorState state) {
        if (this.state != state) {
            withdrawTeamAccess();
            accessSources = null;
            accessSourcesListedAt = null;
        }
        this.state = state;
    }

    public void withdrawTeamAccess() {
        readerSubject = null;
        readers.withdrawTeamAccess();
    }

    /** Removing and selecting the same collection again creates a new registration with its own generation. */
    public record Selection(long registrationId, String collectionId, long generation) {}

    public Selection selection() {
        return new Selection(id, collectionId, readers.getProofGeneration());
    }

    /** A complete catalog gives no permission for a hidden, archived or deleted collection. */
    public void recordTeamAccess(Selection selection, Instant requestedAt, @Nullable String permission) {
        if (!isEnabled() || selection.registrationId() != id || !collectionId.equals(selection.collectionId())) return;
        if ("read".equals(permission) || "read_write".equals(permission)) {
            if (readers.confirmedOpenToTeam(selection.generation(), requestedAt)) {
                readerSubject = null;
                readerLifecycle = null;
                readerCredential = null;
            }
        } else {
            withdrawTeamAccess();
        }
    }
}
