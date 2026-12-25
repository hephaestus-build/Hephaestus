package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.work.evidence.CapturedExtent;
import java.net.URI;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Takes the work that a project team submits for review, from a tool in which a member captured it (ADR 0165). The
 * module that stores submitted work implements it.
 *
 * <p>Each method checks that the workspace is active with the team mentor on, that the sender's account is active, and
 * that the sender is a current member of the team. A caller that already checked this does not replace that check. Each
 * refusal is a {@link TeamSubmissionRefusedException}.
 */
public interface TeamSubmissions {

    /** The largest document in bytes, before any transport encoding (ADR 0165). */
    int MAX_DOCUMENT_BYTES = 2 * 1024 * 1024;

    /** The longest title and note, in code points. */
    int MAX_TITLE_LENGTH = 200;

    int MAX_NOTE_LENGTH = 10_000;

    /**
     * Whether each method admits the sender now: the workspace is active with the team mentor on, the sender's account
     * is active, and the sender is a current member of the team. A host lists only the teams that it admits, so a
     * listed team never answers its read as an unknown team.
     */
    boolean admits(Sender sender);

    /** The team's items with an available version and a source that is not suppressed, newest submission first. */
    List<Item> items(Sender sender);

    /**
     * The items of {@link #items} with an available version whose submission carried the source key. A key is random,
     * so at most one item matches; a version submitted without a key never does.
     */
    List<Item> itemsWithSource(Sender sender, UUID sourceKey);

    /**
     * Reads the work as {@link #submit} would and stores nothing. The sender sees in the answer all that a submit of the
     * same draft stores.
     */
    Preview preview(Sender sender, Draft draft);

    /**
     * Stores the work as a new immutable version. It returns an existing version where the request key already made one
     * from the same draft, or where the item's newest version still holds the same document. A draft with
     * an extent finds only a version with that extent; a draft without one finds a version of any extent.
     *
     * @param requestKey one key for each submission that the sender means, so that a retry stores nothing twice
     */
    Submitted submit(Sender sender, CaptureRoute route, Draft draft, UUID requestKey);

    /** The account that sends, and the project team that receives. */
    record Sender(long workspaceId, UUID teamId, long accountId) {}

    /** A team item, with its newest version that can still be read. */
    record Item(
            long itemId,
            ItemKind kind,
            @Nullable String title,
            UUID newestVersionId,
            int newestSequence,
            Instant newestSubmittedAt) {}

    /**
     * What a member wants to submit.
     *
     * @param itemId the team item that gets a new version; null starts a new item
     * @param kind the kind of the item
     * @param normalizer the normalizer of the document and its version, such as {@code figma-selection/1}
     * @param document exactly the bytes that the member previewed
     * @param title what the member calls the work, at most 200 characters
     * @param liveLink where a person can open the source today: an {@code https} address with no user information and
     *     no fragment, whose only query parameter is {@code node-id}
     * @param sourceKey a random key that the tool made for this submission and keeps on the captured source, such as
     *     a Figma node, so it finds the item's reviews from there again; it names no person, team or content
     * @param extent how much of the page the document holds, which only its sender knows; null where the sender does not
     *     say
     */
    @SuppressWarnings("ArrayRecordComponent") // The component is copied in and out, and compared by content.
    record Draft(
            @Nullable Long itemId,
            ItemKind kind,
            String normalizer,
            byte[] document,
            @Nullable String title,
            @Nullable Note note,
            @Nullable URI liveLink,
            @Nullable UUID sourceKey,
            @Nullable CapturedExtent extent) {

        public Draft {
            document = document.clone();
        }

        /** A draft that does not say its extent. */
        public Draft(
                @Nullable Long itemId,
                ItemKind kind,
                String normalizer,
                byte[] document,
                @Nullable String title,
                @Nullable Note note,
                @Nullable URI liveLink,
                @Nullable UUID sourceKey) {
            this(itemId, kind, normalizer, document, title, note, liveLink, sourceKey, null);
        }

        @Override
        public byte[] document() {
            return document.clone();
        }

        @Override
        public boolean equals(@Nullable Object other) {
            return other instanceof Draft draft
                    && Objects.equals(itemId, draft.itemId)
                    && kind.equals(draft.kind)
                    && normalizer.equals(draft.normalizer)
                    && Arrays.equals(document, draft.document)
                    && Objects.equals(title, draft.title)
                    && Objects.equals(note, draft.note)
                    && Objects.equals(liveLink, draft.liveLink)
                    && Objects.equals(sourceKey, draft.sourceKey)
                    && extent == draft.extent;
        }

        @Override
        public int hashCode() {
            return Objects.hash(
                    itemId, kind, normalizer, Arrays.hashCode(document), title, note, liveLink, sourceKey, extent);
        }

        /** Names no submitted content, which a log or a failure message must not hold. */
        @Override
        public String toString() {
            return "Draft[itemId=" + itemId + ", kind=" + kind.value() + "]";
        }
    }

    /**
     * What the member sends with the work, such as a rationale. It is context and never evidence.
     *
     * @param text at most 10,000 characters
     * @param sharedWithReview whether a review may read it
     */
    record Note(String text, boolean sharedWithReview) {
        @Override
        public String toString() {
            return "Note[sharedWithReview=" + sharedWithReview + "]";
        }
    }

    /** How a tool captured the document. The server decides it, never the sender. */
    enum CaptureRoute {
        PLUGIN_CAPTURE,
        EDITOR_CAPTURE
    }

    /** The draft as a submit would store it. */
    record Preview(
            @Nullable String title,
            @Nullable Note note,
            @Nullable URI liveLink,
            List<SnapshotIndex.Element> elements,
            List<SnapshotIndex.Limitation> limitations) {

        public Preview {
            elements = List.copyOf(elements);
            limitations = List.copyOf(limitations);
        }
    }

    /**
     * The version that holds the submitted work.
     *
     * @param created false where an existing version already held it
     * @param expiresAt when the version ends and its content is deleted
     * @param sourceKey the key that the version's snapshot carries: the draft's for a new version, and the existing
     *     version's own, or none, where that version already held the document
     */
    record Submitted(
            long itemId,
            UUID versionId,
            int sequence,
            boolean created,
            Instant submittedAt,
            Instant expiresAt,
            @Nullable UUID sourceKey) {}
}
