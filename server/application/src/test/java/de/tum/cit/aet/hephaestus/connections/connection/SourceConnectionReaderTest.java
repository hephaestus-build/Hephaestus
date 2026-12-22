package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.AuthMode;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionGrant;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationAttentionChangedEvent.Problem;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationState;
import de.tum.cit.aet.hephaestus.connections.api.SourceConnection;
import de.tum.cit.aet.hephaestus.connections.api.SourceConnection.Health;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.WebhookFailure;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.SourceConnectionRow;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

class SourceConnectionReaderTest extends BaseUnitTest {
    private static final String GITLAB = "https://gitlab.example.test";
    private static final GitHubPatConfig PAT = new GitHubPatConfig("acme", null, Set.of());
    private static final GitHubAppConfig APP = new GitHubAppConfig(101L, "acme", null, Set.of());
    private static final GitLabConfig GROUP = new GitLabConfig(GITLAB, 41L, null, Set.of(), null);

    private final ConnectionRepository connections = mock(ConnectionRepository.class);
    private final SourceConnectionReader sources = new SourceConnectionReader(connections);

    @Test
    void shouldChooseNoConnectionWhenTwoCodeHostsAreActive() {
        active(row(IntegrationKind.GITHUB, PAT, null), row(IntegrationKind.GITLAB, GROUP, null));

        assertThatIllegalStateException().isThrownBy(() -> sources.findActive(42L));
        assertThatIllegalStateException().isThrownBy(() -> sources.findActive(42L, IntegrationKind.GITHUB));
        assertThatIllegalStateException().isThrownBy(() -> sources.findActive(42L, IntegrationKind.GITLAB));
    }

    @Test
    void shouldFindNothingWhenTheWorkspaceHasNoActiveCodeHost() {
        active();

        assertThat(sources.findActive(42L)).isEmpty();
    }

    @Test
    void shouldFindTheConnectionOnlyForItsOwnProvider() {
        active(row(IntegrationKind.GITHUB, PAT, null));

        assertThat(sources.findActive(42L, IntegrationKind.GITHUB)).isEqualTo(sources.findActive(42L));
        assertThat(sources.findActive(42L, IntegrationKind.GITHUB)).isPresent();
        assertThat(sources.findActive(42L, IntegrationKind.GITLAB)).isEmpty();
    }

    @Test
    void shouldFindNothingWhenTheSettingsBelongToAnotherProvider() {
        active(row(IntegrationKind.GITHUB, GROUP, null));

        assertThat(sources.findActive(42L)).isEmpty();
    }

    @ParameterizedTest
    @MethodSource("facts")
    void shouldReturnTheFactsOfOneRow(IntegrationKind kind, ConnectionConfig config, SourceConnection expected) {
        active(row(kind, config, null));

        assertThat(sources.findActive(42L)).contains(expected);
    }

    static Stream<Arguments> facts() {
        String gitHub = "https://github.com";
        return Stream.of(
                Arguments.of(
                        IntegrationKind.GITHUB,
                        APP,
                        source(
                                IntegrationKind.GITHUB,
                                AuthMode.INSTALLATION_APP,
                                gitHub,
                                101L,
                                null,
                                new Health(false, false, true, false))),
                Arguments.of(
                        IntegrationKind.GITHUB,
                        PAT,
                        source(
                                IntegrationKind.GITHUB,
                                AuthMode.PERSONAL_ACCESS_TOKEN,
                                gitHub,
                                null,
                                null,
                                new Health(false, false, null, false))),
                Arguments.of(IntegrationKind.GITLAB, GROUP, gitLab(false, false)),
                Arguments.of(
                        IntegrationKind.GITLAB, new GitLabConfig(GITLAB, 41L, 9L, Set.of(), null), gitLab(true, false)),
                Arguments.of(
                        IntegrationKind.GITLAB,
                        GROUP.withProjectHook(7L, 8L, "hash", "ownership-marker"),
                        gitLab(true, false)),
                Arguments.of(
                        IntegrationKind.GITLAB,
                        GROUP.withWebhookFailure(WebhookFailure.HTTP_ERROR),
                        gitLab(false, true)));
    }

    @ParameterizedTest
    @EnumSource(Problem.class)
    void shouldTellARefusedCredentialAndASuspendedInstallationFromEveryOtherProblem(Problem problem) {
        active(row(IntegrationKind.GITHUB, APP, problem));

        var health = sources.findActive(42L).orElseThrow().health();

        assertThat(health.credentialRefused()).isEqualTo(problem == Problem.CREDENTIAL_REVOKED);
        assertThat(health.providerSuspended()).isEqualTo(problem == Problem.PROVIDER_SUSPENDED);
    }

    private void active(SourceConnectionRow... rows) {
        when(connections.findSourceConnections(42L, null, SourceConnectionReader.SOURCE_KINDS))
                .thenReturn(List.of(rows));
    }

    private static SourceConnectionRow row(IntegrationKind kind, ConnectionConfig config, @Nullable Problem problem) {
        return new SourceConnectionRow(7L, kind, IntegrationState.ACTIVE, 2L, 3L, 5L, config, "instance", problem);
    }

    private static SourceConnection gitLab(boolean webhookRegistered, boolean webhookFailed) {
        return source(
                IntegrationKind.GITLAB,
                AuthMode.PERSONAL_ACCESS_TOKEN,
                GITLAB,
                null,
                41L,
                new Health(false, false, webhookRegistered, webhookFailed));
    }

    private static SourceConnection source(
            IntegrationKind kind,
            AuthMode authMode,
            String serverUrl,
            @Nullable Long installationId,
            @Nullable Long groupId,
            Health health) {
        return new SourceConnection(
                new ConnectionGrant(7L, kind, 2L, 3L),
                IntegrationState.ACTIVE,
                5L,
                authMode,
                serverUrl,
                serverUrl,
                installationId,
                groupId,
                "instance",
                health);
    }
}
