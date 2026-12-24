package de.tum.cit.aet.hephaestus.accounts.auth.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEvent;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEventRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProvider;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProviderDependents;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProviderService;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.platform.counts.ShownCount;
import de.tum.cit.aet.hephaestus.platform.counts.SmallCounts;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithUser;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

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

    @Autowired
    private LoginProviderService loginProviderService;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    private static final LoginProviderService.Patch DISABLE =
            new LoginProviderService.Patch(null, null, null, null, null, false, null);

    /** A private address of this test, because the database keeps one provider for each address. */
    private final String refusedGitLab = privateAddress(Unique.id());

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
        String registration = Unique.slug("gitlab-actest");
        String host = "https://" + registration + ".test";
        Map<String, Object> body = Map.of(
                "registrationId",
                registration,
                "type",
                "GITLAB",
                "displayName",
                "ACME GitLab",
                "baseUrl",
                host,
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
                .value("Location", location -> assertThat(location).endsWith("/admin/login-providers/" + registration))
                .expectBody()
                .jsonPath("$.registrationId")
                .isEqualTo(registration)
                .jsonPath("$.baseUrl")
                .isEqualTo(host)
                .jsonPath("$.redirectUri")
                .value(uri -> assertThat((String) uri).endsWith("/login/oauth2/code/" + registration))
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
                .jsonPath("$[?(@.registrationId == '" + registration + "')]")
                .exists();
    }

    @Test
    @WithAdminUser
    void aRefusedUpdateLeavesNoSuccessOnTheTrail() {
        String registration = Unique.slug("gitlab-mover");
        String host = "https://" + registration + ".test";
        createGitLabProvider(registration, host).expectStatus().isCreated().expectBody(Void.class);

        webTestClient
                .patch()
                .uri("/admin/login-providers/{registration}", registration)
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("baseUrl", "https://new-" + registration + ".test"))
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
                .jsonPath("$[?(@.registrationId == '" + registration + "')].baseUrl")
                .isEqualTo(host);

        assertThat(authEventRepository.findAll())
                .filteredOn(e -> e.getEventType() == AuthEvent.EventType.LOGIN_PROVIDER_UPDATED
                        && Objects.requireNonNull(e.getDetails()).contains(registration))
                .isEmpty();
    }

    @Test
    @WithAdminUser
    void countsTheActiveAccountsThatSignInOnlyThroughTheProvider() {
        String gitlabOnly = gitLab("gitlab-only");
        String gitlabOther = gitLab("gitlab-other");
        String gitlabOff = gitLab("gitlab-off");
        // Slack has one address, so its provider stays for a later run on the same database.
        if (loginProviders.findByRegistrationId("slack-team").isEmpty()) {
            createProvider("slack-team", "SLACK", "https://slack.com");
        }
        setEnabled(gitlabOff, false);
        long only = providers.resolveProviderId("GITLAB", address(gitlabOnly));
        long other = providers.resolveProviderId("GITLAB", address(gitlabOther));
        long off = providers.resolveProviderId("GITLAB", address(gitlabOff));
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

        assertThat(counted(gitlabOnly)).isEqualTo(4);
        assertThat(dependentAccounts(gitlabOnly))
                .as("1 to 4 accounts are left out, never zero")
                .isNull();
        assertThat(counted(gitlabOther)).isEqualTo(1);
        assertThat(dependentAccounts("slack-team")).isEqualTo(SmallCounts.count(0));

        // The other provider no longer signs anyone in, so the account with both has only this one left.
        setEnabled(gitlabOther, false);
        assertThat(dependentAccounts(gitlabOnly)).isEqualTo(SmallCounts.count(5));
        // A disabled provider still counts the accounts that have no other one.
        assertThat(counted(gitlabOther)).isEqualTo(1);
    }

    @Test
    @WithAdminUser
    void aGitLabWhoseHostIsNoLongerAllowedIsNoOtherWayToSignIn() {
        String gitlabOnly = gitLab("gitlab-only");
        String gitlabMoved = gitLab("gitlab-moved");
        Account account = persistAccount("Has both providers");
        link(account, providers.resolveProviderId("GITLAB", address(gitlabOnly)));
        link(account, providers.resolveProviderId("GITLAB", address(gitlabMoved)));
        assertThat(counted(gitlabOnly)).isZero();

        refuseHost(gitlabMoved);
        link(account, providers.resolveProviderId("GITLAB", refusedGitLab));

        assertThat(counted(gitlabOnly)).isEqualTo(1);
    }

    @Test
    @WithAdminUser
    void aGitLabWhoseHostIsNoLongerAllowedDoesNotLetTheLastProviderGo() {
        String gitlabLast = gitLab("gitlab-last");
        String gitlabMoved = gitLab("gitlab-moved");
        refuseHost(gitlabMoved);

        for (Consumer<String> removal : List.<Consumer<String>>of(
                last -> loginProviderService.update(last, DISABLE), loginProviderService::delete)) {
            withoutTheProvidersOfOthers(
                    gitlabLast,
                    gitlabMoved,
                    () -> assertThatThrownBy(() -> removal.accept(gitlabLast))
                            .isInstanceOfSatisfying(
                                    ResponseStatusException.class,
                                    refused ->
                                            assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT)));
        }

        // The refused provider signs in nobody, so it can go.
        withoutTheProvidersOfOthers(
                gitlabLast,
                gitlabMoved,
                () -> assertThat(loginProviderService
                                .update(gitlabMoved, DISABLE)
                                .isEnabled())
                        .isFalse());
    }

    /** Runs {@code work} as if these two were the only login providers that are on. Nothing of it is committed. */
    private void withoutTheProvidersOfOthers(String one, String another, Runnable work) {
        transactions.executeWithoutResult(status -> {
            status.setRollbackOnly();
            jdbc.update("UPDATE login_provider SET enabled = false WHERE registration_id NOT IN (?, ?)", one, another);
            work.run();
        });
    }

    @Test
    @WithAdminUser
    void aProviderThatNobodyUsedHasNoDependentAccounts() {
        String gitlabNew = gitLab("gitlab-new");

        assertThat(dependentAccounts(gitlabNew)).isEqualTo(SmallCounts.count(0));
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
        provider.setBaseUrl(refusedGitLab);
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

    private static String privateAddress(long id) {
        return "https://10.%d.%d.%d".formatted(id >> 16 & 255, id >> 8 & 255, id & 255);
    }

    /** Creates a GitLab login provider of this test, and returns its registration id. */
    private String gitLab(String prefix) {
        String registrationId = Unique.slug(prefix);
        createProvider(registrationId, "GITLAB", address(registrationId));
        return registrationId;
    }

    private static String address(String registrationId) {
        return "https://" + registrationId + ".test";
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
