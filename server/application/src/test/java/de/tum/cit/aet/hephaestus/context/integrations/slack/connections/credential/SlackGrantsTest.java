package de.tum.cit.aet.hephaestus.context.integrations.slack.connections.credential;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageGrant;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectedWorkspaces;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectedWorkspaces.Row;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class SlackGrantsTest extends BaseUnitTest {
    private static final BearerToken TOKEN = new BearerToken("synthetic-token", null);
    private static final BearerToken NEW_TOKEN = new BearerToken("replacing-token", null);

    private final ConnectedWorkspaces workspaces = new ConnectedWorkspaces();
    private final SlackGrants grants = new SlackGrants(workspaces.query(), workspaces);

    private void connected(@Nullable String botUserId) {
        connected(botUserId, 1L, TOKEN);
    }

    private void connected(@Nullable String botUserId, long credentialGeneration, @Nullable BearerToken token) {
        workspaces.connect(
                17L,
                new Row(
                        new ConnectionFencingToken(42L, IntegrationKind.SLACK, 1, credentialGeneration),
                        new SlackConfig("T1", botUserId, null, "Acme", null),
                        token));
    }

    @Test
    void shouldGiveTheTokenThatTheConnectionStoresNow() {
        connected("U1");
        var grant = grants.find(17L).orElseThrow();

        assertThat(grant.teamId()).isEqualTo("T1");
        assertThat(grants.token(grant)).isEqualTo(TOKEN);

        connected("U1", 2L, NEW_TOKEN);
        assertThat(grants.token(grant)).isEqualTo(NEW_TOKEN);
    }

    @Test
    void shouldFindNoConnectionThatStoresNoToken() {
        connected("U1", 1L, null);

        assertThat(grants.find(17L)).isEmpty();
        assertThat(grants.findWithBot(17L, "T1", ConnectionPurpose.WORK)).isEmpty();
    }

    @Test
    void shouldGiveNoTokenOfAConnectionThatWasMadeAgain() {
        connected("U1");
        var grant = grants.find(17L).orElseThrow();
        var older = new MessageGrant(17L, 42L, "T1", grant.lifecycleGeneration() - 1, ConnectionPurpose.WORK, null);

        assertThatThrownBy(() -> grants.token(older)).isInstanceOf(ConnectionEndedException.class);
        assertThat(workspaces.tokenReads()).isZero();
    }

    @Test
    void shouldGiveNoTokenAfterTheConnectionEnded() {
        connected("U1");
        var grant = grants.find(17L).orElseThrow();
        workspaces.disconnect(17L);

        assertThatThrownBy(() -> grants.token(grant)).isInstanceOf(ConnectionEndedException.class);
        assertThat(grants.findWithBot(17L, 42L, "T1", ConnectionPurpose.WORK)).isEmpty();
        assertThat(grants.findWithBot(17L, "T1", ConnectionPurpose.WORK)).isEmpty();
        assertThat(workspaces.tokenReads()).isZero();
    }

    @Test
    void shouldFindTheConnectionOfTheTeamOnlyForAnEligibleReply() {
        workspaces.connect(17L, () -> {
            throw new AssertionError("An ineligible reply reads no connection");
        });
        assertThat(grants.find(17L, "T1", ConnectionPurpose.WORK, () -> false)).isEmpty();

        connected("U1");
        assertThat(grants.find(17L, "T1", ConnectionPurpose.WORK, () -> true)).isPresent();
    }

    @Test
    void shouldFindTheBotOfThePinnedConnection() {
        connected("U1");

        var bot = grants.findWithBot(17L, 42L, "T1", ConnectionPurpose.WORK).orElseThrow();

        assertThat(bot.botUserId()).isEqualTo("U1");
        assertThat(bot.isBot("U1")).isTrue();
        assertThat(bot.isBot("U2")).isFalse();
        assertThat(bot.isBot(null)).isFalse();
        assertThat(grants.findWithBot(17L, "T1", ConnectionPurpose.WORK)).contains(bot);
        assertThat(grants.find(17L)).contains(bot);
    }

    @Test
    void shouldFindNoBotForAnotherTeamOrWithoutABotUser() {
        connected("U1");
        assertThat(grants.findWithBot(17L, 42L, "T2", ConnectionPurpose.WORK)).isEmpty();

        connected(null);
        assertThat(grants.find(17L).orElseThrow().isBot(null))
                .as("a message without an author is not the bot's when the bot is unknown")
                .isFalse();
        assertThat(grants.findWithBot(17L, 42L, "T1", ConnectionPurpose.WORK)).isEmpty();
        assertThat(grants.findWithBot(17L, "T1", ConnectionPurpose.WORK)).isEmpty();
    }

    @Test
    void shouldReadTheTokenForARestoreWithoutRecordingItsReadability() {
        connected("U1");
        var grant = grants.find(17L, ConnectionPurpose.RESTORE_READBACK).orElseThrow();

        assertThat(grants.token(grant)).isEqualTo(TOKEN);

        assertThat(workspaces.recorded()).isFalse();
    }

    @Test
    void shouldDoNoWorkOfAWorkspaceThatStopped() {
        connected("U1");
        var grant = grants.find(17L).orElseThrow();
        workspaces.suspend(17L);

        assertThatThrownBy(() -> grants.token(grant)).isInstanceOf(ConnectionEndedException.class);
        assertThat(grants.find(17L)).isEmpty();
        assertThat(grants.find(17L, "T1", ConnectionPurpose.WORK, () -> true)).isEmpty();
        assertThat(grants.findWithBot(17L, 42L, "T1", ConnectionPurpose.WORK)).isEmpty();
        assertThat(grants.findWithBot(17L, "T1", ConnectionPurpose.WORK)).isEmpty();
        assertThat(workspaces.tokenReads()).isZero();
    }

    @ParameterizedTest
    @EnumSource(
            value = ConnectionPurpose.class,
            names = {"WORK", "STARTED_WRITE"},
            mode = EnumSource.Mode.EXCLUDE)
    void shouldReachSlackForWhatAPersonIsOwedWhileTheWorkspaceIsNotActive(ConnectionPurpose purpose) {
        connected("U1");
        workspaces.suspend(17L);

        var grant = grants.find(17L, purpose).orElseThrow();

        assertThat(grant.purpose()).isEqualTo(purpose);
        assertThat(grants.token(grant)).isEqualTo(TOKEN);
        assertThat(grants.find(17L, "T1", purpose, () -> true)).contains(grant);
        assertThat(grants.findWithBot(17L, 42L, "T1", purpose)).contains(grant);

        workspaces.disconnect(17L);
        assertThatThrownBy(() -> grants.token(grant)).isInstanceOf(ConnectionEndedException.class);
        assertThat(grants.find(17L, purpose)).isEmpty();
    }
}
