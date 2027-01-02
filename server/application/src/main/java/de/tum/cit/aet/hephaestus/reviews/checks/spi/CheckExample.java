package de.tum.cit.aet.hephaestus.reviews.checks.spi;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
@RawCheckAccess
public record CheckExample(EvidenceCitation citation, String note) {}
