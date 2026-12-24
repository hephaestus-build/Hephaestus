package de.tum.cit.aet.hephaestus.workspaces.project;

import static de.tum.cit.aet.hephaestus.workspaces.project.HostSessionClient.CHALLENGE;
import static de.tum.cit.aet.hephaestus.workspaces.project.HostSessionClient.PROBLEM;
import static de.tum.cit.aet.hephaestus.workspaces.project.HostSessionClient.VERIFIER;
import static de.tum.cit.aet.hephaestus.workspaces.project.HostSessionClient.problem;
import static de.tum.cit.aet.hephaestus.workspaces.project.HostSessionClient.stable;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;

import de.tum.cit.aet.hephaestus.accounts.auth.SessionRevocation;
import de.tum.cit.aet.hephaestus.accounts.auth.clientsession.Pkce;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.IssuedJwt;
import de.tum.cit.aet.hephaestus.accounts.auth.mcp.McpAuthorizationFlow;
import de.tum.cit.aet.hephaestus.accounts.auth.ratelimit.BucketResolver;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.HostPairingDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.HostPairingRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.HostSessionDTO;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Pairing an editor host (ADR 0175 rules 2, 3 and 8), case table rows D1 to D12 and D14, over real HTTP with real
 * sessions and the CSRF token, so the approval reads its own session again under the account lock. The rate limits are
 * {@link HostPairingRateLimitIntegrationTest}'s.
 */
class HostPairingIntegrationTest extends RealAuthIntegrationTest {

    @Autowired
    private WebTestClient http;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private SessionRevocation sessionRevocation;

    @Autowired
    private HostPairingService service;

    @Autowired
    private HostPairingSweeper sweeper;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private BucketResolver buckets;

    @Value("${hephaestus.auth.cookie-name:__Host-HEPHAESTUS_AT}")
    private String cookieName;

    private HostSessionClient host;
    /** The label of every request that this test sends, and so of every row that it may leave. */
    private String device;

    private String cookie;
    private long student;

    @BeforeEach
    void setUp() {
        host = new HostSessionClient(http, cookieName);
        device = Unique.name("Ada's Figma");
        cookie = host.signIn("pairing-student");
        student = McpAuthorizationFlow.accountId(cookie);
    }

    // D1
    @Test
    void shouldCreateAPendingRequestThatStoresOnlyTheHashOfItsCode() throws Exception {
        HostPairingDTO pairing = host.create(device);
        String sha256 = HexFormat.of()
                .formatHex(MessageDigest.getInstance("SHA-256")
                        .digest(pairing.userCode().getBytes(StandardCharsets.UTF_8)));

        assertThat(pairing.userCode()).matches("[BCDFGHJKLMNPQRSTVWXZ]{8}");
        assertThat(choices(pairing))
                .hasSize(3)
                .doesNotHaveDuplicates()
                .contains(pairing.userCode())
                .allMatch(code -> code.matches("[BCDFGHJKLMNPQRSTVWXZ]{8}"));
        var row = jdbc.queryForMap("SELECT * FROM host_pairing WHERE id = ?", pairing.pairingId());
        assertThat(row)
                .containsEntry("status", "PENDING")
                .containsEntry("client_kind", "FIGMA_PLUGIN")
                .containsEntry("device_label", device)
                .containsEntry("code_hash", sha256)
                .containsEntry("code_challenge", CHALLENGE)
                .containsEntry("approved_account_id", null)
                .doesNotContainKeys("workspace_id", "team_id", "host_kind");
        assertThat(jdbc.queryForObject(
                        "SELECT expires_at - created_at = interval '5 minutes' FROM host_pairing WHERE id = ?",
                        Boolean.class,
                        pairing.pairingId()))
                .isTrue();
    }

    // D2
    @Test
    void shouldRefuseAnInvalidRequestAndStoreNothing() {
        String longLabel = device + "x".repeat(65);
        for (var body : List.of(
                HostSessionClient.body("BROWSER_EXTENSION", device),
                HostSessionClient.body("MCP_CLIENT", device),
                HostSessionClient.body("VSCODE", device),
                HostSessionClient.body("FIGMA_PLUGIN", longLabel),
                HostSessionClient.body("FIGMA_PLUGIN", ""),
                HostSessionClient.body("FIGMA_PLUGIN", "    "),
                Map.of("clientKind", "FIGMA_PLUGIN", "codeChallenge", CHALLENGE, "codeChallengeMethod", "S256"),
                Map.of(
                        "clientKind",
                        "FIGMA_PLUGIN",
                        "deviceLabel",
                        device,
                        "codeChallenge",
                        CHALLENGE.substring(1),
                        "codeChallengeMethod",
                        "S256"),
                Map.of(
                        "clientKind",
                        "FIGMA_PLUGIN",
                        "deviceLabel",
                        device,
                        "codeChallenge",
                        CHALLENGE,
                        "codeChallengeMethod",
                        "plain"))) {
            var problem =
                    problem(http.post().uri("/host/pairings").bodyValue(body).exchange(), HttpStatus.BAD_REQUEST);
            assertThat(problem.getOrDefault("type", "about:blank"))
                    .as("%s", body)
                    .isEqualTo("about:blank");
        }

        assertThat(pairings()).isZero();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM host_pairing WHERE device_label = ? OR trim(device_label) = ''",
                        Long.class,
                        longLabel))
                .as("a request with a label that is too long or blank")
                .isZero();
    }

    @Test
    void shouldRefuseAPairingRequestThatCarriesTheSessionCookie() {
        var problem = problem(
                http.post()
                        .uri("/host/pairings")
                        .cookie(cookieName, cookie)
                        .bodyValue(HostSessionClient.body("FIGMA_PLUGIN", device))
                        .exchange(),
                HttpStatus.BAD_REQUEST);

        assertThat(problem)
                .containsEntry("type", ProblemType.SESSION_REFUSED.uri().toString());
        assertThat(pairings()).isZero();
    }

    // A10: a host that pairs again may still send its ended token; the two pairing routes never read it
    @Test
    void shouldIgnoreAnAuthorizationHeaderOnlyOnTheTwoPairingRoutes() {
        http.post()
                .uri("/host/pairings")
                .headers(h -> h.setBearerAuth("ended-token"))
                .bodyValue(HostSessionClient.body("FIGMA_PLUGIN", device))
                .exchange()
                .expectStatus()
                .isCreated();
        problem(
                http.post()
                        .uri("/host/pairings/{id}/session", UUID.randomUUID())
                        .headers(h -> h.setBearerAuth("ended-token"))
                        .bodyValue(Map.of("codeVerifier", VERIFIER))
                        .exchange(),
                HttpStatus.NOT_FOUND);

        String id = UUID.randomUUID().toString();
        for (var request : List.of(
                Map.entry(HttpMethod.GET, "/host/pairings"),
                Map.entry(HttpMethod.DELETE, "/host/pairings"),
                Map.entry(HttpMethod.POST, "/host/pairings/"),
                Map.entry(HttpMethod.POST, "/host/pairings/" + id),
                Map.entry(HttpMethod.GET, "/host/pairings/" + id + "/session"),
                Map.entry(HttpMethod.PUT, "/host/pairings/" + id + "/session"),
                Map.entry(HttpMethod.POST, "/host/pairings/" + id + "/session/"))) {
            var problem = problem(
                    http.method(request.getKey()).uri(request.getValue()).exchange(), HttpStatus.UNAUTHORIZED);
            assertThat(problem)
                    .as("%s", request)
                    .containsEntry("type", ProblemType.GRANT_INVALID.uri().toString());
        }
    }

    // D3: the page reads the kind, the label, the time and three codes; it names no team
    @Test
    void shouldReadAPendingRequestWithItsCodesAndNoTeams() {
        HostPairingDTO pairing = host.create(device);

        var found = page(cookie, pairing.pairingId());

        var stored =
                jdbc.queryForMap("SELECT created_at, expires_at FROM host_pairing WHERE id = ?", pairing.pairingId());
        assertThat(Instant.parse((String) found.get("createdAt")))
                .isEqualTo(((Timestamp) Objects.requireNonNull(stored.get("created_at"))).toInstant());
        assertThat(Instant.parse((String) found.get("expiresAt")))
                .isEqualTo(((Timestamp) Objects.requireNonNull(stored.get("expires_at"))).toInstant());
        assertThat(found.get("codeChoices")).isEqualTo(choices(pairing));
        assertThat(found)
                .containsEntry("pairingId", pairing.pairingId().toString())
                .containsEntry("clientKind", "FIGMA_PLUGIN")
                .containsEntry("deviceLabel", device)
                .doesNotContainKeys("teams", "hostKind");
    }

    // P2: one body for an unknown, an expired, an approved and a refused request
    @Test
    void shouldAnswerOneBodyForEveryRequestThatIsNotPending() {
        HostPairingDTO expired = host.create(device);
        jdbc.update("UPDATE host_pairing SET expires_at = now() WHERE id = ?", expired.pairingId());
        HostPairingDTO approved = host.create(device);
        host.approval(cookie, approved.pairingId(), approved.userCode())
                .expectStatus()
                .isNoContent();
        HostPairingDTO refused = host.create(device);
        refusal(cookie, refused.pairingId()).expectStatus().isNoContent();

        var unknown = problem(read(cookie, UUID.randomUUID()), HttpStatus.NOT_FOUND);

        assertThat(unknown)
                .containsEntry("type", ProblemType.PAIRING_UNAVAILABLE.uri().toString());
        for (HostPairingDTO ended : List.of(expired, approved, refused)) {
            assertThat(stable(problem(read(cookie, ended.pairingId()), HttpStatus.NOT_FOUND)))
                    .isEqualTo(stable(unknown));
        }
    }

    // P3, P4: the codes and their order stay the same across reads, and a read is no guess
    @Test
    void shouldShowTheSameCodesOnEveryReadAndSpendNoAttempt() {
        HostPairingDTO pairing = host.create(device);

        var first = page(cookie, pairing.pairingId());
        var second = page(cookie, pairing.pairingId());
        problem(read(cookie, UUID.randomUUID()), HttpStatus.NOT_FOUND);

        assertThat(second.get("codeChoices")).isEqualTo(first.get("codeChoices"));
        assertThat(attemptsTaken(student)).isZero();
    }

    // P6: the page needs the member's session; a host's own session token reaches nothing here
    @Test
    void shouldRefuseTheRequestPageWithoutASessionAndToAHostSession() {
        HostPairingDTO pairing = host.create(device);
        HostSessionDTO session = host.pair(cookie);

        http.get()
                .uri("/user/host-pairings/{id}", pairing.pairingId())
                .exchange()
                .expectStatus()
                .isUnauthorized();
        http.get()
                .uri("/user/host-pairings/{id}", pairing.pairingId())
                .headers(h -> h.setBearerAuth(session.accessToken()))
                .exchange()
                .expectStatus()
                .isUnauthorized();
        http.post()
                .uri("/user/host-pairings/{id}/approval", pairing.pairingId())
                .headers(h -> h.setBearerAuth(session.accessToken()))
                .bodyValue(Map.of("userCode", pairing.userCode()))
                .exchange()
                .expectStatus()
                .isUnauthorized();
        assertThat(status(pairing)).isEqualTo("PENDING");
    }

    // P7: the page supplies the code for approval
    @Test
    void shouldApproveTheRequestWithTheCodeFromThePage() {
        HostPairingDTO pairing = host.create(device);
        var page = Objects.requireNonNull(read(cookie, pairing.pairingId())
                .expectStatus()
                .isOk()
                .expectBody(HostPairingRequestDTO.class)
                .returnResult()
                .getResponseBody());
        String code = page.codeChoices().stream()
                .filter(pairing.userCode()::equals)
                .findFirst()
                .orElseThrow();

        host.approval(cookie, pairing.pairingId(), code)
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(jdbc.queryForMap("SELECT * FROM host_pairing WHERE id = ?", pairing.pairingId()))
                .containsEntry("status", "APPROVED")
                .containsEntry("approved_account_id", student);
        assertThat(attemptsTaken(student)).isZero();
    }

    // D4: the approval names the account only; it picks no team and no workspace
    @Test
    void shouldApproveAPendingRequestForTheAccountAndKeepTheRequestsEnd() {
        HostPairingDTO pairing = host.create(device);
        var created = jdbc.queryForMap("SELECT * FROM host_pairing WHERE id = ?", pairing.pairingId());

        host.approval(cookie, pairing.pairingId(), pairing.userCode())
                .expectStatus()
                .isNoContent();

        assertThat(jdbc.queryForMap("SELECT * FROM host_pairing WHERE id = ?", pairing.pairingId()))
                .containsEntry("status", "APPROVED")
                .containsEntry("approved_account_id", student)
                .containsEntry("expires_at", created.get("expires_at"))
                .doesNotContainKeys("workspace_id", "team_id");
    }

    // C5: five wrong picks, each on its own request, then the right pick waits too
    @Test
    void shouldRefuseEveryPickOnceTheAccountPickedFiveWrongCodes() {
        for (int i = 0; i < 5; i++) {
            HostPairingDTO pairing = host.create(device);
            problem(host.approval(cookie, pairing.pairingId(), wrongCode(pairing)), HttpStatus.NOT_FOUND);
        }
        HostPairingDTO pairing = host.create(device);

        var limited = host.approval(cookie, pairing.pairingId(), pairing.userCode())
                .expectStatus()
                .isEqualTo(HttpStatus.TOO_MANY_REQUESTS)
                .expectHeader()
                .value(
                        HttpHeaders.RETRY_AFTER,
                        seconds -> assertThat(Long.parseLong(seconds))
                                .isBetween(1L, Duration.ofMinutes(15).toSeconds() + 1));

        assertThat(problem(limited, HttpStatus.TOO_MANY_REQUESTS))
                .containsEntry("type", ProblemType.ATTEMPT_LIMIT.uri().toString());
        assertThat(status(pairing)).isEqualTo("PENDING");
    }

    // C5: wrong picks sent at once each take an attempt before the code is read, so at most five are read
    @Test
    void shouldReadAtMostFiveOfManyWrongPicksSentAtOnce() {
        int sent = 12;
        var pending =
                IntStream.range(0, sent).mapToObj(i -> host.create(device)).toList();
        var before = pending.stream().map(this::pairingRow).toList();
        var start = new CountDownLatch(1);
        var picks = pending.stream()
                .map(pairing -> approval(cookie, pairing.pairingId(), wrongCode(pairing), start))
                .toList();

        List<Integer> statuses = parallel(picks, start);

        assertThat(statuses).containsOnly(404, 429);
        assertThat(statuses.stream().filter(status -> status == 404).count()).isEqualTo(5);
        assertThat(attemptsTaken(student)).isEqualTo(5);
        assertThat(pairings()).isEqualTo(sent - 5);
        for (int i = 0; i < sent; i++) {
            if (statuses.get(i) == 429) {
                assertThat(pairingRow(pending.get(i)))
                        .containsEntry("status", "PENDING")
                        .isEqualTo(before.get(i));
            }
        }
    }

    // CSRF: the refusal needs no code, so it must not pass without the CSRF token
    @Test
    void shouldRefuseARefusalWithoutTheCsrfToken() {
        HostPairingDTO pairing = host.create(device);

        http.post()
                .uri("/user/host-pairings/{id}/refusal", pairing.pairingId())
                .cookie(cookieName, cookie)
                .exchange()
                .expectStatus()
                .isForbidden();
        assertThat(status(pairing)).isEqualTo("PENDING");
    }

    // D5: a wrong pick ends the request and spends the attempt, so a second pick finds nothing
    @Test
    void shouldEndTheRequestOnAWrongPick() {
        HostPairingDTO pairing = host.create(device);

        assertThat(problem(host.approval(cookie, pairing.pairingId(), wrongCode(pairing)), HttpStatus.NOT_FOUND))
                .containsEntry("type", ProblemType.PAIRING_UNAVAILABLE.uri().toString());

        assertThat(pairings()).isZero();
        problem(host.approval(cookie, pairing.pairingId(), pairing.userCode()), HttpStatus.NOT_FOUND);
        assertThat(attemptsTaken(student)).isEqualTo(2);
    }

    // D6: another tab signed in as another account after the page rendered
    @Test
    void shouldAnswerAccountChangedAndChangeNothingWhenAnotherAccountApproves() {
        String classmate = host.signIn("pairing-classmate");
        HostPairingDTO pairing = host.create(device);
        long shown = McpAuthorizationFlow.accountId(cookie);
        long attemptsBefore = attemptsTaken(McpAuthorizationFlow.accountId(classmate));

        // The page rendered for the first account. The cookie is now the classmate's.
        for (String code : List.of(pairing.userCode(), wrongCode(pairing))) {
            assertThat(problem(host.approval(classmate, pairing.pairingId(), code, shown), HttpStatus.CONFLICT))
                    .containsEntry("type", ProblemType.ACCOUNT_CHANGED.uri().toString());
        }

        assertThat(status(pairing)).isEqualTo("PENDING");
        assertThat(attemptsTaken(McpAuthorizationFlow.accountId(classmate))).isEqualTo(attemptsBefore);
        assertThat(attemptsTaken(shown)).isZero();
        host.approval(cookie, pairing.pairingId(), pairing.userCode())
                .expectStatus()
                .isNoContent();
    }

    // D6: the same check guards a refusal, which deletes the request
    @Test
    void shouldAnswerAccountChangedAndKeepTheRequestWhenAnotherAccountRefuses() {
        String classmate = host.signIn("pairing-classmate");
        HostPairingDTO pairing = host.create(device);

        assertThat(problem(
                        host.refusal(classmate, pairing.pairingId(), McpAuthorizationFlow.accountId(cookie)),
                        HttpStatus.CONFLICT))
                .containsEntry("type", ProblemType.ACCOUNT_CHANGED.uri().toString());

        assertThat(status(pairing)).isEqualTo("PENDING");
        assertThat(pairings()).isEqualTo(1);
        assertThat(attemptsTaken(McpAuthorizationFlow.accountId(classmate))).isZero();
    }

    // D5: approved by another member, then refused to the caller and to that member again
    @Test
    void shouldRefuseARequestThatIsAlreadyApproved() {
        String classmate = host.signIn("pairing-classmate");
        HostPairingDTO pairing = host.create(device);
        host.approval(classmate, pairing.pairingId(), pairing.userCode())
                .expectStatus()
                .isNoContent();

        problem(host.approval(cookie, pairing.pairingId(), pairing.userCode()), HttpStatus.NOT_FOUND);
        problem(host.approval(classmate, pairing.pairingId(), pairing.userCode()), HttpStatus.NOT_FOUND);

        assertThat(jdbc.queryForObject(
                        "SELECT approved_account_id FROM host_pairing WHERE id = ?", Long.class, pairing.pairingId()))
                .isEqualTo(McpAuthorizationFlow.accountId(classmate));
        // Another account's try counts as a wrong code; the approver's own repeat is no guess and costs nothing.
        assertThat(attemptsTaken(student)).isEqualTo(1);
        assertThat(attemptsTaken(McpAuthorizationFlow.accountId(classmate))).isZero();
    }

    @Test
    void shouldRefuseAnExpiredRequest() {
        HostPairingDTO pairing = host.create(device);
        jdbc.update("UPDATE host_pairing SET expires_at = now() WHERE id = ?", pairing.pairingId());

        problem(host.approval(cookie, pairing.pairingId(), pairing.userCode()), HttpStatus.NOT_FOUND);

        assertThat(status(pairing)).isEqualTo("PENDING");
    }

    // D5: an account that is not active holds no session, so only the service can show this answer
    @Test
    void shouldRefuseAnApprovalByAnAccountThatIsNotActive() {
        HostPairingDTO pairing = host.create(device);
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", student);

        assertThatThrownBy(() -> service.approve(pairing.pairingId(), pairing.userCode(), student, UUID.randomUUID()))
                .isInstanceOfSatisfying(HostPairingRefusedException.class, refused -> {
                    assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
                    assertThat(refused.getBody().getType()).isEqualTo(ProblemType.ACCOUNT_NOT_ACTIVE.uri());
                });
        assertThat(status(pairing)).isEqualTo("PENDING");
    }

    @Test
    void shouldApproveARequestOnceWhenTwoMembersApproveAtOnce() {
        String classmate = host.signIn("pairing-classmate");
        HostPairingDTO pairing = host.create(device);
        var start = new CountDownLatch(1);

        List<Integer> statuses = parallel(
                List.of(
                        approval(cookie, pairing.pairingId(), pairing.userCode(), start),
                        approval(classmate, pairing.pairingId(), pairing.userCode(), start)),
                start);

        assertThat(statuses).containsExactlyInAnyOrder(204, 404);
        assertThat(status(pairing)).isEqualTo("APPROVED");
    }

    // A sign-out in progress holds the account, so the approval does not wait for it, writes nothing and asks to try
    // again. A busy account's wrong pick neither ends the request nor counts.
    @Test
    void shouldWriteNoApprovalWhileTheAccountSignsOut() throws Exception {
        HostPairingDTO pairing = host.create(device);

        int answer = whileChanging(
                this::signOutEverywhere,
                approval(cookie, pairing.pairingId(), wrongCode(pairing), new CountDownLatch(0)),
                false);

        assertThat(answer).isEqualTo(409);
        assertThat(status(pairing)).isEqualTo("PENDING");
        assertThat(attemptsTaken(student)).isZero();
    }

    // The approval passed the session check before the sign-out committed; under the account lock it reads its
    // session again and writes nothing.
    @Test
    void shouldWriteNoApprovalFromASessionThatEndedAfterItWasChecked() {
        HostPairingDTO pairing = host.create(device);
        UUID jti = sessionTokenId();
        String wrong = wrongCode(pairing);
        signOutEverywhere();

        assertThatThrownBy(() -> service.approve(pairing.pairingId(), wrong, student, jti))
                .isInstanceOfSatisfying(
                        HostPairingRefusedException.class,
                        refused -> assertThat(refused.getBody().getType())
                                .isEqualTo(ProblemType.PAIRING_UNAVAILABLE.uri()));
        assertThat(status(pairing)).isEqualTo("PENDING");
        assertThat(attemptsTaken(student)).isZero();
    }

    // D6: the right verifier after approval opens one session of the approver and deletes the request
    @Test
    void shouldRedeemAnApprovedRequestForOneSessionOfTheApprover() {
        HostPairingDTO pairing = host.create(device);
        host.approval(cookie, pairing.pairingId(), pairing.userCode())
                .expectStatus()
                .isNoContent();

        HostSessionDTO session = Objects.requireNonNull(host.redeem(pairing.pairingId(), VERIFIER)
                .expectStatus()
                .isOk()
                .expectHeader()
                .cacheControl(CacheControl.noStore())
                .expectBody(HostSessionDTO.class)
                .returnResult()
                .getResponseBody());

        assertThat(pairings()).isZero();
        var row = jdbc.queryForMap("SELECT * FROM client_session WHERE account_id = ?", student);
        assertThat(row)
                .containsEntry("client_kind", "FIGMA_PLUGIN")
                .containsEntry("device_label", device)
                .containsEntry("revoked_at", null);
        assertThat(jdbc.queryForObject(
                        "SELECT session_expires_at - auth_time = interval '30 days' FROM client_session"
                                + " WHERE account_id = ?",
                        Boolean.class,
                        student))
                .isTrue();
        assertThat(Duration.between(Instant.now(), session.sessionExpiresAt()))
                .isBetween(
                        Duration.ofDays(30).minusMinutes(1), Duration.ofDays(30).plusMinutes(1));
        host.get(session.accessToken(), "/host/teams").expectStatus().isOk().expectBody(Void.class);
    }

    // D7: pending, with the right verifier: an accepted answer that says so, and the row is unchanged
    @Test
    void shouldAnswerAcceptedWhenTheRequestIsStillPending() {
        HostPairingDTO pairing = host.create(device);
        var before = pairingRow(pairing);

        host.redeem(pairing.pairingId(), VERIFIER)
                .expectStatus()
                .isAccepted()
                .expectHeader()
                .cacheControl(CacheControl.noStore())
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo("PENDING")
                .jsonPath("$.accessToken")
                .doesNotExist();
        assertThat(pairingRow(pairing)).isEqualTo(before);
        assertThat(sessions()).isZero();
    }

    // D8: a wrong or missing verifier, an unknown, an expired and a second redemption give one 404; a wrong verifier
    // ends an approved request
    @Test
    void shouldAnswerOneNotFoundForEveryRedemptionThatCannotSucceed() {
        HostPairingDTO pending = host.create(device);
        HostPairingDTO wrong = approved();
        HostPairingDTO missing = approved();
        HostPairingDTO expired = approved();
        jdbc.update("UPDATE host_pairing SET expires_at = now() WHERE id = ?", expired.pairingId());
        HostPairingDTO twice = approved();
        host.redeem(twice.pairingId(), VERIFIER).expectStatus().isOk().expectBody(Void.class);

        var unknown = problem(host.redeem(UUID.randomUUID(), VERIFIER), HttpStatus.NOT_FOUND);
        var answers = List.of(
                problem(host.redeem(pending.pairingId(), Pkce.newSecret()), HttpStatus.NOT_FOUND),
                problem(host.redeem(wrong.pairingId(), Pkce.newSecret()), HttpStatus.NOT_FOUND),
                problem(
                        http.post()
                                .uri("/host/pairings/{id}/session", missing.pairingId())
                                .contentType(MediaType.APPLICATION_JSON)
                                .bodyValue(Map.of())
                                .exchange(),
                        HttpStatus.NOT_FOUND),
                problem(host.redeem(expired.pairingId(), VERIFIER), HttpStatus.NOT_FOUND),
                problem(host.redeem(twice.pairingId(), VERIFIER), HttpStatus.NOT_FOUND));

        assertThat(unknown)
                .containsEntry("type", ProblemType.PAIRING_UNAVAILABLE.uri().toString());
        assertThat(answers).allSatisfy(answer -> assertThat(stable(answer)).isEqualTo(stable(unknown)));
        // A guessed verifier does not end a request that is still pending; on an approved one it does.
        assertThat(status(pending)).isEqualTo("PENDING");
        assertThat(exists(wrong)).isFalse();
        assertThat(exists(missing)).isFalse();
        assertThat(sessions()).isOne();
    }

    // D9: two redemptions at once open exactly one session
    @Test
    void shouldOpenOneSessionWhenTwoRedemptionsArriveAtOnce() {
        HostPairingDTO pairing = approved();
        var start = new CountDownLatch(1);
        Callable<Integer> redemption = () -> {
            await(start);
            return host.redeem(pairing.pairingId(), VERIFIER)
                    .returnResult(Void.class)
                    .getStatus()
                    .value();
        };

        List<Integer> statuses = parallel(List.of(redemption, redemption), start);

        assertThat(statuses).containsExactlyInAnyOrder(200, 404);
        assertThat(sessions()).isOne();
    }

    // D10: the approver signed out everywhere, or was blocked, after approving: the request cannot be redeemed
    @Test
    void shouldRedeemNothingAfterTheApproverSignedOutEverywhere() {
        HostPairingDTO pairing = approved();

        signOutEverywhere();

        assertThat(exists(pairing)).isFalse();
        problem(host.redeem(pairing.pairingId(), VERIFIER), HttpStatus.NOT_FOUND);
        assertThat(sessions()).isZero();
    }

    @Test
    void shouldRedeemNothingAndDeleteTheRequestWhenTheApproverWasBlocked() {
        HostPairingDTO pairing = approved();
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", student);

        problem(host.redeem(pairing.pairingId(), VERIFIER), HttpStatus.NOT_FOUND);

        assertThat(exists(pairing)).isFalse();
        assertThat(sessions()).isZero();
    }

    // D10: the session covers every team of the person, so an approver without a team redeems too
    @Test
    void shouldRedeemForAnApproverWhoIsInNoTeam() {
        HostPairingDTO pairing = approved();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM project_team_member WHERE account_id = ?", Long.class, student))
                .isZero();

        host.redeem(pairing.pairingId(), VERIFIER).expectStatus().isOk().expectBody(Void.class);

        assertThat(sessions()).isOne();
    }

    // D12: a sign-out in progress holds the account, so the redemption does not wait, opens nothing and asks to retry
    @Test
    void shouldOpenNoSessionWhileTheAccountSignsOut() throws Exception {
        HostPairingDTO pairing = approved();

        int answer = whileChanging(
                this::signOutEverywhere,
                () -> host.redeem(pairing.pairingId(), VERIFIER)
                        .returnResult(Void.class)
                        .getStatus()
                        .value(),
                false);

        assertThat(answer).isEqualTo(409);
        assertThat(sessions()).isZero();
    }

    // D14: the sweep deletes the requests past their end and keeps the others
    @Test
    void shouldSweepOnlyExpiredRequests() {
        HostPairingDTO expired = host.create(device);
        HostPairingDTO live = host.create(device);
        HostPairingDTO expiredApproved = approved();
        jdbc.update(
                "UPDATE host_pairing SET expires_at = now() - interval '1 minute' WHERE id IN (?, ?)",
                expired.pairingId(),
                expiredApproved.pairingId());

        sweeper.sweepNow();

        assertThat(exists(expired)).isFalse();
        assertThat(exists(expiredApproved)).isFalse();
        assertThat(exists(live)).isTrue();
    }

    @Test
    void shouldDeleteARefusedRequest() {
        HostPairingDTO pairing = host.create(device);

        refusal(cookie, pairing.pairingId()).expectStatus().isNoContent();

        assertThat(pairings()).isZero();
        assertThat(attemptsTaken(student)).isZero();
    }

    @Test
    void shouldRefuseARequestWithAnAccountBearerToken() {
        HostPairingDTO pairing = host.create(device);
        String bearer = host.signIn("pairing-outsider");

        http.post()
                .uri("/user/host-pairings/{id}/refusal", pairing.pairingId())
                .headers(headers -> headers.setBearerAuth(bearer))
                .bodyValue(Map.of("expectedAccountId", McpAuthorizationFlow.accountId(bearer)))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(pairings()).isZero();
        assertThat(attemptsTaken(McpAuthorizationFlow.accountId(bearer))).isZero();
    }

    @Test
    void shouldKeepTheRequestWhileTheAccountSignsOut() throws Exception {
        HostPairingDTO pairing = host.create(device);
        var before = pairingRow(pairing);

        var refused = whileChanging(
                this::signOutEverywhere,
                () -> problem(refusal(cookie, pairing.pairingId()), HttpStatus.CONFLICT),
                false);

        assertThat(refused)
                .containsEntry("type", ProblemType.CONCURRENT_MODIFICATION.uri().toString());
        assertThat(pairingRow(pairing)).isEqualTo(before);
        assertThat(attemptsTaken(student)).isZero();
    }

    // The session passed HTTP authentication before the sign-out.
    @Test
    void shouldKeepTheRequestWhenItsRefusalComesFromAnEndedSession() {
        HostPairingDTO pairing = host.create(device);
        var before = pairingRow(pairing);
        UUID jti = sessionTokenId();
        signOutEverywhere();

        assertThatThrownBy(() -> service.refuse(pairing.pairingId(), student, jti))
                .isInstanceOfSatisfying(HostPairingRefusedException.class, refused -> {
                    assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
                    assertThat(refused.getBody().getType()).isEqualTo(ProblemType.PAIRING_UNAVAILABLE.uri());
                });
        assertThat(pairingRow(pairing)).isEqualTo(before);
        assertThat(attemptsTaken(student)).isZero();
    }

    @Test
    void shouldKeepTheRequestWhenItsRefusalComesFromAnInactiveAccount() {
        HostPairingDTO pairing = host.create(device);
        var before = pairingRow(pairing);
        UUID jti = sessionTokenId();
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", student);

        assertThatThrownBy(() -> service.refuse(pairing.pairingId(), student, jti))
                .isInstanceOfSatisfying(HostPairingRefusedException.class, refused -> {
                    assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
                    assertThat(refused.getBody().getType()).isEqualTo(ProblemType.ACCOUNT_NOT_ACTIVE.uri());
                });
        assertThat(pairingRow(pairing)).isEqualTo(before);
        assertThat(attemptsTaken(student)).isZero();
    }

    // The refusal needs no code; an unknown, an approved, an expired or a refused request gives one 404 and costs no
    // attempt.
    @Test
    void shouldRefuseToRefuseAnythingButAPendingRequest() {
        HostPairingDTO approved = approved();
        HostPairingDTO expired = host.create(device);
        jdbc.update("UPDATE host_pairing SET expires_at = now() WHERE id = ?", expired.pairingId());
        HostPairingDTO refused = host.create(device);
        refusal(cookie, refused.pairingId()).expectStatus().isNoContent();

        for (UUID id : List.of(UUID.randomUUID(), approved.pairingId(), expired.pairingId(), refused.pairingId())) {
            assertThat(problem(refusal(cookie, id), HttpStatus.NOT_FOUND))
                    .containsEntry("type", ProblemType.PAIRING_UNAVAILABLE.uri().toString());
        }
        assertThat(pairings()).isEqualTo(2);
        assertThat(attemptsTaken(student)).isZero();
    }

    /**
     * Makes the change in a transaction and holds it open while the request runs. A request that {@code waits} must be
     * reported blocked by that transaction before it commits; one that does not must answer while it is still open.
     */
    private <T> T whileChanging(Runnable change, Callable<T> request, boolean waits) throws Exception {
        var changed = new CountDownLatch(1);
        var commit = new CountDownLatch(1);
        var holder = new AtomicInteger();
        var executor = Executors.newFixedThreadPool(2);
        try {
            Future<?> held = executor.submit(() -> transactions.executeWithoutResult(status -> {
                holder.set(Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class)));
                change.run();
                changed.countDown();
                await(commit);
            }));
            await(changed);
            Future<T> answer = executor.submit(request);
            if (!waits) {
                T result = answer.get(30, TimeUnit.SECONDS);
                commit.countDown();
                held.get(30, TimeUnit.SECONDS);
                return result;
            }
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (Objects.requireNonNull(jdbc.queryForObject(
                            "SELECT count(*) FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid))",
                            Long.class,
                            holder.get()))
                    == 0) {
                if (answer.isDone() || System.nanoTime() > deadline) fail("the request never waited for the change");
                Thread.sleep(20); // NOPMD - poll interval of a bounded wait for PostgreSQL to report the lock wait
            }
            commit.countDown();
            held.get(30, TimeUnit.SECONDS);
            return answer.get(30, TimeUnit.SECONDS);
        } finally {
            commit.countDown();
            executor.shutdownNow();
        }
    }

    /** A request that the caller approved with the right code. */
    private HostPairingDTO approved() {
        HostPairingDTO pairing = host.create(device);
        host.approval(cookie, pairing.pairingId(), pairing.userCode())
                .expectStatus()
                .isNoContent();
        return pairing;
    }

    /** Runs the requests on their own threads, opens {@code start}, and answers their statuses in order. */
    private static List<Integer> parallel(List<Callable<Integer>> requests, CountDownLatch start) {
        var executor = Executors.newFixedThreadPool(requests.size());
        try {
            var answers = requests.stream().map(executor::submit).toList();
            start.countDown();
            return answers.stream().map(HostPairingIntegrationTest::get).toList();
        } finally {
            executor.shutdownNow();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) throw new IllegalStateException("latch timed out");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static Integer get(Future<Integer> answer) {
        try {
            return answer.get(30, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** The approval page's read of the request. A GET needs no CSRF token. */
    private WebTestClient.ResponseSpec read(String session, UUID pairing) {
        return http.get()
                .uri("/user/host-pairings/{id}", pairing)
                .header(HttpHeaders.COOKIE, cookieName + "=" + session)
                .exchange();
    }

    private Map<String, Object> page(String session, UUID pairing) {
        return Objects.requireNonNull(read(session, pairing)
                .expectStatus()
                .isOk()
                .expectBody(PROBLEM)
                .returnResult()
                .getResponseBody());
    }

    /** The three codes as stored, in display order. */
    private List<String> choices(HostPairingDTO pairing) {
        return List.of(Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT code_choices FROM host_pairing WHERE id = ?", String.class, pairing.pairingId()))
                .split(","));
    }

    /** One of the two codes that the page shows beside the host's own. */
    private String wrongCode(HostPairingDTO pairing) {
        return choices(pairing).stream()
                .filter(code -> !code.equals(pairing.userCode()))
                .findFirst()
                .orElseThrow();
    }

    /** An approval to send later on another thread, after {@code start} opens. */
    private Callable<Integer> approval(String session, UUID pairing, String code, CountDownLatch start) {
        var request = host.member(session, "/user/host-pairings/" + pairing + "/approval")
                .bodyValue(Map.of("userCode", code, "expectedAccountId", McpAuthorizationFlow.accountId(session)));
        return () -> {
            await(start);
            return request.exchange().returnResult(Void.class).getStatus().value();
        };
    }

    private WebTestClient.ResponseSpec refusal(String session, UUID pairing) {
        return host.refusal(session, pairing);
    }

    private void signOutEverywhere() {
        sessionRevocation.revokeAccount(student, IssuedJwt.RevokedReason.SIGN_OUT_EVERYWHERE, null, null);
    }

    private UUID sessionTokenId() {
        return UUID.fromString(McpAuthorizationFlow.payload(cookie).path("jti").asString());
    }

    private Map<String, @Nullable Object> pairingRow(HostPairingDTO pairing) {
        return jdbc.queryForMap("SELECT * FROM host_pairing WHERE id = ?", pairing.pairingId());
    }

    private String status(HostPairingDTO pairing) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT status FROM host_pairing WHERE id = ?", String.class, pairing.pairingId()));
    }

    private boolean exists(HostPairingDTO pairing) {
        return Objects.requireNonNull(jdbc.queryForObject(
                        "SELECT count(*) FROM host_pairing WHERE id = ?", Long.class, pairing.pairingId()))
                == 1;
    }

    private long pairings() {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT count(*) FROM host_pairing WHERE device_label = ?", Long.class, device));
    }

    private long sessions() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM client_session WHERE client_kind = 'FIGMA_PLUGIN' AND device_label = ?",
                Long.class,
                device));
    }

    /** Wrong codes counted for the account: what its attempt bucket no longer holds. */
    private long attemptsTaken(long account) {
        return HostPairingService.ATTEMPTS.capacity()
                - buckets.resolve(
                                HostPairingService.attemptKey(account),
                                HostPairingService.ATTEMPTS.bucketConfiguration())
                        .getAvailableTokens();
    }
}
