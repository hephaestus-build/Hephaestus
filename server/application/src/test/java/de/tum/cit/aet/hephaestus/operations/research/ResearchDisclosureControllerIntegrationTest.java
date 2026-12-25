package de.tum.cit.aet.hephaestus.operations.research;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertAll;

import de.tum.cit.aet.hephaestus.accounts.auth.consent.ConsentService;
import de.tum.cit.aet.hephaestus.accounts.auth.consent.ResearchConsentTestSupport;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.auth.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.operations.research.ResearchDisclosureController.CloseResearchDisclosureDTO;
import de.tum.cit.aet.hephaestus.operations.research.ResearchDisclosureController.NarrowResearchReservedDaysDTO;
import de.tum.cit.aet.hephaestus.operations.research.ResearchDisclosureController.RecordResearchRemovalsDTO;
import de.tum.cit.aet.hephaestus.operations.research.ResearchDisclosureController.ReleaseResearchDatasetDTO;
import de.tum.cit.aet.hephaestus.operations.research.ResearchDisclosureController.ResearchDaysDTO;
import de.tum.cit.aet.hephaestus.operations.research.ResearchDisclosureController.ReserveResearchDaysDTO;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.ErrorResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Real signed browser/client tokens, native assurance and the actual disclosure/consent database. */
@ResourceLock(ResearchConsentTestSupport.REMOVAL_CHECK)
class ResearchDisclosureControllerIntegrationTest extends RealAuthIntegrationTest {
    private static final String BASE = "/admin/research-disclosures";
    /** ADR 0141 decision 2: the smallest dataset that a release may hold. */
    private static final int FLOOR = 20;

    @Autowired
    private WebTestClient client;

    @Autowired
    private HephaestusJwtIssuer issuer;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private ConsentService consent;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ResearchDisclosureService service;

    @Autowired
    private ResearchDisclosureRepository disclosures;

    @Autowired
    private ResearchDisclosureSubjectRepository subjects;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JsonMapper mapper;

    @Value("${hephaestus.auth.cookie-name:__Host-HEPHAESTUS_AT}")
    private String cookieName;

    private Scenario course;
    private Account admin;
    private LocalDate day;
    /** The dataset of {@link #releaseDataset()} and the key of the course account in it. */
    private UUID existingDataset = new UUID(0, 0);

    private String participantKey = "";
    private final List<Account> members = new ArrayList<>();

    enum Entry {
        RELEASE,
        CHECK_REMOVALS,
        RECORD_REMOVED,
        CLOSE,
        LIST_RESERVED,
        RESERVE,
        NARROW
    }

    @BeforeEach
    void createDisclosureFixtures() {
        course = data.scenario();
        admin = new Account("Research administrator");
        admin.setAppRole(Account.AppRole.APP_ADMIN);
        admin = accounts.saveAndFlush(admin);
        day = LocalDate.now(ZoneOffset.UTC).minusDays(2);
    }

    /** The course account and FLOOR - 1 more consenting members: the smallest dataset a release may hold. */
    private void createParticipants() {
        grant(course.account(), true);
        members.add(course.account());
        while (members.size() < FLOOR) {
            Account member = data.member(workspaceId());
            grant(member, true);
            members.add(member);
        }
    }

    private void recordResults(LocalDate on, List<Account> developers) {
        Instant recorded = on.atStartOfDay(ZoneOffset.UTC).toInstant().plusSeconds(60);
        // A person has one current result of a practice for each piece of work, so each day has its own work.
        var work = data.onOtherWork(course).item();
        for (var developer : developers) {
            data.result(
                    new Scenario(course.workspace(), developer, course.practice(), work),
                    ResultOutcome.NOT_MET,
                    recorded);
        }
    }

    private void releaseDataset() {
        createParticipants();
        recordResults(day, members);
        var released = service.release(workspaceId(), day, day, useUntil(), adminId());
        existingDataset = released.datasetId();
        participantKey = subjects.findForDisclosure(workspaceId(), existingDataset).stream()
                .filter(subject ->
                        Objects.equals(subject.getAccountId(), course.account().getId()))
                .findFirst()
                .orElseThrow()
                .getParticipantKey();
    }

    /**
     * ADR 0141 decision 2: a dataset has at least 20 participants. Below that floor a release is refused with
     * {@code research-too-few-participants}, and nothing is recorded. The problem names the floor, never the number of
     * participants (ADR 0125 decision 14).
     */
    @Test
    void shouldRefuseAReleaseBelowTheMinimumOfTwentyParticipants() {
        Scenario small = data.scenario();
        grant(small.account(), true);
        data.result(
                small,
                ResultOutcome.NOT_MET,
                day.atStartOfDay(ZoneOffset.UTC).toInstant().plusSeconds(60));
        long workspace = Objects.requireNonNull(small.workspace().getId());

        assertThatThrownBy(() -> service.release(workspace, day, day, useUntil(), adminId()))
                .isInstanceOfSatisfying(ErrorResponseException.class, refused -> {
                    assertThat(refused.getBody().getType()).isEqualTo(ProblemType.RESEARCH_TOO_FEW_PARTICIPANTS.uri());
                    assertThat(refused.getBody().getDetail())
                            .isEqualTo("After every filter, it would have fewer than 20 participants. A research"
                                    + " dataset needs at least 20 participants, so nothing was exported.");
                });
        request(Entry.RELEASE, token(admin, Instant.now()))
                .bodyValue(new ReleaseResearchDatasetDTO(Long.toString(workspace), day, day, useUntil()))
                .exchange()
                .expectStatus()
                .isEqualTo(422)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.RESEARCH_TOO_FEW_PARTICIPANTS.uri().toString())
                .jsonPath("$.minPeople")
                .isEqualTo(FLOOR);
        assertThat(releasedIn(workspace)).isZero();
    }

    /**
     * The floor counts the subjects whose rows leave in the file (ADR 0141 decision 2: "after every filter"), not the
     * people who hold a grant. Here 20 people consent, but only 19 have a row in the window.
     */
    @Test
    void shouldRefuseNineteenParticipantsWithRowsWhenATwentiethOnlyHoldsAGrant() {
        createParticipants();
        recordResults(day, members.subList(0, FLOOR - 1));

        assertThatThrownBy(() -> service.release(workspaceId(), day, day, useUntil(), adminId()))
                .isInstanceOf(ResearchTooFewParticipantsException.class);
        assertThat(releasedIn(workspaceId())).isZero();
    }

    /**
     * ADR 0125 decision 14: the file carries no totals for the whole dataset. The file and the audit entry name the
     * configured minimum. The dataset here has one participant more, so that its size cannot pass for the minimum.
     */
    @Test
    void shouldKeepDatasetTotalsOutOfTheFileAndTheAudit() {
        createParticipants();
        Account oneMore = data.member(workspaceId());
        grant(oneMore, true);
        members.add(oneMore);
        recordResults(day, members);

        var released = service.release(workspaceId(), day, day, useUntil(), adminId());

        var refs = mapper.readTree(Objects.requireNonNull(jdbc.queryForObject(
                "SELECT refs::text FROM privacy_journal WHERE entry_id = ?", String.class, released.datasetId())));
        assertThat(Instant.parse(refs.path("windowFrom").asString()))
                .isEqualTo(day.atStartOfDay(ZoneOffset.UTC).toInstant());
        assertThat(Instant.parse(refs.path("windowTo").asString()))
                .isEqualTo(day.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant());
        var file = mapper.readTree(released.content());
        assertThat(file.path("participants").size()).isEqualTo(FLOOR + 1);
        assertThat(file.has("counts")).isFalse();
        assertThat(file.path("schemaVersion").asInt()).isEqualTo(3);
        assertThat(file.path("minimumParticipants").asInt()).isEqualTo(FLOOR);
        var details = mapper.readTree(jdbc.queryForObject(
                """
                SELECT details FROM auth_event WHERE workspace_id=? AND event_type='RESEARCH_DATASET_RELEASED'
                 AND CAST(details AS jsonb)->>'disclosureId'=?
                """, String.class, workspaceId(), released.datasetId().toString()));
        assertThat(details.propertyNames())
                .containsExactlyInAnyOrder("disclosureId", "schemaVersion", "minimumParticipants");
        assertThat(details.path("minimumParticipants").asInt()).isEqualTo(FLOOR);
    }

    private List<JsonNode> researchAuditDetails(UUID datasetId) {
        return jdbc.queryForList("""
                        SELECT details FROM auth_event WHERE workspace_id=? AND event_type='RESEARCH_REMOVAL_RECORDED'
                         AND CAST(details AS jsonb)->>'disclosureId'=? ORDER BY id
                        """, String.class, workspaceId(), datasetId.toString()).stream()
                .map(mapper::readTree)
                .toList();
    }

    private long releasedIn(long workspaceId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM research_disclosure WHERE workspace_id=?", Long.class, workspaceId));
    }

    /** Each caller asks each entry. No refusal carries a file, and none of them writes. */
    @Test
    void shouldRefuseEveryEntryToACallerWithoutTheOperatorsOwnFreshPasskey() {
        releaseDataset();
        withdraw();
        long before = researchAuditCount();
        String csrf = csrf();
        // The fixture participant owns this workspace but has only the USER instance role.
        var callers = List.of(
                new Refused("nobody", null, 401, false),
                new Refused("a workspace owner", token(course.account(), Instant.now()), 403, false),
                new Refused("an operator without a passkey", token(admin, null), 403, true),
                new Refused(
                        "an operator with an old passkey",
                        token(admin, Instant.now().minusSeconds(600)),
                        403,
                        true),
                new Refused("an installed client with a passkey claim", installedClientToken(), 403, true));

        assertAll(callers.stream()
                .flatMap(caller -> Stream.of(Entry.values())
                        .<Executable>map(entry -> () -> assertAll(caller.name() + " at " + entry, () -> {
                            var request = client.method(method(entry))
                                    .uri(path(entry))
                                    .contentType(MediaType.APPLICATION_JSON);
                            String token = caller.token();
                            if (token == null)
                                request.cookie("__Host-XSRF-TOKEN", csrf).header("X-XSRF-TOKEN", csrf);
                            else request.headers(h -> h.setBearerAuth(token));
                            var answer = send(entry, request)
                                    .expectStatus()
                                    .isEqualTo(caller.status())
                                    .expectHeader()
                                    .doesNotExist(HttpHeaders.CONTENT_DISPOSITION);
                            if (!caller.needsPasskey()) {
                                answer.expectBody(Void.class);
                                return;
                            }
                            answer.expectHeader()
                                    .value(
                                            HttpHeaders.CACHE_CONTROL,
                                            v -> assertThat(v).contains("no-store"))
                                    .expectBody()
                                    .jsonPath("$.type")
                                    .isEqualTo(
                                            ProblemType.PASSKEY_REQUIRED.uri().toString());
                        }))));
        assertUnchanged(before);
    }

    private record Refused(String name, @Nullable String token, int status, boolean needsPasskey) {}

    /** An issuer-signed token of an installed client that claims a fresh passkey. */
    private String installedClientToken() {
        Instant now = Instant.now();
        UUID sid = UUID.randomUUID();
        // Retain a real client-session parent for the native issued_jwt foreign key.
        jdbc.update(
                """
                INSERT INTO client_session(id,account_id,client_kind,client_id,session_expires_at,auth_time,created_at)
                VALUES (?,?,'BROWSER_EXTENSION','research-test-client',?,?,?)
                """, sid, adminId(), Timestamp.from(now.plusSeconds(3600)), Timestamp.from(now), Timestamp.from(now));
        return issuer.issueForClientSession(
                        adminId(),
                        new TokenConstraints(now.plusSeconds(3600), now, sid, now),
                        UUID.randomUUID().toString(),
                        null)
                .value();
    }

    @Test
    void shouldDownloadOnlyTheSelectedWorkspacesConsentedDataWithAnAtomicReceiptAndAudit() {
        createParticipants();
        recordResults(day, members);
        Account nonParticipant = data.member(workspaceId());
        grant(nonParticipant, false);
        var unconsented = data.result(
                new Scenario(course.workspace(), nonParticipant, course.practice(), course.item()),
                ResultOutcome.NOT_MET,
                day.atStartOfDay(ZoneOffset.UTC).toInstant().plusSeconds(60));
        Scenario other = data.scenario();
        grant(other.account(), true);
        var foreign = data.result(
                other,
                ResultOutcome.NOT_MET,
                day.atStartOfDay(ZoneOffset.UTC).toInstant().plusSeconds(60));

        var response = send(Entry.RELEASE, request(Entry.RELEASE, token(admin, Instant.now())))
                .expectStatus()
                .isOk()
                .expectHeader()
                .contentType(MediaType.APPLICATION_JSON)
                .expectHeader()
                .value(HttpHeaders.CACHE_CONTROL, v -> assertThat(v).contains("no-store", "private"))
                .expectHeader()
                .valueEquals(HttpHeaders.PRAGMA, "no-cache")
                .expectBody()
                .returnResult();
        byte[] bytes = Objects.requireNonNull(response.getResponseBody());
        ResearchDataset dataset = mapper.readValue(bytes, ResearchDataset.class);
        UUID datasetId = UUID.fromString(dataset.datasetId());
        assertThat(ContentDisposition.parse(Objects.requireNonNull(
                                response.getResponseHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION)))
                        .getFilename())
                .isEqualTo("hephaestus-research-" + datasetId + ".json");
        assertThat(dataset.schema()).isEqualTo(ResearchDataset.SCHEMA);
        assertThat(dataset.research())
                .isEqualTo(new ResearchDataset.Research("AET", ResearchConsentTestSupport.wordingVersion()));
        assertThat(dataset.results()).hasSize(FLOOR);
        assertThat(dataset.problems()).hasSize(FLOOR);
        assertThat(dataset.participants()).hasSize(FLOOR);
        assertThat(new String(bytes, StandardCharsets.UTF_8))
                .doesNotContain(
                        "The captured change supports this result.",
                        "Adjust the changed branch.",
                        unconsented.getId().toString(),
                        foreign.getId().toString(),
                        course.workspace().getWorkspaceSlug(),
                        other.workspace().getWorkspaceSlug());
        var receipt = disclosures.findById(datasetId).orElseThrow();
        assertThat(receipt.getWorkspaceId()).isEqualTo(workspaceId());
        assertThat(receipt.getCreatedByAccountId()).isEqualTo(adminId());
        assertThat(receipt.getContentSha256()).isEqualTo(ResearchDisclosureService.sha256(bytes));
        assertThat(subjects.findForDisclosure(workspaceId(), datasetId))
                .hasSize(FLOOR)
                .anySatisfy(s ->
                        assertThat(s.getAccountId()).isEqualTo(course.account().getId()));
        assertThat(auditCount(datasetId, "RESEARCH_DATASET_RELEASED")).isOne();
    }

    @Test
    void shouldRefuseOnlyTheDaysReservedByARecoveredRelease() {
        LocalDate reserved = day.minusDays(1);
        LocalDate earlier = day.minusDays(2);
        createParticipants();
        recordResults(earlier, members);
        recordResults(day, members);
        jdbc.update(
                "UPDATE workspace SET recovered_research_periods = ? WHERE id = ?",
                "{[" + reserved + "," + reserved.plusDays(1) + ")}",
                workspaceId());

        request(Entry.RELEASE, token(admin, Instant.now()))
                .bodyValue(release(Long.toString(workspaceId()), reserved, reserved))
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectHeader()
                .doesNotExist(HttpHeaders.CONTENT_DISPOSITION)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.RESEARCH_WINDOW_OVERLAP.uri().toString());
        assertThat(disclosureCount()).isZero();
        assertThat(researchAuditCount()).isZero();

        for (LocalDate free : List.of(earlier, day)) {
            request(Entry.RELEASE, token(admin, Instant.now()))
                    .bodyValue(release(Long.toString(workspaceId()), free, free))
                    .exchange()
                    .expectStatus()
                    .isOk();
        }
    }

    /** A journal entry without dates reserves every earlier day. The dataset file says which days it really covers. */
    @Test
    void shouldNarrowAnUndatedReservationToTheDaysOfTheMissingExport() {
        releaseDataset();
        day = day.minusDays(1);
        recordResults(day, members);
        LocalDate missing = day.minusDays(3);
        restoreReserved("{(," + day.plusDays(1) + ")}");
        send(Entry.RELEASE, request(Entry.RELEASE, token(admin, Instant.now())))
                .expectStatus()
                .isEqualTo(409);

        narrow(days(null, day), days(missing, missing)).expectStatus().isNoContent();

        assertThat(reservedPeriods()).isEqualTo("{[" + missing + "," + missing.plusDays(1) + ")}");
        assertThat(listedReservations())
                .satisfiesExactly(
                        withoutRecord -> {
                            assertThat(withoutRecord.has("datasetId")).isFalse();
                            assertThat(withoutRecord
                                            .path("days")
                                            .path("firstDay")
                                            .asString())
                                    .isEqualTo(missing.toString());
                            assertThat(withoutRecord
                                            .path("days")
                                            .path("lastDay")
                                            .asString())
                                    .isEqualTo(missing.toString());
                        },
                        recorded -> {
                            assertThat(recorded.path("datasetId").asString()).isEqualTo(existingDataset.toString());
                            assertThat(recorded.path("days").path("firstDay").asString())
                                    .isEqualTo(day.plusDays(1).toString());
                            assertThat(recorded.path("days").path("lastDay").asString())
                                    .isEqualTo(day.plusDays(1).toString());
                        });
        assertThat(reservedDaysAudits()).singleElement().satisfies(details -> {
            assertThat(details.path("before").path("firstDay").isNull()).isTrue();
            assertThat(details.path("before").path("lastDay").asString()).isEqualTo(day.toString());
            assertThat(details.path("after")).singleElement().satisfies(kept -> {
                assertThat(kept.path("firstDay").asString()).isEqualTo(missing.toString());
                assertThat(kept.path("lastDay").asString()).isEqualTo(missing.toString());
            });
        });
        send(Entry.RELEASE, request(Entry.RELEASE, token(admin, Instant.now())))
                .expectStatus()
                .isOk();
    }

    /** The period stays without a first day, so no earlier day becomes available. */
    @Test
    void shouldKeepTheBeginningOfAnUndatedPeriodWhenOnlyItsLastDayChanges() {
        LocalDate last = day.minusDays(4);
        restoreReserved("{(," + day.plusDays(1) + ")}");

        narrow(days(null, day), days(null, last)).expectStatus().isNoContent();

        assertThat(reservedPeriods()).isEqualTo("{(," + last.plusDays(1) + ")}");
        JsonNode days = listedReservations().getFirst().path("days");
        assertThat(days.has("firstDay")).isFalse();
        assertThat(days.path("lastDay").asString()).isEqualTo(last.toString());
        assertThat(reservedDaysAudits())
                .singleElement()
                .satisfies(details -> assertThat(
                                details.path("after").path(0).path("firstDay").isNull())
                        .isTrue());
    }

    @Test
    void shouldReleaseOneReservedPeriodAndReserveItAgain() {
        LocalDate other = day.minusDays(10);
        String both = "{[" + other + "," + other.plusDays(1) + "),[" + day.minusDays(2) + "," + day.minusDays(1) + ")}";
        restoreReserved(both);

        narrow(days(other, other)).expectStatus().isNoContent();
        assertThat(reservedPeriods()).isEqualTo("{[" + day.minusDays(2) + "," + day.minusDays(1) + ")}");
        // The same request again: another admin, or a lost answer, already made these days available.
        narrow(days(other, other)).expectStatus().isEqualTo(409);

        request(Entry.RESERVE, token(admin, Instant.now()))
                .bodyValue(new ReserveResearchDaysDTO(Long.toString(workspaceId()), days(other, other)))
                .exchange()
                .expectStatus()
                .isNoContent();
        assertThat(reservedPeriods()).isEqualTo(both);
        assertThat(reservedDaysAudits())
                .hasSize(2)
                .satisfiesExactly(
                        released -> assertThat(released.path("after")).isEmpty(),
                        reserved -> assertThat(reserved.path("before").isNull()).isTrue());
    }

    /** A release without dates reserves the day after it, so a period can end tomorrow. */
    @Test
    void shouldReleaseAndReserveAPeriodThatEndsTomorrow() {
        LocalDate tomorrow = LocalDate.now(ZoneOffset.UTC).plusDays(1);
        restoreReserved("{(," + tomorrow.plusDays(1) + ")}");

        narrow(days(null, tomorrow)).expectStatus().isNoContent();
        request(Entry.RESERVE, token(admin, Instant.now()))
                .bodyValue(new ReserveResearchDaysDTO(Long.toString(workspaceId()), days(null, tomorrow)))
                .exchange()
                .expectStatus()
                .isNoContent();

        assertThat(reservedPeriods()).isEqualTo("{(," + tomorrow.plusDays(1) + ")}");
    }

    /** Reservations merge, so one period can hold several missing exports. One change keeps the days of each. */
    @Test
    void shouldKeepTheDaysOfEachMissingExportInOneChange() {
        LocalDate first = day.minusDays(9);
        LocalDate second = day.minusDays(4);
        restoreReserved("{(," + day.plusDays(1) + ")}");

        narrow(days(null, day), days(second, second.plusDays(1)), days(first, first))
                .expectStatus()
                .isNoContent();

        assertThat(reservedPeriods())
                .isEqualTo("{[" + first + "," + first.plusDays(1) + "),[" + second + "," + second.plusDays(2) + ")}");
        assertThat(reservedDaysAudits())
                .singleElement()
                .satisfies(details -> assertThat(details.path("after")).hasSize(2));
    }

    /** Only days without an export record can become available. The export's own days stay used. */
    @Test
    void shouldNeverFreeTheDaysOfARecordedExport() {
        releaseDataset();
        narrow(days(day, day)).expectStatus().isEqualTo(409);
        restoreReserved("{[" + day + "," + day.plusDays(1) + ")}");
        narrow(days(day, day)).expectStatus().isNoContent();

        send(Entry.RELEASE, request(Entry.RELEASE, token(admin, Instant.now())))
                .expectStatus()
                .isEqualTo(409);
        assertThat(disclosureCount()).isOne();
    }

    /** The dataset reader refuses a window that ends tomorrow, so only the check before it can answer 409. */
    @Test
    void shouldSayThatDaysAreReservedBeforeItReadsTheDataset() {
        LocalDate tomorrow = LocalDate.now(ZoneOffset.UTC).plusDays(1);
        restoreReserved("{[" + tomorrow + "," + tomorrow.plusDays(1) + ")}");

        request(Entry.RELEASE, token(admin, Instant.now()))
                .bodyValue(new ReleaseResearchDatasetDTO(Long.toString(workspaceId()), tomorrow, tomorrow, useUntil()))
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.RESEARCH_WINDOW_OVERLAP.uri().toString());
    }

    @Test
    void shouldRefuseReservedDaysThatAreMalformedOrReachOutsideThePeriod() {
        String reserved = "{[" + day.minusDays(5) + "," + day.minusDays(1) + ")}";
        restoreReserved(reserved);
        var period = days(day.minusDays(5), day.minusDays(2));
        LocalDate today = LocalDate.now(ZoneOffset.UTC);

        for (var keep : List.of(
                days(day.minusDays(6), day.minusDays(2)),
                days(day.minusDays(5), day.minusDays(1)),
                days(null, day.minusDays(2)),
                period,
                days(day.minusDays(2), day.minusDays(5)))) {
            narrow(period, keep).expectStatus().isBadRequest();
        }
        // Together the parts are the whole period, so nothing would become available.
        narrow(period, days(day.minusDays(3), day.minusDays(2)), days(day.minusDays(5), day.minusDays(4)))
                .expectStatus()
                .isBadRequest();
        narrow(
                        period,
                        Collections.nCopies(101, days(day.minusDays(5), day.minusDays(5)))
                                .toArray(ResearchDaysDTO[]::new))
                .expectStatus()
                .isBadRequest();
        for (var invalid : List.of(
                days(day, day.minusDays(1)),
                days(day, today.plusDays(2)),
                days(null, LocalDate.EPOCH.minusDays(1)),
                days(null, LocalDate.MAX),
                days(LocalDate.MIN, day))) {
            narrow(invalid).expectStatus().isBadRequest();
            request(Entry.RESERVE, token(admin, Instant.now()))
                    .bodyValue(new ReserveResearchDaysDTO(Long.toString(workspaceId()), invalid))
                    .exchange()
                    .expectStatus()
                    .isBadRequest();
        }
        // An absent list is not an instruction to make every day available.
        request(Entry.NARROW, token(admin, Instant.now()))
                .bodyValue(Map.of(
                        "workspaceId",
                        Long.toString(workspaceId()),
                        "reserved",
                        Map.of(
                                "firstDay",
                                day.minusDays(5).toString(),
                                "lastDay",
                                day.minusDays(2).toString())))
                .exchange()
                .expectStatus()
                .isBadRequest();
        request(Entry.RESERVE, token(admin, Instant.now()))
                .bodyValue(Map.of("workspaceId", Long.toString(workspaceId()), "days", Map.of()))
                .exchange()
                .expectStatus()
                .isBadRequest();
        request(Entry.RESERVE, token(admin, Instant.now()))
                .bodyValue(new ReserveResearchDaysDTO(Long.toString(Long.MAX_VALUE), days(day, day)))
                .exchange()
                .expectStatus()
                .isNotFound();
        assertThat(reservedPeriods()).isEqualTo(reserved);
        assertThat(reservedDaysAudits()).isEmpty();
    }

    @Test
    void shouldRequireCsrfForAFreshCookieSessionAndAllowTheProtectedDownload() {
        createParticipants();
        recordResults(day, members);
        String token = token(admin, Instant.now());
        var noCsrf = client.post()
                .uri(BASE)
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.COOKIE, cookieName + "=" + token);
        send(Entry.RELEASE, noCsrf).expectStatus().isForbidden().expectBody(Void.class);
        assertThat(disclosureCount()).isZero();

        String csrf = csrf();
        var protectedRequest = client.post()
                .uri(BASE)
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.COOKIE, cookieName + "=" + token + "; __Host-XSRF-TOKEN=" + csrf)
                .header("X-XSRF-TOKEN", csrf);
        send(Entry.RELEASE, protectedRequest)
                .expectStatus()
                .isOk()
                .expectHeader()
                .value(HttpHeaders.CONTENT_DISPOSITION, v -> assertThat(v).contains("attachment"))
                .expectBody(byte[].class);
        assertThat(disclosureCount()).isOne();
    }

    @Test
    void shouldDetectRemovalsOnlyByPostThenRecordTheOperatorsAttestations() {
        releaseDataset();
        withdraw();
        String fresh = token(admin, Instant.now());
        client.get()
                .uri(BASE + "/removal-checks")
                .headers(h -> h.setBearerAuth(fresh))
                .exchange()
                .expectStatus()
                .isEqualTo(405)
                .expectBody(Void.class);
        assertThat(subjects.findForDisclosure(workspaceId(), existingDataset))
                .allSatisfy(subject -> assertThat(subject.getRemovalReason()).isNull());

        // The answer names every open dataset of the instance.
        String own = "$[?(@.datasetId == '" + existingDataset + "')]";
        send(Entry.CHECK_REMOVALS, request(Entry.CHECK_REMOVALS, fresh))
                .expectStatus()
                .isOk()
                .expectHeader()
                .value(HttpHeaders.CACHE_CONTROL, v -> assertThat(v).contains("no-store", "private"))
                .expectBody()
                .jsonPath(own + ".workspaceId")
                .isEqualTo(Long.toString(workspaceId()))
                .jsonPath(own + ".removals[0].participantKey")
                .isEqualTo(participantKey)
                .jsonPath(own + ".removals[0].reason")
                .isEqualTo("CONSENT_WITHDRAWN")
                .jsonPath(own + ".removals[0].accountId")
                .doesNotExist()
                .jsonPath(own + ".removals[0].grantDecisionId")
                .doesNotExist();

        // One unknown key refuses the whole receipt.
        request(Entry.RECORD_REMOVED, fresh)
                .bodyValue(new RecordResearchRemovalsDTO(List.of(participantKey, "not-a-participant")))
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody(Void.class);
        assertThat(subjects.findForDisclosure(workspaceId(), existingDataset))
                .allSatisfy(subject -> assertThat(subject.getRemovedAt()).isNull());
        assertThat(researchAuditDetails(existingDataset)).isEmpty();

        send(Entry.RECORD_REMOVED, request(Entry.RECORD_REMOVED, fresh))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.recorded")
                .isEqualTo(1);
        var removed = subjects.findForDisclosure(workspaceId(), existingDataset).stream()
                .filter(subject -> participantKey.equals(subject.getParticipantKey()))
                .findFirst()
                .orElseThrow();
        assertThat(removed.getRemovedAt()).isNotNull();
        assertThat(removed.getAccountId()).isNull();
        assertThat(removed.getGrantDecisionId()).isNull();
        // ADR 0125 decision 14: the staff audit says neither how many people a removal concerned nor how many a closed
        // dataset held, because two closures of overlapping windows could be subtracted.
        assertThat(researchAuditDetails(existingDataset)).singleElement().satisfies(entry -> {
            assertThat(entry.propertyNames()).containsExactlyInAnyOrder("disclosureId", "closure");
            assertThat(entry.path("closure").isNull()).isTrue();
        });

        send(Entry.CLOSE, request(Entry.CLOSE, fresh))
                .expectStatus()
                .isNoContent()
                .expectHeader()
                .value(HttpHeaders.CACHE_CONTROL, v -> assertThat(v).contains("no-store", "private"))
                .expectBody(Void.class);
        assertThat(disclosures.findById(existingDataset).orElseThrow().getClosure())
                .isEqualTo(ResearchDisclosure.Closure.DESTROYED);
        assertThat(subjects.findForDisclosure(workspaceId(), existingDataset)).isEmpty();
        assertThat(researchAuditDetails(existingDataset))
                .hasSize(2)
                .allSatisfy(
                        entry -> assertThat(entry.propertyNames()).containsExactlyInAnyOrder("disclosureId", "closure"))
                .last()
                .satisfies(entry -> assertThat(entry.path("closure").asString()).isEqualTo("DESTROYED"));
        send(Entry.CLOSE, request(Entry.CLOSE, fresh))
                .expectStatus()
                .isEqualTo(409)
                .expectBody(Void.class);
        assertThat(auditCount(existingDataset, "RESEARCH_REMOVAL_RECORDED")).isEqualTo(2);
    }

    @Test
    void shouldRefuseARequestThatNamesNoReleasableDataWithoutAnAttachmentOrAWrite() {
        releaseDataset();
        String fresh = token(admin, Instant.now());
        String here = Long.toString(workspaceId());
        long before = researchAuditCount();

        assertAll(
                () -> refuse("workspace 0", fresh, Entry.RELEASE, release("0", day, day), 400),
                () -> refuse("a negative workspace", fresh, Entry.RELEASE, release("-1", day, day), 400),
                () -> refuse(
                        "a workspace that is no number", fresh, Entry.RELEASE, release("not-an-id", day, day), 400),
                () -> refuse(
                        "a workspace past a long", fresh, Entry.RELEASE, release("9999999999999999999", day, day), 400),
                () -> refuse(
                        "a missing workspace",
                        fresh,
                        Entry.RELEASE,
                        release(Long.toString(Long.MAX_VALUE), day, day),
                        404),
                () -> refuse(
                        "a window that ends before it starts",
                        fresh,
                        Entry.RELEASE,
                        release(here, day, day.minusDays(1)),
                        400),
                () -> refuse(
                                "a window that overlaps a release",
                                fresh,
                                Entry.RELEASE,
                                release(here, day.minusDays(1), day.plusDays(1)),
                                409)
                        .jsonPath("$.type")
                        .isEqualTo(ProblemType.RESEARCH_WINDOW_OVERLAP.uri().toString()),
                () -> refuse("an unknown closure", fresh, Entry.CLOSE, Map.of("closure", "NOT_A_CLOSURE"), 400),
                () -> refuse(
                        "an empty removal receipt",
                        fresh,
                        Entry.RECORD_REMOVED,
                        new RecordResearchRemovalsDTO(List.of()),
                        400));

        assertUnchanged(before);
    }

    private WebTestClient.BodyContentSpec refuse(String request, String token, Entry entry, Object body, int status) {
        var answer = request(entry, token)
                .bodyValue(body)
                .exchange()
                .expectHeader()
                .doesNotExist(HttpHeaders.CONTENT_DISPOSITION)
                .expectBody();
        assertThat(answer.returnResult().getStatus().value()).as(request).isEqualTo(status);
        return answer;
    }

    private static ReleaseResearchDatasetDTO release(String workspace, LocalDate from, LocalDate to) {
        return new ReleaseResearchDatasetDTO(workspace, from, to, useUntil());
    }

    private WebTestClient.RequestBodySpec request(Entry entry, String token) {
        return client.method(method(entry))
                .uri(path(entry))
                .contentType(MediaType.APPLICATION_JSON)
                .headers(h -> h.setBearerAuth(token));
    }

    private WebTestClient.ResponseSpec send(Entry entry, WebTestClient.RequestBodySpec request) {
        return switch (entry) {
            case RELEASE ->
                request.bodyValue(new ReleaseResearchDatasetDTO(Long.toString(workspaceId()), day, day, useUntil()))
                        .exchange();
            case CHECK_REMOVALS, LIST_RESERVED -> request.exchange();
            case RESERVE ->
                request.bodyValue(new ReserveResearchDaysDTO(Long.toString(workspaceId()), days(day, day)))
                        .exchange();
            case NARROW ->
                request.bodyValue(new NarrowResearchReservedDaysDTO(
                                Long.toString(workspaceId()), days(day, day), List.of()))
                        .exchange();
            case RECORD_REMOVED ->
                request.bodyValue(new RecordResearchRemovalsDTO(List.of(participantKey)))
                        .exchange();
            case CLOSE ->
                request.bodyValue(new CloseResearchDisclosureDTO(ResearchDisclosure.Closure.DESTROYED))
                        .exchange();
        };
    }

    private String path(Entry entry) {
        return switch (entry) {
            case RELEASE -> BASE;
            case CHECK_REMOVALS -> BASE + "/removal-checks";
            case RECORD_REMOVED -> BASE + "/" + existingDataset + "/removal-receipts";
            case CLOSE -> BASE + "/" + existingDataset + "/closure";
            case LIST_RESERVED, RESERVE -> BASE + "/reserved-days";
            case NARROW -> BASE + "/reserved-days/narrowing";
        };
    }

    private static HttpMethod method(Entry entry) {
        return entry == Entry.LIST_RESERVED ? HttpMethod.GET : HttpMethod.POST;
    }

    private static ResearchDaysDTO days(@Nullable LocalDate first, LocalDate last) {
        return new ResearchDaysDTO(first, last);
    }

    private @Nullable String reservedPeriods() {
        return jdbc.queryForObject(
                "SELECT recovered_research_periods FROM workspace WHERE id = ?", String.class, workspaceId());
    }

    private void restoreReserved(String periods) {
        jdbc.update("UPDATE workspace SET recovered_research_periods = ? WHERE id = ?", periods, workspaceId());
    }

    private WebTestClient.ResponseSpec narrow(ResearchDaysDTO reserved, ResearchDaysDTO... keep) {
        return request(Entry.NARROW, token(admin, Instant.now()))
                .bodyValue(new NarrowResearchReservedDaysDTO(Long.toString(workspaceId()), reserved, List.of(keep)))
                .exchange();
    }

    /** What the answer says of the test's workspace: it names the reserved days of the whole instance. */
    private List<JsonNode> listedReservations() {
        byte[] answer = send(Entry.LIST_RESERVED, request(Entry.LIST_RESERVED, token(admin, Instant.now())))
                .expectStatus()
                .isOk()
                .expectHeader()
                .value(HttpHeaders.CACHE_CONTROL, v -> assertThat(v).contains("no-store", "private"))
                .expectBody()
                .returnResult()
                .getResponseBody();
        return mapper.readTree(Objects.requireNonNull(answer))
                .valueStream()
                .filter(row -> Long.toString(workspaceId())
                        .equals(row.path("workspaceId").asString()))
                .toList();
    }

    private List<JsonNode> reservedDaysAudits() {
        return jdbc
                .queryForList(
                        "SELECT details FROM auth_event WHERE workspace_id=? AND acting_account_id=?"
                                + " AND event_type='RESEARCH_RESERVED_DAYS_CHANGED' ORDER BY id",
                        String.class,
                        workspaceId(),
                        adminId())
                .stream()
                .map(mapper::readTree)
                .toList();
    }

    private String token(Account account, @Nullable Instant proof) {
        Instant now = Instant.now();
        return issuer.issue(
                        Objects.requireNonNull(account.getId()),
                        new TokenConstraints(now.plus(Duration.ofHours(1)), now, null, proof),
                        null)
                .value();
    }

    private String csrf() {
        return Objects.requireNonNull(client.get()
                        .uri("/identity-providers")
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .returnResult(Void.class)
                        .getResponseCookies()
                        .getFirst("__Host-XSRF-TOKEN"))
                .getValue();
    }

    private void grant(Account account, boolean agreed) {
        consent.completeFirstLogin(
                Objects.requireNonNull(account.getId()),
                new ConsentService.FirstLoginConsentDTO(
                        ResearchConsentTestSupport.wordingVersion(), true, agreed, "AET"));
    }

    private void withdraw() {
        consent.setResearchParticipation(
                Objects.requireNonNull(course.account().getId()),
                new ConsentService.ResearchConsentDTO(ResearchConsentTestSupport.wordingVersion(), false, "AET"));
    }

    private long workspaceId() {
        return Objects.requireNonNull(course.workspace().getId());
    }

    private long adminId() {
        return Objects.requireNonNull(admin.getId());
    }

    private static Instant useUntil() {
        return Instant.now().plus(30, ChronoUnit.DAYS);
    }

    private long disclosureCount() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM research_disclosure WHERE workspace_id=?", Long.class, workspaceId()));
    }

    private long researchAuditCount() {
        return Objects.requireNonNull(jdbc.queryForObject("""
                SELECT count(*) FROM auth_event WHERE workspace_id=?
                 AND event_type IN ('RESEARCH_DATASET_RELEASED','RESEARCH_REMOVAL_RECORDED','RESEARCH_RESERVED_DAYS_CHANGED')
                """, Long.class, workspaceId()));
    }

    private long auditCount(UUID datasetId, String type) {
        return Objects.requireNonNull(jdbc.queryForObject("""
                SELECT count(*) FROM auth_event WHERE workspace_id=? AND event_type=?
                 AND CAST(details AS jsonb)->>'disclosureId'=?
                """, Long.class, workspaceId(), type, datasetId.toString()));
    }

    private void assertUnchanged(long researchAudits) {
        assertThat(disclosureCount()).isOne();
        assertThat(researchAuditCount()).isEqualTo(researchAudits);
        assertThat(disclosures.findById(existingDataset).orElseThrow().isClosed())
                .isFalse();
        assertThat(subjects.findForDisclosure(workspaceId(), existingDataset))
                .hasSize(FLOOR)
                .allSatisfy(s -> {
                    assertThat(s.getRemovalReason()).isNull();
                    assertThat(s.getRemovedAt()).isNull();
                    assertThat(s.getAccountId()).isNotNull();
                })
                .anySatisfy(s ->
                        assertThat(s.getAccountId()).isEqualTo(course.account().getId()));
    }
}
