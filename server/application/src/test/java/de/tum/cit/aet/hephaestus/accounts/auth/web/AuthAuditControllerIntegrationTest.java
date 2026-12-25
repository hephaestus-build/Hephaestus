package de.tum.cit.aet.hephaestus.accounts.auth.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEvent;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEventData;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEventRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.LongStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class AuthAuditControllerIntegrationTest extends RealAuthIntegrationTest {

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private AuthEventRepository authEventRepository;

    @Autowired
    private HephaestusJwtIssuer jwtIssuer;

    @Test
    void shouldRefuseTheViewAndTheExportToAPlainUser() {
        Account user = persist("Plain User", Account.AppRole.USER);

        for (String route : List.of("/admin/audit", "/admin/audit/export")) {
            webTestClient
                    .get()
                    .uri(route)
                    .headers(h -> h.setBearerAuth(tokenFor(user)))
                    .exchange()
                    .expectStatus()
                    .isForbidden()
                    .expectBody(Void.class);
        }
    }

    /**
     * The trail is of the whole instance. Each test has days of its own in the past, and asks for these days only: the
     * events of other tests happen now.
     */
    private static String days(int first, int last) {
        return "from=2026-06-%02dT00:00:00Z&to=2026-06-%02dT00:00:00Z".formatted(first, last + 1);
    }

    /** One trail answers every filter: its own rows, newest first, and no other row. */
    @Test
    void shouldAnswerEachFilterWithItsEventsNewestFirst() {
        Account admin = persist("Keeper Admin", Account.AppRole.APP_ADMIN);
        long adminId = persistedId(admin.getId());
        long target = persistedId(persist("Target", Account.AppRole.USER).getId());
        seed(AuthEvent.EventType.LOGIN, Instant.parse("2026-06-01T10:00:00Z"), target, null);
        seed(AuthEvent.EventType.LOGOUT, Instant.parse("2026-06-02T10:00:00Z"), target, null);
        seed(AuthEvent.EventType.APP_ROLE_CHANGED, Instant.parse("2026-06-03T10:00:00Z"), target, adminId);
        seedFailure(AuthEvent.EventType.LOGIN_FAILED, Instant.parse("2026-06-04T10:00:00Z"), "Email not verified");
        seed(AuthEvent.EventType.IMPERSONATION_BEGIN, Instant.parse("2026-06-05T10:00:00Z"), target, adminId);
        // Two values on one dimension are a disjunction, not a last-one-wins overwrite. The unfiltered case pins the
        // other half of the predicate: a null list must not degrade into `IN ()`, which Hibernate cannot bind.
        var filters = Map.of(
                "",
                List.of("IMPERSONATION_BEGIN", "LOGIN_FAILED", "APP_ROLE_CHANGED", "LOGOUT", "LOGIN"),
                "eventType=APP_ROLE_CHANGED",
                List.of("APP_ROLE_CHANGED"),
                "eventType=LOGIN&eventType=LOGOUT",
                List.of("LOGOUT", "LOGIN"),
                "result=FAILURE",
                List.of("LOGIN_FAILED"),
                "from=2026-06-02T00:00:00Z&to=2026-06-04T00:00:00Z",
                List.of("APP_ROLE_CHANGED", "LOGOUT"),
                "actingAccountId=" + adminId,
                List.of("IMPERSONATION_BEGIN", "APP_ROLE_CHANGED"));

        assertSoftly(softly -> filters.forEach((query, events) -> softly.assertThat(events(
                        audit(admin, "?" + (query.startsWith("from=") ? "" : days(1, 5) + "&") + query)))
                .as(query)
                .isEqualTo(events)));

        JsonNode content = audit(admin, "?" + days(1, 5)).path("content");
        JsonNode change = content.get(2);
        assertThat(change.path("accountId").asLong()).isEqualTo(target);
        assertThat(change.path("actingAccountId").asLong()).isEqualTo(adminId);
        assertThat(change.at("/account/displayName").asString()).isEqualTo("Target");
        assertThat(change.at("/actor/displayName").asString()).isEqualTo("Keeper Admin");
        JsonNode failure = content.get(1);
        assertThat(failure.path("result").asString()).isEqualTo("FAILURE");
        assertThat(failure.path("failureReason").asString()).isEqualTo("Email not verified");
        assertThat(get(admin, "/admin/audit/count?eventType=LOGOUT&" + days(1, 5))
                        .path("total")
                        .asInt())
                .isEqualTo(1);
        webTestClient
                .get()
                .uri("/admin/audit?cursor=not-a-cursor")
                .headers(h -> h.setBearerAuth(tokenFor(admin)))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
    }

    @Test
    void shouldExportTheRowsAsCsvThatASpreadsheetReadsAsText() {
        Account admin = persist("Keeper Admin", Account.AppRole.APP_ADMIN);
        seed(AuthEvent.EventType.LOGIN, Instant.parse("2026-06-11T10:00:00Z"), persistedId(admin.getId()), null);
        // A failure reason that is both a spreadsheet formula and carries an embedded quote.
        seedFailure(
                AuthEvent.EventType.LOGIN_FAILED, Instant.parse("2026-06-12T10:00:00Z"), "=cmd|' /C calc'!A1 \"x\"");

        String csv = webTestClient
                .get()
                .uri("/admin/audit/export?" + days(11, 12))
                .headers(h -> h.setBearerAuth(tokenFor(admin)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .value("Content-Type", ct -> assertThat(ct).contains("text/csv"))
                .expectHeader()
                .value("Content-Disposition", cd -> assertThat(cd).contains("audit-log.csv"))
                .expectHeader()
                .valueEquals("X-Left-Out-Count", "0")
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();

        assertThat(csv).isNotNull();
        assertThat(csv).startsWith("occurred_at_utc,event_type,result");
        assertThat(csv).contains("LOGIN").contains("Keeper Admin");
        assertThat(csv)
                .as("the cell is quoted, and an apostrophe before the equals sign makes it text")
                .contains("\"'=cmd");
        assertThat(csv).as("RFC 4180 doubles an embedded quote").contains("\"\"x\"\"");
    }

    /**
     * ADR 0125 decision 14 (#6218): research entries written by earlier releases carry counts of participants. The
     * ledger is append-only, so the rows keep them; neither the audit view nor its export shows them.
     */
    @Test
    void shouldShowNoParticipantCountOfAResearchEntryInTheViewOrTheExport() {
        Account admin = persist("Keeper Admin", Account.AppRole.APP_ADMIN);
        String dataset = "6f1c2b8e-4d3a-4f6b-9a1e-2c7d8e9f0a1b";
        seedDetails(
                AuthEvent.EventType.RESEARCH_DATASET_RELEASED,
                Instant.parse("2026-06-14T10:00:00Z"),
                "{\"disclosureId\":\"" + dataset
                        + "\",\"schemaVersion\":1,\"participants\":3,\"results\":40,\"feedback\":7}");
        seedDetails(
                AuthEvent.EventType.RESEARCH_REMOVAL_RECORDED,
                Instant.parse("2026-06-15T10:00:00Z"),
                "{\"disclosureId\":\"" + dataset + "\",\"removedParticipants\":1,\"closure\":null}");

        JsonNode page = audit(admin, "?" + days(14, 15));
        JsonNode removal = detailsOf(page, "RESEARCH_REMOVAL_RECORDED");
        JsonNode release = detailsOf(page, "RESEARCH_DATASET_RELEASED");
        assertThat(removal.propertyNames()).containsExactlyInAnyOrder("disclosureId", "closure");
        assertThat(release.propertyNames()).containsExactlyInAnyOrder("disclosureId", "schemaVersion");

        String csv = webTestClient
                .get()
                .uri("/admin/audit/export?" + days(14, 15))
                .headers(h -> h.setBearerAuth(tokenFor(admin)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();
        assertThat(csv).contains(dataset).doesNotContain("removedParticipants", "participants", "results");
    }

    @Test
    void pageSizeIsClampedToTheMaximum() {
        // MAX_PAGE_SIZE caps a malicious/typo'd size so it can't scan a whole monthly partition.
        Account admin = persist("Keeper Admin", Account.AppRole.APP_ADMIN);
        Instant start = Instant.parse("2026-06-17T10:00:00Z");
        long adminId = persistedId(admin.getId());
        authEventRepository.saveAll(LongStream.rangeClosed(1, 201)
                .mapToObj(second -> event(AuthEvent.EventType.LOGIN, start.plusSeconds(second), adminId, null))
                .toList());

        webTestClient
                .get()
                .uri("/admin/audit?size=100000&" + days(17, 17))
                .headers(h -> h.setBearerAuth(tokenFor(admin)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content.length()")
                .isEqualTo(200)
                .jsonPath("$.nextCursor")
                .exists();
    }

    @Test
    void pagesWalkTheLogOnceWhileNewEventsArrive() {
        Account admin = persist("Keeper Admin", Account.AppRole.APP_ADMIN);
        Long actor = persistedId(admin.getId());
        Instant tied = Instant.parse("2026-06-20T10:00:00Z");
        seed(AuthEvent.EventType.LOGIN, Instant.parse("2026-06-19T10:00:00Z"), actor, null);
        seed(AuthEvent.EventType.LOGIN, tied, actor, null);
        seed(AuthEvent.EventType.LOGOUT, tied, actor, null);

        var first = auditPage(admin, null);
        assertThat(events(first)).containsExactly("LOGOUT", "LOGIN");
        String cursor = first.get("nextCursor").asString();

        // An offset read would now repeat the event that the new one pushed across the page edge.
        seed(AuthEvent.EventType.LOGIN, Instant.parse("2026-06-21T10:00:00Z"), actor, null);

        var second = auditPage(admin, cursor);
        assertThat(second.at("/content")
                        .valueStream()
                        .map(e -> e.get("occurredAt").asString()))
                .containsExactly("2026-06-19T10:00:00Z");
        assertThat(second.has("nextCursor")).isFalse();
    }

    private JsonNode auditPage(Account admin, @Nullable String cursor) {
        return audit(admin, "?size=2&" + days(19, 21) + (cursor == null ? "" : "&cursor=" + cursor));
    }

    private JsonNode audit(Account admin, String query) {
        return get(admin, "/admin/audit" + query);
    }

    private JsonNode get(Account admin, String uri) {
        String body = webTestClient
                .get()
                .uri(uri)
                .headers(h -> h.setBearerAuth(tokenFor(admin)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();
        return JsonMapper.shared().readTree(body);
    }

    private static List<String> events(JsonNode page) {
        return page.path("content")
                .valueStream()
                .map(event -> event.path("eventType").asString())
                .toList();
    }

    private void seedFailure(AuthEvent.EventType type, Instant occurredAt, String failureReason) {
        AuthEventData data = new AuthEventData(
                type, AuthEvent.Result.FAILURE, null, null, null, null, failureReason, null, null, null, null, false);
        authEventRepository.save(AuthEvent.create(data, Unique.id(), occurredAt, "127.0.0.1", "test-agent"));
    }

    private static JsonNode detailsOf(JsonNode page, String eventType) {
        for (JsonNode event : page.path("content")) {
            if (event.path("eventType").asString().equals(eventType)) {
                return JsonMapper.shared().readTree(event.path("details").asString());
            }
        }
        throw new AssertionError("No " + eventType + " entry in the page");
    }

    private void seedDetails(AuthEvent.EventType type, Instant occurredAt, String details) {
        AuthEventData data = new AuthEventData(
                type, AuthEvent.Result.SUCCESS, null, null, null, null, null, null, null, null, details, false);
        authEventRepository.save(AuthEvent.create(data, Unique.id(), occurredAt, "127.0.0.1", "test-agent"));
    }

    private void seed(
            AuthEvent.EventType type, Instant occurredAt, @Nullable Long accountId, @Nullable Long actingAccountId) {
        authEventRepository.save(event(type, occurredAt, accountId, actingAccountId));
    }

    private static AuthEvent event(
            AuthEvent.EventType type, Instant occurredAt, @Nullable Long accountId, @Nullable Long actingAccountId) {
        AuthEventData data = new AuthEventData(
                type,
                AuthEvent.Result.SUCCESS,
                accountId,
                null,
                null,
                actingAccountId,
                null,
                null,
                null,
                null,
                null,
                false);
        return AuthEvent.create(data, Unique.id(), occurredAt, "127.0.0.1", "test-agent");
    }

    private Account persist(String displayName, Account.AppRole role) {
        Account account = new Account(displayName);
        account.setAppRole(role);
        return accountRepository.save(account);
    }

    private String tokenFor(Account account) {
        return jwtIssuer
                .issue(Objects.requireNonNull(account.getId()), TokenConstraints.session(null, Instant.now()), null)
                .value();
    }

    private static long persistedId(@Nullable Long id) {
        assertNotNull(id);
        return id;
    }
}
