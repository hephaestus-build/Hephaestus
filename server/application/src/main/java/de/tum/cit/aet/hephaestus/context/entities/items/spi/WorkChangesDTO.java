package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * The changed files between two commits, read from the Git mirror.
 *
 * @param totalFiles how many files changed, also when {@code files} is cut ({@code partial})
 */
public record WorkChangesDTO(
        @NonNull String baseSha,
        @NonNull String headSha,
        @NonNull List<WorkFileDTO> files,
        @NonNull Boolean partial,
        @Nullable Integer totalFiles) {
    /**
     * @param status ADDED, MODIFIED, DELETED or RENAMED
     * @param previousPath the path before a rename, otherwise null
     * @param binary whether Git treats the file as binary; null when the file is too large to tell
     * @param hunks the hunks of {@code lines} in order; each one owns its next {@code lines} entries. Null if
     *     the hunks are not known
     */
    public record WorkFileDTO(
            @NonNull String path,
            @NonNull String status,
            @Nullable Integer additions,
            @Nullable Integer deletions,
            @Nullable String url,
            @NonNull List<EvidencePiece.Line> lines,
            @NonNull Boolean partial,
            @Nullable String previousPath,
            @Nullable Boolean binary,
            @Nullable List<WorkHunkDTO> hunks) {}

    /** One hunk header as Git writes it, and how many of the file's lines follow it. */
    public record WorkHunkDTO(
            @NonNull String header,
            @NonNull Integer oldStart,
            @NonNull Integer oldLines,
            @NonNull Integer newStart,
            @NonNull Integer newLines,
            @NonNull Integer lines) {}
}
