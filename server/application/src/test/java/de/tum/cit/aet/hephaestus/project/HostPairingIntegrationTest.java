package de.tum.cit.aet.hephaestus.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;

import de.tum.cit.aet.hephaestus.core.auth.SessionRevocation;
import de.tum.cit.aet.hephaestus.core.auth.jwt.IssuedJwt;
import de.tum.cit.aet.hephaestus.core.auth.mcp.McpAuthorizationFlow;
import de.tum.cit.aet.hephaestus.core.auth.ratelimit.BucketResolver;
import de.tum.cit.aet.hephaestus.core.exception.ProblemType;
import de.tum.cit.aet.hephaestus.project.dto.HostPairingDTO;
import de.tum.cit.aet.hephaestus.project.dto.HostPairingRequestDTO;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspace.MembershipService;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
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
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Pairing an editor host (ADR 0175 rules 2, 3 and 8), H1c case table rows A24, B1, B2, B4, P, D and E, over real HTTP
 * with real sessions and the CSRF token, so the approval reads its own session again under the account lock. B3 and
 * P5 are {@link HostPairingRateLimitIntegrationTest}'s.
 */
@TestPropertySource(properties = "hephaestus.auth.dev-login-enabled=true")
class HostPairingIntegrationTest extends RealAuthIntegrationTest {

    private static final String CHALLENGE = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM";
    private static final ParameterizedTypeReference<Map<String, Object>> PROBLEM =
            new ParameterizedTypeReference<>() {};

    @Autowired
    private WebTestClient http;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private SessionRevocation sessionRevocation;

    @Autowired
    private HostPairingService service;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private TeamProjectService teamProjects;

    @Autowired
    private BucketResolver buckets;

    @Value("${hephaestus.auth.cookie-name:__Host-HEPHAESTUS_AT}")
    private String cookieName;

    private Workspace course;
    private String cookie;
    private long student;
    private UUID team;

    @BeforeEach
    void setUp() {
        cookie = signIn("pairing-student");
        student = McpAuthorizationFlow.accountId(cookie);
        course = workspace();
        team = team(course, "Cup return", student);
    }

    // B1
    @Test
    void shouldCreateAPendingRequestThatStoresOnlyTheHashOfItsCode() throws Exception {
        HostPairingDTO pairing = create();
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
                .containsEntry("host_kind", "FIGJAM")
                .containsEntry("code_hash", sha256)
                .containsEntry("code_challenge", CHALLENGE)
                .containsEntry("approved_account_id", null)
                .containsEntry("workspace_id", null)
                .containsEntry("team_id", null);
        assertThat(jdbc.queryForObject(
                        "SELECT expires_at - created_at = interval '5 minutes' FROM host_pairing WHERE id = ?",
                        Boolean.class,
                        pairing.pairingId()))
                .isTrue();
    }

    // B2
    @Test
    void shouldRefuseAnInvalidRequestAndStoreNothing() {
        for (var body : List.of(
                Map.of("hostKind", "FIGJAM", "codeChallenge", CHALLENGE.substring(1), "codeChallengeMethod", "S256"),
                Map.of("hostKind", "FIGJAM", "codeChallenge", CHALLENGE, "codeChallengeMethod", "plain"),
                Map.of("hostKind", "VSCODE", "codeChallenge", CHALLENGE, "codeChallengeMethod", "S256"))) {
            var problem = problem(http.post().uri("/host/pairings").bodyValue(body), HttpStatus.BAD_REQUEST);
            assertThat(problem.getOrDefault("type", "about:blank"))
                    .as("%s", body)
                    .isEqualTo("about:blank");
        }

        assertThat(pairings()).isZero();
    }

    // B4, A9
    @Test
    void shouldRefuseAPairingRequestThatCarriesTheSessionCookie() {
        var problem = problem(
                http.post().uri("/host/pairings").cookie(cookieName, cookie).bodyValue(body()), HttpStatus.BAD_REQUEST);

        assertThat(problem)
                .containsEntry("type", ProblemType.SESSION_REFUSED.uri().toString());
        assertThat(pairings()).isZero();
    }

    // A24: a host that pairs again may still send its ended grant; the two pairing routes never read it
    @Test
    void shouldIgnoreAnAuthorizationHeaderOnlyOnTheTwoPairingRoutes() {
        http.post()
                .uri("/host/pairings")
                .headers(h -> h.setBearerAuth("ended-grant"))
                .bodyValue(body())
                .exchange()
                .expectStatus()
                .isCreated();
        // This branch has no redemption handler yet, so the admitted route finds nothing; H1c-2b replaces this.
        http.post()
                .uri("/host/pairings/{id}/grant", UUID.randomUUID())
                .headers(h -> h.setBearerAuth("ended-grant"))
                .bodyValue(Map.of())
                .exchange()
                .expectStatus()
                .isNotFound();

        String id = UUID.randomUUID().toString();
        for (var request : List.of(
                Map.entry(HttpMethod.GET, "/host/pairings"),
                Map.entry(HttpMethod.DELETE, "/host/pairings"),
                Map.entry(HttpMethod.POST, "/host/pairings/"),
                Map.entry(HttpMethod.POST, "/host/pairings/" + id),
                Map.entry(HttpMethod.GET, "/host/pairings/" + id + "/grant"),
                Map.entry(HttpMethod.PUT, "/host/pairings/" + id + "/grant"),
                Map.entry(HttpMethod.POST, "/host/pairings/" + id + "/grant/"))) {
            var problem = problem(http.method(request.getKey()).uri(request.getValue()), HttpStatus.UNAUTHORIZED);
            assertThat(problem)
                    .as("%s", request)
                    .containsEntry("type", ProblemType.GRANT_INVALID.uri().toString());
        }
    }

    // P1: the page reads the host kind, the time, three codes and the caller's current team projects: only teams of
    // active workspaces where the caller is a member, and none that is removed
    @Test
    void shouldReadAPendingRequestWithItsCodesAndTheCallersCurrentTeams() {
        Workspace elsewhere = workspace();
        UUID elsewhereTeam = team(elsewhere, "Elsewhere", student);
        jdbc.update("UPDATE project_team SET removed_at = now() WHERE id = ?", team(course, "Removed", student));
        team(course, "Not mine");
        Workspace suspended = workspace();
        team(suspended, "Suspended", student);
        jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", suspended.getId());
        HostPairingDTO pairing = create();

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
                .containsEntry("hostKind", "FIGJAM")
                .containsEntry(
                        "teams",
                        List.of(
                                Map.of(
                                        "workspaceSlug", course.getWorkspaceSlug(),
                                        "workspaceName", course.getDisplayName(),
                                        "teamId", team.toString(),
                                        "teamName", "Cup return"),
                                Map.of(
                                        "workspaceSlug", elsewhere.getWorkspaceSlug(),
                                        "workspaceName", elsewhere.getDisplayName(),
                                        "teamId", elsewhereTeam.toString(),
                                        "teamName", "Elsewhere")));
    }

    // P2: one body for an unknown, an expired, an approved and a refused request
    @Test
    void shouldAnswerOneBodyForEveryRequestThatIsNotPending() {
        HostPairingDTO expired = create();
        jdbc.update("UPDATE host_pairing SET expires_at = now() WHERE id = ?", expired.pairingId());
        HostPairingDTO approved = create();
        approval(cookie, approved.pairingId(), approved.userCode(), team)
                .expectStatus()
                .isNoContent();
        HostPairingDTO refused = create();
        refusal(cookie, refused.pairingId()).expectStatus().isNoContent();

        var unknown = problem(read(cookie, UUID.randomUUID()), HttpStatus.NOT_FOUND);

        assertThat(unknown)
                .containsEntry("type", ProblemType.PAIRING_UNAVAILABLE.uri().toString());
        for (HostPairingDTO ended : List.of(expired, approved, refused)) {
            assertThat(stable(problem(read(cookie, ended.pairingId()), HttpStatus.NOT_FOUND)))
                    .isEqualTo(stable(unknown));
        }
    }

    // P3, P4: the codes and their order stay the same across reads, so a reload shows nothing new; a read is no guess
    @Test
    void shouldShowTheSameCodesOnEveryReadAndSpendNoAttempt() {
        HostPairingDTO pairing = create();

        var first = page(cookie, pairing.pairingId());
        var second = page(cookie, pairing.pairingId());
        problem(read(cookie, UUID.randomUUID()), HttpStatus.NOT_FOUND);

        assertThat(second.get("codeChoices")).isEqualTo(first.get("codeChoices"));
        assertThat(attemptsTaken(student)).isZero();
    }

    // P6: the page needs the session; a host's team grant reaches nothing here
    @Test
    void shouldRefuseTheRequestPageWithoutASessionAndToATeamGrant() {
        HostPairingDTO pairing = create();
        String grant = UUID.randomUUID() + "." + UUID.randomUUID();
        jdbc.update(
                "INSERT INTO host_grant(id, workspace_id, team_id, account_id, host_kind, token_hash, created_at,"
                        + " expires_at) VALUES (?, ?, ?, ?, 'FIGJAM', ?, now(), now() + interval '60 minutes')",
                UUID.randomUUID(),
                course.getId(),
                team,
                student,
                HostGrantAuthenticator.hash(grant));

        http.get()
                .uri("/user/host-pairings/{id}", pairing.pairingId())
                .exchange()
                .expectStatus()
                .isUnauthorized();
        http.get()
                .uri("/user/host-pairings/{id}", pairing.pairingId())
                .headers(h -> h.setBearerAuth(grant))
                .exchange()
                .expectStatus()
                .isUnauthorized();
    }

    // P7: the page supplies the code for approval. Redemption is covered in H1c-2b.
    @Test
    void shouldApproveTheRequestWithTheCodeFromThePage() {
        HostPairingDTO pairing = create();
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

        approval(cookie, pairing.pairingId(), code, team)
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(jdbc.queryForMap("SELECT * FROM host_pairing WHERE id = ?", pairing.pairingId()))
                .containsEntry("status", "APPROVED")
                .containsEntry("approved_account_id", student)
                .containsEntry("team_id", team);
        assertThat(attemptsTaken(student)).isZero();
    }

    // C5: five wrong picks, each on its own request, then the right pick waits too
    @Test
    void shouldRefuseEveryPickOnceTheAccountPickedFiveWrongCodes() {
        for (int i = 0; i < 5; i++) {
            HostPairingDTO pairing = create();
            problem(approval(cookie, pairing.pairingId(), wrongCode(pairing), team), HttpStatus.NOT_FOUND);
        }
        HostPairingDTO pairing = create();

        var limited = approval(cookie, pairing.pairingId(), pairing.userCode(), team)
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
        var pending = IntStream.range(0, sent).mapToObj(i -> create()).toList();
        var before = pending.stream().map(this::pairingRow).toList();
        var start = new CountDownLatch(1);
        var picks = pending.stream()
                .map(pairing -> approval(cookie, pairing.pairingId(), wrongCode(pairing), team, start))
                .toList();

        List<Integer> statuses = parallel(picks, start);

        assertThat(statuses).containsOnly(404, 429);
        // Exactly the five picks that took an attempt were read, and each was wrong.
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
        HostPairingDTO pairing = create();

        http.post()
                .uri("/user/host-pairings/{id}/refusal", pairing.pairingId())
                .cookie(cookieName, cookie)
                .exchange()
                .expectStatus()
                .isForbidden();
        assertThat(status(pairing)).isEqualTo("PENDING");
    }

    // D1: the approval names the account, the workspace and the team, and keeps the request's end
    @Test
    void shouldApproveAPendingRequestForOneTeamOfTheCaller() {
        HostPairingDTO pairing = create();
        var created = jdbc.queryForMap("SELECT * FROM host_pairing WHERE id = ?", pairing.pairingId());

        approval(cookie, pairing.pairingId(), pairing.userCode(), team)
                .expectStatus()
                .isNoContent();

        assertThat(jdbc.queryForMap("SELECT * FROM host_pairing WHERE id = ?", pairing.pairingId()))
                .containsEntry("status", "APPROVED")
                .containsEntry("approved_account_id", student)
                .containsEntry("workspace_id", course.getId())
                .containsEntry("team_id", team)
                .containsEntry("expires_at", created.get("expires_at"));
    }

    // D2: a wrong pick ends the request and spends the attempt, so a second pick finds nothing
    @Test
    void shouldEndTheRequestOnAWrongPick() {
        HostPairingDTO pairing = create();

        assertThat(problem(approval(cookie, pairing.pairingId(), wrongCode(pairing), team), HttpStatus.NOT_FOUND))
                .containsEntry("type", ProblemType.PAIRING_UNAVAILABLE.uri().toString());

        assertThat(pairings()).isZero();
        problem(approval(cookie, pairing.pairingId(), pairing.userCode(), team), HttpStatus.NOT_FOUND);
        assertThat(attemptsTaken(student)).isEqualTo(2);
    }

    // D3: another team of the workspace, a team of another workspace, a removed team. The pick is refused before the
    // code is read, so neither the right nor a wrong code ends the request or spends an attempt
    @Test
    void shouldRefuseATeamOfWhichTheCallerIsNoCurrentMember() {
        HostPairingDTO pairing = create();
        var refused = problem(approval(cookie, UUID.randomUUID(), pairing.userCode(), team), HttpStatus.NOT_FOUND);
        UUID removed = team(course, "Removed", student);
        jdbc.update("UPDATE project_team SET removed_at = now() WHERE id = ?", removed);

        for (UUID other : List.of(team(course, "Not mine"), team(workspace(), "Elsewhere", student), removed)) {
            for (String code : List.of(pairing.userCode(), wrongCode(pairing))) {
                assertThat(stable(problem(approval(cookie, pairing.pairingId(), code, other), HttpStatus.NOT_FOUND)))
                        .isEqualTo(stable(refused));
            }
        }
        assertThat(status(pairing)).isEqualTo("PENDING");
        assertThat(attemptsTaken(student)).isOne();
    }

    // D4: approved by another member, then refused to the caller and to that member again
    @Test
    void shouldRefuseARequestThatIsAlreadyApproved() {
        String classmate = classmate();
        HostPairingDTO pairing = create();
        approval(classmate, pairing.pairingId(), pairing.userCode(), team)
                .expectStatus()
                .isNoContent();

        problem(approval(cookie, pairing.pairingId(), pairing.userCode(), team), HttpStatus.NOT_FOUND);
        problem(approval(classmate, pairing.pairingId(), pairing.userCode(), team), HttpStatus.NOT_FOUND);

        assertThat(jdbc.queryForObject(
                        "SELECT approved_account_id FROM host_pairing WHERE id = ?", Long.class, pairing.pairingId()))
                .isEqualTo(McpAuthorizationFlow.accountId(classmate));
        // Another account's try counts as a wrong code; the approver's own repeat is no guess and costs nothing.
        assertThat(attemptsTaken(student)).isEqualTo(1);
        assertThat(attemptsTaken(McpAuthorizationFlow.accountId(classmate))).isZero();
    }

    // D5
    @Test
    void shouldRefuseAnExpiredRequest() {
        HostPairingDTO pairing = create();
        jdbc.update("UPDATE host_pairing SET expires_at = now() WHERE id = ?", pairing.pairingId());

        problem(approval(cookie, pairing.pairingId(), pairing.userCode(), team), HttpStatus.NOT_FOUND);

        assertThat(status(pairing)).isEqualTo("PENDING");
    }

    // D6: an account that is not active holds no session, so only the service can show this answer
    @Test
    void shouldRefuseAnApprovalByAnAccountThatIsNotActive() {
        HostPairingDTO pairing = create();
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", student);

        assertThatThrownBy(() -> service.approve(
                        course.getId(), pairing.pairingId(), pairing.userCode(), team, student, UUID.randomUUID()))
                .isInstanceOfSatisfying(HostPairingRefusedException.class, refused -> {
                    assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
                    assertThat(refused.getBody().getType()).isEqualTo(ProblemType.ACCOUNT_NOT_ACTIVE.uri());
                });
        assertThat(status(pairing)).isEqualTo("PENDING");
    }

    // D7
    @Test
    void shouldApproveARequestOnceWhenTwoMembersApproveAtOnce() {
        String classmate = classmate();
        HostPairingDTO pairing = create();
        var start = new CountDownLatch(1);

        List<Integer> statuses = parallel(
                List.of(
                        approval(cookie, pairing.pairingId(), pairing.userCode(), team, start),
                        approval(classmate, pairing.pairingId(), pairing.userCode(), team, start)),
                start);

        assertThat(statuses).containsExactlyInAnyOrder(204, 404);
        assertThat(status(pairing)).isEqualTo("APPROVED");
    }

    // D8: a sign-out in progress holds the account, so the approval does not wait for it, writes nothing and asks to
    // try again; the sign-out then ends the session. A busy account's wrong pick neither ends the request nor counts
    @Test
    void shouldWriteNoApprovalWhileTheAccountSignsOut() throws Exception {
        HostPairingDTO pairing = create();

        int answer = whileChanging(
                this::signOutEverywhere,
                approval(cookie, pairing.pairingId(), wrongCode(pairing), team, new CountDownLatch(0)),
                false);

        assertThat(answer).isEqualTo(409);
        assertThat(status(pairing)).isEqualTo("PENDING");
        assertThat(attemptsTaken(student)).isZero();
    }

    // D8: the approval passed the session check before the sign-out committed; under the account lock it reads its
    // session again and writes nothing
    @Test
    void shouldWriteNoApprovalFromASessionThatEndedAfterItWasChecked() {
        HostPairingDTO pairing = create();
        UUID jti = sessionTokenId();
        String wrong = wrongCode(pairing);
        signOutEverywhere();

        assertThatThrownBy(() -> service.approve(course.getId(), pairing.pairingId(), wrong, team, student, jti))
                .isInstanceOfSatisfying(
                        HostPairingRefusedException.class,
                        refused -> assertThat(refused.getBody().getType())
                                .isEqualTo(ProblemType.PAIRING_UNAVAILABLE.uri()));
        assertThat(status(pairing)).isEqualTo("PENDING");
        assertThat(attemptsTaken(student)).isZero();
    }

    // D9: the approval waits behind the member leaving the team by the real path, then writes nothing
    @Test
    void shouldWriteNoApprovalWhenItWaitedBehindTheMemberLeavingTheTeam() throws Exception {
        jdbc.update("UPDATE workspace SET team_mentor_enabled = TRUE WHERE id = ?", course.getId());
        HostPairingDTO pairing = create();

        int answer = whileChanging(
                () -> teamProjects.leave(course.getId(), team, student),
                approval(cookie, pairing.pairingId(), pairing.userCode(), team, new CountDownLatch(0)),
                true);

        assertThat(answer).isEqualTo(404);
        assertThat(status(pairing)).isEqualTo("PENDING");
        assertThat(attemptsTaken(student)).isZero();
    }

    // D10: a workspace leave and an approval serialize at the workspace row, with no deadlock; the leave wins here
    @Test
    void shouldSerializeAWorkspaceLeaveAndAnApprovalAtTheWorkspace() throws Exception {
        HostPairingDTO pairing = create();

        int answer = whileChanging(
                () -> memberships.leave(course.getId(), student),
                approval(cookie, pairing.pairingId(), pairing.userCode(), team, new CountDownLatch(0)),
                true);

        assertThat(answer).isEqualTo(404);
        assertThat(jdbc.queryForObject(
                        "SELECT left_at IS NOT NULL FROM membership WHERE workspace_id = ? AND account_id = ?",
                        Boolean.class,
                        course.getId(),
                        student))
                .isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM host_pairing WHERE status = 'APPROVED'", Long.class))
                .isZero();
    }

    // D11: the workspace is suspended after the page read the request, while the approval runs; it writes nothing
    @Test
    void shouldWriteNoApprovalIntoAWorkspaceSuspendedMeanwhile() throws Exception {
        HostPairingDTO pairing = create();
        page(cookie, pairing.pairingId());

        int answer = whileChanging(
                () -> jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", course.getId()),
                approval(cookie, pairing.pairingId(), wrongCode(pairing), team, new CountDownLatch(0)),
                true);

        assertThat(answer).isEqualTo(404);
        assertThat(status(pairing)).isEqualTo("PENDING");
        assertThat(attemptsTaken(student)).isZero();
    }

    // E1
    @Test
    void shouldDeleteARefusedRequest() {
        HostPairingDTO pairing = create();

        refusal(cookie, pairing.pairingId()).expectStatus().isNoContent();

        assertThat(pairings()).isZero();
        assertThat(attemptsTaken(student)).isZero();
    }

    @Test
    void shouldRefuseARequestWithAnAccountBearerToken() {
        HostPairingDTO pairing = create();
        String bearer = signIn("pairing-outsider");

        http.post()
                .uri("/user/host-pairings/{id}/refusal", pairing.pairingId())
                .headers(headers -> headers.setBearerAuth(bearer))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(pairings()).isZero();
        assertThat(attemptsTaken(McpAuthorizationFlow.accountId(bearer))).isZero();
    }

    @Test
    void shouldKeepTheRequestWhileTheAccountSignsOut() throws Exception {
        HostPairingDTO pairing = create();
        var before = pairingRow(pairing);
        var request = member(cookie, "/user/host-pairings/" + pairing.pairingId() + "/refusal");

        var refused = whileChanging(this::signOutEverywhere, () -> problem(request, HttpStatus.CONFLICT), false);

        assertThat(refused)
                .containsEntry("type", ProblemType.CONCURRENT_MODIFICATION.uri().toString());
        assertThat(pairingRow(pairing)).isEqualTo(before);
        assertThat(attemptsTaken(student)).isZero();
    }

    // The session passed HTTP authentication before the sign-out.
    @Test
    void shouldKeepTheRequestWhenItsRefusalComesFromAnEndedSession() {
        HostPairingDTO pairing = create();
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
        HostPairingDTO pairing = create();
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

    // E2: the refusal needs no code; an unknown, an approved, an expired or a refused request gives one 404 and costs
    // no attempt
    @Test
    void shouldRefuseToRefuseAnythingButAPendingRequest() {
        HostPairingDTO approved = create();
        approval(cookie, approved.pairingId(), approved.userCode(), team)
                .expectStatus()
                .isNoContent();
        HostPairingDTO expired = create();
        jdbc.update("UPDATE host_pairing SET expires_at = now() WHERE id = ?", expired.pairingId());
        HostPairingDTO refused = create();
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
                if (answer.isDone() || System.nanoTime() > deadline) fail("the approval never waited for the change");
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

    private HostPairingDTO create() {
        return Objects.requireNonNull(http.post()
                .uri("/host/pairings")
                .bodyValue(body())
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(HostPairingDTO.class)
                .returnResult()
                .getResponseBody());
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

    private static Map<String, String> body() {
        return Map.of("hostKind", "FIGJAM", "codeChallenge", CHALLENGE, "codeChallengeMethod", "S256");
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

    private WebTestClient.ResponseSpec approval(String session, UUID pairing, String code, UUID teamId) {
        return asMember(
                session,
                "/workspaces/" + course.getWorkspaceSlug() + "/host-pairings/" + pairing + "/approval",
                Map.of("userCode", code, "teamId", teamId));
    }

    /** An approval to send later on another thread, after {@code start} opens. */
    private Callable<Integer> approval(String session, UUID pairing, String code, UUID teamId, CountDownLatch start) {
        var request = member(
                        session, "/workspaces/" + course.getWorkspaceSlug() + "/host-pairings/" + pairing + "/approval")
                .bodyValue(Map.of("userCode", code, "teamId", teamId));
        return () -> {
            await(start);
            return request.exchange().returnResult(Void.class).getStatus().value();
        };
    }

    private WebTestClient.ResponseSpec refusal(String session, UUID pairing) {
        return member(session, "/user/host-pairings/" + pairing + "/refusal").exchange();
    }

    private WebTestClient.ResponseSpec asMember(String session, String uri, Map<String, ?> body) {
        return member(session, uri).bodyValue(body).exchange();
    }

    private WebTestClient.RequestBodySpec member(String session, String uri) {
        String csrf = TestAuthUtils.fetchCsrfToken(http);
        return http.post()
                .uri(uri)
                .header(HttpHeaders.COOKIE, cookieName + "=" + session, "__Host-XSRF-TOKEN=" + csrf)
                .header("X-XSRF-TOKEN", csrf)
                .contentType(MediaType.APPLICATION_JSON);
    }

    private Map<String, Object> problem(WebTestClient.RequestHeadersSpec<?> request, HttpStatus status) {
        return problem(request.exchange(), status);
    }

    private static Map<String, Object> problem(WebTestClient.ResponseSpec response, HttpStatus status) {
        return Objects.requireNonNull(response.expectStatus()
                .isEqualTo(status)
                .expectBody(PROBLEM)
                .returnResult()
                .getResponseBody());
    }

    /** The problem without the per-request reference and instance, which differ by design. */
    private static Map<String, Object> stable(Map<String, Object> problem) {
        return Map.of(
                "status", problem.get("status"),
                "type", problem.get("type"),
                "title", problem.get("title"),
                "detail", problem.get("detail"));
    }

    private String signIn(String name) {
        var session = http.post()
                .uri("/auth/dev-login")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of(
                        "username", name + "-" + UUID.randomUUID().toString().substring(0, 8), "admin", false))
                .exchange()
                .expectStatus()
                .isNoContent()
                .returnResult(Void.class)
                .getResponseCookies()
                .getFirst(cookieName);
        return Objects.requireNonNull(session).getValue();
    }

    /** A second member of the course and of its team. */
    private String classmate() {
        String session = signIn("pairing-classmate");
        long account = McpAuthorizationFlow.accountId(session);
        memberships.createMembership(course, account, WorkspaceRole.MEMBER);
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                course.getId(),
                team,
                account);
        return session;
    }

    /** A workspace where the student is a member. */
    private Workspace workspace() {
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                "pairing-" + UUID.randomUUID().toString().substring(0, 8)));
        memberships.createMembership(workspace, student, WorkspaceRole.MEMBER);
        return workspace;
    }

    private UUID team(Workspace workspace, String name, long... members) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, ?, now())",
                id,
                workspace.getId(),
                name);
        for (long account : members) {
            jdbc.update(
                    "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                            + " VALUES (gen_random_uuid(), ?, ?, ?, now())",
                    workspace.getId(),
                    id,
                    account);
        }
        return id;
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

    private long pairings() {
        return Objects.requireNonNull(jdbc.queryForObject("SELECT count(*) FROM host_pairing", Long.class));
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
