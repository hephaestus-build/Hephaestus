package de.tum.cit.aet.hephaestus.workspaces.project;

import de.tum.cit.aet.hephaestus.accounts.auth.mcp.McpAuthorizationFlow;
import de.tum.cit.aet.hephaestus.accounts.auth.metrics.AuthMetrics;
import de.tum.cit.aet.hephaestus.accounts.auth.ratelimit.AuthRateLimitFilter;
import de.tum.cit.aet.hephaestus.accounts.auth.ratelimit.AuthRateLimitProperties;
import de.tum.cit.aet.hephaestus.accounts.auth.ratelimit.BucketResolver;
import de.tum.cit.aet.hephaestus.platform.web.RequestRoutes;
import de.tum.cit.aet.hephaestus.testconfig.OwnDoubles;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.HostPairingDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.HostSessionDTO;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.PropertySourcesPlaceholdersResolver;
import org.springframework.boot.context.properties.source.ConfigurationPropertySource;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.context.ApplicationContext;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.ObjectMapper;

/**
 * What an editor host and the member who pairs it do over real HTTP: the pairing request, the member's session cookie
 * with its CSRF token, the approval, the redemption and the host calls with a bearer token (ADR 0175).
 */
public final class HostSessionClient {

    /** The S256 challenge of {@link #VERIFIER} (RFC 7636, appendix B). */
    public static final String CHALLENGE = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM";

    public static final String VERIFIER = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk";
    public static final ParameterizedTypeReference<Map<String, Object>> PROBLEM = new ParameterizedTypeReference<>() {};

    private final WebTestClient http;
    private final String cookieName;

    public HostSessionClient(WebTestClient http, String cookieName) {
        this.http = http;
        this.cookieName = cookieName;
    }

    /**
     * Turns the rate limits on for the running test, with a budget of two for each of {@code limits}, such as {@code
     * host-pairing}. Every test calls from this machine, so its address has a budget for each test.
     */
    public static void limitRequests(ApplicationContext application, String... limits) {
        var set = new HashMap<String, Object>(Map.of("hephaestus.auth.rate-limit.enabled", true));
        for (String limit : limits) set.put("hephaestus.auth.rate-limit." + limit + ".capacity", 2);
        var sources = new ArrayList<ConfigurationPropertySource>(List.of(new MapConfigurationPropertySource(set)));
        ConfigurationPropertySources.get(application.getEnvironment()).forEach(sources::add);
        var properties = new Binder(sources, new PropertySourcesPlaceholdersResolver(application.getEnvironment()))
                .bind("hephaestus.auth.rate-limit", AuthRateLimitProperties.class)
                .get();
        var buckets = application.getBean(BucketResolver.class);
        String test = "#" + UUID.randomUUID();
        OwnDoubles.use(
                application.getBean(AuthRateLimitFilter.class),
                new AuthRateLimitFilter(
                        properties,
                        (key, budget) -> buckets.resolve(key.contains(":ip:") ? key + test : key, budget),
                        application.getBean(RequestRoutes.class),
                        application.getBean(ObjectMapper.class),
                        application.getBean(AuthMetrics.class)));
    }

    /** A member's session cookie value, through the dev sign-in. */
    public String signIn(String name) {
        return signIn(name, false);
    }

    /** An instance admin's session cookie value, through the dev sign-in. */
    public String signInAdmin(String name) {
        return signIn(name, true);
    }

    private String signIn(String name, boolean admin) {
        var session = http.post()
                .uri("/auth/dev-login")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of(
                        "username", name + "-" + UUID.randomUUID().toString().substring(0, 8), "admin", admin))
                .exchange()
                .expectStatus()
                .isNoContent()
                .returnResult(Void.class)
                .getResponseCookies()
                .getFirst(cookieName);
        return Objects.requireNonNull(session).getValue();
    }

    public static Map<String, String> body(String kind, String label) {
        return Map.of(
                "clientKind", kind, "deviceLabel", label, "codeChallenge", CHALLENGE, "codeChallengeMethod", "S256");
    }

    public HostPairingDTO create() {
        return create("Ada's Figma");
    }

    public HostPairingDTO create(String label) {
        return Objects.requireNonNull(http.post()
                .uri("/host/pairings")
                .bodyValue(body("FIGMA_PLUGIN", label))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(HostPairingDTO.class)
                .returnResult()
                .getResponseBody());
    }

    /** A member's POST: the session cookie with its CSRF token. */
    public WebTestClient.RequestBodySpec member(String session, String uri) {
        String csrf = TestAuthUtils.fetchCsrfToken(http);
        return http.post()
                .uri(uri)
                .header(HttpHeaders.COOKIE, cookieName + "=" + session, "__Host-XSRF-TOKEN=" + csrf)
                .header("X-XSRF-TOKEN", csrf)
                .contentType(MediaType.APPLICATION_JSON);
    }

    public WebTestClient.ResponseSpec approval(String session, UUID pairing, String code) {
        return approval(session, pairing, code, McpAuthorizationFlow.accountId(session));
    }

    /** An approval from a page that showed {@code expectedAccountId}. */
    public WebTestClient.ResponseSpec approval(String session, UUID pairing, String code, long expectedAccountId) {
        return member(session, "/user/host-pairings/" + pairing + "/approval")
                .bodyValue(Map.of("userCode", code, "expectedAccountId", expectedAccountId))
                .exchange();
    }

    public WebTestClient.ResponseSpec refusal(String session, UUID pairing) {
        return refusal(session, pairing, McpAuthorizationFlow.accountId(session));
    }

    /** A refusal from a page that showed {@code expectedAccountId}. */
    public WebTestClient.ResponseSpec refusal(String session, UUID pairing, long expectedAccountId) {
        return member(session, "/user/host-pairings/" + pairing + "/refusal")
                .bodyValue(Map.of("expectedAccountId", expectedAccountId))
                .exchange();
    }

    public WebTestClient.ResponseSpec redeem(UUID pairing, String verifier) {
        return http.post()
                .uri("/host/pairings/{id}/session", pairing)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("codeVerifier", verifier))
                .exchange();
    }

    /** Creates, approves and redeems a request: the host's first session for the member. */
    public HostSessionDTO pair(String session) {
        HostPairingDTO pairing = create();
        approval(session, pairing.pairingId(), pairing.userCode())
                .expectStatus()
                .isNoContent();
        return Objects.requireNonNull(redeem(pairing.pairingId(), VERIFIER)
                .expectStatus()
                .isOk()
                .expectBody(HostSessionDTO.class)
                .returnResult()
                .getResponseBody());
    }

    public WebTestClient.ResponseSpec get(@Nullable String bearer, String uri) {
        return http.get()
                .uri(uri)
                .headers(headers -> {
                    if (bearer != null) headers.setBearerAuth(bearer);
                })
                .exchange();
    }

    public WebTestClient.ResponseSpec refresh(String refreshToken) {
        return http.post()
                .uri("/host/session/refresh")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("refreshToken", refreshToken))
                .exchange();
    }

    public WebTestClient.ResponseSpec logout(String refreshToken) {
        return http.post()
                .uri("/host/session/logout")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("refreshToken", refreshToken))
                .exchange();
    }

    public static Map<String, Object> problem(WebTestClient.ResponseSpec response, HttpStatus status) {
        return Objects.requireNonNull(response.expectStatus()
                .isEqualTo(status)
                .expectBody(PROBLEM)
                .returnResult()
                .getResponseBody());
    }

    /** The problem without the per-request reference and instance, which differ by design. */
    public static Map<String, @Nullable Object> stable(Map<String, Object> problem) {
        Map<String, @Nullable Object> stable = new HashMap<>();
        for (String key : List.of("status", "type", "title", "detail")) {
            stable.put(key, problem.get(key));
        }
        return stable;
    }
}
