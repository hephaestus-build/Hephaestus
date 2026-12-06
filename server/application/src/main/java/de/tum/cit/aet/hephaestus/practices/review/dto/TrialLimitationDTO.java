package de.tum.cit.aet.hephaestus.practices.review.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * One kind of what a trial's capture could not include, such as hidden elements, and how often it occurs.
 *
 * @param code the limitation code
 * @param count how often the reviewed work's capture recorded it
 */
public record TrialLimitationDTO(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String code,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long count) {}
