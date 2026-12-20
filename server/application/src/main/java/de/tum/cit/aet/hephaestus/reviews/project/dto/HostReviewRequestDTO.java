package de.tum.cit.aet.hephaestus.reviews.project.dto;

import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.jspecify.annotations.NonNull;

/**
 * An editor host asks for the review of a version that its team project submitted, under the review setup that staff
 * offered the team now. It needs no request key: each version has one review for each setup and set of practice
 * versions, so a repeat returns the same review.
 */
public record HostReviewRequestDTO(@NotNull @NonNull UUID versionId) {}
