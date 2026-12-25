package de.tum.cit.aet.hephaestus.reviews.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.metrics.AgentMetrics;
import de.tum.cit.aet.hephaestus.platform.logging.LogCapture;
import de.tum.cit.aet.hephaestus.reviews.job.FeedbackProducerReason;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackProducer;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.Connection;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.event.TransactionalEventListenerFactory;
import org.springframework.transaction.support.TransactionTemplate;

/** One count and one record for each seal that commits, and none for a seal that rolls back (G1). */
@Tag("unit")
class ReviewProducerSignalsTest {
    private static final ReviewProducerChosen CHOSEN = new ReviewProducerChosen(
            UUID.randomUUID(), UUID.randomUUID(), 7L, FeedbackProducer.MENTOR, FeedbackProducerReason.OWNER_BOUND);

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private AnnotationConfigApplicationContext context;
    private TransactionTemplate transaction;

    @BeforeEach
    void open() throws Exception {
        var connection = mock(Connection.class);
        var dataSource = mock(DataSource.class);
        when(dataSource.getConnection()).thenReturn(connection);
        context = new AnnotationConfigApplicationContext();
        context.registerBean(
                "org.springframework.transaction.config.internalTransactionalEventListenerFactory",
                TransactionalEventListenerFactory.class);
        context.registerBean(MeterRegistry.class, () -> registry);
        context.register(ReviewProducerSignals.class);
        context.refresh();
        PlatformTransactionManager manager = new DataSourceTransactionManager(dataSource);
        transaction = new TransactionTemplate(manager);
    }

    @AfterEach
    void close() {
        context.close();
    }

    @Test
    void shouldCountAndLogACommittedSealWithItsProducerReasonAndIdsOnly() {
        try (var logs = new LogCapture(ReviewProducerSignals.class)) {
            transaction.executeWithoutResult(status -> {
                context.publishEvent(CHOSEN);
                assertThat(produced("mentor", "owner_bound"))
                        .as("before the commit")
                        .isZero();
            });

            assertThat(logs.events("review.producer.chosen"))
                    .singleElement()
                    .satisfies(fields -> assertThat(fields)
                            .containsEntry("workspace.id", "7")
                            .containsEntry("review.id", CHOSEN.reviewId().toString())
                            .containsEntry("job.id", CHOSEN.jobId().toString())
                            .containsEntry("feedback.producer", "mentor")
                            .containsEntry("feedback.producer.reason", "owner_bound")
                            .hasSize(6));
        }

        assertThat(produced("mentor", "owner_bound")).as("after the commit").isEqualTo(1);
        assertThat(produced("legacy", "owner_bound")).isZero();
    }

    @Test
    void shouldLogTheSharedReasonAndCountTheExactOne() {
        var chosen = new ReviewProducerChosen(
                UUID.randomUUID(),
                UUID.randomUUID(),
                7L,
                FeedbackProducer.OBSERVATIONS,
                FeedbackProducerReason.AUTHOR_NOT_CONSENTING);

        try (var logs = new LogCapture(ReviewProducerSignals.class)) {
            transaction.executeWithoutResult(status -> context.publishEvent(chosen));

            assertThat(logs.events("review.producer.chosen"))
                    .singleElement()
                    .satisfies(fields -> assertThat(fields).containsEntry("feedback.producer.reason", "owner_refused"));
        }

        assertThat(produced("observations", "author_not_consenting")).isEqualTo(1);
    }

    @Test
    void shouldCountAndLogNothingForASealThatRollsBack() {
        try (var logs = new LogCapture(ReviewProducerSignals.class)) {
            transaction.executeWithoutResult(status -> {
                context.publishEvent(CHOSEN);
                status.setRollbackOnly();
            });

            assertThat(logs.events("review.producer.chosen")).isEmpty();
        }

        assertThat(produced("mentor", "owner_bound")).isZero();
        assertThat(registry.find(AgentMetrics.AGENT_JOB_FEEDBACK_PRODUCER).counters())
                .isEmpty();
    }

    @Test
    void shouldCountEachCommittedSealOnce() {
        transaction.executeWithoutResult(status -> context.publishEvent(CHOSEN));
        transaction.executeWithoutResult(status -> context.publishEvent(CHOSEN));

        assertThat(produced("mentor", "owner_bound")).isEqualTo(2);
    }

    private double produced(String producer, String reason) {
        var counter = registry.find(AgentMetrics.AGENT_JOB_FEEDBACK_PRODUCER)
                .tags("producer", producer, "reason", reason)
                .counter();
        return counter == null ? 0 : counter.count();
    }
}
