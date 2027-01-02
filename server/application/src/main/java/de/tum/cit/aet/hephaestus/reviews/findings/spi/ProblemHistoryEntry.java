package de.tum.cit.aet.hephaestus.reviews.findings.spi;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.RawCheckAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Severity;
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
