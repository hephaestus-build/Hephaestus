package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.context.connections.connection.PublicAddressRepository.ProviderChanges;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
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
    private PublicAddressRepository settings;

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
        when(settings.readProviderChanges()).thenReturn(Optional.of(new Row(held, stored, false)));

        assertThat(adapter.providerChangesAllowed()).isEqualTo(allowed);
        assertThat(stopped()).isEqualTo(allowed ? 0 : 1);
    }

    @ParameterizedTest
    @CsvSource({
        "false, https://example.org, true, true",
        "false, https://example.org, false, false",
        "true, https://example.org, true, false",
        // A restored copy carries the confirmation of its source.
        "false, https://old.example.org, true, false"
    })
    void shouldRecognizeAWebhookAtAnotherAddressOnlyAfterAConfirmedMoveThatAllowsChanges(
            boolean held, String stored, boolean confirmed, boolean recognized) {
        lenient().when(settings.readProviderChanges()).thenReturn(Optional.of(new Row(held, stored, confirmed)));

        assertThat(adapter.recognizes("https://old.example.org/webhooks")).isEqualTo(recognized);
        assertThat(adapter.recognizes("https://example.org/webhooks")).isTrue();
        assertThat(adapter.recognizes("not a url")).isFalse();
        assertThat(adapter.recognizes(null)).isFalse();
    }

    /** A hold does not change whose webhook it is. The dispatch permit of the removal refuses while changes are held. */
    @ParameterizedTest
    @CsvSource({
        "false, https://example.org, true, true",
        "true, https://example.org, true, true",
        "false, https://example.org, false, false",
        "true, https://example.org, false, false"
    })
    void shouldLetARemovalGoOnToItsPermitAfterAConfirmedMove(
            boolean held, String stored, boolean confirmed, boolean removable) {
        lenient().when(settings.readProviderChanges()).thenReturn(Optional.of(new Row(held, stored, confirmed)));

        assertThat(adapter.isRemovable("https://old.example.org/webhooks")).isEqualTo(removable);
        assertThat(adapter.isRemovable("https://example.org/webhooks")).isTrue();
        assertThat(adapter.isRemovable("not a url")).isFalse();
        assertThat(adapter.isRemovable(null)).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"false, , true", "true, , false", "false, https://example.org, false"})
    void shouldBeUndecidedOnlyWithoutAnAddressAndWithoutAHold(
            boolean held, @Nullable String stored, boolean undecided) {
        when(settings.readProviderChanges()).thenReturn(Optional.of(new Row(held, stored, false)));

        assertThat(adapter.isUndecided()).isEqualTo(undecided);
    }

    @Test
    void shouldDecideByTheOriginOfAWebhookAndNeverByAnUnreadableUrl() {
        adapter.decideBy("HTTPS://Old.Example.org:443/webhooks/gitlab?key=1");
        adapter.decideBy("not a url");
        adapter.decideBy(null);

        verify(settings).storePublicAddressIfMissing("https://old.example.org");
        verifyNoMoreInteractions(settings);
    }

    @Test
    void shouldJudgeAnOrganizationOnItsOwnHostByTheAddressOfTheInstallation() {
        when(settings.readProviderChanges()).thenReturn(Optional.of(new Row(false, "https://example.org", false)));

        new OrganizationContext(2, "second.example.test", false).bind().run(() -> {
            assertThat(adapter.providerChangesAllowed()).isTrue();
            assertThat(adapter.recognizes("https://second.example.test/webhooks"))
                    .isTrue();
            assertThat(adapter.recognizes("https://example.org/webhooks")).isFalse();
            adapter.decideBy("https://second.example.test/webhooks");
        });

        verify(settings).storePublicAddressIfMissing("https://example.org");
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
        return meters.get(ConnectionMetricNames.PROVIDER_CHANGES_STOPPED)
                .gauge()
                .value();
    }

    private record Row(boolean held, @Nullable String publicAddress, boolean confirmed) implements ProviderChanges {
        @Override
        public boolean getHeld() {
            return held;
        }

        @Override
        public @Nullable String getPublicAddress() {
            return publicAddress;
        }

        @Override
        public boolean getConfirmed() {
            return confirmed;
        }
    }
}
