package de.tum.cit.aet.hephaestus.connections.slack;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.SlackConfig;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.ResourceType;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class SlackHeldResourcesTest extends BaseUnitTest {
    private static final String PRINT = SlackTokenCheck.fingerprint("xoxb-stored");

    private final SlackHeldResources held = new SlackHeldResources();
    private final SlackConfig config = new SlackConfig("T", "U1", PRINT, "Team", 30, Set.of());

    @Test
    void shouldNotReadTheStoredTokenWhenTheConfigurationNamesAnotherOne() {
        var reads = new AtomicInteger();
        var other = new Resource(
                IntegrationKind.SLACK,
                "https://slack.com",
                ResourceType.BOT_TOKEN,
                "T/U1",
                SlackTokenCheck.fingerprint("xoxb-other"),
                null);

        assertThat(held.removalCredential(other, config, () -> {
                    reads.incrementAndGet();
                    return Optional.<CredentialBundle>of(new BearerToken("xoxb-other", null));
                }))
                .isEmpty();
        assertThat(reads).hasValue(0);
    }

    /** Released rows hold this value. It uses no credential encryption key, so it survives a rotation of that key. */
    @Test
    void shouldKeepTheFingerprintOfATokenThatReleasedRowsHold() {
        assertThat(SlackTokenCheck.fingerprint("test-token"))
                .isEqualTo(ProviderResourceAdapter.fingerprint("hephaestus/slack-bot-token/v1test-token"))
                .hasSize(64)
                .isNotEqualTo(ProviderResourceAdapter.fingerprint("test-token"));
    }
}
