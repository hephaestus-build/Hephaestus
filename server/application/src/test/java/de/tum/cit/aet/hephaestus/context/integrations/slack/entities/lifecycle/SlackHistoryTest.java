package de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.MessageHistory;
import de.tum.cit.aet.hephaestus.context.evidence.Retention;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class SlackHistoryTest extends BaseUnitTest {
    @Mock
    private MessageHistory connections;

    @Test
    void onlyAShorterConnectionPeriodCanMoveTheHistoryCutoff() {
        var history = new SlackHistory(connections, new Retention(12, 90));
        var now = Instant.parse("2028-02-29T13:45:00Z");
        var year = Instant.parse("2027-02-28T13:45:00Z");

        when(connections.retentionDays(1)).thenReturn(OptionalInt.empty());
        when(connections.retentionDays(2)).thenReturn(OptionalInt.of(365));
        when(connections.retentionDays(3)).thenReturn(OptionalInt.of(500));

        assertThat(history.cutoff(1, now)).isEqualTo(year);
        assertThat(history.cutoff(2, now)).isEqualTo(Instant.parse("2027-03-01T13:45:00Z"));
        assertThat(history.cutoff(3, now)).isEqualTo(year);
    }
}
