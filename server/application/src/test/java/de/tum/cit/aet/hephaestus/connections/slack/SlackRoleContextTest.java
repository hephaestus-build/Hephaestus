package de.tum.cit.aet.hephaestus.connections.slack;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.connections.api.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnectionGuard;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionMetadataQuery;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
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
                .withBean(ConnectionMetadataQuery.class, () -> mock(ConnectionMetadataQuery.class))
                .withBean(ActiveConnectionGuard.class, () -> mock(ActiveConnectionGuard.class))
                .withBean(WorkspaceSummaryQuery.class, () -> mock(WorkspaceSummaryQuery.class))
                .withUserConfiguration(
                        SlackChannelMessagePublishGate.class,
                        SlackWorkspaceResolver.class,
                        SlackUninstallService.class,
                        SlackChannelConsentService.class,
                        SlackAppUninstalledMessageHandler.class,
                        SlackTokensRevokedMessageHandler.class)
                .withPropertyValues(
                        RuntimeRole.SERVER_PROPERTY + "=" + server, "hephaestus.integration.slack.enabled=" + slack)
                .run(context -> {
                    assertThat(context)
                            .hasNotFailed()
                            .doesNotHaveBean(SlackChannelMessagePublishGate.class)
                            .doesNotHaveBean(SlackUninstallService.class)
                            .doesNotHaveBean(SlackChannelConsentService.class)
                            .doesNotHaveBean(SlackAppUninstalledMessageHandler.class)
                            .doesNotHaveBean(SlackTokensRevokedMessageHandler.class);
                    if (server) {
                        assertThat(context).hasSingleBean(SlackStoredBindings.class);
                    } else {
                        assertThat(context).doesNotHaveBean(SlackStoredBindings.class);
                    }
                });
    }
}
