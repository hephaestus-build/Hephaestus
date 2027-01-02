package de.tum.cit.aet.hephaestus.accounts.signin.oauth;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.privacy.consent.ConsentService;
import de.tum.cit.aet.hephaestus.accounts.signin.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.signin.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthDatasource;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.StatusAssertions;
import org.springframework.test.web.reactive.server.WebTestClient;

/** What an admin of one organization changes stays in that organization. */
@UnboundEntryPoint
class OrganizationAdministrationIntegrationTest extends RealAuthIntegrationTest {
    @Autowired
    private WebTestClient http;

    @Autowired
    private HephaestusJwtIssuer issuer;

    @Autowired
    private ConsentService consent;

    private final JdbcTemplate owner = RealAuthDatasource.ownerJdbc();

    private record Organization(OrganizationContext context, OrganizationProject project, String admin) {}

    private Organization first;
    private Organization second;
    private Organization third;

    @BeforeEach
    void createOrganizations() throws Exception {
        first = organization(Objects.requireNonNull(owner.queryForObject(
                "SELECT id,host FROM organization WHERE first_organization",
                (row, index) -> new OrganizationContext(
                        row.getLong("id"), Objects.requireNonNull(row.getString("host")), true))));
        second = organization(add("second.example.test"));
        third = organization(add("third.example.test"));
        owner.update(
                "UPDATE account SET app_role='APP_ADMIN' WHERE id=?",
                first.project().account());
        // The session carries the instance role, so it starts after the appointment.
        first = new Organization(
                first.context(),
                first.project(),
                signIn(first.context(), first.project().account()));
    }

    @Test
    void shouldBlockAPersonAndListTheChangeOnlyInTheirOrganization() throws Exception {
        long here = colleague(second);
        long there = colleague(third);
        String blocked = signIn(second.context(), here);
        String untouched = signIn(third.context(), there);
        var status = Map.<String, Object>of("status", "BLOCKED");

        send(HttpMethod.PATCH, third, "/admin/users/" + here + "/status", status)
                .isNotFound()
                .expectBody(Void.class);
        send(HttpMethod.PATCH, second, "/admin/users/" + here + "/status", status)
                .isOk()
                .expectBody(Void.class);

        read(second.context(), blocked, "/user").isUnauthorized().expectBody(Void.class);
        read(third.context(), untouched, "/user").isOk().expectBody(Void.class);
        var changes = "/admin/audit?eventType=ACCOUNT_STATUS_CHANGED";
        read(second, changes).isOk().expectBody().jsonPath("$.content.length()").isEqualTo(1);
        read(third, changes).isOk().expectBody().jsonPath("$.content.length()").isEqualTo(0);

        send(HttpMethod.PATCH, second, "/admin/users/" + here + "/status", Map.of("status", "ACTIVE"))
                .isOk()
                .expectBody(Void.class);
        // The block ended the session. The person signs in again.
        read(second.context(), blocked, "/user").isUnauthorized().expectBody(Void.class);
        read(second.context(), signIn(second.context(), here), "/user").isOk().expectBody(Void.class);
    }

    @Test
    void shouldKeepTheLastSignInMethodOfEachOrganization() {
        signInMethod(second, second.project().server(), "github");
        signInMethod(second, otherGitHub(second), "github-copy");
        signInMethod(third, third.project().server(), "github");
        var disable = Map.<String, Object>of("enabled", false);

        send(HttpMethod.PATCH, third, "/admin/login-providers/github", disable)
                .isEqualTo(409)
                .expectBody(Void.class);
        send(HttpMethod.PATCH, second, "/admin/login-providers/github", disable)
                .isOk()
                .expectBody(Void.class);
        send(HttpMethod.PATCH, second, "/admin/login-providers/github-copy", disable)
                .isEqualTo(409)
                .expectBody(Void.class);
        assertThat(owner.queryForList(
                        "SELECT registration_id FROM login_provider WHERE enabled AND organization_id IN (?,?) ORDER BY organization_id",
                        String.class,
                        second.context().id(),
                        third.context().id()))
                .containsExactly("github-copy", "github");
        send(HttpMethod.PATCH, second, "/admin/login-providers/github", Map.of("enabled", true))
                .isOk()
                .expectBody(Void.class);
    }

    @Test
    void shouldPauseOnlyTheOrganizationThatReachedItsAiLimit() throws Exception {
        var path = "/admin/llm/organization-budget";
        send(HttpMethod.PUT, second, path, Map.of("monthlyBudgetUsd", -1))
                .isBadRequest()
                .expectBody(Void.class);
        send(HttpMethod.PUT, second, path, Map.of("monthlyBudgetUsd", 0))
                .isOk()
                .expectBody()
                .jsonPath("$.paused")
                .isEqualTo(true);
        read(third, path)
                .isOk()
                .expectBody()
                .jsonPath("$.paused")
                .isEqualTo(false)
                .jsonPath("$.monthlyBudgetUsd")
                .doesNotExist();
        read(second.context(), signIn(second.context(), colleague(second)), path)
                .isForbidden()
                .expectBody(Void.class);
        send(HttpMethod.DELETE, second, path, null)
                .isOk()
                .expectBody()
                .jsonPath("$.paused")
                .isEqualTo(false)
                .jsonPath("$.monthlyBudgetUsd")
                .doesNotExist();
    }

    /** The workspaces start with the same address, so a lookup by address alone would reach the wrong one. */
    @Test
    void shouldShowAndChangeTheBudgetsOfTheOwnWorkspacesOnly() throws Exception {
        var report = "/admin/llm/organization-usage";
        var shared = "/admin/workspaces/project/llm/";
        for (var organization : new Organization[] {first, second}) {
            send(HttpMethod.PUT, organization, shared + "budget", Map.of("monthlyBudgetUsd", 7))
                    .isNoContent()
                    .expectBody(Void.class);
            read(organization, shared + "usage")
                    .isOk()
                    .expectBody()
                    .jsonPath("$.instanceMonthlyBudgetUsd")
                    .isEqualTo(7.0);
        }
        read(third, report)
                .isOk()
                .expectBody()
                .jsonPath("$.workspaces.length()")
                .isEqualTo(1)
                .jsonPath("$.workspaces[0].instanceMonthlyBudgetUsd")
                .doesNotExist();

        owner.update(
                "UPDATE workspace SET slug='second-only' WHERE id=?",
                second.project().workspace());
        var hidden = "/admin/workspaces/second-only/llm/";
        for (var organization : new Organization[] {first, third}) {
            read(organization, hidden + "usage").isNotFound().expectBody(Void.class);
            send(HttpMethod.PUT, organization, hidden + "budget", Map.of("unlimited", true))
                    .isNotFound()
                    .expectBody(Void.class);
        }
        read(second, report)
                .isOk()
                .expectBody()
                .jsonPath("$.workspaces.length()")
                .isEqualTo(1)
                .jsonPath("$.workspaces[0].workspaceSlug")
                .isEqualTo("second-only")
                .jsonPath("$.workspaces[0].instanceMonthlyBudgetUsd")
                .isEqualTo(7.0);

        long operator = colleague(first);
        owner.update("UPDATE account SET app_role='APP_ADMIN' WHERE id=?", operator);
        String instanceAdmin = signIn(first.context(), operator);
        String member = signIn(second.context(), colleague(second));
        for (var path : new String[] {report, shared + "usage"}) {
            read(first.context(), instanceAdmin, path).isForbidden().expectBody(Void.class);
            read(second.context(), member, path).isForbidden().expectBody(Void.class);
        }
    }

    @Test
    void shouldLetOnlyTheInstanceAdminTurnOnTheStatisticsOfTheInstallation() {
        var path = "/admin/settings/public-usage";
        send(HttpMethod.PUT, second, path, Map.of("allowed", true))
                .isForbidden()
                .expectBody(Void.class);
        read(second, path).isForbidden().expectBody(Void.class);

        send(HttpMethod.PUT, first, path, Map.of("allowed", true)).isOk().expectBody(Void.class);

        for (var organization : new Organization[] {first, second, third}) {
            read(organization, "/public/usage").isOk().expectBody(Void.class);
        }
        send(HttpMethod.DELETE, first, path, null)
                .isOk()
                .expectBody()
                .jsonPath("$.allowed")
                .isEqualTo(false)
                .jsonPath("$.chosen")
                .isEqualTo(false);
        read(third, "/public/usage").isNotFound().expectBody(Void.class);
    }

    @Test
    void shouldRemoveAnInstallationAppOnlyWhenNoOrganizationUsesIt() {
        UUID app = app(null, null);
        long server = figma(third);
        long connection = connection(third, server, app);
        long identity = Objects.requireNonNull(owner.queryForObject(
                """
                INSERT INTO identity(organization_id,account_id,server_id,provider_user_key,linked_via)
                VALUES (?,?,?,'writer','MANUAL') RETURNING id
                """, Long.class, third.context().id(), third.project().account(), server));
        owner.update(
                "INSERT INTO figma.member_grant(id,workspace_id,connection_id,identity_id,app_id,lifecycle,revision)"
                        + " VALUES (gen_random_uuid(),?,?,?,?,1,1)",
                third.project().workspace(),
                connection,
                identity,
                app);
        var path = "/admin/instance/integration-apps";
        read(first, path)
                .isOk()
                .expectBody()
                .jsonPath("$.apps[0].connectionCount")
                .isEqualTo(1)
                .jsonPath("$.apps[0].signInCount")
                .isEqualTo(0)
                .jsonPath("$.apps[0].linkedAccountCount")
                .isEqualTo(1)
                .jsonPath("$.apps[0].connections.length()")
                .isEqualTo(0);
        send(HttpMethod.DELETE, third, path + "/" + app, null).isForbidden().expectBody(Void.class);
        send(HttpMethod.DELETE, third, "/admin/integration-apps/" + app, null)
                .isNotFound()
                .expectBody(Void.class);
        send(HttpMethod.DELETE, first, path + "/" + app, null).isEqualTo(409).expectBody(Void.class);

        owner.update("UPDATE connection SET state='DISCONNECTED' WHERE id=?", connection);
        send(HttpMethod.DELETE, first, path + "/" + app, null).isNoContent().expectBody(Void.class);
        send(HttpMethod.DELETE, first, path + "/" + app, null).isNotFound().expectBody(Void.class);
        assertThat(owner.queryForMap("SELECT app_id,server_id FROM connection WHERE id=?", connection))
                .containsEntry("app_id", null)
                .containsEntry("server_id", server);
        assertThat(owner.queryForObject("SELECT count(*) FROM figma.member_grant WHERE app_id=?", Long.class, app))
                .isZero();
    }

    @Test
    void shouldRemoveOnlyTheAppsOfTheOwnOrganization() {
        UUID here = app(second, figma(second));
        UUID there = app(third, figma(third));
        var path = "/admin/integration-apps/";
        send(HttpMethod.DELETE, second, path + there, null).isNotFound().expectBody(Void.class);
        send(HttpMethod.DELETE, second, path + here, null).isNoContent().expectBody(Void.class);
        assertThat(owner.queryForList("SELECT id FROM integration_app WHERE id IN (?,?)", UUID.class, here, there))
                .containsExactly(there);
        assertThat(owner.queryForObject(
                        "SELECT details FROM auth_event WHERE event_type='INTEGRATION_APP_CHANGED' AND organization_id=?",
                        String.class,
                        second.context().id()))
                .contains(here.toString(), "removed");
    }

    private OrganizationContext add(String host) {
        long id = Objects.requireNonNull(owner.queryForObject(
                "INSERT INTO organization(host,name) VALUES (?, 'Course') RETURNING id", Long.class, host));
        return new OrganizationContext(id, host, false);
    }

    private Organization organization(OrganizationContext context) throws Exception {
        var project = OrganizationProject.create(owner, context.id());
        owner.update("UPDATE account SET organization_admin=true WHERE id=?", project.account());
        return new Organization(context, project, signIn(context, project.account()));
    }

    private long colleague(Organization organization) {
        return Objects.requireNonNull(owner.queryForObject(
                "INSERT INTO account(organization_id,display_name) VALUES (?, 'Lee') RETURNING id",
                Long.class,
                organization.context().id()));
    }

    private long figma(Organization organization) {
        return Objects.requireNonNull(owner.queryForObject(
                "INSERT INTO integration_server(organization_id,type,server_url) VALUES (?,'FIGMA','https://www.figma.com') RETURNING id",
                Long.class,
                organization.context().id()));
    }

    private UUID app(@Nullable Organization organization, @Nullable Long server) {
        var id = UUID.randomUUID();
        owner.update(
                """
                INSERT INTO integration_app(id,organization_id,server_id,type,server_url,client_id,client_secret,scopes,version)
                VALUES (?,?,?,?,?,'client','sealed','file_metadata:read',0)
                """,
                id,
                organization == null ? null : organization.context().id(),
                server,
                organization == null ? "FIGMA" : null,
                organization == null ? "https://www.figma.com" : null);
        return id;
    }

    private long connection(Organization organization, long server, UUID app) {
        return Objects.requireNonNull(
                owner.queryForObject("""
                INSERT INTO connection(workspace_id,server_id,app_id,kind,credentials_associated_data,state,config,origin)
                VALUES (?,?,?,'FIGMA',gen_random_uuid()::text,'ACTIVE','{"mode":"FIGMA"}','https://www.figma.com')
                RETURNING id
                """, Long.class, organization.project().workspace(), server, app));
    }

    private long otherGitHub(Organization organization) {
        return Objects.requireNonNull(owner.queryForObject(
                "INSERT INTO integration_server(organization_id,type,server_url) VALUES (?,'GITHUB','https://github.example.test') RETURNING id",
                Long.class,
                organization.context().id()));
    }

    private void signInMethod(Organization organization, long server, String registration) {
        owner.update("""
                INSERT INTO login_provider(organization_id,server_id,app_id,registration_id,type,display_name,base_url,enabled,seeded_from_env)
                SELECT ?,id,?,?,'GITHUB','GitHub',server_url,true,false FROM integration_server WHERE id=?
                """, organization.context().id(), app(organization, server), registration, server);
    }

    private StatusAssertions send(
            HttpMethod method, Organization organization, String path, @Nullable Map<String, Object> body) {
        var request = http.method(method)
                .uri(path)
                .header(HttpHeaders.HOST, organization.context().host())
                .headers(h -> h.setBearerAuth(organization.admin()));
        return (body == null ? request : request.bodyValue(body)).exchange().expectStatus();
    }

    private StatusAssertions read(Organization organization, String path) {
        return read(organization.context(), organization.admin(), path);
    }

    private StatusAssertions read(OrganizationContext context, String token, String path) {
        return http.get()
                .uri(path)
                .header(HttpHeaders.HOST, context.host())
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus();
    }

    private String signIn(OrganizationContext context, long account) throws Exception {
        return context.bind().call(() -> {
            var status = consent.status(account);
            consent.completeFirstLogin(
                    account,
                    new ConsentService.FirstLoginConsentDTO(
                            status.noticeVersion(),
                            true,
                            status.researchOrganization() == null ? null : false,
                            status.researchOrganization()));
            return issuer.issue(account, TokenConstraints.session(null, Instant.now()), null)
                    .value();
        });
    }
}
