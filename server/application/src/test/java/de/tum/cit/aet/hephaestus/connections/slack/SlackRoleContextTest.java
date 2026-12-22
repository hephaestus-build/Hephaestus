package de.tum.cit.aet.hephaestus.connections.slack;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentor.slack.webhook.SlackAppUninstalledMessageHandler;
import de.tum.cit.aet.hephaestus.mentor.slack.webhook.SlackTokensRevokedMessageHandler;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

@Tag("unit")
class SlackRoleContextTest {

    @ParameterizedTest
    @CsvSource({"false,true", "true,false"})
    void shouldHandleARemovalOnlyOnAServerWithSlackEnabled(boolean server, boolean slack) {
        new ApplicationContextRunner()
                .withUserConfiguration(
                        SlackUninstallService.class,
                        SlackAppUninstalledMessageHandler.class,
                        SlackTokensRevokedMessageHandler.class)
                .withPropertyValues(
                        RuntimeRole.SERVER_PROPERTY + "=" + server, "hephaestus.integration.slack.enabled=" + slack)
                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .doesNotHaveBean(SlackRemoval.class)
                        .doesNotHaveBean(SlackAppUninstalledMessageHandler.class)
                        .doesNotHaveBean(SlackTokensRevokedMessageHandler.class));
    }
}
