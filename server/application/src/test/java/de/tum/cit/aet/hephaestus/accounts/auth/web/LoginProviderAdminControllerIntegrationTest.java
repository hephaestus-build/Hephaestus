package de.tum.cit.aet.hephaestus.accounts.auth.web;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEvent;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEventRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProvider;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProviderDependents;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.platform.counts.ShownCount;
import de.tum.cit.aet.hephaestus.platform.counts.SmallCounts;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithUser;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * Access-control + happy-path for {@code /admin/login-providers}: only an instance admin
 * ({@code app_admin}) may manage login providers, the create response carries the upstream redirect
 * URI, and the sealed client secret is never returned.
 */
class LoginProviderAdminControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @BeforeEach
    void setUpAdminIdentity() {
        persistUser("admin");
    }

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private AuthEventRepository authEventRepository;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private GitProviderRegistry providers;

    @Autowired
    private LoginProviderDependents dependents;

    @Autowired
    private LoginProviderRepository loginProviders;

    private static final String REFUSED_GITLAB = "https://10.20.30.40";

    @Test
    @WithUser
    void nonAdminCannotListLoginProviders() {
        webTestClient
                .get()
                .uri("/admin/login-providers")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    @Test
    @WithUser
    void nonAdminCannotMutateLoginProviders() {
        // The app_admin gate must guard the destructive endpoints too, not just the list — it fires
        // before any provider lookup, so the result is 403 regardless of whether "github" exists.
        webTestClient
                .patch()
                .uri("/admin/login-providers/github")
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("enabled", false))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);

        webTestClient
                .delete()
                .uri("/admin/login-providers/github")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void adminCanCreateAndListWithoutLeakingTheSecret() {
        Map<String, Object> body = Map.of(
                "registrationId",
                "gitlab-actest",
                "type",
                "GITLAB",
                "displayName",
                "ACME GitLab",
                "baseUrl",
                "https://gitlab.acme.test",
                "clientId",
                "acme-client-id",
                "clientSecret",
                "super-secret-value",
                "scopes",
                "read_user");

        webTestClient
                .post()
                .uri("/admin/login-providers")
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .isCreated()
                .expectHeader()
                .value("Location", location -> assertThat(location).endsWith("/admin/login-providers/gitlab-actest"))
                .expectBody()
                .jsonPath("$.registrationId")
                .isEqualTo("gitlab-actest")
                .jsonPath("$.baseUrl")
                .isEqualTo("https://gitlab.acme.test")
                .jsonPath("$.redirectUri")
                .value(uri -> assertThat((String) uri).endsWith("/login/oauth2/code/gitlab-actest"))
                .jsonPath("$.clientSecret")
                .doesNotExist();

        webTestClient
                .get()
                .uri("/admin/login-providers")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[?(@.registrationId == 'gitlab-actest')]")
                .exists();
    }

    @Test
    @WithAdminUser
    void aRefusedUpdateLeavesNoSuccessOnTheTrail() {
        createGitLabProvider("gitlab-mover", "https://gitlab.mover.test")
                .expectStatus()
                .isCreated()
                .expectBody(Void.class);

        webTestClient
                .patch()
                .uri("/admin/login-providers/gitlab-mover")
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("baseUrl", "https://gitlab.new.test"))
                .exchange()
                .expectStatus()
                .isEqualTo(422)
                .expectBody(Void.class);

        webTestClient
                .get()
                .uri("/admin/login-providers")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[?(@.registrationId == 'gitlab-mover')].baseUrl")
                .isEqualTo("https://gitlab.mover.test");

        assertThat(authEventRepository.findAll())
                .filteredOn(e -> e.getEventType() == AuthEvent.EventType.LOGIN_PROVIDER_UPDATED)
                .isEmpty();
    }

    @Test
    @WithAdminUser
    void countsTheActiveAccountsThatSignInOnlyThroughTheProvider() {
        createProvider("gitlab-only", "GITLAB", "https://gitlab.only.test");
        createProvider("gitlab-other", "GITLAB", "https://gitlab.other.test");
        createProvider("gitlab-off", "GITLAB", "https://gitlab.off.test");
        createProvider("slack-team", "SLACK", "https://slack.com");
        setEnabled("gitlab-off", false);
        long only = providers.resolveProviderId("GITLAB", "https://gitlab.only.test");
        long other = providers.resolveProviderId("GITLAB", "https://gitlab.other.test");
        long off = providers.resolveProviderId("GITLAB", "https://gitlab.off.test");
        long slack = providers.resolveProviderId("SLACK", "https://slack.com");

        link(persistAccount("Only this provider"), only);
        Account withSlack = persistAccount("Slack cannot sign in");
        link(withSlack, only);
        link(withSlack, slack);
        Account withDisabledProvider = persistAccount("The other provider is disabled");
        link(withDisabledProvider, only);
        link(withDisabledProvider, off);
        Account disconnected = persistAccount("Disconnected the other provider");
        link(disconnected, only);
        disconnect(link(disconnected, other));

        Account withOther = persistAccount("Has another provider");
        link(withOther, only);
        link(withOther, other);
        link(persistAccount("Never used this provider"), other);
        disconnect(link(persistAccount("Disconnected this provider"), only));
        Account blocked = persistAccount("Blocked");
        link(blocked, only);
        blocked.block();
        accountRepository.saveAndFlush(blocked);

        assertThat(counted("gitlab-only")).isEqualTo(4);
        assertThat(dependentAccounts("gitlab-only"))
                .as("1 to 4 accounts are left out, never zero")
                .isNull();
        assertThat(counted("gitlab-other")).isEqualTo(1);
        assertThat(dependentAccounts("slack-team")).isEqualTo(SmallCounts.count(0));

        // The other provider no longer signs anyone in, so the account with both has only this one left.
        setEnabled("gitlab-other", false);
        assertThat(dependentAccounts("gitlab-only")).isEqualTo(SmallCounts.count(5));
        // A disabled provider still counts the accounts that have no other one.
        assertThat(counted("gitlab-other")).isEqualTo(1);
    }

    @Test
    @WithAdminUser
    void aGitLabWhoseHostIsNoLongerAllowedIsNoOtherWayToSignIn() {
        createProvider("gitlab-only", "GITLAB", "https://gitlab.only.test");
        createProvider("gitlab-moved", "GITLAB", "https://gitlab.moved.test");
        Account account = persistAccount("Has both providers");
        link(account, providers.resolveProviderId("GITLAB", "https://gitlab.only.test"));
        link(account, providers.resolveProviderId("GITLAB", "https://gitlab.moved.test"));
        assertThat(counted("gitlab-only")).isZero();

        refuseHost("gitlab-moved");
        link(account, providers.resolveProviderId("GITLAB", REFUSED_GITLAB));

        assertThat(counted("gitlab-only")).isEqualTo(1);
    }

    @Test
    @WithAdminUser
    void aGitLabWhoseHostIsNoLongerAllowedDoesNotLetTheLastProviderGo() {
        createProvider("gitlab-last", "GITLAB", "https://gitlab.last.test");
        createProvider("gitlab-moved", "GITLAB", "https://gitlab.moved.test");
        refuseHost("gitlab-moved");

        webTestClient
                .patch()
                .uri("/admin/login-providers/gitlab-last")
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("enabled", false))
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody(Void.class);
        webTestClient
                .delete()
                .uri("/admin/login-providers/gitlab-last")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody(Void.class);

        // The refused provider signs in nobody, so it can go.
        setEnabled("gitlab-moved", false);
        assertThat(loginProviders.findByRegistrationId("gitlab-last"))
                .hasValueSatisfying(last -> assertThat(last.isEnabled()).isTrue());
    }

    @Test
    @WithAdminUser
    void aProviderThatNobodyUsedHasNoDependentAccounts() {
        createProvider("gitlab-new", "GITLAB", "https://gitlab.new.test");

        assertThat(dependentAccounts("gitlab-new")).isEqualTo(SmallCounts.count(0));
        getDependentAccounts("no-such-provider").expectStatus().isNotFound().expectBody(Void.class);
    }

    @Test
    @WithUser
    void nonAdminCannotCountDependentAccounts() {
        getDependentAccounts("github").expectStatus().isForbidden().expectBody(Void.class);
    }

    /** Gives a stored provider an address that the current list of hosts refuses. A new provider cannot have one. */
    private void refuseHost(String registrationId) {
        LoginProvider provider =
                loginProviders.findByRegistrationId(registrationId).orElseThrow();
        provider.setBaseUrl(REFUSED_GITLAB);
        loginProviders.saveAndFlush(provider);
    }

    private WebTestClient.ResponseSpec getDependentAccounts(String registrationId) {
        return webTestClient
                .get()
                .uri("/admin/login-providers/{registrationId}/dependent-accounts", registrationId)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange();
    }

    private long counted(String registrationId) {
        return dependents.countAccountsWithoutOtherSignIn(registrationId);
    }

    /** The count as the response shows it. */
    private @Nullable ShownCount dependentAccounts(String registrationId) {
        var answer = getDependentAccounts(registrationId)
                .expectStatus()
                .isOk()
                .expectBody(LoginProviderAdminController.LoginProviderDependentAccountsDTO.class)
                .returnResult()
                .getResponseBody();
        return Objects.requireNonNull(answer).count();
    }

    private Identity link(Account account, long providerId) {
        Identity identity = new Identity();
        identity.setAccount(account);
        identity.setProviderId(providerId);
        identity.setProviderUserKey("subject-" + account.getId());
        return identities.saveAndFlush(identity);
    }

    private void disconnect(Identity identity) {
        identity.setDisabledAt(Instant.now());
        identities.saveAndFlush(identity);
    }

    private void createProvider(String registrationId, String type, String baseUrl) {
        webTestClient
                .post()
                .uri("/admin/login-providers")
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of(
                        "registrationId",
                        registrationId,
                        "type",
                        type,
                        "baseUrl",
                        baseUrl,
                        "clientId",
                        "client-id",
                        "clientSecret",
                        "client-secret"))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(Void.class);
    }

    private void setEnabled(String registrationId, boolean enabled) {
        webTestClient
                .patch()
                .uri("/admin/login-providers/{registrationId}", registrationId)
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("enabled", enabled))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    private WebTestClient.ResponseSpec createGitLabProvider(String registrationId, String baseUrl) {
        return webTestClient
                .post()
                .uri("/admin/login-providers")
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of(
                        "registrationId",
                        registrationId,
                        "type",
                        "GITLAB",
                        "displayName",
                        "Duplicate GitLab",
                        "baseUrl",
                        baseUrl,
                        "clientId",
                        "acme-client-id",
                        "clientSecret",
                        "super-secret-value",
                        "scopes",
                        "read_user"))
                .exchange();
    }
}
