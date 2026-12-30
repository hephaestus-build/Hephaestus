package de.tum.cit.aet.hephaestus.work.spi;

import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record WorkChangesDTO(
        @NonNull String baseSha,
        @NonNull String headSha,
        @NonNull List<WorkFileDTO> files,
        @NonNull Boolean partial) {
    public record WorkFileDTO(
            @NonNull String path,
            @NonNull String status,
            @Nullable Integer additions,
            @Nullable Integer deletions,
            @Nullable String url,
            @NonNull List<EvidencePiece.Line> lines,
            @NonNull Boolean partial) {}
}
