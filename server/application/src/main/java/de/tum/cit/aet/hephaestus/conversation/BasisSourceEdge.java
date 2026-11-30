package de.tum.cit.aet.hephaestus.conversation;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.io.Serial;
import java.io.Serializable;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/**
 * One source outside the conversation that a basis read: a mirrored document whose words the server released to the
 * attempt. The row holds ids and a file name, never words. {@link ConversationBasis} writes and reads it. The row goes
 * with its turn. It has no foreign key to the source, so it outlives the source that an erasure looks for.
 */
@Entity
@Immutable
@Table(
        name = "basis_source_edge",
        indexes = {
            @Index(name = "idx_basis_source_edge_source", columnList = "workspace_id, source_kind, source_id"),
            @Index(name = "idx_basis_source_edge_turn", columnList = "turn_id, workspace_id")
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class BasisSourceEdge {

    /** What a basis can read outside the conversation. */
    public enum SourceKind {
        /** A mirrored Outline document ({@code outline_document.id}). */
        OUTLINE_DOCUMENT,
    }

    /** How the source reached the attempt. */
    public enum Via {
        /**
         * A file of the documents archive. The attempt read the source only if it opened the file ({@link
         * BasisSourceEdgeRepository#READ_FILE}).
         */
        ARCHIVE,
    }

    @EmbeddedId
    private Key key;

    @Column(name = "workspace_id", nullable = false)
    private Long workspaceId;

    @Column(name = "turn_id", nullable = false)
    private UUID turnId;

    @Embeddable
    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    @AllArgsConstructor
    @EqualsAndHashCode
    public static class Key implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        @Column(name = "basis_id", nullable = false)
        private UUID basisId;

        @Enumerated(EnumType.STRING)
        @Column(name = "source_kind", nullable = false, length = 32)
        private SourceKind sourceKind;

        @Column(name = "source_id", nullable = false)
        private long sourceId;

        @Enumerated(EnumType.STRING)
        @Column(name = "via", nullable = false, length = 16)
        private Via via;

        /** The last path segment of the archive file that holds the source's words. */
        @Column(name = "file", nullable = false, length = 128)
        private String file;
    }
}
