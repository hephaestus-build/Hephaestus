package de.tum.cit.aet.hephaestus.evaluation.studies;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.consent.ConsentService;
import de.tum.cit.aet.hephaestus.accounts.privacy.consent.ResearchConsentTestSupport;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.sessions.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.evaluation.studies.ResearchDisclosureController.CloseResearchDisclosureDTO;
import de.tum.cit.aet.hephaestus.evaluation.studies.ResearchDisclosureController.NarrowResearchReservedDaysDTO;
import de.tum.cit.aet.hephaestus.evaluation.studies.ResearchDisclosureController.RecordResearchRemovalsDTO;
import de.tum.cit.aet.hephaestus.evaluation.studies.ResearchDisclosureController.ReleaseResearchDatasetDTO;
import de.tum.cit.aet.hephaestus.evaluation.studies.ResearchDisclosureController.ResearchDaysDTO;
import de.tum.cit.aet.hephaestus.evaluation.studies.ResearchDisclosureController.ReserveResearchDaysDTO;
import de.tum.cit.aet.hephaestus.learning.spi.PracticeKind;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.PersonalSpaceFixtures;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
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
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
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
    private PracticeVersionService versions;

    @Autowired
    private ResearchDisclosureRepository disclosures;

    @Autowired
    private ResearchDisclosureSubjectRepository subjects;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private JsonMapper mapper;

    @Value("${hephaestus.auth.cookie-name:__Host-HEPHAESTUS_AT}")
    private String cookieName;

    private Scenario course;
    private Account admin;
    private LocalDate day;
    private UUID existingDataset;
    private String participantKey;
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
        grant(course.account(), true);
        Instant recorded = Instant.now().minus(2, ChronoUnit.DAYS);
        day = recorded.atOffset(ZoneOffset.UTC).toLocalDate();
        data.check(course, CheckOutcome.NOT_MET, recorded);
        // The course account and FLOOR - 1 more consenting members: the smallest dataset a release may hold.
        for (int i = 1; i < FLOOR; i++) {
            Account member = data.member(workspaceId());
            members.add(member);
            grant(member, true);
            data.check(forPractice(member), CheckOutcome.NOT_MET, recorded);
        }

        var released = service.release(workspaceId(), day, day, useUntil(), adminId());
        existingDataset = released.datasetId();
        participantKey = subjects.findForDisclosure(workspaceId(), existingDataset).stream()
                .filter(subject ->
                        Objects.equals(subject.getAccountId(), course.account().getId()))
                .findFirst()
                .orElseThrow()
                .getParticipantKey();
    }

    /** A second release needs its own day, including for the HTTP success paths. */
    private void prepareAdjacentDay() {
        day = day.minusDays(1);
        Instant recorded = day.atStartOfDay(ZoneOffset.UTC).toInstant().plusSeconds(60);
        data.check(forPractice(course.account()), CheckOutcome.NOT_MET, recorded);
        for (var member : members) {
            data.check(forPractice(member), CheckOutcome.NOT_MET, recorded);
        }
    }

    private Scenario forPractice(Account developer) {
        var practice = versions.create(new PracticeVersionService.NewPractice(
                course.workspace().getId(),
                "research-" + UUID.randomUUID(),
                PracticeKind.of(course.item().getKind()),
                DefinitionTestFixtures.definition(),
                null,
                0,
                developer.getId()));
        return new Scenario(course.workspace(), developer, practice, course.item());
    }

    /**
     * ADR 0141 decision 2: a dataset has at least 20 participants. Below that floor a release is refused with
     * {@code research-too-few-participants}, and nothing is recorded.
     */
    @Test
    void shouldRefuseAReleaseBelowTheMinimumOfTwentyParticipants() {
        Scenario small = data.scenario();
        grant(small.account(), true);
        data.check(
                small,
                CheckOutcome.NOT_MET,
                day.atStartOfDay(ZoneOffset.UTC).toInstant().plusSeconds(60));
        long workspace = Objects.requireNonNull(small.workspace().getId());

        assertThatThrownBy(() -> service.release(workspace, day, day, useUntil(), adminId()))
                .isInstanceOfSatisfying(ErrorResponseException.class, refused -> {
                    assertThat(refused.getBody().getType()).isEqualTo(ProblemType.RESEARCH_TOO_FEW_PARTICIPANTS.uri());
                    assertThat(refused.getBody().getDetail())
                            .isEqualTo(
                                    "After every filter, it has 1 of 20 participants that a research dataset needs, so"
                                            + " nothing was exported.");
                });
        request(Entry.RELEASE, token(admin, Instant.now()))
                .bodyValue(new ReleaseResearchDatasetDTO(Long.toString(workspace), day, day, useUntil()))
                .exchange()
                .expectStatus()
                .isEqualTo(422)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.RESEARCH_TOO_FEW_PARTICIPANTS.uri().toString())
                .jsonPath("$.people")
                .isEqualTo(1)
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
        Instant other =
                day.minusDays(3).atStartOfDay(ZoneOffset.UTC).toInstant().plusSeconds(60);
        LocalDate otherDay = day.minusDays(3);
        data.check(forPractice(course.account()), CheckOutcome.NOT_MET, other);
        for (Account member : members.subList(0, FLOOR - 2)) {
            data.check(forPractice(member), CheckOutcome.NOT_MET, other);
        }
        long before = releasedIn(workspaceId());

        assertThatThrownBy(() -> service.release(workspaceId(), otherDay, otherDay, useUntil(), adminId()))
                .isInstanceOf(ResearchTooFewParticipantsException.class);
        assertThat(releasedIn(workspaceId())).isEqualTo(before);
    }

    /**
     * ADR 0125 decision 14: the file carries no totals for the whole dataset. The file and the audit entry name the
     * configured minimum. The dataset here has one participant more, so that its size cannot pass for the minimum.
     */
    @Test
    void shouldKeepDatasetTotalsOutOfTheFileAndTheAudit() {
        prepareAdjacentDay();
        Account oneMore = data.member(workspaceId());
        grant(oneMore, true);
        data.check(
                forPractice(oneMore),
                CheckOutcome.NOT_MET,
                day.atStartOfDay(ZoneOffset.UTC).toInstant().plusSeconds(60));

        var released = service.release(workspaceId(), day, day, useUntil(), adminId());

        var refs = mapper.readTree(Objects.requireNonNull(fixtureRows.queryForObject(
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
        var details = mapper.readTree(fixtureRows.queryForObject(
                """
                SELECT details FROM auth_event WHERE workspace_id=? AND event_type='RESEARCH_DATASET_RELEASED'
                 AND CAST(details AS jsonb)->>'disclosureId'=?
                """, String.class, workspaceId(), released.datasetId().toString()));
        assertThat(details.propertyNames())
                .containsExactlyInAnyOrder("disclosureId", "schemaVersion", "minimumParticipants");
        assertThat(details.path("minimumParticipants").asInt()).isEqualTo(FLOOR);
    }

    /**
     * ADR 0125 decision 14: the staff audit carries no figure of fewer than 5 people. Recording the removal of one
     * participant must not write that the removal concerned one person.
     */
    @Test
    void shouldAuditARemovalWithoutCountingThePeopleItConcerns() {
        withdraw();
        assertThat(service.removalManifest())
                .anySatisfy(open -> assertThat(open.removals()).isNotEmpty());

        assertThat(service.recordRemoved(existingDataset, List.of(participantKey), adminId()))
                .isOne();

        var details = researchAuditDetails(existingDataset);
        assertThat(details).singleElement().satisfies(entry -> {
            assertThat(entry.propertyNames()).containsExactlyInAnyOrder("disclosureId", "closure");
            assertThat(entry.path("closure").isNull()).isTrue();
        });
    }

    /**
     * ADR 0125 decision 14: closing a dataset must not audit its exact number of participants, which two closures of
     * overlapping windows could subtract.
     */
    @Test
    void shouldAuditAClosureWithoutTheDatasetsExactParticipantTotal() {
        service.close(existingDataset, ResearchDisclosure.Closure.DESTROYED, adminId());

        var details = researchAuditDetails(existingDataset);
        assertThat(details).singleElement().satisfies(entry -> {
            assertThat(entry.propertyNames()).containsExactlyInAnyOrder("disclosureId", "closure");
            assertThat(entry.path("closure").asString()).isEqualTo("DESTROYED");
        });
    }

    private List<JsonNode> researchAuditDetails(UUID datasetId) {
        return fixtureRows.queryForList("""
                        SELECT details FROM auth_event WHERE workspace_id=? AND event_type='RESEARCH_REMOVAL_RECORDED'
                         AND CAST(details AS jsonb)->>'disclosureId'=?
                        """, String.class, workspaceId(), datasetId.toString()).stream()
                .map(mapper::readTree)
                .toList();
    }

    private long releasedIn(long workspaceId) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT count(*) FROM research_disclosure WHERE workspace_id=?", Long.class, workspaceId));
    }

    @ParameterizedTest
    @EnumSource(Entry.class)
    void shouldRequireTheOperatorsOwnFreshPasskeyOnEveryEntry(Entry entry) {
        withdraw();
        long before = researchAuditCount();
        for (String token :
                List.of(token(admin, null), token(admin, Instant.now().minusSeconds(600)))) {
            send(entry, request(entry, token))
                    .expectStatus()
                    .isForbidden()
                    .expectHeader()
                    .doesNotExist(HttpHeaders.CONTENT_DISPOSITION)
                    .expectHeader()
                    .value(HttpHeaders.CACHE_CONTROL, v -> assertThat(v).contains("no-store"))
                    .expectBody()
                    .jsonPath("$.type")
                    .isEqualTo(ProblemType.PASSKEY_REQUIRED.uri().toString());
        }
        assertUnchanged(before);
    }

    @ParameterizedTest
    @EnumSource(Entry.class)
    void shouldRejectAnUnauthenticatedCallerBeforeAnyResearchWrite(Entry entry) {
        withdraw();
        long before = researchAuditCount();
        String csrf = csrf();
        send(
                        entry,
                        client.method(method(entry))
                                .uri(path(entry))
                                .contentType(MediaType.APPLICATION_JSON)
                                .cookie("__Host-XSRF-TOKEN", csrf)
                                .header("X-XSRF-TOKEN", csrf))
                .expectStatus()
                .isUnauthorized()
                .expectHeader()
                .doesNotExist(HttpHeaders.CONTENT_DISPOSITION)
                .expectBody(Void.class);
        assertUnchanged(before);
    }

    @ParameterizedTest
    @EnumSource(Entry.class)
    void shouldRejectAWorkspaceOwnerWhoIsNotAnInstanceAdmin(Entry entry) {
        withdraw();
        long before = researchAuditCount();
        // The fixture participant owns this workspace but has only the USER instance role.
        send(entry, request(entry, token(course.account(), Instant.now())))
                .expectStatus()
                .isForbidden()
                .expectHeader()
                .doesNotExist(HttpHeaders.CONTENT_DISPOSITION)
                .expectBody(Void.class);
        assertUnchanged(before);
    }

    @ParameterizedTest
    @EnumSource(Entry.class)
    void shouldRejectAnInstalledClientEvenWithAnIssuerSignedPasskeyClaim(Entry entry) {
        withdraw();
        long before = researchAuditCount();
        Instant now = Instant.now();
        UUID sid = UUID.randomUUID();
        // Retain a real client-session parent for the native issued_jwt foreign key.
        fixtureRows.update(
                """
                INSERT INTO client_session(id,account_id,client_kind,client_id,session_expires_at,auth_time,created_at)
                VALUES (?,?,'BROWSER_EXTENSION','research-test-client',?,?,?)
                """, sid, adminId(), Timestamp.from(now.plusSeconds(3600)), Timestamp.from(now), Timestamp.from(now));
        String installed = issuer.issueForClientSession(
                        adminId(), new TokenConstraints(now.plusSeconds(3600), now, sid, now), "a".repeat(64), null)
                .value();
        send(entry, request(entry, installed))
                .expectStatus()
                .isForbidden()
                .expectHeader()
                .doesNotExist(HttpHeaders.CONTENT_DISPOSITION)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.PASSKEY_REQUIRED.uri().toString());
        assertUnchanged(before);
    }

    @Test
    void shouldDownloadOnlyTheSelectedWorkspacesConsentedDataWithAnAtomicReceiptAndAudit() {
        prepareAdjacentDay();
        Account nonParticipant = data.member(workspaceId());
        grant(nonParticipant, false);
        var unconsented = data.check(
                new Scenario(course.workspace(), nonParticipant, course.practice(), course.item()),
                CheckOutcome.NOT_MET,
                day.atStartOfDay(ZoneOffset.UTC).toInstant().plusSeconds(60));
        Scenario other = data.scenario();
        grant(other.account(), true);
        var foreign = data.check(
                other,
                CheckOutcome.NOT_MET,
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
        assertThat(dataset.checks()).hasSize(FLOOR);
        assertThat(dataset.problems()).hasSize(FLOOR);
        assertThat(dataset.participants()).hasSize(FLOOR);
        assertThat(new String(bytes, StandardCharsets.UTF_8))
                .doesNotContain(
                        "The captured change supports this check.",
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
        prepareAdjacentDay();
        LocalDate after = day;
        prepareAdjacentDay();
        long before = researchAuditCount();
        fixtureRows.update(
                "UPDATE workspace SET recovered_research_periods = CAST(? AS datemultirange) WHERE id = ?",
                "{[" + day + "," + day.plusDays(1) + ")}",
                workspaceId());

        send(Entry.RELEASE, request(Entry.RELEASE, token(admin, Instant.now())))
                .expectStatus()
                .isEqualTo(409)
                .expectHeader()
                .doesNotExist(HttpHeaders.CONTENT_DISPOSITION)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.RESEARCH_WINDOW_OVERLAP.uri().toString());
        assertUnchanged(before);

        prepareAdjacentDay();
        send(Entry.RELEASE, request(Entry.RELEASE, token(admin, Instant.now())))
                .expectStatus()
                .isOk();

        day = after;
        send(Entry.RELEASE, request(Entry.RELEASE, token(admin, Instant.now())))
                .expectStatus()
                .isOk();
    }

    /** A journal entry without dates reserves every earlier day. The dataset file says which days it really covers. */
    @Test
    void shouldNarrowAnUndatedReservationToTheDaysOfTheMissingExport() {
        prepareAdjacentDay();
        LocalDate missing = day.minusDays(3);
        restoreReserved("{(," + day.plusDays(1) + ")}");
        send(Entry.RELEASE, request(Entry.RELEASE, token(admin, Instant.now())))
                .expectStatus()
                .isEqualTo(409);

        narrow(days(null, day), days(missing, missing)).expectStatus().isNoContent();

        assertThat(reservedPeriods()).isEqualTo("{[" + missing + "," + missing.plusDays(1) + ")}");
        send(Entry.LIST_RESERVED, request(Entry.LIST_RESERVED, token(admin, Instant.now())))
                .expectStatus()
                .isOk()
                .expectHeader()
                .value(HttpHeaders.CACHE_CONTROL, v -> assertThat(v).contains("no-store", "private"))
                .expectBody()
                .jsonPath("$.length()")
                .isEqualTo(2)
                .jsonPath("$[0].workspaceId")
                .isEqualTo(Long.toString(workspaceId()))
                .jsonPath("$[0].datasetId")
                .doesNotHaveJsonPath()
                .jsonPath("$[0].days.firstDay")
                .isEqualTo(missing.toString())
                .jsonPath("$[0].days.lastDay")
                .isEqualTo(missing.toString())
                .jsonPath("$[1].datasetId")
                .isEqualTo(existingDataset.toString())
                .jsonPath("$[1].days.firstDay")
                .isEqualTo(day.plusDays(1).toString())
                .jsonPath("$[1].days.lastDay")
                .isEqualTo(day.plusDays(1).toString());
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
        send(Entry.LIST_RESERVED, request(Entry.LIST_RESERVED, token(admin, Instant.now())))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[0].days.firstDay")
                .doesNotHaveJsonPath()
                .jsonPath("$[0].days.lastDay")
                .isEqualTo(last.toString());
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
    void shouldReturnConflictWithoutAnAttachmentOrAnotherReceiptForAnOverlappingWindow() {
        long before = researchAuditCount();
        request(Entry.RELEASE, token(admin, Instant.now()))
                .bodyValue(new ReleaseResearchDatasetDTO(
                        Long.toString(workspaceId()), day.minusDays(1), day.plusDays(1), useUntil()))
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectHeader()
                .doesNotExist(HttpHeaders.CONTENT_DISPOSITION)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.RESEARCH_WINDOW_OVERLAP.uri().toString());
        assertUnchanged(before);
    }

    @Test
    void shouldRequireCsrfForAFreshCookieSessionAndAllowTheProtectedDownload() {
        prepareAdjacentDay();
        String token = token(admin, Instant.now());
        long before = disclosureCount();
        var noCsrf = client.post()
                .uri(BASE)
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.COOKIE, cookieName + "=" + token);
        send(Entry.RELEASE, noCsrf).expectStatus().isForbidden().expectBody(Void.class);
        assertThat(disclosureCount()).isEqualTo(before);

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
        assertThat(disclosureCount()).isEqualTo(before + 1);
    }

    @Test
    void shouldDetectRemovalsOnlyByPostThenRecordTheOperatorsAttestations() {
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

        send(Entry.CHECK_REMOVALS, request(Entry.CHECK_REMOVALS, fresh))
                .expectStatus()
                .isOk()
                .expectHeader()
                .value(HttpHeaders.CACHE_CONTROL, v -> assertThat(v).contains("no-store", "private"))
                .expectBody()
                .jsonPath("$[0].datasetId")
                .isEqualTo(existingDataset.toString())
                .jsonPath("$[0].workspaceId")
                .isEqualTo(Long.toString(workspaceId()))
                .jsonPath("$[0].removals[0].participantKey")
                .isEqualTo(participantKey)
                .jsonPath("$[0].removals[0].reason")
                .isEqualTo("CONSENT_WITHDRAWN")
                .jsonPath("$[0].removals[0].accountId")
                .doesNotExist()
                .jsonPath("$[0].removals[0].grantDecisionId")
                .doesNotExist();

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
        assertThat(auditCount(existingDataset, "RESEARCH_REMOVAL_RECORDED")).isOne();

        send(Entry.CLOSE, request(Entry.CLOSE, fresh))
                .expectStatus()
                .isNoContent()
                .expectHeader()
                .value(HttpHeaders.CACHE_CONTROL, v -> assertThat(v).contains("no-store", "private"))
                .expectBody(Void.class);
        assertThat(disclosures.findById(existingDataset).orElseThrow().getClosure())
                .isEqualTo(ResearchDisclosure.Closure.DESTROYED);
        assertThat(subjects.findForDisclosure(workspaceId(), existingDataset)).isEmpty();
        assertThat(auditCount(existingDataset, "RESEARCH_REMOVAL_RECORDED")).isEqualTo(2);
        send(Entry.CLOSE, request(Entry.CLOSE, fresh))
                .expectStatus()
                .isEqualTo(409)
                .expectBody(Void.class);
        assertThat(auditCount(existingDataset, "RESEARCH_REMOVAL_RECORDED")).isEqualTo(2);
    }

    @Test
    void shouldRefuseAnUnknownParticipantKeyWithoutPartiallyRecordingRemovals() {
        withdraw();
        String fresh = token(admin, Instant.now());
        send(Entry.CHECK_REMOVALS, request(Entry.CHECK_REMOVALS, fresh))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        request(Entry.RECORD_REMOVED, fresh)
                .bodyValue(new RecordResearchRemovalsDTO(List.of(participantKey, "not-a-participant")))
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody(Void.class);
        assertThat(subjects.findForDisclosure(workspaceId(), existingDataset))
                .allSatisfy(subject -> assertThat(subject.getRemovedAt()).isNull());
        assertThat(auditCount(existingDataset, "RESEARCH_REMOVAL_RECORDED")).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "not-an-id", "9999999999999999999"})
    void shouldRefuseInvalidWorkspaceIdsWithoutCreatingAnAttachmentOrReceipt(String workspaceId) {
        long before = disclosureCount();
        request(Entry.RELEASE, token(admin, Instant.now()))
                .bodyValue(new ReleaseResearchDatasetDTO(workspaceId, day, day, useUntil()))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectHeader()
                .doesNotExist(HttpHeaders.CONTENT_DISPOSITION)
                .expectBody(Void.class);
        assertThat(disclosureCount()).isEqualTo(before);
    }

    @ParameterizedTest
    @EnumSource(
            value = Entry.class,
            names = {"RELEASE", "RESERVE"})
    void shouldHidePersonalSpacesWhenAnAdminReleasesOrReservesResearchDays(Entry entry) {
        String space = Long.toString(PersonalSpaceFixtures.insert(jdbc, adminId()));
        var body = entry == Entry.RELEASE
                ? new ReleaseResearchDatasetDTO(space, day, day, useUntil())
                : new ReserveResearchDaysDTO(space, days(day, day));

        request(entry, token(admin, null))
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.PASSKEY_REQUIRED.uri().toString());
        request(entry, token(admin, Instant.now()))
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectHeader()
                .doesNotExist(HttpHeaders.CONTENT_DISPOSITION)
                .expectBody(Void.class);
    }

    @Test
    void shouldRefuseMissingWorkspacesAndInvalidWindowsWithoutAnAttachment() {
        String fresh = token(admin, Instant.now());
        request(Entry.RELEASE, fresh)
                .bodyValue(new ReleaseResearchDatasetDTO(Long.toString(Long.MAX_VALUE), day, day, useUntil()))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectHeader()
                .doesNotExist(HttpHeaders.CONTENT_DISPOSITION)
                .expectBody(Void.class);
        request(Entry.RELEASE, fresh)
                .bodyValue(
                        new ReleaseResearchDatasetDTO(Long.toString(workspaceId()), day, day.minusDays(1), useUntil()))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectHeader()
                .doesNotExist(HttpHeaders.CONTENT_DISPOSITION)
                .expectBody(Void.class);
        assertThat(disclosureCount()).isOne();
    }

    @Test
    void shouldRejectAnUnknownClosureAndEmptyRemovalReceiptWithoutAWrite() {
        String fresh = token(admin, Instant.now());
        long before = researchAuditCount();
        request(Entry.CLOSE, fresh)
                .bodyValue(Map.of("closure", "NOT_A_CLOSURE"))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        request(Entry.RECORD_REMOVED, fresh)
                .bodyValue(new RecordResearchRemovalsDTO(List.of()))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        assertUnchanged(before);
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
        return fixtureRows.queryForObject(
                "SELECT recovered_research_periods FROM workspace WHERE id = ?", String.class, workspaceId());
    }

    private void restoreReserved(String periods) {
        fixtureRows.update(
                "UPDATE workspace SET recovered_research_periods = CAST(? AS datemultirange) WHERE id = ?",
                periods,
                workspaceId());
    }

    private WebTestClient.ResponseSpec narrow(ResearchDaysDTO reserved, ResearchDaysDTO... keep) {
        return request(Entry.NARROW, token(admin, Instant.now()))
                .bodyValue(new NarrowResearchReservedDaysDTO(Long.toString(workspaceId()), reserved, List.of(keep)))
                .exchange();
    }

    private List<JsonNode> reservedDaysAudits() {
        return fixtureRows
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
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT count(*) FROM research_disclosure WHERE workspace_id=?", Long.class, workspaceId()));
    }

    private long researchAuditCount() {
        return Objects.requireNonNull(fixtureRows.queryForObject("""
                SELECT count(*) FROM auth_event WHERE workspace_id=?
                 AND event_type IN ('RESEARCH_DATASET_RELEASED','RESEARCH_REMOVAL_RECORDED','RESEARCH_RESERVED_DAYS_CHANGED')
                """, Long.class, workspaceId()));
    }

    private long auditCount(UUID datasetId, String type) {
        return Objects.requireNonNull(
                fixtureRows.queryForObject("""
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
