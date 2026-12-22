package de.tum.cit.aet.hephaestus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SecurityConfigWebhookPathsTest extends BaseUnitTest {

    @Test
    void shouldTakeAnIntegrationsOwnPathAndThePathsBelowIt() {
        assertThat(SecurityConfig.webhookPaths(
                        Stream.of(declaring("/webhooks/slack", "/webhooks/slack/interactivity"), declaring())))
                .containsExactlyInAnyOrder("/webhooks/slack", "/webhooks/slack/interactivity");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {"/**", "/webhooks/**", "/webhooks/github", "/webhooks/slack*", "/webhooks/slackers", "/api/user"
            })
    void shouldRefuseADeclarationOutsideTheIntegrationsOwnPath(String path) {
        assertThatThrownBy(() -> SecurityConfig.webhookPaths(Stream.of(declaring(path))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("SLACK declares the webhook path " + path + ", which is not /webhooks/slack or below it");
    }

    private static IntegrationManifest declaring(String... paths) {
        var manifest = mock(IntegrationManifest.class);
        when(manifest.kind()).thenReturn(IntegrationKind.SLACK);
        when(manifest.webhookPaths()).thenReturn(Set.of(paths));
        return manifest;
    }
}
