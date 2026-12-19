package de.tum.cit.aet.hephaestus.mentor.checkin;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.SavePersonalGoalDTO;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.core.auth.jwt.HephaestusJwtIssuer;
import de.tum.cit.aet.hephaestus.accounts.core.auth.jwt.TokenConstraints;
import de.tum.cit.aet.hephaestus.core.exception.ProblemType;
import de.tum.cit.aet.hephaestus.mentor.runtime.CheckInSchedule;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;

/**
 * The check-in route of SCREEN-CONTRACTS-1.0 § 1: create, list, Pause, Resume, Stop and the schedule edit, each with
 * its reverse, and each refusal. The daylight-saving rules are {@code CheckInScheduleTest}'s.
 */
class CheckInIntegrationTest extends RealAuthIntegrationTest {
    private static final String CHECK_INS = "/user/check-ins";
    private static final String BERLIN = "Europe/Berlin";

    @Autowired
    private WebTestClient client;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private HephaestusJwtIssuer issuer;

    @Test
    void shouldCreateAnActiveCheckInWithItsNextOccurrence() {
        String token = token(signup());
        Instant before = Instant.now();

        CheckInDTO created = create(token, UUID.randomUUID(), false, DayOfWeek.TUESDAY, "09:30", BERLIN);

        assertThat(created.state()).isEqualTo(CheckInState.ACTIVE);
        assertThat(created.aboutGoal()).isFalse();
        assertThat(created.weekday()).isEqualTo(DayOfWeek.TUESDAY);
        assertThat(created.localTime()).isEqualTo("09:30");
        assertThat(created.timeZone()).isEqualTo(BERLIN);
        assertThat(created.revision()).isOne();
        assertThat(created.nextOccurrenceAt()).isIn(expectedNext(DayOfWeek.TUESDAY, "09:30", BERLIN, before));
    }

    @Test
    void shouldReturnTheFirstCheckInForARepeatedRequestId() {
        String token = token(signup());
        UUID request = UUID.randomUUID();
        CheckInDTO first = create(token, request, false, DayOfWeek.MONDAY, "09:00", BERLIN);

        CheckInDTO repeated = create(token, request, false, DayOfWeek.FRIDAY, "17:00", "Asia/Tokyo");

        assertThat(repeated.id()).isEqualTo(first.id());
        assertThat(repeated.weekday()).isEqualTo(DayOfWeek.MONDAY);
        assertThat(list(token)).extracting(CheckInDTO::id).containsExactly(first.id());
    }

    @Test
    void shouldListTheOwnersCheckInsNewestFirstAndNothingWhenThereAreNone() {
        String token = token(signup());
        assertThat(list(token)).isEmpty();
        CheckInDTO older = create(token, UUID.randomUUID(), false, DayOfWeek.MONDAY, "09:00", BERLIN);
        CheckInDTO newer = create(token, UUID.randomUUID(), false, DayOfWeek.THURSDAY, "10:00", BERLIN);
        String other = token(signup());
        create(other, UUID.randomUUID(), false, DayOfWeek.MONDAY, "09:00", BERLIN);

        assertThat(list(token)).extracting(CheckInDTO::id).containsExactly(newer.id(), older.id());
    }

    /** Pause and Resume reverse each other. A paused check-in has no next occurrence; Resume computes it again. */
    @Test
    void shouldPauseAndResumeACheckIn() {
        String token = token(signup());
        CheckInDTO created = create(token, UUID.randomUUID(), false, DayOfWeek.MONDAY, "09:00", BERLIN);

        CheckInDTO paused = update(token, created.id(), CheckInState.PAUSED, 1, null, null, null);
        assertThat(paused.state()).isEqualTo(CheckInState.PAUSED);
        assertThat(paused.nextOccurrenceAt()).isNull();
        assertThat(paused.revision()).isEqualTo(2);

        Instant before = Instant.now();
        CheckInDTO resumed = update(token, created.id(), CheckInState.ACTIVE, 2, null, null, null);
        assertThat(resumed.state()).isEqualTo(CheckInState.ACTIVE);
        assertThat(resumed.nextOccurrenceAt()).isIn(expectedNext(DayOfWeek.MONDAY, "09:00", BERLIN, before));
        assertThat(resumed.revision()).isEqualTo(3);
    }

    /** Case 1: an edit of an active check-in carries the new next occurrence and keeps the check-in's id (case 6). */
    @Test
    void shouldRescheduleAnActiveCheckInInPlace() {
        String token = token(signup());
        CheckInDTO created = create(token, UUID.randomUUID(), false, DayOfWeek.MONDAY, "09:00", BERLIN);

        Instant before = Instant.now();
        CheckInDTO edited =
                update(token, created.id(), CheckInState.ACTIVE, 1, DayOfWeek.WEDNESDAY, "14:15", "America/New_York");

        assertThat(edited.id()).isEqualTo(created.id());
        assertThat(edited.weekday()).isEqualTo(DayOfWeek.WEDNESDAY);
        assertThat(edited.localTime()).isEqualTo("14:15");
        assertThat(edited.timeZone()).isEqualTo("America/New_York");
        assertThat(edited.revision()).isEqualTo(2);
        assertThat(edited.nextOccurrenceAt())
                .isIn(expectedNext(DayOfWeek.WEDNESDAY, "14:15", "America/New_York", before));
        assertThat(list(token)).extracting(CheckInDTO::id).containsExactly(created.id());
    }

    /** Case 2: a paused check-in takes a new schedule with no next occurrence, and Resume uses the new schedule. */
    @Test
    void shouldRescheduleAPausedCheckInAndResumeOnTheNewSchedule() {
        String token = token(signup());
        CheckInDTO created = create(token, UUID.randomUUID(), false, DayOfWeek.MONDAY, "09:00", BERLIN);
        update(token, created.id(), CheckInState.PAUSED, 1, null, null, null);

        CheckInDTO edited = update(token, created.id(), CheckInState.PAUSED, 2, DayOfWeek.SATURDAY, "08:00", null);
        assertThat(edited.nextOccurrenceAt()).isNull();
        assertThat(edited.weekday()).isEqualTo(DayOfWeek.SATURDAY);

        Instant before = Instant.now();
        CheckInDTO resumed = update(token, created.id(), CheckInState.ACTIVE, 3, null, null, null);
        assertThat(resumed.nextOccurrenceAt()).isIn(expectedNext(DayOfWeek.SATURDAY, "08:00", BERLIN, before));
    }

    /** Case 3: a field that is left out keeps its value. */
    @Test
    void shouldKeepEveryScheduleFieldThatAnEditLeavesOut() {
        String token = token(signup());
        CheckInDTO created = create(token, UUID.randomUUID(), false, DayOfWeek.MONDAY, "09:00", BERLIN);

        CheckInDTO edited = update(token, created.id(), CheckInState.ACTIVE, 1, null, "11:45", null);

        assertThat(edited.weekday()).isEqualTo(DayOfWeek.MONDAY);
        assertThat(edited.localTime()).isEqualTo("11:45");
        assertThat(edited.timeZone()).isEqualTo(BERLIN);
    }

    /** Case 4: a stale revision changes nothing. */
    @Test
    void shouldRefuseAStaleRevisionAndChangeNothing() {
        String token = token(signup());
        CheckInDTO created = create(token, UUID.randomUUID(), false, DayOfWeek.MONDAY, "09:00", BERLIN);
        CheckInDTO paused = update(token, created.id(), CheckInState.PAUSED, 1, null, null, null);

        rejected(
                patch(token, created.id(), body(CheckInState.ACTIVE, 1, DayOfWeek.SUNDAY, null, null)),
                "stale-revision");

        assertThat(list(token)).containsExactly(paused);
    }

    /** Case 5 and case 7: Stop is final, and it is how a fresh create is undone; every later update is refused. */
    @Test
    void shouldStopACheckInAndRefuseEveryLaterUpdate() {
        String token = token(signup());
        CheckInDTO created = create(token, UUID.randomUUID(), false, DayOfWeek.MONDAY, "09:00", BERLIN);

        CheckInDTO stopped = update(token, created.id(), CheckInState.STOPPED, 1, null, null, null);
        assertThat(stopped.state()).isEqualTo(CheckInState.STOPPED);
        assertThat(stopped.nextOccurrenceAt()).isNull();

        rejected(patch(token, created.id(), body(CheckInState.ACTIVE, 2, null, null, null)), "stopped");
        rejected(patch(token, created.id(), body(CheckInState.STOPPED, 2, DayOfWeek.FRIDAY, null, null)), "stopped");
        rejected(patch(token, created.id(), body(CheckInState.STOPPED, 2, null, null, null)), "stopped");
        assertThat(list(token)).containsExactly(stopped);
    }

    /** Case 8: an edit is undone by an edit back to the old schedule, which restores the old next occurrence. */
    @Test
    void shouldUndoAnEditByEditingBackToTheOldSchedule() {
        String token = token(signup());
        CheckInDTO created = create(token, UUID.randomUUID(), false, DayOfWeek.MONDAY, "09:00", BERLIN);
        update(token, created.id(), CheckInState.ACTIVE, 1, DayOfWeek.FRIDAY, "16:00", "Asia/Tokyo");

        Instant before = Instant.now();
        CheckInDTO undone = update(token, created.id(), CheckInState.ACTIVE, 2, DayOfWeek.MONDAY, "09:00", BERLIN);

        assertThat(undone.weekday()).isEqualTo(DayOfWeek.MONDAY);
        assertThat(undone.localTime()).isEqualTo("09:00");
        assertThat(undone.timeZone()).isEqualTo(BERLIN);
        assertThat(undone.nextOccurrenceAt()).isIn(expectedNext(DayOfWeek.MONDAY, "09:00", BERLIN, before));
    }

    /** A request for the state and schedule that the check-in already has changes nothing and keeps the revision. */
    @Test
    void shouldChangeNothingForTheCurrentStateAndSchedule() {
        String token = token(signup());
        CheckInDTO created = create(token, UUID.randomUUID(), false, DayOfWeek.MONDAY, "09:00", BERLIN);

        CheckInDTO same = update(token, created.id(), CheckInState.ACTIVE, 1, DayOfWeek.MONDAY, "09:00", BERLIN);

        assertThat(same.revision()).isOne();
    }

    /** Another account's check-in and an unknown id answer the same 404; no session answers 401. */
    @Test
    void shouldAnswerAnotherAccountsCheckInAsUnknown() {
        String owner = token(signup());
        CheckInDTO created = create(owner, UUID.randomUUID(), false, DayOfWeek.MONDAY, "09:00", BERLIN);
        String other = token(signup());

        patch(other, created.id(), body(CheckInState.PAUSED, 1, null, null, null))
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        patch(other, UUID.randomUUID(), body(CheckInState.PAUSED, 1, null, null, null))
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        client.get().uri(CHECK_INS).exchange().expectStatus().isUnauthorized().expectBody(Void.class);
        assertThat(list(owner)).extracting(CheckInDTO::revision).containsExactly(1L);
    }

    @Test
    void shouldRefuseAnUnknownZoneWeekdayStateOrTime() {
        String token = token(signup());
        CheckInDTO created = create(token, UUID.randomUUID(), false, DayOfWeek.MONDAY, "09:00", BERLIN);

        badRequest(post(token, createBody(UUID.randomUUID(), false, "MONDAY", "09:00", "Mars/Olympus")));
        badRequest(post(token, createBody(UUID.randomUUID(), false, "MONDAY", "09:00", "+01:00")));
        badRequest(post(token, createBody(UUID.randomUUID(), false, "FUNDAY", "09:00", BERLIN)));
        badRequest(post(token, createBody(UUID.randomUUID(), false, "MONDAY", "9:00", BERLIN)));
        badRequest(post(token, createBody(UUID.randomUUID(), false, "MONDAY", "24:00", BERLIN)));
        var unknownState = new LinkedHashMap<String, Object>();
        unknownState.put("state", "SNOOZED");
        unknownState.put("revision", 1);
        badRequest(patch(token, created.id(), unknownState));
        assertThat(list(token)).containsExactly(created);
    }

    /** A required choice or revision that is missing or null is a bad request, never a default. */
    @Test
    void shouldRefuseACreateWithoutAboutGoalAndAnUpdateWithoutRevision() {
        String token = token(signup());
        CheckInDTO created = create(token, UUID.randomUUID(), false, DayOfWeek.MONDAY, "09:00", BERLIN);

        var noChoice = createBody(UUID.randomUUID(), false, "MONDAY", "09:00", BERLIN);
        noChoice.remove("aboutGoal");
        badRequest(post(token, noChoice));
        // A raw body: the test client's mapper leaves a null map entry out, so a map cannot send null.
        badRequest(post(token, """
                {"requestId": "%s", "aboutGoal": null, "weekday": "MONDAY", "localTime": "09:00", "timeZone": "%s"}
                """.formatted(UUID.randomUUID(), BERLIN)));

        var noRevision = body(CheckInState.STOPPED, created.revision(), null, null, null);
        noRevision.remove("revision");
        badRequest(patch(token, created.id(), noRevision));
        badRequest(patch(token, created.id(), """
                {"state": "STOPPED", "revision": null}
                """));

        assertThat(list(token)).containsExactly(created);
    }

    /** A check-in about the goal needs a kept goal, and a Forget of the goal removes it with the goal. */
    @Test
    void shouldLinkTheKeptGoalAndLoseTheCheckInWhenTheGoalIsForgotten() {
        String token = token(signup());
        var refused = post(token, createBody(UUID.randomUUID(), true, "MONDAY", "09:00", BERLIN));
        rejected(refused, "no-goal");
        assertThat(list(token)).isEmpty();

        client.put()
                .uri("/user/personal-goal")
                .headers(headers -> headers.setBearerAuth(token))
                .bodyValue(new SavePersonalGoalDTO(0L, "Explain the reason for one review comment."))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        CheckInDTO aboutGoal = create(token, UUID.randomUUID(), true, DayOfWeek.MONDAY, "09:00", BERLIN);
        CheckInDTO plain = create(token, UUID.randomUUID(), false, DayOfWeek.TUESDAY, "09:00", BERLIN);
        assertThat(aboutGoal.aboutGoal()).isTrue();

        client.delete()
                .uri("/user/personal-goal?revision=1")
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        assertThat(list(token)).extracting(CheckInDTO::id).containsExactly(plain.id());
    }

    private static List<Instant> expectedNext(DayOfWeek weekday, String localTime, String zone, Instant before) {
        var schedule = new CheckInSchedule(weekday, LocalTime.parse(localTime), ZoneId.of(zone));
        return List.of(schedule.nextAfter(before), schedule.nextAfter(Instant.now()));
    }

    private CheckInDTO create(
            String token, UUID request, boolean aboutGoal, DayOfWeek weekday, String localTime, String zone) {
        return Objects.requireNonNull(post(token, createBody(request, aboutGoal, weekday.name(), localTime, zone))
                .expectStatus()
                .isCreated()
                .expectBody(CheckInDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private CheckInDTO update(
            String token,
            UUID id,
            CheckInState state,
            long revision,
            @Nullable DayOfWeek weekday,
            @Nullable String localTime,
            @Nullable String zone) {
        return Objects.requireNonNull(patch(token, id, body(state, revision, weekday, localTime, zone))
                .expectStatus()
                .isOk()
                .expectBody(CheckInDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private List<CheckInDTO> list(String token) {
        return Objects.requireNonNull(client.get()
                .uri(CHECK_INS)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<List<CheckInDTO>>() {})
                .returnResult()
                .getResponseBody());
    }

    /** Posts a map or a raw JSON string as JSON. */
    private WebTestClient.ResponseSpec post(String token, Object body) {
        return client.post()
                .uri(CHECK_INS)
                .headers(headers -> headers.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }

    /** Patches with a map or a raw JSON string as JSON. */
    private WebTestClient.ResponseSpec patch(String token, UUID id, Object body) {
        return client.patch()
                .uri(CHECK_INS + "/" + id)
                .headers(headers -> headers.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }

    private static Map<String, Object> createBody(
            UUID request, boolean aboutGoal, String weekday, String localTime, String zone) {
        var body = new LinkedHashMap<String, Object>();
        body.put("requestId", request.toString());
        body.put("aboutGoal", aboutGoal);
        body.put("weekday", weekday);
        body.put("localTime", localTime);
        body.put("timeZone", zone);
        return body;
    }

    /** An update body; a schedule field that is null is left out. */
    private static Map<String, Object> body(
            CheckInState state,
            long revision,
            @Nullable DayOfWeek weekday,
            @Nullable String localTime,
            @Nullable String zone) {
        var body = new LinkedHashMap<String, Object>();
        body.put("state", state.name());
        body.put("revision", revision);
        if (weekday != null) body.put("weekday", weekday.name());
        if (localTime != null) body.put("localTime", localTime);
        if (zone != null) body.put("timeZone", zone);
        return body;
    }

    private static void rejected(WebTestClient.ResponseSpec response, String reason) {
        JsonNode problem = Objects.requireNonNull(response.expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
        assertThat(problem.path("type").asString())
                .isEqualTo(ProblemType.CHECK_IN_REJECTED.uri().toString());
        assertThat(problem.path("label").path("code").asString()).isEqualTo("check-in.rejected." + reason);
    }

    private static void badRequest(WebTestClient.ResponseSpec response) {
        response.expectStatus().isBadRequest().expectBody(Void.class);
    }

    private long signup() {
        return Objects.requireNonNull(
                accounts.save(new Account("Check-in developer")).getId());
    }

    private String token(long account) {
        return issuer.issue(account, TokenConstraints.session(null, Instant.now()), null)
                .value();
    }
}
