package de.tum.cit.aet.hephaestus.context.connections.cleanup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ProviderResourceCleanupServices;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource.ResourceType;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection.SlackHeldResources;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection.SlackOAuthClient;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PublicAddressRows;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Clock;
import java.util.Locale;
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
    private ProviderResourceOperationRepository rows;

    @Autowired
    private ProviderResourceOperationOwnerRepository references;

    @Autowired
    private SlackOAuthClient client;

    @Autowired
    private PlatformTransactionManager manager;

    @Autowired
    private CredentialBundleConverter converter;

    @Autowired
    private ProviderResourceCleanupDispatcher dispatcher;

    @Autowired
    private Clock clock;

    @Autowired
    @FixtureSql.Rows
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
        UUID operationId = rows.save(new ProviderResourceOperation(
                        new ProviderResource(
                                IntegrationKind.SLACK,
                                "https://slack.com",
                                ResourceType.BOT_TOKEN,
                                team + "/U-BOT",
                                fingerprint,
                                null),
                        clock.instant().minusSeconds(1)))
                .getId();
        // The dispatcher asks the owners in the order of their workspaces.
        removedOwner(operationId, team, token + "-rotated");
        removedOwner(operationId, team, token);

        dispatcher.dispatch(operationId);

        verify(client).revokeStrict(team, token);
        verify(client, never()).botIdentity(token + "-rotated");
        assertThat(rows.existsById(operationId)).isFalse();
    }

    private void removedOwner(UUID operationId, String team, String token) {
        long workspace = workspaces
                .save(WorkspaceTestFixtures.activeWorkspace("removed-owner-" + UUID.randomUUID()))
                .getId();
        OrganizationJobs.workspace(workspace)
                .run(() -> new TransactionTemplate(manager).executeWithoutResult(status -> {
                    var connection = ConnectionFixtures.slack(
                            workspace,
                            new SlackConfig(team, "U-BOT", SlackHeldResources.tokenFingerprint(token), "Team", null));
                    connection.setCredentials(new BearerToken(token, null), converter);
                    ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
                    connection = connections.saveAndFlush(connection);
                    references.save(new ProviderResourceOperationOwner(
                            ProviderResourceCleanupServices.requesting(connection),
                            rows.findById(operationId).orElseThrow()));
                }));
    }
}
