package de.tum.cit.aet.hephaestus.connections.provider.slack.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionGuard;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionActivationQuery;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackStoredConnections;
import de.tum.cit.aet.hephaestus.mentor.slack.channel.SlackChannelConsentService;
import de.tum.cit.aet.hephaestus.mentor.slack.webhook.SlackChannelMessagePublishGate;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

@Tag("unit")
class SlackRoleContextTest {

    @ParameterizedTest
    @CsvSource({"false,true", "true,false"})
    void shouldKeepRetentionReadsOnTheServerButOmitIngressAndRemovalWhenDisabled(boolean server, boolean slack) {
        new ApplicationContextRunner()
                .withBean(ConnectionRepository.class, () -> mock(ConnectionRepository.class))
                .withBean(ConnectionQueries.class, () -> mock(ConnectionQueries.class))
                .withBean(ConnectionActivationQuery.class, () -> mock(ConnectionActivationQuery.class))
                .withBean(ActiveConnectionGuard.class, () -> mock(ActiveConnectionGuard.class))
                .withBean(WorkspaceSummaryQuery.class, () -> mock(WorkspaceSummaryQuery.class))
                .withUserConfiguration(
                        SlackChannelMessagePublishGate.class,
                        SlackConnectionResolver.class,
                        SlackBotTokenRevocationService.class,
                        SlackChannelConsentService.class,
                        SlackAppUninstalledEventHandler.class,
                        SlackTokensRevokedEventHandler.class)
                .withPropertyValues(
                        RuntimeRole.SERVER_PROPERTY + "=" + server, "hephaestus.integration.slack.enabled=" + slack)
                .run(context -> {
                    assertThat(context)
                            .hasNotFailed()
                            .doesNotHaveBean(SlackChannelMessagePublishGate.class)
                            .doesNotHaveBean(SlackBotTokenRevocationService.class)
                            .doesNotHaveBean(SlackChannelConsentService.class)
                            .doesNotHaveBean(SlackAppUninstalledEventHandler.class)
                            .doesNotHaveBean(SlackTokensRevokedEventHandler.class);
                    if (server) {
                        assertThat(context).hasSingleBean(SlackStoredConnections.class);
                    } else {
                        assertThat(context).doesNotHaveBean(SlackStoredConnections.class);
                    }
                });
    }
}
