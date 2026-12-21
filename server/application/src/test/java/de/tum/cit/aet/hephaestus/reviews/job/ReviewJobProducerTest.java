package de.tum.cit.aet.hephaestus.reviews.job;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackProducer;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** A job reports no producer before its seal chooses one (ADR 0160). */
@Tag("unit")
class ReviewJobProducerTest {

    @Test
    void shouldReportNeitherProducerNorReasonBeforeItsSealChoosesOne() {
        var job = new ReviewJob();

        assertThat(job.getFeedbackProducer()).isNull();
        assertThat(job.getFeedbackProducerReason()).isNull();
    }

    @Test
    void shouldReportTheProducerAndReasonThatTheSealChose() {
        var job = new ReviewJob();

        job.setFeedbackProducer(FeedbackProducer.MENTOR);
        job.setFeedbackProducerReason(FeedbackProducerReason.OWNER_BOUND);

        assertThat(job.getFeedbackProducer()).isEqualTo(FeedbackProducer.MENTOR);
        assertThat(job.getFeedbackProducerReason()).isEqualTo(FeedbackProducerReason.OWNER_BOUND);
    }
}
