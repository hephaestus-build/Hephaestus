package de.tum.cit.aet.hephaestus.reviews.runs.host.dto;

import java.util.UUID;
import org.jspecify.annotations.NonNull;

/** The review of the version: the one this request started, or the one the version already had. */
public record HostBoardReviewStartedDTO(@NonNull UUID reviewId) {}
