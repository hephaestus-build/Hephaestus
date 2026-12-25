package de.tum.cit.aet.hephaestus.mentor.conversation;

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
import org.jspecify.annotations.Nullable;

/**
 * One source outside the conversation that a basis read, and whose words the server released to the attempt. The row
 * holds ids, a file name and a commit, never words. {@link ConversationBasis} writes and reads it. The
 * row goes with its turn. It has no foreign key to the source, so it outlives the source that an erasure looks for.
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
        /** A mirrored repository ({@code repository.id}), which several workspaces can hold. */
        REPOSITORY,
        /** One team item at the submitted version of the turn's immutable attachments. */
        TEAM_EVIDENCE,
        /**
         * The person's own goal, as its {@code personal_goal.goal_id} in the revision and never its words. It has no
         * number, so its source id is 0.
         */
        GOAL,
        /**
         * A person ({@code "user".id}) who had a role on an issue or a pull request that the attempt could read, when it
         * read it. The item could not tell: its comments can be gone by the time of an erasure. The erasure of the
         * person deletes the row.
         */
        PERSON,
        /**
         * A pull request ({@code issue.id}) with a commit that had an unlinked author or co-author when the attempt read it,
         * so no {@link #PERSON} row names that person.
         */
        SCM_ITEM,
        /** A chat thread ({@code slack_thread.id}). */
        CHAT_THREAD,
        /** A result, by its id in the revision. The source id is the lower half of that id, so the key tells two apart. */
        RESULT,
        /** A piece of feedback, by its id as {@link #RESULT} has it. */
        FEEDBACK,
    }

    /** How the source reached the attempt. */
    public enum Via {
        /**
         * A file of the documents archive. The attempt read the source only if it opened the file ({@link
         * BasisSourceEdgeRepository#READ_FILE}).
         */
        ARCHIVE,
        /** A document that the attempt fetched by its path. The fetch is the attempt's own call, so it always read it. */
        FETCH,
        /** A repository that the attempt loaded with {@code load_context}. The load always counts, as a fetch does. */
        LOAD,
        /** The situation that the attempt read: its attachments, checked together, and the person's goal. */
        SITUATION,
    }

    @EmbeddedId
    private Key key;

    @Column(name = "workspace_id", nullable = false)
    private Long workspaceId;

    @Column(name = "turn_id", nullable = false)
    private UUID turnId;

    /** The first commit loaded, the submitted version of the attached work, or the id of the goal, result or feedback. */
    @Column(name = "source_revision", length = 64)
    private @Nullable String sourceRevision;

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

        /** The last path segment of the archive file that holds the source's words; empty outside the archive. */
        @Column(name = "file", nullable = false, length = 128)
        private String file;
    }
}
