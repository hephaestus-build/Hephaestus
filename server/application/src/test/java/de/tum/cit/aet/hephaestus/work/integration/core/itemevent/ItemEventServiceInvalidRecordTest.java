package de.tum.cit.aet.hephaestus.work.integration.core.itemevent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.integration.core.metrics.IntegrationCoreMetrics;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integration.core.api.ItemEventService;
import de.tum.cit.aet.hephaestus.work.integration.core.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.integration.core.sync.MutableClock;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.context.ApplicationEventPublisher;

/** An occasion that an invalid stored record withholds reaches an operator: one ERROR line and one refusal count. */
class ItemEventServiceInvalidRecordTest extends BaseUnitTest {
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final ItemEventService events = new ItemEventService(
            mock(ItemEventRepository.class),
            mock(ItemRepository.class),
            mock(ApplicationEventPublisher.class),
            MutableClock.atFixedInstant(),
            new Binder(new MapConfigurationPropertySource())
                    .bindOrCreate("hephaestus.item-event-ledger", ItemEventLedgerProperties.class),
            meters);

    @Test
    void shouldLogTheOccasionIdsAndCountTheRefusalWithoutTheRecordContent() {
        var logger = (Logger) LoggerFactory.getLogger(ItemEventService.class);
        var appender = new ListAppender<ILoggingEvent>();
        appender.start();
        logger.addAppender(appender);
        var eventId = UUID.randomUUID();
        try {
            events.reportInvalidRecord(
                    7L,
                    11L,
                    eventId,
                    new ItemCaptureException(
                            ItemCaptureCode.STORED_RECORD_INVALID,
                            "Retained occasion evidence is unreadable: eventId=9",
                            new IllegalArgumentException("Unexpected character: 'private words of the work'")));
        } finally {
            logger.detachAppender(appender);
        }

        assertThat(meters.counter(
                                IntegrationCoreMetrics.PRACTICE_REVIEW_REFUSED,
                                "phase",
                                "submission",
                                "reason",
                                "STORED_RECORD_INVALID")
                        .count())
                .isEqualTo(1.0);
        assertThat(appender.list).singleElement().satisfies(line -> {
            assertThat(line.getLevel()).isEqualTo(Level.ERROR);
            assertThat(line.getThrowableProxy()).isNull();
            assertThat(line.getFormattedMessage())
                    .contains("workspaceId=7", "itemId=11", "eventId=" + eventId, "reason=STORED_RECORD_INVALID")
                    .doesNotContain("Retained occasion evidence", "private words");
        });
    }

    @Test
    void shouldRefuseToReportAnotherCodeAsAnInvalidRecord() {
        assertThatThrownBy(() -> events.reportInvalidRecord(
                        7L, 11L, UUID.randomUUID(), new ItemCaptureException(ItemCaptureCode.CAPTURE_FAILED, "x")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(meters.find(IntegrationCoreMetrics.PRACTICE_REVIEW_REFUSED).counters())
                .isEmpty();
    }
}
