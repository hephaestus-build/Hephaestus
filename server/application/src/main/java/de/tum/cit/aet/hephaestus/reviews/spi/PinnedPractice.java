package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;

public record PinnedPractice(
        long practiceId,
        long practiceVersionId,
        PracticeDefinition definition,
        String reviewDigest,
        ReviewMethod method,
        PracticeLevel level) {}
