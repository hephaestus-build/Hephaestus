package de.tum.cit.aet.hephaestus.operations.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.operations.metrics.OperationsMetrics;
import de.tum.cit.aet.hephaestus.operations.settings.InstanceSettingsRepository.ProviderChanges;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.net.URI;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.Mock;
import org.springframework.dao.DataAccessResourceFailureException;

/** Which stored row lets the server change something at a provider, and what the gauge shows for it. */
class ProviderChangesTest extends BaseUnitTest {

    @Mock
    private InstanceSettingsRepository settings;

    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private ProviderChangesAdapter adapter;

    @BeforeEach
    void setUp() {
        var urls = new PublicApiUrls(AuthPropertiesFixture.withIssuer(URI.create("https://example.org/api")));
        adapter = new ProviderChangesAdapter(settings, urls);
        new ProviderChangesMetrics(adapter, meters);
    }

    @ParameterizedTest
    @CsvSource({
        "false, https://example.org, true",
        "false, https://example.org:443, true",
        "false, HTTPS://EXAMPLE.ORG, true",
        "true, https://example.org, false",
        "false, https://old.example.org, false",
        "false, http://example.org, false",
        "false, not a url, false",
        "false, , false"
    })
    void shouldAllowChangesOnlyForTheConfiguredAddressWithoutAHold(
            boolean held, @Nullable String stored, boolean allowed) {
        when(settings.readProviderChanges()).thenReturn(Optional.of(new Row(held, stored)));

        assertThat(adapter.providerChangesAllowed()).isEqualTo(allowed);
        assertThat(stopped()).isEqualTo(allowed ? 0 : 1);
    }

    @Test
    void shouldRefuseChangesWithoutASettingsRow() {
        when(settings.readProviderChanges()).thenReturn(Optional.empty());

        assertThat(adapter.providerChangesAllowed()).isFalse();
        assertThat(stopped()).isEqualTo(1);
    }

    @Test
    void shouldAllowNothingAndShowNoValueWhenTheRowCannotBeRead() {
        when(settings.readProviderChanges()).thenThrow(new DataAccessResourceFailureException("no connection"));

        assertThatThrownBy(adapter::providerChangesAllowed).isInstanceOf(DataAccessResourceFailureException.class);
        assertThat(stopped()).isNaN();
    }

    private double stopped() {
        return meters.get(OperationsMetrics.PROVIDER_CHANGES_STOPPED).gauge().value();
    }

    private record Row(boolean held, @Nullable String publicAddress) implements ProviderChanges {
        @Override
        public boolean getHeld() {
            return held;
        }

        @Override
        public @Nullable String getPublicAddress() {
            return publicAddress;
        }
    }
}
