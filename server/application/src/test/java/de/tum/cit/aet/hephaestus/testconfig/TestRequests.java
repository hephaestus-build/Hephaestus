package de.tum.cit.aet.hephaestus.testconfig;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ForkJoinWorkerThread;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.webtestclient.autoconfigure.WebTestClientBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.reactive.function.client.ClientRequest;

/** Each request carries its test to the server, and a mock token of a role becomes that of the test's own person. */
@TestConfiguration(proxyBeanMethods = false)
public class TestRequests {

    /** Names the test that a request belongs to. A client other than the {@code WebTestClient} sets it itself. */
    public static final String HEADER = "X-Hephaestus-Test";

    /** The mock token of each role, the role, and the prefix of a token for one account with the same authority. */
    private record RoleToken(String role, String accountPrefix) {}

    private static final Map<String, RoleToken> ROLES = Map.of(
            "Bearer mock-jwt-token-for-mentor-user", new RoleToken("mentor", "mock-jwt-member-"),
            "Bearer mock-jwt-token-for-test-user", new RoleToken("testuser", "mock-jwt-member-"),
            "Bearer mock-jwt-token-for-admin-user", new RoleToken("admin", "mock-jwt-admin-"));

    @Bean
    WebTestClientBuilderCustomizer requestsOfThisTest() {
        return builder -> builder.filter((request, next) -> next.exchange(ClientRequest.from(request)
                .headers(headers -> {
                    if (Thread.currentThread() instanceof ForkJoinWorkerThread && !CurrentTest.isIsolated()) {
                        throw new IllegalStateException("A thread of the common pool works for the test that first used"
                                + " it. Give supplyAsync or runAsync Thread::startVirtualThread.");
                    }
                    headers.set(HEADER, CurrentTest.id());
                    signIn(headers);
                })
                .build()));
    }

    private static void signIn(HttpHeaders headers) {
        String authorization = headers.getFirst(HttpHeaders.AUTHORIZATION);
        RoleToken token = authorization == null ? null : ROLES.get(authorization);
        Long account = token == null ? null : CurrentTest.account(token.role());
        if (token != null && account != null) headers.setBearerAuth(token.accountPrefix() + account);
    }

    @Bean
    FilterRegistrationBean<OncePerRequestFilter> serveTheTest() {
        var filter = new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                    throws ServletException, IOException {
                try (var _ = CurrentTest.serve(request.getHeader(HEADER))) {
                    chain.doFilter(request, response);
                }
            }
        };
        var registration = new FilterRegistrationBean<OncePerRequestFilter>(filter);
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }
}
