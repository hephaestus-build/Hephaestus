package de.tum.cit.aet.hephaestus.reviews.model;

import de.tum.cit.aet.hephaestus.reviews.spi.RawObservationAccess;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * One quote that a result rests on. It names the quoted work by item, revision and part, so a reader is asked whether
 * they may open that work now, and an erasure finds each quote of a person.
 *
 * <p>The quote's text has an end of its own. It goes when the quoted item or passage is deleted in the tool, when the
 * content of its connection is removed, and with the erasure of a person who wrote it. The row and its digest stay.
 */
@Entity
@Immutable
@RawObservationAccess
@Table(
        name = "evidence",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_evidence_workspace",
                    columnNames = {"id", "workspace_id"}),
            @UniqueConstraint(
                    name = "uk_evidence_ordinal",
                    columnNames = {"result_id", "workspace_id", "ordinal"})
        },
        indexes = {
            @Index(name = "idx_evidence_item", columnList = "workspace_id,item_id,revision"),
            @Index(name = "idx_evidence_problem", columnList = "workspace_id,problem_id,result_id")
        })
@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@NamedInterface(name = "model", propagate = false)
public class Evidence {

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private long workspaceId;

    @Column(name = "result_id", nullable = false, updatable = false)
    private UUID resultId;

    /** The problem whose sighting in this result the quote proves. */
    @Column(name = "problem_id", updatable = false)
    private @Nullable UUID problemId;

    /** The quote's place among the quotes of its result. */
    @Column(name = "ordinal", nullable = false, updatable = false)
    private int ordinal;

    @Enumerated(EnumType.STRING)
    @Column(name = "use", nullable = false, length = 8, updatable = false)
    private EvidenceUse use;

    /**
     * The quoted work, which can be another item than the result's. Null when that item is gone, and on a quote of an
     * earlier release whose item nobody can name: such a quote is shown to nobody.
     */
    @Column(name = "item_id")
    private @Nullable Long itemId;

    /** The revision of the quoted work, in the tool's words. An earlier release did not always record it. */
    @Column(name = "revision", columnDefinition = "TEXT", updatable = false)
    private @Nullable String revision;

    /** The declared read that the quote came from, such as {@code scm.pull-request.diff}. */
    @Column(name = "source", nullable = false, length = 64, updatable = false)
    private String source;

    /** The path of the whole source inside its read, when it differs from {@link #path}. */
    @Column(name = "source_path", columnDefinition = "TEXT", updatable = false)
    private @Nullable String sourcePath;

    @Column(name = "path", columnDefinition = "TEXT", updatable = false)
    private @Nullable String path;

    /** The side of a change that the span counts in. */
    @Column(name = "side", length = 8, updatable = false)
    private @Nullable String side;

    /** The kind of the part that the quote is in, such as a comment or a board element. */
    @Column(name = "part_type", length = 64, updatable = false)
    private @Nullable String partType;

    /** The part's id in its tool. With {@link #partType} it finds the part. */
    @Column(name = "part_native_id", columnDefinition = "TEXT", updatable = false)
    private @Nullable String partNativeId;

    /** What the part's id is unique in, when that is less than the item: the snapshot of a board. */
    @Column(name = "part_scope", columnDefinition = "TEXT", updatable = false)
    private @Nullable String partScope;

    /** The part's label when the review read it. */
    @Column(name = "part_label", columnDefinition = "TEXT", updatable = false)
    private @Nullable String partLabel;

    @Column(name = "from_pos", updatable = false)
    private @Nullable Integer from;

    @Column(name = "to_pos", updatable = false)
    private @Nullable Integer to;

    /** The quoted text, until it {@linkplain Evidence ends}. */
    @Column(name = "quote", columnDefinition = "TEXT")
    private @Nullable String quote;

    /** The SHA-256 of the quoted text. */
    @Column(name = "digest", nullable = false, length = 64, updatable = false)
    private String digest;

    /** The SHA-256 of the whole source that the quote was verified in. */
    @Column(name = "source_digest", length = 64, updatable = false)
    private @Nullable String sourceDigest;

    /**
     * The key of each person whose words the quote has, when the read named them. An erasure finds the quote by a key
     * or by an account. Two GIN indexes serve it, which an entity cannot declare.
     */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "writer_keys", columnDefinition = "text[]")
    private String @Nullable [] writerKeys;

    /** The account of each of these persons who had one when the review read the source. */
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "writer_account_ids", columnDefinition = "bigint[]")
    private Long @Nullable [] writerAccountIds;

    /**
     * The call of the review that read the quoted source, when the workflow named one. The workflow chooses the value,
     * so a reader matches it against the calls of the result's own review before it uses it.
     */
    @Column(name = "call", columnDefinition = "TEXT", updatable = false)
    private @Nullable String call;
}
