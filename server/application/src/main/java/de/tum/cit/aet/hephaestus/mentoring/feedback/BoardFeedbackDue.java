package de.tum.cit.aet.hephaestus.mentoring.feedback;

import java.util.UUID;

/**
 * The feedback of a board review is to be written. Publish it in the transaction that opens its record.
 *
 * @param attempt which run writes it, from 1
 */
public record BoardFeedbackDue(long workspaceId, UUID reviewId, int attempt) {}
