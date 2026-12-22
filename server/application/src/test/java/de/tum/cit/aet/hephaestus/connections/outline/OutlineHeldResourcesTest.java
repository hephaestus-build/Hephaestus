package de.tum.cit.aet.hephaestus.connections.outline;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.ResourceType;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.net.URI;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class OutlineHeldResourcesTest extends BaseUnitTest {
    private final OutlineHeldResources held = new OutlineHeldResources(
            new PublicApiUrls(AuthPropertiesFixture.withIssuer(URI.create("https://receiver.example.test"))));

    @Test
    void shouldProveItsSubscriptionByTheAddressThatItPostsTo() {
        assertThat(held.of("team", config("key/route"), null))
                .singleElement()
                .extracting(Resource::ownershipHash)
                .isEqualTo(ProviderResourceAdapter.fingerprint(
                        "https://receiver.example.test/webhooks/outline/key/route"));
    }

    @Test
    void shouldHoldASubscriptionWithoutProofWhenItsRouteWasNotRecorded() {
        assertThat(held.of("team", config(null), null))
                .singleElement()
                .extracting(Resource::ownershipHash)
                .isNull();
    }

    @Test
    void shouldNotReadTheTokenOfAnotherServer() {
        var reads = new AtomicInteger();
        var elsewhere = new Resource(
                IntegrationKind.OUTLINE, "https://other.example.test", ResourceType.SUBSCRIPTION, "", "s1", null);

        assertThat(held.removalCredential(elsewhere, config("key/route"), () -> {
                    reads.incrementAndGet();
                    return Optional.<CredentialBundle>of(new BearerToken("ol_api", null));
                }))
                .isEmpty();
        assertThat(reads).hasValue(0);
    }

    private static OutlineConfig config(@Nullable String route) {
        return new OutlineConfig("https://outline.example.test", "s1", route, Set.of());
    }
}
