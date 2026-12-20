package de.tum.cit.aet.hephaestus.mentor.practices.spi;

import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackState;
import java.util.UUID;

/** What a decision committed: the recorded decision and the state the feedback is in. */
public record FeedbackDecisionOutcome(UUID decisionId, FeedbackState state) {}
