package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection.GroupFacts;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection.InstallationFacts;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection.ToolFacts;
import de.tum.cit.aet.hephaestus.connections.connection.Connection.ReportedProblem;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.SourceConnectionRow;
import de.tum.cit.aet.hephaestus.connections.contract.Connection.Grant;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources.Use;
import de.tum.cit.aet.hephaestus.connections.provider.AuthMode;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceSummaryFixtures;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery.WorkspaceState;
import java.time.Instant;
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
    private static final Instant SINCE = Instant.parse("2026-03-01T00:00:00Z");

    private final ConnectionRepository connections = mock(ConnectionRepository.class);
    private final CredentialReader credentials = mock(CredentialReader.class);
    private final WorkspaceSummaryQuery workspaces = WorkspaceSummaryFixtures.active(42L);
    private final SourceConnectionReader sources =
            new SourceConnectionReader(connections, credentials, workspaces, mock(ConnectionWebhooks.class));
    private final RepositorySourceQuery repositories = new RepositorySourceQuery(sources);

    @Test
    void shouldChooseNoConnectionWhenTwoCodeHostsAreActive() {
        active(row(IntegrationKind.GITHUB, PAT, null), row(IntegrationKind.GITLAB, GROUP, null));

        assertThatIllegalStateException().isThrownBy(() -> sources.findActive(42L));
        assertThatIllegalStateException().isThrownBy(() -> sources.findActive(42L, IntegrationKind.GITHUB));
        assertThatIllegalStateException().isThrownBy(() -> sources.findActive(42L, IntegrationKind.GITLAB));
    }

    @Test
    void shouldFindTheCodeHostBesideAnActiveToolThatHoldsNoCode() {
        var outline = row(IntegrationKind.OUTLINE, new OutlineConfig("https://outline.example.test", "team"), null);
        active(outline);
        assertThat(sources.findActive(42L)).isEmpty();

        active(outline, row(IntegrationKind.GITLAB, GROUP, null));
        assertThat(sources.findActive(42L)).contains(gitLab());
    }

    @Test
    void shouldFindNothingWhenTheWorkspaceHasNoActiveCodeHost() {
        active();

        assertThat(sources.findActive(42L)).isEmpty();
    }

    @Test
    void shouldGiveNoConnectionForRequestsOfAWorkspaceThatIsNotActive() {
        active(row(IntegrationKind.GITHUB, PAT, null));
        assertThat(sources.findForRequests(42L))
                .isEqualTo(sources.findActive(42L))
                .isPresent();

        when(workspaces.findState(42L)).thenReturn(Optional.of(new WorkspaceState(42L, "acme", "SUSPENDED", false)));

        assertThat(sources.findForRequests(42L)).isEmpty();
        assertThat(sources.findActive(42L)).isPresent();
        assertThat(repositories.source(42L, Use.REQUEST)).isEmpty();
        assertThat(repositories.source(42L, Use.ACTIVE)).isPresent();
        verifyNoInteractions(credentials);
    }

    @Test
    void shouldGiveNoConnectionForRequestsWhileTheProviderSuspendsTheApp() {
        active(row(IntegrationKind.GITHUB, APP, null));
        assertThat(sources.findForRequests(42L)).isPresent();
        var grant = repositories.source(42L, Use.REQUEST).orElseThrow().grant();
        assertThat(grant.connection().workspaceId()).isEqualTo(42L);
        assertThat(grant.connection().providerAccountId()).isEqualTo("instance");
        assertThat(ConnectionFencingToken.from(grant))
                .isEqualTo(new ConnectionFencingToken(7L, IntegrationKind.GITHUB, 2L, 3L));
        assertThat(sources.providerSuspended(42L)).isFalse();

        active(row(IntegrationKind.GITHUB, APP, ConnectionProblemType.PROVIDER_SUSPENDED));

        assertThat(sources.findForRequests(42L)).isEmpty();
        assertThat(sources.findActive(42L)).isPresent();
        assertThat(repositories.source(42L, Use.REQUEST)).isEmpty();
        assertThat(repositories.source(42L, Use.ACTIVE)).isPresent();
        assertThat(sources.providerSuspended(42L)).isTrue();
    }

    @Test
    void shouldRenewOnlyAnOlderCredentialOfThisConnectionAndLifecycle() {
        active(row(IntegrationKind.GITHUB, PAT, null));
        var current = repositories.source(42L, Use.REQUEST).orElseThrow().grant();
        var identity = current.connection();
        assertThat(repositories.renewed(new Grant(identity, 2L, 2L))).contains(current);
        assertThat(repositories.renewed(current)).isEmpty();
        assertThat(repositories.renewed(new Grant(identity, 2L, 4L))).isEmpty();
        assertThat(repositories.renewed(new Grant(identity, 1L, 2L))).isEmpty();
        var other = new de.tum.cit.aet.hephaestus.connections.contract.Connection(42L, 8L, identity.tool(), "instance");
        assertThat(repositories.renewed(new Grant(other, 2L, 2L))).isEmpty();
        verifyNoInteractions(credentials);
    }

    @Test
    void shouldAcceptAGrantOnlyWhileTheConnectionStillHasIt() {
        active(row(IntegrationKind.GITHUB, PAT, null));

        assertThat(sources.isCurrent(42L, new ConnectionFencingToken(7L, IntegrationKind.GITHUB, 2L, 3L)))
                .isTrue();
        assertThat(sources.isCurrent(42L, new ConnectionFencingToken(7L, IntegrationKind.GITHUB, 2L, 4L)))
                .isFalse();
        assertThat(sources.isCurrent(42L, new ConnectionFencingToken(7L, IntegrationKind.GITHUB, 3L, 3L)))
                .isFalse();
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
    void shouldReturnTheFactsOfOneRow(IntegrationKind kind, ConnectionConfig config, ActiveConnection expected) {
        active(row(kind, config, null));

        assertThat(sources.findActive(42L)).contains(expected);
    }

    static Stream<Arguments> facts() {
        String gitHub = "https://github.com";
        return Stream.of(
                Arguments.of(
                        IntegrationKind.GITHUB,
                        APP,
                        source(IntegrationKind.GITHUB, AuthMode.INSTALLATION_APP, gitHub, new InstallationFacts(101L))),
                Arguments.of(
                        IntegrationKind.GITHUB,
                        PAT,
                        source(IntegrationKind.GITHUB, AuthMode.ACCESS_TOKEN, gitHub, null)),
                Arguments.of(IntegrationKind.GITLAB, GROUP, gitLab()));
    }

    @ParameterizedTest
    @EnumSource(value = ConnectionProblemType.class, mode = EnumSource.Mode.EXCLUDE, names = "CREDENTIAL_UNREADABLE")
    void shouldNameTheProblemThatTheConnectionReports(ConnectionProblemType problem) {
        active(row(IntegrationKind.GITHUB, APP, problem));

        assertThat(sources.findActive(42L).orElseThrow().problems()).containsExactly(problem);
    }

    @Test
    void shouldNameAnUnreadableCredentialOnlyWhenRequestsNeedIt() {
        active(unreadable(IntegrationKind.GITLAB, GROUP));
        assertThat(sources.findActive(42L).orElseThrow().problems())
                .containsExactly(ConnectionProblemType.CREDENTIAL_UNREADABLE);

        active(unreadable(IntegrationKind.GITHUB, APP));
        assertThat(sources.findActive(42L).orElseThrow().problems()).isEmpty();
    }

    private void active(SourceConnectionRow... rows) {
        when(connections.findActiveOrNamed(42L, null)).thenReturn(List.of(rows));
    }

    private static SourceConnectionRow row(
            IntegrationKind kind, ConnectionConfig config, @Nullable ConnectionProblemType problem) {
        Map<ConnectionProblemType, ReportedProblem> reported =
                problem == null ? Map.of() : Map.of(problem, new ReportedProblem(null, 1, Set.of(), true));
        return row(kind, config, null, reported);
    }

    private static SourceConnectionRow unreadable(IntegrationKind kind, ConnectionConfig config) {
        return row(kind, config, SINCE, Map.of());
    }

    private static SourceConnectionRow row(
            IntegrationKind kind,
            ConnectionConfig config,
            @Nullable Instant unreadableSince,
            Map<ConnectionProblemType, ReportedProblem> reported) {
        return new SourceConnectionRow(
                7L, kind, ConnectionState.ACTIVE, 2L, 3L, 5L, config, "instance", SINCE, unreadableSince, reported);
    }

    private static ActiveConnection gitLab() {
        return source(IntegrationKind.GITLAB, AuthMode.ACCESS_TOKEN, GITLAB, new GroupFacts(41L));
    }

    private static ActiveConnection source(
            IntegrationKind kind, AuthMode authMode, String serverUrl, @Nullable ToolFacts facts) {
        return new ActiveConnection(
                new ConnectionFencingToken(7L, kind, 2L, 3L),
                5L,
                authMode,
                serverUrl,
                "instance",
                SINCE,
                Set.of(),
                facts);
    }
}
