package de.tum.cit.aet.hephaestus.accounts.auth.webauthn;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.operations.settings.InstanceSettingsAdminController;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/** The passkey check of an administrator who turns Silent Mode on or off. */
@Isolated("Silent Mode is one setting of the instance")
class SilentModePasskeyIntegrationTest extends RealAuthIntegrationTest {
    @Autowired
    private WebTestClient client;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private HephaestusJwtIssuer issuer;

    @Value("${hephaestus.auth.cookie-name:__Host-HEPHAESTUS_AT}")
    private String cookie;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationContext beans;

    @BeforeEach
    void requirePasskeyOfInstanceAdmins() {
        OwnAdminAssurance.requirePasskeyOfInstanceAdmins(beans);
    }

    /** The emergency brake must not wait for a new passkey check. Its release lets Hephaestus write to people again. */
    @Test
    void shouldTurnSilentModeOnWithAnEarlierPasskeyCheckAndOffOnlyWithANewOne() {
        var admin = account();
        String csrf = csrf();
        String earlier = token(admin, Instant.now().minus(Duration.ofHours(5)));
        String recent = token(admin, Instant.now());
        // Without a row, silent mode counts as on.
        jdbc.update("INSERT INTO instance_settings (id, silent_mode_engaged, version) VALUES (1, FALSE, 0)"
                + " ON CONFLICT (id) DO UPDATE SET silent_mode_engaged = FALSE");
        assertPasskeyRequired(token(admin, null), csrf, true, null);
        assertPasskeyRequired(token(admin, Instant.now().minus(Duration.ofHours(7))), csrf, true, null);
        assertThat(silentModeEngaged()).isFalse();

        String etag = Objects.requireNonNull(silentMode(earlier, csrf, true, null)
                .expectStatus()
                .isOk()
                .expectBody(InstanceSettingsAdminController.InstanceSettingsDTO.class)
                .returnResult()
                .getResponseHeaders()
                .getETag());
        assertThat(silentModeEngaged()).isTrue();

        assertPasskeyRequired(earlier, csrf, false, etag);
        assertThat(silentModeEngaged()).isTrue();
        silentMode(recent, csrf, false, etag).expectStatus().isOk().expectBody(Void.class);
        assertThat(silentModeEngaged()).isFalse();
    }

    private void assertPasskeyRequired(String token, String csrf, boolean engaged, @Nullable String etag) {
        silentMode(token, csrf, engaged, etag)
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.PASSKEY_REQUIRED.uri().toString());
    }

    private WebTestClient.ResponseSpec silentMode(String token, String csrf, boolean engaged, @Nullable String etag) {
        var request = client.patch()
                .uri("/admin/settings/silent-mode")
                .header(HttpHeaders.COOKIE, cookie + "=" + token + "; __Host-XSRF-TOKEN=" + csrf)
                .header("X-XSRF-TOKEN", csrf);
        if (etag != null) request.header(HttpHeaders.IF_MATCH, etag);
        return request.bodyValue(Map.of("engaged", engaged)).exchange();
    }

    private boolean silentModeEngaged() {
        return Boolean.TRUE.equals(
                jdbc.queryForObject("SELECT silent_mode_engaged FROM instance_settings", Boolean.class));
    }

    private Account account() {
        var account = new Account("Passkey administrator");
        account.setAppRole(Account.AppRole.APP_ADMIN);
        return accounts.save(account);
    }

    private String token(Account account, @Nullable Instant proof) {
        return issuer.issue(
                        Objects.requireNonNull(account.getId()),
                        TokenConstraints.browserSession(
                                Instant.now().plus(Duration.ofHours(1)), Instant.now(), proof, "credential-of-proof"),
                        null)
                .value();
    }

    private String csrf() {
        var result = client.get()
                .uri("/identity-providers")
                .exchange()
                .expectStatus()
                .isOk()
                .returnResult(Void.class);
        return Objects.requireNonNull(result.getResponseCookies().getFirst("__Host-XSRF-TOKEN"))
                .getValue();
    }
}
