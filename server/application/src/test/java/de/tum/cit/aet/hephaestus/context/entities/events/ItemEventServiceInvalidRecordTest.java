package de.tum.cit.aet.hephaestus.context.entities.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemEventService;
import de.tum.cit.aet.hephaestus.context.entities.items.item.ItemRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.sync.MutableClock;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.context.ApplicationEventPublisher;

/** An occasion that an invalid stored record withholds reaches an operator: one ERROR line and one refusal count. */
class ItemEventServiceInvalidRecordTest extends BaseUnitTest {
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final ItemEventRepository repository = mock(ItemEventRepository.class);
    private final ItemEventService events = new ItemEventService(
            repository,
            mock(OwnerScope.class),
            mock(ItemEventChangeRepository.class),
            new IntegrationManifestRegistry(List.of()),
            mock(ItemRepository.class),
            mock(ApplicationEventPublisher.class),
            MutableClock.atFixedInstant(),
            new Binder(new MapConfigurationPropertySource())
                    .bindOrCreate("hephaestus.item-event-ledger", ItemEventLedgerProperties.class),
            meters);

    @Test
    void readsARecordWhileItsEventIsKeptButNeverAfterErasure() {
        var id = UUID.randomUUID();
        var row = mock(ItemEventRepository.EvidenceRow.class);
        when(repository.findEvidence(1, 2, id)).thenReturn(Optional.of(row));
        when(row.getName()).thenReturn("opened");
        when(row.getItemVersion()).thenReturn("version");
        when(row.getRetained()).thenReturn(true);
        when(row.getEvidence()).thenReturn("{}");
        assertThat(events.evidence(1, 2, id).record()).isEqualTo("{}");
        when(row.getUnretained()).thenReturn("ERASED");
        assertThat(events.evidence(1, 2, id).record()).isNull();
    }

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
                                CoreMetrics.PRACTICE_REVIEW_REFUSED,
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
        assertThat(meters.find(CoreMetrics.PRACTICE_REVIEW_REFUSED).counters()).isEmpty();
    }
}
