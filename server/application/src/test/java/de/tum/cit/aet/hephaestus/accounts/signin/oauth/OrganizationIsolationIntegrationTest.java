package de.tum.cit.aet.hephaestus.accounts.signin.oauth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.consent.ConsentService;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.AccountService;
import de.tum.cit.aet.hephaestus.accounts.signin.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.signin.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.accounts.signin.web.AccountAdminController;
import de.tum.cit.aet.hephaestus.accounts.signin.webauthn.PasskeyChallengeStore;
import de.tum.cit.aet.hephaestus.accounts.signin.webauthn.PasskeyJson;
import de.tum.cit.aet.hephaestus.accounts.signin.webauthn.PasskeyRequiredException;
import de.tum.cit.aet.hephaestus.accounts.signin.webauthn.PasskeyService;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthDatasource;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.server.ResponseStatusException;

@UnboundEntryPoint
class OrganizationIsolationIntegrationTest extends RealAuthIntegrationTest {
    @Autowired
    private WebTestClient http;

    @Autowired
    private AccountService accounts;

    @Autowired
    private MeetingTransactions transactions;

    @Autowired
    private HephaestusJwtIssuer issuer;

    @Autowired
    private ConsentService consent;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private PasskeyChallengeStore challenges;

    @Autowired
    private PasskeyJson passkeys;

    @Value("${hephaestus.auth.cookie-name:__Host-HEPHAESTUS_AT}")
    private String cookieName;

    @Test
    void shouldRejectTheOtherHostsCredentials() throws Exception {
        JdbcTemplate owner = RealAuthDatasource.ownerJdbc();
        var first = firstHost(owner);
        var a = OrganizationProject.create(owner, first.id());
        owner.update("UPDATE account SET app_role='APP_ADMIN', organization_admin=true WHERE id=?", a.account());
        String tokenA = signIn(first, a.account());
        String host = "second.example.test";
        owner.update("INSERT INTO organization(host, name) VALUES (?, 'Course')", host);
        var second = new OrganizationContext(
                Objects.requireNonNull(
                        owner.queryForObject("SELECT id FROM organization WHERE host=?", Long.class, host)),
                host,
                false);
        var b = OrganizationProject.create(owner, second.id());
        owner.update("UPDATE account SET organization_admin=true WHERE id=?", b.account());
        String tokenB = signIn(second, b.account());
        assertThat(a.repository()).isNotEqualTo(b.repository());
        verifyHost(first, a, tokenA, tokenB);
        verifyHost(second, b, tokenB, tokenA);
        verifyPasskey(first, second);
        verifyPasskey(second, first);
        create(second, tokenB, "third.example.test").expectStatus().isForbidden();
        role(first, tokenA, b.account(), false).expectStatus().isNotFound();
        role(second, tokenB, b.account(), false).expectStatus().isForbidden();
        role(first, tokenA, a.account(), false).expectStatus().isEqualTo(409);
    }

    @Test
    void shouldCreateAnOrganizationOnASeparateHost() throws Exception {
        JdbcTemplate owner = RealAuthDatasource.ownerJdbc();
        var first = firstHost(owner);
        var a = OrganizationProject.create(owner, first.id());
        owner.update("UPDATE account SET app_role='APP_ADMIN', organization_admin=true WHERE id=?", a.account());
        String tokenA = signIn(first, a.account());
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
        long target = Objects.requireNonNull(
                owner.queryForObject("SELECT id FROM organization WHERE host=?", Long.class, host));
        assertThat(owner.queryForList("SELECT subject FROM first_admin WHERE organization_id=?", String.class, target))
                .containsExactly("123");
        assertThat(owner.queryForList(
                        "SELECT acting_account_id FROM auth_event WHERE event_type='FIRST_ADMIN_ASSIGNED' AND organization_id=?",
                        Long.class,
                        first.id()))
                .containsExactly(a.account());
        assertThat(owner.queryForList(
                        "SELECT event_type FROM auth_event WHERE organization_id=? AND acting_account_id IS NULL AND account_id IS NULL",
                        String.class,
                        target))
                .containsExactlyInAnyOrder("ORGANIZATION_CREATED", "FIRST_ADMIN_ASSIGNED");
        create(first, tokenA, host).expectStatus().isEqualTo(409);
        create(first, tokenA, "x." + host).expectStatus().isEqualTo(409);
        create(first, tokenA, "example.test").expectStatus().isEqualTo(409);
        create(first, tokenA, "x." + first.host()).expectStatus().isEqualTo(409);
        create(first, tokenA, "https://example.test/").expectStatus().isBadRequest();
        create(first, tokenA, "a".repeat(254)).expectStatus().isBadRequest();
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

    @Test
    void emergencyAccessNamesTheOneWorkspaceEvenWhenTheSlugsMatch() throws Exception {
        var owner = RealAuthDatasource.ownerJdbc();
        var first = firstHost(owner);
        var admin = OrganizationProject.create(owner, first.id());
        owner.update("UPDATE account SET app_role='APP_ADMIN' WHERE id=?", admin.account());
        String host = "second.example.test";
        long id = Objects.requireNonNull(owner.queryForObject(
                "INSERT INTO organization(host,name) VALUES (?, 'Course') RETURNING id", Long.class, host));
        var second = new OrganizationContext(id, host, false);
        var customer = OrganizationProject.create(owner, id);
        var customerToken = signIn(second, customer.account());
        var ordinary = signIn(first, admin.account());
        var now = Instant.now();
        var token = first.bind()
                .call(() -> issuer.issue(admin.account(), TokenConstraints.browserSession(null, now, now, null), null)
                        .value());
        var route = "/workspaces/~" + customer.workspace();
        var access = "/admin/organizations/" + id + "/emergency-access/" + customer.workspace();
        get(first, token, route).expectStatus().isNotFound();
        http.post()
                .uri(access)
                .header(HttpHeaders.HOST, first.host())
                .headers(h -> h.setBearerAuth(ordinary))
                .bodyValue(Map.of("reason", "Repair"))
                .exchange()
                .expectStatus()
                .isForbidden();
        var grant = start(first, token, access);
        get(first, token, route)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.id")
                .isEqualTo(customer.workspace())
                .jsonPath("$.workspaceSlug")
                .isEqualTo("~" + customer.workspace());
        get(first, token, "/workspaces/project")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.id")
                .isEqualTo(admin.workspace());
        get(first, token, "/workspaces/~" + admin.workspace()).expectStatus().isNotFound();
        get(second, customerToken, route).expectStatus().isNotFound();
        // Only an account of the first organization gets emergency access. The erasure of its actions relies on this.
        long colleague = insertAccount(owner, id);
        for (var place : List.of(first, second))
            assertThat(http.post()
                            .uri(access)
                            .header(HttpHeaders.HOST, place.host())
                            .headers(h -> h.setBearerAuth(browserToken(second, colleague)))
                            .bodyValue(Map.of("reason", "Repair"))
                            .exchange()
                            .returnResult(Void.class)
                            .getStatus()
                            .is4xxClientError())
                    .isTrue();
        assertThat(owner.queryForList("SELECT instance_admin_id FROM emergency_access", Long.class))
                .containsExactly(admin.account());
        get(first, token, route + "/conversations").expectStatus().isNotFound();
        http.delete()
                .uri(access + "/" + grant)
                .header(HttpHeaders.HOST, first.host())
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk();
        get(first, token, route).expectStatus().isNotFound();
        owner.update("UPDATE account SET organization_admin=true WHERE id=?", customer.account());
        var history = "/admin/workspaces/" + customer.workspace() + "/emergency-access";
        get(second, signIn(second, customer.account()), history)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[0].actorName")
                .isEqualTo(Objects.requireNonNull(owner.queryForObject(
                        "SELECT display_name FROM account WHERE id=?", String.class, admin.account())));
        owner.update("UPDATE emergency_access SET instance_admin_id=NULL,reason=NULL WHERE id=?", grant);
        get(second, signIn(second, customer.account()), history)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[0].startedAt")
                .exists()
                .jsonPath("$[0].actorId")
                .doesNotExist()
                .jsonPath("$[0].actorName")
                .doesNotExist()
                .jsonPath("$[0].reason")
                .doesNotExist();
        long next = start(first, token, access);
        owner.update(
                "UPDATE emergency_access SET started_at=now()-interval '2 hours',expires_at=now()-interval '1 hour' WHERE id=?",
                next);
        get(first, token, route).expectStatus().isNotFound();
        assertThat(owner.queryForList(
                        "SELECT emergency_access_id FROM auth_event WHERE event_type='WORKSPACE_ELEVATION' AND organization_id=?",
                        Long.class,
                        id))
                .contains(grant);
    }

    /** The person was named for two organizations and is erased in one. The row stays, so the admin can name another. */
    @Test
    void shouldNameAnotherFirstAdministratorAfterTheErasureOfTheFirst() {
        var owner = RealAuthDatasource.ownerJdbc();
        var first = firstHost(owner);
        var admin = OrganizationProject.create(owner, first.id());
        owner.update("UPDATE account SET app_role='APP_ADMIN' WHERE id=?", admin.account());
        var token = browserToken(first, admin.account());
        var projects = new HashMap<Long, OrganizationProject>();
        for (var host : List.of("second.example.test", "third.example.test")) {
            long id = Objects.requireNonNull(owner.queryForObject(
                    "INSERT INTO organization(host,name) VALUES (?, 'Course') RETURNING id", Long.class, host));
            var project = OrganizationProject.create(owner, id);
            projects.put(id, project);
            var app = UUID.randomUUID();
            owner.update("""
                    INSERT INTO integration_app(id,organization_id,server_id,client_id,client_secret,scopes,version)
                    VALUES (?,?,?,'client','sealed','read:user',0)
                    """, app, id, project.server());
            owner.update("""
                    INSERT INTO login_provider(organization_id,server_id,app_id,registration_id,type,display_name,base_url,enabled,seeded_from_env)
                    VALUES (?,?,?,'github','GITHUB','GitHub','https://github.com',true,false)
                    """, id, project.server(), app);
            owner.update(
                    "INSERT INTO first_admin(organization_id,server_id,subject) VALUES (?,?,'321')",
                    id,
                    project.server());
        }
        long second = projects.keySet().stream().min(Long::compare).orElseThrow();
        long third = projects.keySet().stream().max(Long::compare).orElseThrow();
        long operator = insertAccount(owner, second);
        owner.update("UPDATE account SET organization_admin=true WHERE id=?", operator);
        long person = Objects.requireNonNull(projects.get(second)).account();

        new OrganizationContext(second, "second.example.test", false).bind().run(() -> {
            var request =
                    personData.preview(operator, person, List.of()).request().getId();
            personData.requestErasure(request, operator, true, false);
            personData.run(request);
            assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        });

        String subject = "SELECT subject FROM first_admin WHERE organization_id=?";
        assertThat(owner.queryForList(subject, String.class, second)).containsExactly((String) null);
        assertThat(owner.queryForList(subject, String.class, third)).containsExactly("321");
        var route = "/admin/organizations/" + second + "/first-admin";
        get(first, token, route).expectStatus().isOk();
        http.put()
                .uri(route)
                .header(HttpHeaders.HOST, first.host())
                .headers(h -> h.setBearerAuth(token))
                .bodyValue(Map.of("subject", "654"))
                .exchange()
                .expectStatus()
                .isNoContent();
        assertThat(owner.queryForList(subject, String.class, second)).containsExactly("654");
    }

    private static long insertAccount(JdbcTemplate owner, long organization) {
        return Objects.requireNonNull(owner.queryForObject(
                "INSERT INTO account(organization_id,display_name) VALUES (?, 'Lee') RETURNING id",
                Long.class,
                organization));
    }

    private String browserToken(OrganizationContext context, long account) {
        var now = Instant.now();
        return context.bind()
                .call(() -> issuer.issue(account, TokenConstraints.browserSession(null, now, now, null), null)
                        .value());
    }

    private WebTestClient.ResponseSpec get(OrganizationContext context, String token, String path) {
        return http.get()
                .uri(path)
                .header(HttpHeaders.HOST, context.host())
                .headers(h -> h.setBearerAuth(token))
                .exchange();
    }

    private long start(OrganizationContext first, String token, String path) {
        http.post()
                .uri(path)
                .header(HttpHeaders.HOST, first.host())
                .headers(h -> h.setBearerAuth(token))
                .bodyValue(Map.of("reason", "Repair"))
                .exchange()
                .expectStatus()
                .isOk();
        return Objects.requireNonNull(RealAuthDatasource.ownerJdbc()
                .queryForObject("SELECT id FROM emergency_access WHERE ended_at IS NULL", Long.class));
    }

    @Test
    void shouldRejectStaleChangesAndKeepTheFirstHostAvailable() throws Exception {
        var owner = RealAuthDatasource.ownerJdbc();
        var first = firstHost(owner);
        var admin = OrganizationProject.create(owner, first.id());
        owner.update("UPDATE account SET app_role='APP_ADMIN' WHERE id=?", admin.account());
        String token = signIn(first, admin.account());
        String host = "second.example.test";
        long target = Objects.requireNonNull(owner.queryForObject(
                "INSERT INTO organization(host,name) VALUES (?, 'Course') RETURNING id", Long.class, host));
        var other = new OrganizationContext(target, host, false);
        var member = OrganizationProject.create(owner, target);
        owner.update("UPDATE account SET organization_admin=true WHERE id=?", member.account());
        String customer = signIn(other, member.account());
        change(other, customer, target, 0, "SUSPEND").expectStatus().isForbidden();
        change(first, token, first.id(), 0, "SUSPEND").expectStatus().isEqualTo(409);
        change(first, token, target, 0, "REQUEST_ERASURE").expectStatus().isEqualTo(409);
        change(first, token, target, 0, "SUSPEND")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.state")
                .isEqualTo("SUSPENDED")
                .jsonPath("$.version")
                .isEqualTo(1);
        http.get()
                .uri("/workspaces/project")
                .header(HttpHeaders.HOST, host)
                .headers(h -> h.setBearerAuth(customer))
                .exchange()
                .expectStatus()
                .isNotFound();
        get(other, customer, "/user")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.organizationSuspended")
                .isEqualTo(true);
        get(other, customer, "/user/identities").expectStatus().isNotFound();
        get(other, customer, "/admin/users").expectStatus().isNotFound();
        get(other, customer, "/workspaces").expectStatus().isNotFound();
        get(other, customer, "/user/person-data-deliveries").expectStatus().isOk();
        change(first, token, target, 0, "RESUME").expectStatus().isEqualTo(409);
        change(first, token, target, 1, "REQUEST_ERASURE")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.eraseAfter")
                .isNotEmpty();
        change(first, token, target, 2, "CANCEL_ERASURE")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.state")
                .isEqualTo("SUSPENDED")
                .jsonPath("$.eraseAfter")
                .doesNotExist();
        change(first, token, target, 3, "RESUME")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.state")
                .isEqualTo("ACTIVE");
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM auth_event WHERE event_type='ORGANIZATION_CHANGED' AND acting_account_id=? AND organization_id=?",
                        Long.class,
                        admin.account(),
                        first.id()))
                .isEqualTo(4L);
    }

    @Test
    void shouldMoveOneOrganizationAndRemoveOnlyItsPasskeys() throws Exception {
        var owner = RealAuthDatasource.ownerJdbc();
        var first = firstHost(owner);
        var admin = OrganizationProject.create(owner, first.id());
        owner.update("UPDATE account SET app_role='APP_ADMIN' WHERE id=?", admin.account());
        String token = signIn(first, admin.account());
        long target = Objects.requireNonNull(owner.queryForObject(
                "INSERT INTO organization(host,name) VALUES ('second.example.test','Course') RETURNING id",
                Long.class));
        owner.update("INSERT INTO organization(host,name) VALUES ('third.example.test','Course')");
        var second = new OrganizationContext(target, "second.example.test", false);
        var member = OrganizationProject.create(owner, target);
        String session = signIn(second, member.account());
        for (long account : List.of(admin.account(), member.account())) {
            owner.update(
                    "INSERT INTO passkey_credential(id,record_json,account_id) VALUES (?,'{}',?)",
                    "key-" + account,
                    account);
            owner.update("INSERT INTO passkey_recovery_code(hash,account_id) VALUES (?,?)", "code-" + account, account);
        }

        owner.update("""
                INSERT INTO passkey_challenge(organization_id,id,expires_at,options_json,purpose,token_id)
                SELECT id,gen_random_uuid(),now()+interval '1 minute','{}','SIGN_IN',gen_random_uuid()
                FROM organization WHERE id IN (?,?)
                """, first.id(), target);

        move(second, session, target, "moved.example.test").expectStatus().isForbidden();
        move(first, token, first.id(), "moved.example.test").expectStatus().isEqualTo(409);
        move(first, token, target, "third.example.test").expectStatus().isEqualTo(409);
        move(first, token, target, "x." + first.host()).expectStatus().isEqualTo(409);
        move(first, token, target, "https://moved.example.test/").expectStatus().isBadRequest();
        move(first, token, target, null).expectStatus().isBadRequest();
        assertThat(owner.queryForObject("SELECT count(*) FROM passkey_credential", Long.class))
                .isEqualTo(2L);

        // The new host can be below the old one, because only this organization used it.
        move(first, token, target, "new.second.example.test")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.host")
                .isEqualTo("new.second.example.test");
        assertThat(owner.queryForList("SELECT account_id FROM passkey_credential", Long.class))
                .containsExactly(admin.account());
        assertThat(owner.queryForList("SELECT account_id FROM passkey_recovery_code", Long.class))
                .containsExactly(admin.account());
        assertThat(owner.queryForList("SELECT organization_id FROM passkey_challenge", Long.class))
                .containsExactly(first.id());
        var moved = new OrganizationContext(target, "new.second.example.test", false);
        get(second, session, "/user").expectStatus().isNotFound();
        get(moved, session, "/user").expectStatus().isUnauthorized();
        get(moved, signIn(moved, member.account()), "/user").expectStatus().isOk();
        get(first, token, "/user").expectStatus().isOk();
        assertThat(owner.queryForObject(
                        "SELECT details FROM auth_event WHERE event_type='ORGANIZATION_CHANGED'", String.class))
                .contains("CHANGE_HOST", "\"passkeysRemoved\":1");
    }

    private WebTestClient.ResponseSpec move(
            OrganizationContext context, String token, long id, @Nullable String newHost) {
        var body = new HashMap<String, Object>(Map.of("version", 0, "action", "CHANGE_HOST"));
        if (newHost != null) body.put("host", newHost);
        return http.put()
                .uri("/admin/organizations/{id}", id)
                .header(HttpHeaders.HOST, context.host())
                .headers(h -> h.setBearerAuth(token))
                .bodyValue(body)
                .exchange();
    }

    private WebTestClient.ResponseSpec change(
            OrganizationContext context, String token, long id, long version, String action) {
        return http.put()
                .uri("/admin/organizations/{id}", id)
                .header(HttpHeaders.HOST, context.host())
                .headers(h -> h.setBearerAuth(token))
                .bodyValue(Map.of("version", version, "action", action))
                .exchange();
    }

    @Test
    void shouldGrantAndRevokeOnlyTheOrganizationRoleAndEndTheOldSession() throws Exception {
        var owner = RealAuthDatasource.ownerJdbc();
        var first = firstHost(owner);
        var a = OrganizationProject.create(owner, first.id());
        owner.update("UPDATE account SET app_role='APP_ADMIN', organization_admin=true WHERE id=?", a.account());
        String token = signIn(first, a.account());
        long colleague = colleague(owner, first);
        role(first, token, colleague, true).expectStatus().isNoContent();
        role(first, token, colleague, true).expectStatus().isNoContent();
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM auth_event WHERE event_type='ORGANIZATION_ROLE_CHANGED'", Long.class))
                .isEqualTo(1L);
        AuditedRequestCheck.acceptUnchanged(AccountAdminController.class, "setOrganizationAdmin");
        String promoted = signIn(first, colleague);
        http.get()
                .uri("/admin/users")
                .header(HttpHeaders.HOST, first.host())
                .headers(h -> h.setBearerAuth(promoted))
                .exchange()
                .expectStatus()
                .isOk();
        role(first, promoted, a.account(), false).expectStatus().isForbidden();
        role(first, token, colleague, false).expectStatus().isNoContent();
        http.get()
                .uri("/admin/users")
                .header(HttpHeaders.HOST, first.host())
                .headers(h -> h.setBearerAuth(promoted))
                .exchange()
                .expectStatus()
                .isUnauthorized();
        assertThat(owner.queryForList(
                        "SELECT id FROM account WHERE organization_admin OR app_role='APP_ADMIN'", Long.class))
                .containsExactly(a.account());
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM auth_event WHERE event_type='ORGANIZATION_ROLE_CHANGED' AND result='SUCCESS'",
                        Long.class))
                .isEqualTo(2L);
    }

    @Test
    void oneAdminRemainsWhenBothAskToRemoveEachOtherAtTheSameTime() throws Exception {
        var owner = RealAuthDatasource.ownerJdbc();
        var first = firstHost(owner);
        long sam = OrganizationProject.create(owner, first.id()).account();
        long lee = colleague(owner, first);
        owner.update("UPDATE account SET app_role='APP_ADMIN', organization_admin=true WHERE id IN (?, ?)", sam, lee);
        var result = first.bind()
                .call(() -> transactions.meet(
                        Tx.stopping(() -> remove(sam, lee), "ORDER BY id FOR NO KEY UPDATE"),
                        Tx.running(() -> remove(lee, sam))));
        assertThat(result.secondWaited()).isTrue();
        assertThat(result.first()).isEqualTo(204);
        assertThat(result.second()).isEqualTo(409);
        assertThat(owner.queryForList("SELECT id FROM account WHERE organization_admin", Long.class))
                .containsExactly(sam);
    }

    private int remove(long actor, long target) {
        try {
            accounts.setOrganizationAdmin(target, false, actor);
            return HttpStatus.NO_CONTENT.value();
        } catch (ResponseStatusException e) {
            return e.getStatusCode().value();
        }
    }

    private static long colleague(JdbcTemplate owner, OrganizationContext first) {
        return Objects.requireNonNull(owner.queryForObject(
                "INSERT INTO account(organization_id,display_name) VALUES (?, 'Lee') RETURNING id",
                Long.class,
                first.id()));
    }

    private WebTestClient.ResponseSpec role(OrganizationContext context, String token, long id, boolean granted) {
        return http.patch()
                .uri("/admin/users/{id}/organization-admin", id)
                .header(HttpHeaders.HOST, context.host())
                .headers(h -> h.setBearerAuth(token))
                .bodyValue(Map.of("granted", granted))
                .exchange();
    }

    private static OrganizationContext firstHost(JdbcTemplate owner) {
        return Objects.requireNonNull(owner.queryForObject(
                "SELECT id,host FROM organization WHERE first_organization",
                (row, index) -> new OrganizationContext(
                        row.getLong("id"), Objects.requireNonNull(row.getString("host")), true)));
    }

    private WebTestClient.ResponseSpec create(OrganizationContext context, String token, String host) {
        return http.post()
                .uri("/admin/organizations")
                .header(HttpHeaders.HOST, context.host())
                .headers(h -> h.setBearerAuth(token))
                .bodyValue(Map.of(
                        "host",
                        host,
                        "name",
                        "Course",
                        "firstAdminSubject",
                        "123",
                        "signIn",
                        Map.of(
                                "registrationId",
                                "github",
                                "type",
                                "GITHUB",
                                "clientId",
                                "client",
                                "clientSecret",
                                "test")))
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

    private void verifyPasskey(OrganizationContext here, OrganizationContext other) throws Exception {
        var discovery = http.get()
                .uri("/identity-providers")
                .header(HttpHeaders.HOST, here.host())
                .exchange()
                .expectStatus()
                .isOk()
                .returnResult(Void.class);
        var csrf = Objects.requireNonNull(discovery.getResponseCookies().getFirst("__Host-XSRF-TOKEN"))
                .getValue();
        var result = http.post()
                .uri("/auth/passkey/options")
                .header(HttpHeaders.HOST, here.host())
                .cookie("__Host-XSRF-TOKEN", csrf)
                .header("X-XSRF-TOKEN", csrf)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(PasskeyService.PasskeyOptionsDTO.class)
                .returnResult();
        var body = Objects.requireNonNull(result.getResponseBody());
        assertThat(passkeys.readRequest(body.optionsJson()).getRpId()).isEqualTo(here.host());
        var browser = UUID.fromString(
                Objects.requireNonNull(result.getResponseCookies().getFirst("__Host-PASSKEY_SIGN_IN"))
                        .getValue());
        // Even a copy of the exact challenge ID and its browser cookie must not work on a sibling host.
        assertThatThrownBy(
                        () -> other.bind().run(() -> challenges.consume(body.challengeId(), null, browser, "SIGN_IN")))
                .isInstanceOf(PasskeyRequiredException.class);
        assertThat(here.bind().call(() -> challenges.consume(body.challengeId(), null, browser, "SIGN_IN")))
                .isEqualTo(body.optionsJson());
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
