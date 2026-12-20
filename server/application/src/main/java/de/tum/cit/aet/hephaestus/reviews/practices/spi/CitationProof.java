package de.tum.cit.aet.hephaestus.reviews.practices.spi;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record CitationProof(CitationVerificationStatus status, String itemSha256, String quoteSha256) {}
