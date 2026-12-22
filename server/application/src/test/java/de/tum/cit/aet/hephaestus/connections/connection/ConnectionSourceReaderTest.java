package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class ConnectionSourceReaderTest extends BaseUnitTest {
    private final ConnectionRepository connectionRepository = mock(ConnectionRepository.class);
    private final ConnectionSourceReader service = new ConnectionSourceReader(connectionRepository);

    @Test
    void aBlankSubscriptionIdCountsAsNoSubscription() {
        when(connectionRepository.findSources(1L, null))
                .thenReturn(List.of(outlineRow(17L, " "), outlineRow(18L, null), outlineRow(19L, "sub-c")));

        assertThat(service.findActiveOutline(1L))
                .extracting(OutlineSource::webhookRegistered)
                .containsExactly(false, false, true);
    }

    private static ConnectionRepository.SourceRow outlineRow(long id, @Nullable String subscriptionId) {
        return new ConnectionRepository.SourceRow(
                id,
                IntegrationState.ACTIVE,
                new ConnectionConfig.OutlineConfig("https://wiki.example.com", subscriptionId, null, Set.of()),
                "team-" + id,
                "https://wiki.example.com",
                null);
    }
}
