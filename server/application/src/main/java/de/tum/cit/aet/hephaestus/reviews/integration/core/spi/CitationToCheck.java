package de.tum.cit.aet.hephaestus.reviews.integration.core.spi;

import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import org.jspecify.annotations.Nullable;

public record CitationToCheck(
        int index,
        String source,
        String path,
        CitationSide side,
        @Nullable String commit,
        int startLine,
        int endLine,
        String quote) {}
