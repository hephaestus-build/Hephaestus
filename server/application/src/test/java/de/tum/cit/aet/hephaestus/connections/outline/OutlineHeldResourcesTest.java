package de.tum.cit.aet.hephaestus.connections.outline;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.api.HookSet;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.OutlineConfig;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.ResourceType;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.net.URI;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class OutlineHeldResourcesTest extends BaseUnitTest {
    private static final OutlineConfig CONFIG = new OutlineConfig("https://outline.example.test");
    private final OutlineHeldResources held = new OutlineHeldResources(
            new PublicApiUrls(AuthPropertiesFixture.withIssuer(URI.create("https://receiver.example.test"))));

    @Test
    void shouldProveItsSubscriptionByTheAddressThatItPostsTo() {
        assertThat(subscription("key/route").ownershipHash())
                .isEqualTo(ProviderResourceAdapter.fingerprint(
                        "https://receiver.example.test/webhooks/outline/key/route"));
    }

    @Test
    void shouldHoldASubscriptionWithoutProofWhenItsRouteWasNotRecorded() {
        assertThat(subscription(null).ownershipHash()).isNull();
    }

    @Test
    void shouldNotReadTheTokenOfAnotherServer() {
        var reads = new AtomicInteger();
        var elsewhere = new Resource(
                IntegrationKind.OUTLINE, "https://other.example.test", ResourceType.SUBSCRIPTION, "", "s1", null);

        assertThat(held.removalCredential(elsewhere, CONFIG, () -> {
                    reads.incrementAndGet();
                    return Optional.<CredentialBundle>of(new BearerToken("ol_api", null));
                }))
                .isEmpty();
        assertThat(reads).hasValue(0);
    }

    private Resource subscription(@Nullable String route) {
        var set = new HookSet(
                UUID.randomUUID(),
                HookSet.Target.SUBSCRIPTION,
                route,
                List.of(new HookSet.Hook(UUID.randomUUID(), null, "s1", null)));
        return held.hook(CONFIG, set, set.hooks().getFirst());
    }
}
