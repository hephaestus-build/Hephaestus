package de.tum.cit.aet.hephaestus.accounts.auth.oauth;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.consent.ConsentService;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

class OrganizationIsolationIntegrationTest extends RealAuthIntegrationTest {
    @Autowired
    private WebTestClient http;

    @Autowired
    private HephaestusJwtIssuer issuer;

    @Autowired
    private ConsentService consent;

    @Value("${hephaestus.auth.cookie-name:__Host-HEPHAESTUS_AT}")
    private String cookieName;

    @Test
    void shouldCreateAnIndependentOrganizationAndRejectTheOtherHostsCredentials() throws Exception {
        JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();
        var first = new OrganizationContext(
                Objects.requireNonNull(
                        owner.queryForObject("SELECT id FROM organization WHERE first_organization", Long.class)),
                "hephaestus.build",
                true);
        var a = OrganizationProject.create(owner, first.id());
        owner.update("UPDATE account SET app_role='APP_ADMIN', organization_admin=true WHERE id=?", a.account());
        String tokenA = signIn(first, a);
        String host = "second.example.test";
        http.get()
                .uri("/user")
                .header(HttpHeaders.HOST, host)
                .headers(h -> h.setBearerAuth(tokenA))
                .exchange()
                .expectStatus()
                .isNotFound();
        create(first, tokenA, host)
                .expectStatus()
                .isCreated()
                .expectBody()
                .jsonPath("$.host")
                .isEqualTo(host)
                .jsonPath("$.name")
                .isEqualTo("Course");
        create(first, tokenA, host).expectStatus().isEqualTo(409);
        create(first, tokenA, "x." + host).expectStatus().isEqualTo(409);
        create(first, tokenA, "example.test").expectStatus().isEqualTo(409);
        create(first, tokenA, "x." + first.host()).expectStatus().isEqualTo(409);
        create(first, tokenA, "https://example.test/").expectStatus().isBadRequest();
        create(first, tokenA, "a".repeat(254)).expectStatus().isBadRequest();
        var second = new OrganizationContext(
                Objects.requireNonNull(
                        owner.queryForObject("SELECT id FROM organization WHERE host=?", Long.class, host)),
                host,
                false);
        var b = OrganizationProject.create(owner, second.id());
        owner.update("UPDATE account SET organization_admin=true WHERE id=?", b.account());
        String tokenB = signIn(second, b);
        assertThat(a.repository()).isNotEqualTo(b.repository());
        verifyHost(first, a, tokenA, tokenB);
        verifyHost(second, b, tokenB, tokenA);
        create(second, tokenB, "third.example.test").expectStatus().isForbidden();
        http.get()
                .uri("/admin/organizations")
                .header(HttpHeaders.HOST, first.host())
                .headers(h -> h.setBearerAuth(tokenA))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(2);
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM auth_event WHERE event_type='ORGANIZATION_CREATED'", Long.class))
                .isEqualTo(1L);
    }

    private WebTestClient.ResponseSpec create(OrganizationContext context, String token, String host) {
        return http.post()
                .uri("/admin/organizations")
                .header(HttpHeaders.HOST, context.host())
                .headers(h -> h.setBearerAuth(token))
                .bodyValue(Map.of("host", host, "name", "Course"))
                .exchange();
    }

    private void verifyHost(OrganizationContext context, OrganizationProject project, String token, String other) {
        http.get()
                .uri("/user")
                .header(HttpHeaders.HOST, context.host())
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.id")
                .isEqualTo(project.account())
                .jsonPath("$.linkedProviders.length()")
                .isEqualTo(1)
                .jsonPath("$.linkedProviders[0].serverId")
                .isEqualTo(project.server());
        http.get()
                .uri("/admin/users")
                .header(HttpHeaders.HOST, context.host())
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(1)
                .jsonPath("$.content[0].id")
                .isEqualTo(project.account());
        http.get()
                .uri("/user/sessions")
                .header(HttpHeaders.HOST, context.host())
                .header(HttpHeaders.COOKIE, cookieName + "=" + token)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.length()")
                .isEqualTo(1)
                .jsonPath("$[0].current")
                .isEqualTo(true);
        http.get()
                .uri("/user")
                .header(HttpHeaders.HOST, context.host())
                .headers(h -> h.setBearerAuth(other))
                .exchange()
                .expectStatus()
                .isUnauthorized();
        http.get()
                .uri("/user")
                .header(HttpHeaders.HOST, context.host())
                .header(HttpHeaders.COOKIE, cookieName + "=" + other)
                .exchange()
                .expectStatus()
                .isUnauthorized();
    }

    private String signIn(OrganizationContext context, OrganizationProject project) throws Exception {
        return context.bind().call(() -> {
            var status = consent.status(project.account());
            consent.completeFirstLogin(
                    project.account(),
                    new ConsentService.FirstLoginConsentDTO(
                            status.noticeVersion(),
                            true,
                            status.researchOrganization() == null ? null : false,
                            status.researchOrganization()));
            return issuer.issue(project.account(), TokenConstraints.session(null, Instant.now()), null)
                    .value();
        });
    }
}
