package de.tum.cit.aet.hephaestus.organizations.workspaces.host;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.ratelimit.BucketResolver;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * The pairing rate limits over real HTTP (ADR 0175 rule 8): B3, a pairing request by address on the host chain, and
 * P5, the request page of a member by account on the app chain. The test profile turns the limits off; this context
 * turns them on with a budget of two.
 */
@TestPropertySource(
        properties = {
            "hephaestus.auth.rate-limit.enabled=true",
            "hephaestus.auth.rate-limit.host-pairing.capacity=2",
            "hephaestus.auth.rate-limit.host-code-entry.capacity=2",
            "hephaestus.auth.rate-limit.client-session.capacity=2",
            "hephaestus.auth.rate-limit.host-session.capacity=2"
        })
class HostPairingRateLimitIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private WebTestClient http;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private BucketResolver buckets;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
    }

    // B3
    @Test
    void shouldLimitPairingRequestsFromOneAddress() {
        for (int i = 0; i < 2; i++) create().expectStatus().isCreated().expectBody(Void.class);

        assertReadableByAPlugin(fromAPlugin("/host/pairings", pairingRequest()));

        assertThat(count("SELECT count(*) FROM host_pairing")).isEqualTo(2);
    }

    // D13: a host's redemption, refresh and logout share one budget of the address, which the other clients do not
    // spend or lose. A plugin iframe has the origin null, so each refusal must let it read when to try again.
    @Test
    void shouldLimitTheHostSessionDoorsByAddressTogetherAndApartFromTheOtherClients() {
        String secret = "A".repeat(43);

        post("/host/pairings/" + UUID.randomUUID() + "/session", Map.of("codeVerifier", secret))
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        post("/host/session/refresh", Map.of("refreshToken", secret))
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);

        assertReadableByAPlugin(
                fromAPlugin("/host/pairings/" + UUID.randomUUID() + "/session", Map.of("codeVerifier", secret)));
        assertReadableByAPlugin(fromAPlugin("/host/session/refresh", Map.of("refreshToken", secret)));
        assertReadableByAPlugin(fromAPlugin("/host/session/logout", Map.of("refreshToken", secret)));

        post("/auth/client/refresh", Map.of("refreshToken", secret))
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
    }

    private WebTestClient.ResponseSpec fromAPlugin(String uri, Map<String, Object> body) {
        return http.post()
                .uri(uri)
                .header(HttpHeaders.ORIGIN, "null")
                .bodyValue(body)
                .exchange();
    }

    private static void assertReadableByAPlugin(WebTestClient.ResponseSpec response) {
        var limited = response.expectStatus()
                .isEqualTo(HttpStatus.TOO_MANY_REQUESTS)
                .expectHeader()
                .exists(HttpHeaders.RETRY_AFTER)
                .expectHeader()
                .valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "*")
                .expectHeader()
                .value(
                        HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS,
                        exposed -> assertThat(exposed).contains(HttpHeaders.RETRY_AFTER))
                .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {})
                .returnResult()
                .getResponseBody();
        assertThat(limited).containsKey("retryAfterSeconds");
    }

    // P5: the request page, the refusal and the approval share one budget per account; a read spends no attempt
    @Test
    void shouldLimitTheRequestPageOfOneAccount() {
        long account = activeAccount();
        read(account, HttpMethod.HEAD).expectStatus().isNotFound().expectBody(Void.class);
        refusal(account).expectStatus().isNotFound().expectBody(Void.class);

        read(account, HttpMethod.HEAD)
                .expectStatus()
                .isEqualTo(HttpStatus.TOO_MANY_REQUESTS)
                .expectHeader()
                .exists(HttpHeaders.RETRY_AFTER)
                .expectBody(Void.class);
        var problem = read(account, HttpMethod.GET)
                .expectStatus()
                .isEqualTo(HttpStatus.TOO_MANY_REQUESTS)
                .expectHeader()
                .exists(HttpHeaders.RETRY_AFTER)
                .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {})
                .returnResult()
                .getResponseBody();

        assertThat(problem).doesNotContainKey("type");
        assertThat(HostPairingService.ATTEMPTS.capacity()
                        - buckets.resolve(
                                        HostPairingService.attemptKey(account),
                                        HostPairingService.ATTEMPTS.bucketConfiguration())
                                .getAvailableTokens())
                .isZero();
    }

    @Test
    void shouldRejectAHeadReadWhenTheBucketCannotBeRead() {
        long account = activeAccount();
        // An unreadable row makes the real store fail for this account's bucket only.
        jdbc.update(
                "INSERT INTO auth_rate_limit_bucket(id, state, expires_at) VALUES (?, ?, ?)",
                "org:" + OrganizationJobs.requireCurrent().id() + ":host-code-entry:acct:" + account,
                new byte[0],
                Long.MAX_VALUE);

        read(account, HttpMethod.HEAD)
                .expectStatus()
                .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE)
                .expectBody(Void.class);
    }

    private long activeAccount() {
        return Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                .getId());
    }

    private WebTestClient.ResponseSpec create() {
        return http.post().uri("/host/pairings").bodyValue(pairingRequest()).exchange();
    }

    private static Map<String, Object> pairingRequest() {
        return Map.of(
                "clientKind",
                "FIGMA_PLUGIN",
                "deviceLabel",
                "Ada",
                "codeChallenge",
                "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
                "codeChallengeMethod",
                "S256");
    }

    private WebTestClient.ResponseSpec post(String uri, Map<String, Object> body) {
        return http.post().uri(uri).bodyValue(body).exchange();
    }

    private WebTestClient.ResponseSpec read(long account, HttpMethod method) {
        return http.method(method)
                .uri("/user/host-pairings/{id}", UUID.randomUUID())
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + account))
                .exchange();
    }

    private WebTestClient.ResponseSpec refusal(long account) {
        return http.post()
                .uri("/user/host-pairings/{id}/refusal", UUID.randomUUID())
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + account))
                .bodyValue(Map.of("expectedAccountId", account))
                .exchange();
    }

    private long count(String sql) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class));
    }
}
