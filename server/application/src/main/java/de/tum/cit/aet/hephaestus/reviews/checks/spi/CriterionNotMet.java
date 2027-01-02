package de.tum.cit.aet.hephaestus.reviews.checks.spi;

import java.util.UUID;

/**
 * A review found that the work of a person does not meet a question. Published once for each person and question of a
 * review, in the transaction that stores its answers.
 *
 * @param check one of these answers
 */
public record CriterionNotMet(long workspaceId, long accountId, long criterionId, UUID check) {}
