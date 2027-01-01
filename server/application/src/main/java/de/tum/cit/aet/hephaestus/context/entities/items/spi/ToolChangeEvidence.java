package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * What the evidence of a review shows of an issue or a change that one source-control tool stores. The caller checked
 * neither the reader nor the item, so each read binds the workspace, the connection and an item that is not removed. A
 * tool has no answer for the work of another tool.
 */
public interface ToolChangeEvidence {
    /** {@code repositoryPath} and {@code title} have at most 512 characters. {@code checks} is JSON of at most 128 KiB. */
    record Work(
            long id,
            long serverId,
            long repositoryId,
            String repositoryPath,
            @Nullable String repoUrl,
            @Nullable String url,
            int number,
            String title,
            boolean draft,
            @Nullable String base,
            @Nullable String head,
            @Nullable String sha,
            @Nullable Instant observedAt,
            @Nullable String checks,
            @Nullable String state,
            @Nullable String checked,
            @Nullable String merge,
            @Nullable Boolean whole,
            @Nullable String notes,
            @Nullable Instant discussionAt) {}

    record ThreadState(
            long commentId,
            String state,
            @Nullable Instant changedAt,
            @Nullable Integer startLine,
            @Nullable String originalCommit,
            @Nullable String url) {}

    /**
     * The issue or the change of an item. For the item of a submitted review it is the change that was reviewed. Empty
     * when the work is deleted or confidential, or when an erasure took its author off it.
     *
     * @param header whether to read the check runs
     */
    Optional<Work> work(long workspaceId, long connectionId, long itemId, String tool, boolean header);

    /**
     * Whether all comments on the change fit into the comment record of a review: 1 to 48 of them, at most 128 KiB, each
     * with its author, its text and its thread. No partial index can establish an occurrence in the ordered record.
     */
    boolean boundedComments(long workspaceId, long connectionId, long changeId);

    /** Work no longer owns these captures. A newer head is stored and no review thread needs the old one. */
    List<UUID> superseded(long workspaceId, int limit);

    /** The submitted comments of one thread, without those of erased authors. */
    List<ThreadState> thread(long workspaceId, long connectionId, long changeId, long threadId);
}
