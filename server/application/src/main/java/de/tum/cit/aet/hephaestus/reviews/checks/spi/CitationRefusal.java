package de.tum.cit.aet.hephaestus.reviews.checks.spi;

import de.tum.cit.aet.hephaestus.reviews.review.spi.CandidateRefusal;

public record CitationRefusal(int index, CandidateRefusal reason, String message) {}
