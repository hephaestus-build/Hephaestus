package de.tum.cit.aet.hephaestus.work.scm.github.connect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionTarget;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.api.OAuthStates;
import de.tum.cit.aet.hephaestus.connections.api.SignedState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectFinalization;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy.ConnectFinalization.VerifiedInstallation;
import de.tum.cit.aet.hephaestus.connections.provider.ProvisioningListener.AccountType;
import de.tum.cit.aet.hephaestus.connections.scm.github.app.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.connections.scm.github.app.GitHubAppUserAuthorizationClient;
import de.tum.cit.aet.hephaestus.connections.scm.github.app.GitHubAppUserAuthorizationClient.UserInstallation;
import de.tum.cit.aet.hephaestus.connections.scm.github.app.GitHubProperties;
import de.tum.cit.aet.hephaestus.connections.scm.github.app.GitHubUserAuthorizationException;
import de.tum.cit.aet.hephaestus.connections.scm.github.installation.GitHubInstallationBinding;
import de.tum.cit.aet.hephaestus.connections.scm.github.installation.adoption.GitHubInstallationReader;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.workspace.ScmWorkspaceContentEraser;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import java.net.URI;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class GitHubConnectionStrategyTest extends BaseUnitTest {

    private static final ConnectionTarget TARGET = new ConnectionTarget(IntegrationKind.GITHUB, 7L, null, 9L);
    private static final String INSTALL_URL = "https://github.com/apps/heph/installations/new";

    @Mock
    private OAuthStates oauthStates;

    @Mock
    private ConnectionService connectionService;

    @Mock
    private GitHubAppTokenService appTokenService;

    @Mock
    private GitHubAppUserAuthorizationClient userAuthorization;

    @Mock
    private ScmWorkspaceContentEraser contentEraser;

    @Mock
    private GitHubInstallationReader installations;

    @Mock
    private GitHubInstallationBinding binding;

    private GitHubConnectionStrategy strategy() {
        return strategy(INSTALL_URL);
    }

    private GitHubConnectionStrategy strategy(@Nullable String installationUrl) {
        return strategy(installationUrl, "configured");
    }

    private GitHubConnectionStrategy strategy(@Nullable String installationUrl, @Nullable String privateKey) {
        return new GitHubConnectionStrategy(
                new GitHubProperties(new GitHubProperties.App(123, null, privateKey, installationUrl, null, null)),
                oauthStates,
                userAuthorization,
                contentEraser,
                installations,
                binding);
    }

    @Test
    void shouldBindTheVerifiedInstallationWhenTheConnectionCompletes() {
        var verified = new VerifiedInstallation(
                live(77L, "acme", AccountType.ORGANIZATION).data(), RepositorySelection.ALL);
        Supplier<String> connection = () -> "stored";
        when(binding.connect(verified, 7L, connection)).thenReturn("bound");

        assertThat(strategy()
                        .complete(7L, ConnectFinalization.Completed.ofGitHubInstallation(123L, verified), connection))
                .isEqualTo("bound");
    }

    @Test
    void shouldNameTheInstallationThatACallbackClaims() {
        assertThat(strategy().instanceNoun()).isEqualTo("GitHub App installation");
        assertThat(strategy().returnsToWorkspace()).isFalse();
        assertThat(strategy().claimedInstance(Map.of("installation_id", "4242")))
                .contains("4242");
        assertThat(strategy().claimedInstance(Map.of("team_id", "T1"))).isEmpty();
    }

    @Test
    void shouldStoreTheVerifiedInstallationWhenGitHubIsAuthorizedAgain() {
        var current = new ConnectionConfig.GitHubAppConfig(4242L, null, "old-name", null, Set.of());
        var verified = new ConnectionConfig.GitHubAppConfig(4242L, 123L, "acme", null, Set.of());
        assertThat(strategy().reauthorized(current, verified)).isEqualTo(verified);
    }

    @Test
    void shouldWeaveTheInitiatingAdministratorIntoTheStateWhenInitiating() {
        when(userAuthorization.isConfigured()).thenReturn(true);
        var state = new SignedState("state-xyz", Instant.parse("2026-12-01T09:10:00Z"));
        when(oauthStates.issue(7L, IntegrationKind.GITHUB, 42L)).thenReturn(state);

        var initiation = strategy()
                .initiate(new ConnectionStrategy.InitiateRequest(7L, IntegrationKind.GITHUB, null, null, 42L));

        assertThat(initiation)
                .isEqualTo(new ConnectionStrategy.ConnectInitiation.RedirectToVendor(
                        URI.create(INSTALL_URL + "?state=state-xyz"), state));
    }

    @Test
    void shouldRefuseToInitiateWhenTheAppCannotVerifyAnInstallation() {
        when(userAuthorization.isConfigured()).thenReturn(false);

        assertThatThrownBy(() -> strategy()
                        .initiate(new ConnectionStrategy.InitiateRequest(7L, IntegrationKind.GITHUB, null, null, 7L)))
                .isInstanceOf(InvalidInputException.class)
                .hasMessageContaining("sign-in is not set up");
        verifyNoInteractions(oauthStates);
    }

    @Test
    void shouldRefuseToInitiateWhenNoInstallationUrlIsConfigured() {
        assertThatThrownBy(() -> strategy(null)
                        .initiate(new ConnectionStrategy.InitiateRequest(7L, IntegrationKind.GITHUB, null, null, 7L)))
                .isInstanceOf(InvalidInputException.class)
                .hasMessageContaining("We could not start the GitHub App installation");
    }

    @Test
    void shouldRefuseToInitiateWhenTheAppHasNoSigningKey() {
        assertThatThrownBy(() -> strategy(INSTALL_URL, null)
                        .initiate(new ConnectionStrategy.InitiateRequest(7L, IntegrationKind.GITHUB, null, null, 7L)))
                .isInstanceOf(InvalidInputException.class)
                .hasMessageContaining("We could not start the GitHub App installation");
        verifyNoInteractions(oauthStates);
    }

    @Test
    void shouldConnectAnOrganizationInstallationWhenTheAuthorizingPersonOwnsTheOrganization() {
        givenAccessible(organizationInstallation(4242L, "acme"));
        when(userAuthorization.ownsOrganization("user-token", "acme")).thenReturn(true);
        var live = live(77L, "acme", AccountType.ORGANIZATION);
        when(installations.read(4242L)).thenReturn(live);

        ConnectFinalization result = strategy().finalizeConnect(TARGET, installCallback("4242"));

        assertThat(result)
                .isEqualTo(new ConnectFinalization.Completed(
                        "4242",
                        null,
                        "acme",
                        new ConnectionConfig.GitHubAppConfig(4242L, 123L, "acme", null, Set.of()),
                        null,
                        new VerifiedInstallation(live.data(), RepositorySelection.ALL)));
    }

    @Test
    void shouldRefuseAnInstallationThatMovedToAnotherAccountAfterThePersonProvedTheirs() {
        givenAccessible(organizationInstallation(4242L, "acme"));
        when(userAuthorization.ownsOrganization("user-token", "acme")).thenReturn(true);
        when(installations.read(4242L)).thenReturn(live(78L, "acme", AccountType.ORGANIZATION));

        assertThat(strategy().finalizeConnect(TARGET, installCallback("4242")))
                .isEqualTo(new ConnectFinalization.Failed(
                        "GitHub could not confirm your access to this installation. Connect GitHub again."));
    }

    @Test
    void shouldGiveTheReasonWhenGitHubSuspendedTheInstallation() {
        givenAccessible(organizationInstallation(4242L, "acme"));
        when(userAuthorization.ownsOrganization("user-token", "acme")).thenReturn(true);
        when(installations.read(4242L))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "This installation is suspended."));

        assertThat(strategy().finalizeConnect(TARGET, installCallback("4242")))
                .isEqualTo(new ConnectFinalization.Failed("This installation is suspended."));
    }

    @Test
    void shouldConnectAPersonalInstallationWhenItIsTheAuthorizingPersonsAccount() {
        givenAccessible(new UserInstallation(4242L, "User", new UserInstallation.Account(31L, "octocat")));
        when(userAuthorization.userId("user-token")).thenReturn(31L);
        when(installations.read(4242L)).thenReturn(live(31L, "octocat", AccountType.USER));

        ConnectFinalization result = strategy().finalizeConnect(TARGET, installCallback("4242"));

        assertThat(result).isInstanceOf(ConnectFinalization.Completed.class);
        assertThat(((ConnectFinalization.Completed) result).instanceKey()).isEqualTo("4242");
    }

    @Test
    void shouldRefuseAForgedInstallationIdThatCarriesNoAuthorization() {
        ConnectFinalization result =
                strategy().finalizeConnect(TARGET, Map.of("installation_id", "4242", "setup_action", "install"));

        assertThat(result).isInstanceOf(ConnectFinalization.Failed.class);
        assertThat(((ConnectFinalization.Failed) result).reason())
                .contains("must request user authorization during installation");
        verifyNoInteractions(userAuthorization);
    }

    @Test
    void shouldRefuseAnInstallationTheAuthorizingPersonCannotAccess() {
        when(userAuthorization.exchangeCode("code-1")).thenReturn("user-token");
        when(userAuthorization.findAccessibleInstallation("user-token", 4242L)).thenReturn(Optional.empty());

        ConnectFinalization result = strategy().finalizeConnect(TARGET, installCallback("4242"));

        assertThat(result)
                .isEqualTo(new ConnectFinalization.Failed(
                        "Your GitHub account cannot access this installation of the app."));
    }

    @Test
    void shouldRefuseAnOrganizationInstallationWhenTheAuthorizingPersonIsOnlyAMember() {
        givenAccessible(organizationInstallation(4242L, "acme"));
        when(userAuthorization.ownsOrganization("user-token", "acme")).thenReturn(false);

        ConnectFinalization result = strategy().finalizeConnect(TARGET, installCallback("4242"));

        assertThat(result)
                .isEqualTo(new ConnectFinalization.Failed(
                        "Only an owner of the GitHub account acme can connect its" + " installation."));
    }

    @Test
    void shouldRefuseSomeoneElsesPersonalInstallationThatTheAuthorizingPersonCollaboratesOn() {
        givenAccessible(new UserInstallation(4242L, "User", new UserInstallation.Account(31L, "octocat")));
        when(userAuthorization.userId("user-token")).thenReturn(99L);

        assertThat(strategy().finalizeConnect(TARGET, installCallback("4242")))
                .isInstanceOf(ConnectFinalization.Failed.class);
    }

    @Test
    void shouldRefuseAnInstallationOnAnAccountThatIsNeitherAnOrganizationNorAPerson() {
        givenAccessible(new UserInstallation(4242L, "Enterprise", new UserInstallation.Account(5L, null)));

        assertThat(strategy().finalizeConnect(TARGET, installCallback("4242")))
                .isInstanceOf(ConnectFinalization.Failed.class);
        verify(userAuthorization, never()).ownsOrganization(anyString(), anyString());
    }

    @Test
    void shouldReportAnInstallationThatAwaitsAnOwnersApproval() {
        ConnectFinalization result =
                strategy().finalizeConnect(TARGET, Map.of("code", "code-1", "setup_action", "request"));

        assertThat(((ConnectFinalization.Failed) result).reason()).contains("must approve the installation request");
        verifyNoInteractions(userAuthorization);
    }

    @Test
    void shouldRefuseAnInstallationIdThatIsNotANumber() {
        assertThat(strategy().finalizeConnect(TARGET, Map.of("code", "code-1", "installation_id", "4242abc")))
                .isInstanceOf(ConnectFinalization.Failed.class);
        verifyNoInteractions(userAuthorization);
    }

    @Test
    void shouldFailWithoutDetailWhenGitHubCannotConfirmTheAuthorization() {
        when(userAuthorization.exchangeCode("code-1"))
                .thenThrow(new GitHubUserAuthorizationException(
                        "GitHub refused the code exchange: bad_verification_code"));

        ConnectFinalization result = strategy().finalizeConnect(TARGET, installCallback("4242"));

        assertThat(result)
                .isEqualTo(new ConnectFinalization.Failed(
                        "GitHub could not confirm your access to this installation. Connect" + " GitHub again."));
        verify(userAuthorization, never()).findAccessibleInstallation(anyString(), anyLong());
    }

    @Test
    void shouldSendANewInstallationStartedOnGitHubToItsSetupPage() {
        assertThat(strategy()
                        .providerInitiatedLanding(
                                Map.of("installation_id", "4242", "setup_action", "install", "code", "a b&c")))
                .contains("/github/installations/4242/setup?code=a+b%26c");
        assertThat(strategy().providerInitiatedLanding(Map.of("installation_id", "4242", "setup_action", "install")))
                .contains("/");
        assertThat(strategy()
                        .providerInitiatedLanding(
                                Map.of("installation_id", "4242", "setup_action", "update", "code", "c")))
                .contains("/");
        assertThat(strategy().providerInitiatedLanding(Map.of("code", "code-1")))
                .isEmpty();
    }

    @Test
    void shouldEraseTheWorkspaceMirrorWithoutCallingGitHub() {
        strategy().eraseLocalData(new IntegrationRef(IntegrationKind.GITHUB, 7L, "4242", 9L));

        verify(contentEraser).eraseWorkspaceScmMirror(7L);
        verifyNoInteractions(connectionService, appTokenService);
    }

    private void givenAccessible(UserInstallation installation) {
        when(userAuthorization.exchangeCode("code-1")).thenReturn("user-token");
        when(userAuthorization.findAccessibleInstallation("user-token", installation.id()))
                .thenReturn(Optional.of(installation));
    }

    private static GitHubInstallationReader.Installation live(long accountId, String login, AccountType kind) {
        return new GitHubInstallationReader.Installation(4242L, accountId, login, kind, null, RepositorySelection.ALL);
    }

    private static UserInstallation organizationInstallation(long id, String login) {
        return new UserInstallation(id, "Organization", new UserInstallation.Account(77L, login));
    }

    private static Map<String, String> installCallback(String installationId) {
        return Map.of("code", "code-1", "installation_id", installationId, "setup_action", "install");
    }
}
