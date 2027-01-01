package de.tum.cit.aet.hephaestus.reviews.spi;

import java.util.UUID;
import org.jspecify.annotations.Nullable;

@RawCheckAccess
public record ProblemHistoryEntry(
        UUID problemId,
        UUID findingId,
        Severity severity,
        String summary,
        @Nullable String path,
        @Nullable Integer startLine) {}
