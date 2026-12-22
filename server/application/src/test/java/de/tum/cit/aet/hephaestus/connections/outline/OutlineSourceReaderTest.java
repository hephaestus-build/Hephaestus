package de.tum.cit.aet.hephaestus.connections.outline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class OutlineSourceReaderTest extends BaseUnitTest {
    private final OutlineConnectionRepository connectionRepository = mock(OutlineConnectionRepository.class);
    private final OutlineSourceReader service = new OutlineSourceReader(connectionRepository);

    @Test
    void aBlankSubscriptionIdCountsAsNoSubscription() {
        when(connectionRepository.findSources(1L, null))
                .thenReturn(List.of(outlineRow(17L, " "), outlineRow(18L, null), outlineRow(19L, "sub-c")));

        assertThat(service.findActive(1L))
                .extracting(OutlineSource::webhookRegistered)
                .containsExactly(false, false, true);
    }

    private static OutlineConnectionRepository.SourceRow outlineRow(long id, @Nullable String subscriptionId) {
        return new OutlineConnectionRepository.SourceRow(
                id,
                IntegrationState.ACTIVE,
                new ConnectionConfig.OutlineConfig("https://wiki.example.com", subscriptionId, null, Set.of()),
                "team-" + id,
                "https://wiki.example.com");
    }
}
