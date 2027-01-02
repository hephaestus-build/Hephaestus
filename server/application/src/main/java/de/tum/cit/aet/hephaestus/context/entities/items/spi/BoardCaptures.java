package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CapturedExtent;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Takes a board that a member sends from an editor for a review, and finds a board by its key (ADR 0165). The editor
 * makes the key, which is random, and keeps it on the board, so a member who presents it has opened the board. The
 * module that stores submitted work implements this port.
 *
 * <p>Each method except {@link #delete} checks that the workspace is active and that the account behind the act is
 * active and a current member. A {@link CaptureRefusedException} answers each of these causes with one reason, so it
 * does not say which one it is. {@link #preview} and {@link #submit} also refuse where the workspace takes no board
 * review, where the member's own AI choice allows none, and where the member stores too much. Each of those has a reason
 * of its own, which says what to change.
 */
public interface BoardCaptures {

    /** The largest document in bytes, before any transport encoding (ADR 0165). */
    int MAX_DOCUMENT_BYTES = 2 * 1024 * 1024;

    /** The longest title, in code points. */
    int MAX_TITLE_LENGTH = 200;

    /** Reads the board as {@link #submit} would and stores nothing. */
    Preview preview(PersonAct act, long workspaceId, Draft draft, CapturedExtent extent);

    /**
     * Stores the board as a new immutable version. It returns an existing version where the request key already made one
     * from the same draft, or where the member's own newest version of the board still holds the same document with the
     * same extent.
     *
     * @param extent how much of the page the draft holds, which only its sender knows
     */
    Submitted submit(PersonAct act, long workspaceId, Draft draft, CapturedExtent extent, UUID requestKey);

    /** The board of the workspace with this key, for a current member. An unknown key answers empty. */
    Optional<Long> boardWithKey(PersonAct act, long workspaceId, UUID boardKey);

    /** The version that the member sent, while it is available. An unknown one and another member's both answer empty. */
    Optional<Captured> version(PersonAct act, long workspaceId, UUID versionId);

    /**
     * Deletes every version of the board that the member sent, in each workspace that holds one, also where the member
     * is a member no more. A version that another member sent stays. An unknown key changes nothing and is no error. The
     * results and the feedback that rest on a deleted version are unreadable at once.
     */
    void delete(PersonAct act, UUID boardKey);

    /** @param capturedAt when the member sent the board */
    record Captured(long boardId, UUID versionId, Instant capturedAt) {}

    /**
     * What a member wants to send.
     *
     * @param normalizer the normalizer of the document and its version, such as {@code figma-selection/1}
     * @param document exactly the bytes that the member previewed
     * @param title what the member calls the board, at most 200 characters
     * @param boardKey the random key that the editor keeps on the board; it names no person and no content
     */
    @SuppressWarnings("ArrayRecordComponent") // The component is copied in and out, and compared by content.
    record Draft(
            ItemKind kind,
            String normalizer,
            byte[] document,
            @Nullable String title,
            UUID boardKey) {

        public Draft {
            document = document.clone();
        }

        @Override
        public byte[] document() {
            return document.clone();
        }

        @Override
        public boolean equals(@Nullable Object other) {
            return other instanceof Draft draft
                    && kind.equals(draft.kind)
                    && normalizer.equals(draft.normalizer)
                    && Arrays.equals(document, draft.document)
                    && Objects.equals(title, draft.title)
                    && boardKey.equals(draft.boardKey);
        }

        @Override
        public int hashCode() {
            return Objects.hash(kind, normalizer, Arrays.hashCode(document), title, boardKey);
        }

        /** Names no content, which a log or a failure message must not hold. */
        @Override
        public String toString() {
            return "Draft[kind=" + kind.value() + "]";
        }
    }

    /** The draft as a submit would store it. */
    record Preview(
            @Nullable String title, List<SnapshotIndex.Element> elements, List<SnapshotIndex.Limitation> limitations) {

        public Preview {
            elements = List.copyOf(elements);
            limitations = List.copyOf(limitations);
        }
    }

    /**
     * The version that holds the board.
     *
     * @param created false where an existing version already held it
     * @param expiresAt when the version ends and its content is deleted
     */
    record Submitted(UUID versionId, boolean created, Instant capturedAt, Instant expiresAt) {}
}
