package de.tum.cit.aet.hephaestus.connections.provider.github.installation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemRecorder;
import de.tum.cit.aet.hephaestus.connections.connection.ProviderUninstalls;
import de.tum.cit.aet.hephaestus.connections.connection.StoredConnectionQuery;
import de.tum.cit.aet.hephaestus.connections.provider.github.WorkspaceSetup;
import de.tum.cit.aet.hephaestus.connections.provider.github.client.GitHubAppCallsFixture;
import de.tum.cit.aet.hephaestus.connections.provider.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.connections.provider.github.installation.GitHubInstallationEventDTO.GitHubAccountDTO;
import de.tum.cit.aet.hephaestus.connections.provider.github.installation.GitHubInstallationEventDTO.GitHubInstallationDTO;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceScopeFilter;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceService;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import reactor.core.publisher.Mono;

/** A connection without an App ID gets one only when GitHub lists its installation for the configured App. */
@ExtendWith(MockitoExtension.class)
@ResourceLock(
        value = "github.connect.attempts",
        mode = ResourceAccessMode.READ) // An open one holds every installation back.
class GitHubInstallationAppIdIntegrationTest extends BaseIntegrationTest {
    private static final long APP = 7L;
    private static final long OTHER_APP = 8L;

    private final long installationId = Unique.id();
    private final long accountId = Unique.id();
    private final String login = Unique.name("acme");

    @Mock
    private GitHubAppTokenService appTokens;

    @Autowired
    private PersonDataCopyFence copies;

    @Autowired
    private GitHubInstallations gitHubInstallations;

    @Autowired
    private WorkspaceSummaryQuery workspaces;

    @Autowired
    private WorkspaceProviderAccounts accounts;

    @Autowired
    private InstallationConnector connector;

    @Autowired
    private WorkspaceScopeFilter scopeFilter;

    @Autowired
    private StoredConnectionQuery storedConnections;

    @Autowired
    private ProviderUninstalls uninstalls;

    @Autowired
    private ConnectionProblemRecorder recorder;

    @Autowired
    private WorkspaceSetup workspaceSetup;

    @Autowired
    private WorkspaceService workspaceService;

    @Autowired
    private IdentityProviderRepository identityProviders;

    @Autowired
    private JdbcTemplate jdbc;

    private GitHubInstallationBinding binding;

    @BeforeEach
    void setUp() {
        // An attempt that an earlier test left open would hold a new installation back.
        jdbc.update("DELETE FROM oauth_state_nonce WHERE kind = 'GITHUB'");
        IdentityProviderFixtures.gitHub(identityProviders);
        lenient().when(appTokens.appId()).thenReturn(APP);
        lenient().when(appTokens.isAppConfigured()).thenReturn(true);
        binding = new GitHubInstallationBinding(
                appTokens,
                copies,
                gitHubInstallations,
                workspaces,
                accounts,
                connector,
                scopeFilter,
                storedConnections,
                uninstalls,
                recorder,
                workspaceSetup);
        doReturn(false).when(appTokens).isInstallationSuspended(installationId);
        receiveCreated(login);
        assertThat(storedApp()).isEqualTo(APP);
    }

    @Test
    void shouldRecordTheAppOnlyWhenGitHubListsTheInstallationAndNoAppIsSet() {
        storeApp(null);
        startWhileGitHubAnswers(HttpStatus.OK, listed(installationId, "\"2026-11-01T00:00:00Z\""));
        assertThat(storedApp()).as("listed as suspended").isEqualTo(APP);

        storeApp(null);
        startWhileGitHubAnswers(HttpStatus.OK, listed(installationId, "null"));
        assertThat(storedApp()).as("listed").isEqualTo(APP);

        storeApp(OTHER_APP);
        startWhileGitHubAnswers(HttpStatus.OK, listed(installationId, "null"));
        assertThat(storedApp()).as("listed, but another App is set").isEqualTo(OTHER_APP);

        storeApp(null);
        startWhileGitHubAnswers(HttpStatus.BAD_GATEWAY, "");
        assertThat(storedApp()).as("the list cannot be read").isNull();

        startWhileGitHubAnswers(HttpStatus.OK, listed(Unique.id(), "\"2026-11-01T00:00:00Z\""));
        assertThat(storedApp()).as("only another installation is listed").isNull();
    }

    /** The event passes the bind, but nothing shows that the configured App has the installation. */
    @Test
    void shouldKeepTheStoredAppWhenAnEventArrives() {
        storeApp(null);
        doThrow(new UncheckedIOException(new IOException("fixture provider unavailable")))
                .when(appTokens)
                .isInstallationSuspended(installationId);
        receiveCreated(login);
        assertThat(storedApp()).as("GitHub does not answer").isNull();

        doReturn(false).when(appTokens).isInstallationSuspended(installationId);
        receiveCreated(login + "-renamed");
        assertThat(storedApp()).as("no App, renamed account").isNull();
        assertThat(displayName()).isEqualTo(login + "-renamed");

        storeApp(OTHER_APP);
        receiveCreated(login + "-again");
        assertThat(storedApp()).as("another App, renamed account").isEqualTo(OTHER_APP);
        assertThat(displayName()).isEqualTo(login + "-again");
    }

    private @Nullable String displayName() {
        return jdbc.queryForObject(
                "SELECT display_name FROM connection WHERE github_installation_id = ?", String.class, installationId);
    }

    private void receiveCreated(String accountLogin) {
        var account = new GitHubAccountDTO(accountId, accountLogin, "Organization", "https://avatars.test/99");
        var installation =
                new GitHubInstallationDTO(installationId, APP, "Organization", "all", Map.of(), List.of(), account);
        handle(
                new GitHubInstallationEventHandler(binding, workspaceSetup, appTokens),
                new GitHubInstallationEventDTO("created", installation, List.of()));
    }

    private void storeApp(@Nullable Long app) {
        assertThat(jdbc.update(
                        "UPDATE connection SET github_app_id = ? WHERE github_installation_id = ?",
                        app,
                        installationId))
                .isEqualTo(1);
    }

    private @Nullable Long storedApp() {
        return jdbc.queryForObject(
                "SELECT github_app_id FROM connection WHERE github_installation_id = ?", Long.class, installationId);
    }

    private String listed(long installation, String suspendedAt) {
        return """
                [{"id": %d, "repository_selection": "all", "suspended_at": %s,
                  "account": {"id": %d, "login": "%s", "type": "Organization"}}]
                """.formatted(installation, suspendedAt, accountId, login);
    }

    private void startWhileGitHubAnswers(HttpStatus status, String installations) {
        ExchangeFilterFunction github = (request, _) -> request.url().getPath().endsWith("/installations")
                ? answer(status, installations)
                : answer(HttpStatus.OK, "{\"id\":7,\"name\":\"Hephaestus\",\"slug\":\"hephaestus\"}");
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
