package de.tum.cit.aet.hephaestus.connections.provider.github.installation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.connection.InstallationConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ProviderUninstalls;
import de.tum.cit.aet.hephaestus.connections.inbox.EventPayloadDeserializer;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationListener;
import de.tum.cit.aet.hephaestus.connections.provider.github.client.GitHubAppCallsFixture;
import de.tum.cit.aet.hephaestus.connections.provider.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.connections.provider.github.installation.GitHubInstallationEventDTO.GitHubAccountDTO;
import de.tum.cit.aet.hephaestus.connections.provider.github.installation.GitHubInstallationEventDTO.GitHubInstallationDTO;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceService;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/** A connection without an App ID gets one only when GitHub lists its installation for the configured App. */
@ExtendWith(MockitoExtension.class)
class GitHubInstallationAppIdIntegrationTest extends BaseIntegrationTest {
    private static final long APP = 7L;
    private static final long OTHER_APP = 8L;
    private static final long INSTALLATION = 5001L;

    @Mock
    private GitHubAppTokenService appTokens;

    @Autowired
    private PersonDataCopyFence copies;

    @Autowired
    private GitHubInstallations gitHubInstallations;

    @Autowired
    private InstallationConnections installations;

    @Autowired
    private WorkspaceSummaryQuery workspaces;

    @Autowired
    private InstallationConnector connector;

    @Autowired
    private WorkspaceScopeFilter scopeFilter;

    @Autowired
    private ConnectionQueries connectionQueries;

    @Autowired
    private ProviderUninstalls uninstalls;

    @Autowired
    private ConnectionProblemRecorder recorder;

    @Autowired
    private InstallationListener installationListener;

    @Autowired
    private WorkspaceService workspaceService;

    @Autowired
    private EventPayloadDeserializer deserializer;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private IdentityProviderRepository identityProviders;

    @Autowired
    private JdbcTemplate jdbc;

    private GitHubInstallationBinding binding;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        if (identityProviders
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .isEmpty()) {
            identityProviders.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com"));
        }
        lenient().when(appTokens.appId()).thenReturn(APP);
        lenient().when(appTokens.isAppConfigured()).thenReturn(true);
        binding = new GitHubInstallationBinding(
                appTokens,
                copies,
                gitHubInstallations,
                installations,
                workspaces,
                connector,
                scopeFilter,
                connectionQueries,
                uninstalls,
                recorder,
                installationListener);
        doReturn(false).when(appTokens).isInstallationSuspended(INSTALLATION);
        receiveCreated("acme");
        assertThat(storedApp()).isEqualTo(APP);
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "\"2026-11-01T00:00:00Z\""})
    void shouldRecordTheAppWhenGitHubListsTheInstallation(String suspendedAt) {
        storeApp(null);

        startWhileGitHubAnswers(HttpStatus.OK, listed(INSTALLATION, suspendedAt));

        assertThat(storedApp()).isEqualTo(APP);
    }

    @Test
    void shouldLeaveTheAppEmptyWhenGitHubDoesNotListTheInstallation() {
        storeApp(null);

        startWhileGitHubAnswers(HttpStatus.OK, listed(INSTALLATION + 1, "\"2026-11-01T00:00:00Z\""));

        assertThat(storedApp()).isNull();
    }

    @Test
    void shouldLeaveTheAppEmptyWhenTheListCannotBeRead() {
        storeApp(null);

        startWhileGitHubAnswers(HttpStatus.BAD_GATEWAY, "");

        assertThat(storedApp()).isNull();
    }

    /** The event passes the bind, but nothing shows that the configured App has the installation. */
    @Test
    void shouldLeaveTheAppEmptyWhenAnEventArrivesAndGitHubDoesNotAnswer() {
        storeApp(null);
        doThrow(new UncheckedIOException(new IOException("fixture provider unavailable")))
                .when(appTokens)
                .isInstallationSuspended(INSTALLATION);

        receiveCreated("acme");

        assertThat(storedApp()).isNull();
    }

    @Test
    void shouldKeepTheAppThatIsSetWhenAnotherAppIsConfigured() {
        storeApp(OTHER_APP);

        startWhileGitHubAnswers(HttpStatus.OK, listed(INSTALLATION, "null"));

        assertThat(storedApp()).isEqualTo(OTHER_APP);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(longs = OTHER_APP)
    void shouldKeepTheStoredAppWhenTheAccountIsRenamed(@Nullable Long app) {
        storeApp(app);

        receiveCreated("acme-renamed");

        assertThat(storedApp()).isEqualTo(app);
        assertThat(jdbc.queryForObject(
                        "SELECT display_name FROM connection WHERE github_installation_id = ?",
                        String.class,
                        INSTALLATION))
                .isEqualTo("acme-renamed");
    }

    private void receiveCreated(String login) {
        var account = new GitHubAccountDTO(99L, login, "Organization", "https://avatars.test/99");
        var installation =
                new GitHubInstallationDTO(INSTALLATION, APP, "Organization", "all", Map.of(), List.of(), account);
        new GitHubInstallationEventHandler(binding, installationListener, appTokens, deserializer, transactions)
                .handleEvent(new GitHubInstallationEventDTO("created", installation, List.of()));
    }

    private void storeApp(@Nullable Long app) {
        assertThat(jdbc.update(
                        "UPDATE connection SET github_app_id = ? WHERE github_installation_id = ?", app, INSTALLATION))
                .isEqualTo(1);
    }

    private @Nullable Long storedApp() {
        return jdbc.queryForObject(
                "SELECT github_app_id FROM connection WHERE github_installation_id = ?", Long.class, INSTALLATION);
    }

    private static String listed(long installation, String suspendedAt) {
        return """
                [{"id": %d, "repository_selection": "all", "suspended_at": %s,
                  "account": {"id": 99, "login": "acme", "type": "Organization"}}]
                """.formatted(installation, suspendedAt);
    }

    private void startWhileGitHubAnswers(HttpStatus status, String installations) {
        var github = WebClient.builder()
                .exchangeFunction(request -> request.url().getPath().endsWith("/installations")
                        ? answer(status, installations)
                        : answer(HttpStatus.OK, "{\"id\":7,\"name\":\"Hephaestus\",\"slug\":\"hephaestus\"}"));
        new GitHubInstallationReconciler(appTokens, binding, workspaceService, GitHubAppCallsFixture.over(github))
                .reconcile();
    }

    private static Mono<ClientResponse> answer(HttpStatus status, String body) {
        return Mono.just(ClientResponse.create(status)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body(body)
                .build());
    }
}
