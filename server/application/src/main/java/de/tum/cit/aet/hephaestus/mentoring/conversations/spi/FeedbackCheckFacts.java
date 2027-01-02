package de.tum.cit.aet.hephaestus.mentoring.conversations.spi;

/**
 * What a check found. {@code approvalCurrent} is true for every new check: Approve first ended, and the component stays
 * so that stored checks keep reading.
 */
public record FeedbackCheckFacts(
        long admittedRolloutRevision,
        long evaluatedRolloutRevision,
        boolean inScope,
        boolean evidenceAllowed,
        boolean modelAllowed,
        boolean deliveryEnabled,
        boolean incorrectBasis,
        boolean currentVersion,
        boolean approvalCurrent,
        boolean writeStarted) {}
