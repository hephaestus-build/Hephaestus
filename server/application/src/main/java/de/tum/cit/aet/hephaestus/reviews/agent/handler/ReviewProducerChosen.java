package de.tum.cit.aet.hephaestus.reviews.agent.handler;

import de.tum.cit.aet.hephaestus.reviews.agent.job.FeedbackProducerReason;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.FeedbackProducer;
import java.util.UUID;

/**
 * A seal chose the producer of a review. Only scoped ids and closed codes: {@link ReviewProducerSignals} counts and
 * logs it once the seal commits.
 */
public record ReviewProducerChosen(
        UUID jobId, UUID reviewId, long workspaceId, FeedbackProducer producer, FeedbackProducerReason reason) {}
