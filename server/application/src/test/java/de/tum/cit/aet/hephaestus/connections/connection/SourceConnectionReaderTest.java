package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection.ReportedProblem;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.SourceConnectionRow;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnection.Health;
import de.tum.cit.aet.hephaestus.connections.provider.AuthMode;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

class SourceConnectionReaderTest extends BaseUnitTest {
    private static final String GITLAB = "https://gitlab.example.test";
    private static final GitHubPatConfig PAT = new GitHubPatConfig(null);
    private static final GitHubAppConfig APP = new GitHubAppConfig(101L, null);
    private static final GitLabConfig GROUP = new GitLabConfig(GITLAB, 41L, null);

    private final ConnectionRepository connections = mock(ConnectionRepository.class);
    private final CredentialReader credentials = mock(CredentialReader.class);
    private final SourceConnectionReader sources = new SourceConnectionReader(connections, credentials);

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

    @ParameterizedTest
    @CsvSource(
            nullValues = "none",
            value = {"glpat, true", "' ', false", "none, false"})
    void shouldSayWhetherTheActiveConnectionHasAToken(@Nullable String stored, boolean expected) {
        var connection = mock(Connection.class);
        when(connections.findActive(42L, IntegrationKind.GITLAB)).thenReturn(Optional.of(connection));
        when(credentials.credentialsOf(connection))
                .thenReturn(Optional.ofNullable(stored).map(token -> new BearerToken(token, null)));

        assertThat(sources.hasToken(42L, IntegrationKind.GITLAB)).isEqualTo(expected);
        assertThat(sources.hasToken(42L, IntegrationKind.GITHUB)).isFalse();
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
                                new Health(false, false))),
                Arguments.of(
                        IntegrationKind.GITHUB,
                        PAT,
                        source(
                                IntegrationKind.GITHUB,
                                AuthMode.ACCESS_TOKEN,
                                gitHub,
                                null,
                                null,
                                new Health(false, false))),
                Arguments.of(IntegrationKind.GITLAB, GROUP, gitLab()));
    }

    @ParameterizedTest
    @EnumSource(ConnectionProblemType.class)
    void shouldTellARefusedCredentialAndASuspendedInstallationFromEveryOtherProblem(ConnectionProblemType problem) {
        active(row(IntegrationKind.GITHUB, APP, problem));

        var health = sources.findActive(42L).orElseThrow().health();

        assertThat(health.credentialRefused()).isEqualTo(problem == ConnectionProblemType.CREDENTIAL_REFUSED);
        assertThat(health.providerSuspended()).isEqualTo(problem == ConnectionProblemType.PROVIDER_SUSPENDED);
    }

    private void active(SourceConnectionRow... rows) {
        when(connections.findSourceConnections(42L, null, SourceConnectionReader.SOURCE_KINDS))
                .thenReturn(List.of(rows));
    }

    private static SourceConnectionRow row(
            IntegrationKind kind, ConnectionConfig config, @Nullable ConnectionProblemType problem) {
        Map<ConnectionProblemType, ReportedProblem> reported =
                problem == null ? Map.of() : Map.of(problem, new ReportedProblem(null, 1, Set.of(), true));
        return new SourceConnectionRow(7L, kind, ConnectionState.ACTIVE, 2L, 3L, 5L, config, "instance", reported);
    }

    private static SourceConnection gitLab() {
        return source(IntegrationKind.GITLAB, AuthMode.ACCESS_TOKEN, GITLAB, null, 41L, new Health(false, false));
    }

    private static SourceConnection source(
            IntegrationKind kind,
            AuthMode authMode,
            String serverUrl,
            @Nullable Long installationId,
            @Nullable Long groupId,
            Health health) {
        return new SourceConnection(
                new ConnectionFencingToken(7L, kind, 2L, 3L),
                ConnectionState.ACTIVE,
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
