package de.tum.cit.aet.hephaestus.connections.repair;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.ResourceType;
import de.tum.cit.aet.hephaestus.connections.slack.SlackHeldResources;
import de.tum.cit.aet.hephaestus.connections.slack.SlackOAuthClient;
import de.tum.cit.aet.hephaestus.connections.slack.connect.SlackConfig;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import de.tum.cit.aet.hephaestus.testconfig.PublicAddressRows;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Clock;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class SlackTokenRevocationIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ProviderResourceRepairRepository rows;

    @Autowired
    private ConnectionProviderRepairRepository references;

    @Autowired
    private SlackOAuthClient client;

    @Autowired
    private PlatformTransactionManager manager;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private ProviderResourceRepairDispatcher dispatcher;

    @Autowired
    private Clock clock;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PublicApiUrls publicApiUrls;

    @BeforeEach
    void permitTheRemoval() {
        PublicAddressRows.belongTo(jdbc, publicApiUrls);
    }

    @AfterEach
    void resetSlack() {
        reset(client);
    }

    @Test
    void shouldUseTheMatchingTokenWhenTheFirstSurvivingOwnerHasAlreadyRotatedItsCredential() {
        String suffix = UUID.randomUUID().toString();
        String team = "T" + suffix.replace("-", "").substring(0, 10).toUpperCase(Locale.ROOT);
        String token = "test-bot-token-" + suffix;
        String fingerprint = SlackHeldResources.tokenFingerprint(token);
        when(client.botIdentity(token)).thenReturn(new SlackOAuthClient.BotIdentity(true, team, "U-BOT", null));
        UUID repairId = Objects.requireNonNull(new TransactionTemplate(manager).execute(status -> {
            var row = rows.save(new ProviderResourceRepair(
                    new ProviderResourceAdapter.Resource(
                            IntegrationKind.SLACK,
                            "https://slack.com",
                            ResourceType.BOT_TOKEN,
                            team + "/U-BOT",
                            fingerprint,
                            null),
                    clock.instant().minusSeconds(1)));
            references.saveAndFlush(new ConnectionProviderRepair(removedOwner(team), row));
            references.saveAndFlush(new ConnectionProviderRepair(removedOwner(team), row));
            var ordered = references.findByRepair_Id(row.getId());
            for (int index = 0; index < ordered.size(); index++) {
                Connection connection = ordered.get(index).getConnection();
                String value = index == 0 ? token + "-rotated" : token;
                connection.setConfig(
                        new SlackConfig(team, "U-BOT", SlackHeldResources.tokenFingerprint(value), "Team", null));
                connection.setCredentials(new BearerToken(value, null), converter);
            }
            return row.getId();
        }));

        dispatcher.dispatch(repairId);

        verify(client).revokeStrict(token);
        verify(client, never()).botIdentity(token + "-rotated");
        assertThat(rows.existsById(repairId)).isFalse();
    }

    private Connection removedOwner(String team) {
        var connection = new Connection(
                workspaces
                        .save(WorkspaceTestFixtures.activeWorkspace("removed-owner-" + UUID.randomUUID()))
                        .getId(),
                IntegrationKind.SLACK,
                team,
                new SlackConfig(team, "U-BOT", null, "Team", null));
        ConnectionFixtures.reachState(connection, IntegrationState.UNINSTALLED);
        return connections.saveAndFlush(connection);
    }
}
