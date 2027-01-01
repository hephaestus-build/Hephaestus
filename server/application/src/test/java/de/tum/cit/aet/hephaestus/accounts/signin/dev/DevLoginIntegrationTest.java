package de.tum.cit.aet.hephaestus.accounts.signin.dev;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.IssuedJwt;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.IssuedJwtRepository;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.hamcrest.MatcherAssert;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * End-to-end contract of the passwordless dev sign-in with the flag ENABLED. Deliberately uses the
 * REAL resource-server chain + {@code RevocationAwareJwtDecoder} (no {@code TestSecurityConfig} mock),
 * so {@code POST /auth/dev-login} → {@code Set-Cookie} → {@code GET /user} proves the minted cookie is
 * accepted by the live decoder — exactly what {@code TestAuthUtils}/MockMvc cannot prove. The disabled
 * (default) contract is covered by {@link DevLoginDisabledIntegrationTest}.
 */
@TestPropertySource(properties = "hephaestus.auth.dev-login-enabled=true")
class DevLoginIntegrationTest extends RealAuthIntegrationTest {

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private IssuedJwtRepository issuedJwtRepository;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Value("${hephaestus.auth.cookie-name:__Host-HEPHAESTUS_AT}")
    private String cookieName;

    @Test
    void devLoginMintsAcceptedCookie_andGetUserReturnsTheDevAccount() {
        // No XSRF token is sent: success here also proves the CSRF carve-out for the pre-auth POST.
        var responseCookie = webTestClient
                .post()
                .uri("/auth/dev-login")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"username\":\"alice\",\"displayName\":\"Alice Dev\",\"admin\":false}")
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectCookie()
                .exists(cookieName)
                .returnResult(Void.class)
                .getResponseCookies()
                .getFirst(cookieName);
        assertThat(responseCookie).isNotNull();
        String cookie = responseCookie.getValue();

        webTestClient
                .get()
                .uri("/user")
                .header(HttpHeaders.COOKIE, cookieName + "=" + cookie)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.displayName")
                .isEqualTo("Alice Dev")
                .jsonPath("$.appRole")
                .isEqualTo("USER");
    }

    @Test
    void adminFlagYieldsAppAdminSession() {
        String cookie = devLogin("{\"username\":\"root\",\"admin\":true}");

        webTestClient
                .get()
                .uri("/user")
                .header(HttpHeaders.COOKIE, cookieName + "=" + cookie)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.appRole")
                .isEqualTo("APP_ADMIN")
                .jsonPath("$.roles")
                .value((List<String> value) -> MatcherAssert.assertThat(value, hasItem("app_admin")));
    }

    @Test
    void repeatLoginIsIdempotent_sameAccountId() {
        long first = accountIdFrom(devLogin("{\"username\":\"sam\",\"admin\":false}"));
        long second = accountIdFrom(devLogin("{\"username\":\"sam\",\"admin\":false}"));
        assertThat(second).isEqualTo(first);
    }

    @Test
    void shouldKeepTheDevAccountWhenOtherAccountsHaveItsAddress() {
        long dev = accountIdFrom(devLogin("{\"username\":\"twin\",\"admin\":false}"));
        var unverified = new Account("Same address");
        unverified.setPrimaryEmail("twin@dev.invalid");
        var verified = new Account("Same verified address");
        verified.setPrimaryEmail("twin@dev.invalid");
        verified.setPrimaryEmailVerifiedAt(Instant.EPOCH);
        accounts.saveAllAndFlush(List.of(unverified, verified));

        assertThat(accountIdFrom(devLogin("{\"username\":\"twin\",\"admin\":false}")))
                .isEqualTo(dev);
    }

    /** Signing in again is how a revoked browser session is replaced, so the revoked cookie must not refuse it. */
    @Test
    void shouldSignInAgainWhenTheBrowserStillPresentsARevokedSession() {
        String stale = devLogin("{\"username\":\"revoked-rae\",\"admin\":false}");
        long accountId = accountIdFrom(stale);
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> issuedJwtRepository.revokeAllForAccount(
                        accountId, Instant.now(), IssuedJwt.RevokedReason.SIGN_OUT_EVERYWHERE));

        var fresh = webTestClient
                .post()
                .uri("/auth/dev-login")
                .header(HttpHeaders.COOKIE, cookieName + "=" + stale)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{\"username\":\"revoked-rae\",\"admin\":false}")
                .exchange()
                .expectStatus()
                .isNoContent()
                .returnResult(Void.class)
                .getResponseCookies()
                .getFirst(cookieName);
        assertThat(fresh).isNotNull();

        assertThat(accountIdFrom(fresh.getValue())).isEqualTo(accountId);
        webTestClient
                .get()
                .uri("/user")
                .header(HttpHeaders.COOKIE, cookieName + "=" + stale)
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
    }

    @Test
    void discoveryAdvertisesTheDevRowWhenEnabled() {
        webTestClient
                .get()
                .uri("/identity-providers")
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[?(@.registrationId == 'dev')].providerType")
                .isEqualTo("DEV")
                .jsonPath("$[?(@.registrationId == 'dev')].use")
                .isEqualTo("DEV_SIGN_IN");
    }

    private String devLogin(String json) {
        var cookie = webTestClient
                .post()
                .uri("/auth/dev-login")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(json)
                .exchange()
                .expectStatus()
                .isNoContent()
                .returnResult(Void.class)
                .getResponseCookies()
                .getFirst(cookieName);
        assertThat(cookie).isNotNull();
        return cookie.getValue();
    }

    private long accountIdFrom(String cookie) {
        Map<?, ?> body = webTestClient
                .get()
                .uri("/user")
                .header(HttpHeaders.COOKIE, cookieName + "=" + cookie)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Map.class)
                .returnResult()
                .getResponseBody();
        assertThat(body).isNotNull();
        Object id = body.get("id");
        assertThat(id).isNotNull();
        assertThat(id).isInstanceOf(Number.class);
        return ((Number) id).longValue();
    }
}
