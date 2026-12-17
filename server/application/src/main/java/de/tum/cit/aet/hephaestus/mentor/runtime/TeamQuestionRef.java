package de.tum.cit.aet.hephaestus.mentor.runtime;

import java.util.UUID;

/**
 * The question that a team's request answers, as its source names it.
 *
 * @param reviewId the review that the question's thread discusses
 * @param askerId the member who asked; the answer never names them
 */
public record TeamQuestionRef(UUID reviewId, long askerId, UUID threadId, UUID messageId) {}
