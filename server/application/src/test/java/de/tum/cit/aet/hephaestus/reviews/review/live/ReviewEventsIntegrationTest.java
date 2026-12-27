package de.tum.cit.aet.hephaestus.reviews.review.live;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.reviews.adapter.ResultAccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLiveQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLiveQueryService.Reader;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLiveQueryService.Route;
import de.tum.cit.aet.hephaestus.reviews.review.TeamReviewRows;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.StreamSupport;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.core.Disposable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A page follows a running review: the read shows each reader their own part, and the stream beside it says when that
 * part is new. The sibling hub with its own listener is a second server.
 */
class ReviewEventsIntegrationTest extends BaseIntegrationTest {
    private static final Duration WAIT = Duration.ofSeconds(20);

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private WebTestClient http;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JdbcClient client;

    @Autowired
    private JsonMapper json;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private DataSourceProperties database;

    @Autowired
    private ReviewLiveQueryService live;

    @Autowired
    private ReviewProgressHub hub;

    @Autowired
    private ResultAccountAbsorptionContributor absorption;

    private final List<Stream> opened = new CopyOnWriteArrayList<>();
    private final ConcurrentLinkedQueue<RecordedStream> onSibling = new ConcurrentLinkedQueue<>();
    private ReviewProgressHub siblingHub;
    private ReviewProgressNotifications sibling;
    private List<@Nullable Integer> listenersBefore;
    private Scenario scenario;
    private long ws;
    private long admin;
    private long first;
    private long second;
    private Review review;
    private long practiceOfFirst;
    private long practiceOfSecond;

    private record Stream(List<ServerSentEvent<String>> events, AtomicBoolean ended, Disposable subscription) {
        /** The cursors of the events, which carry nothing else. */
        List<String> changed() {
            return events.stream()
                    .filter(event -> event.comment() == null)
                    .map(event -> {
                        var id = Objects.requireNonNull(event.id());
                        assertThat(event.event()).isEqualTo("changed");
                        assertThat(event.data()).isEqualTo("{\"cursor\":\"" + id + "\"}");
                        return id;
                    })
                    .toList();
        }
    }

    /** A running review of one item with two practices: one reviews the first person's part, one the second's. */
    @BeforeEach
    void setUp() {
        scenario = data.scenario();
        ws = scenario.workspace().getId();
        admin = Objects.requireNonNull(scenario.account().getId());
        first = Objects.requireNonNull(data.member(ws).getId());
        second = Objects.requireNonNull(data.member(ws).getId());
        review = data.continuingReview(scenario, first, 0, 2);
        practiceOfFirst = scenario.practice().getId();
        practiceOfSecond = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT practice_id FROM review_practice WHERE review_id=? AND practice_id<>?",
                Long.class,
                review.getId(),
                practiceOfFirst));
        jdbc.update(
                "UPDATE review_item SET detail=jsonb_build_object('developerId',?::bigint)"
                        + " WHERE review_id=? AND practice_id=?",
                second,
                review.getId(),
                practiceOfSecond);
        siblingHub = new ReviewProgressHub(live, new SimpleMeterRegistry(), 100, Duration.ofMillis(50), () -> {
            var stream = new RecordedStream();
            onSibling.add(stream);
            return stream;
        });
        sibling = new ReviewProgressNotifications(siblingHub, database, new SimpleMeterRegistry());
        listenersBefore = listeners();
        sibling.startListening();
        await().atMost(WAIT)
                .untilAsserted(() -> assertThat(listeners()).anyMatch(listener -> !listenersBefore.contains(listener)));
    }

    /** The sessions that listen for the changes of a review, also those of other tests' contexts. */
    private List<@Nullable Integer> listeners() {
        return jdbc.queryForList(
                "SELECT pid FROM pg_stat_activity WHERE application_name=? AND state='idle'"
                        + " AND query IN ('LISTEN review_progress','SELECT 1')",
                Integer.class,
                ReviewProgressNotifications.APPLICATION_NAME);
    }

    @AfterEach
    void closeStreams() {
        opened.forEach(stream -> stream.subscription().dispose());
        sibling.shutdown();
        siblingHub.shutdown();
    }

    @Test
    void shouldShowAPersonOnlyThePracticesOfTheirOwnWorkBeforeAnyResult() {
        var own = readLive(ownPath(), first);

        assertThat(slugs(own)).containsExactly(scenario.practice().getSlug());
        assertThat(own.path("status").asString()).isEqualTo("QUEUED");
        assertThat(own.path("practices").get(0).has("listed")).isFalse();
        assertThat(slugs(readLive(ownPath(), second))).hasSize(1).doesNotContainAnyElementsOf(slugs(own));
        var staff = readLive(staffPath(), admin);
        assertThat(slugs(staff)).hasSize(2);
        assertThat(staff.propertyNames()).containsExactlyInAnyOrder("cursor", "status", "stopping", "practices");
        assertThat(staff.path("practices"))
                .as("no count and no person of a personal review")
                .allSatisfy(practice ->
                        assertThat(practice.propertyNames()).containsExactlyInAnyOrder("slug", "name", "status"));

        // Feedback mode Off gives the person nothing, so also no sign of a review that has no other practice for them.
        jdbc.update("UPDATE practice SET feedback_mode='OFF' WHERE id=?", practiceOfFirst);
        refused(ownPath(), first, HttpStatus.NOT_FOUND);
        refused(events(ownPath()), first, HttpStatus.NOT_FOUND);
    }

    /** The one who asks for a review of another person's work learns what the review list tells them: its status. */
    @Test
    void shouldShowTheRequesterOfAnotherPersonsReviewOnlyItsStatus() {
        var requested =
                data.activeReview(data.onOtherWork(scenario), first, ReviewStatus.QUEUED, Instant.now(), second);
        jdbc.update(
                "UPDATE review SET cancel_requested=true, status='CANCELLED', stop_reason='CANCELLED',"
                        + " completed_at=now() WHERE id=?",
                requested.getId());
        String path = ownPath(requested);

        var requester = readLive(path, second);

        assertThat(requester.path("status").asString()).isEqualTo("CANCELLED");
        assertThat(requester.has("stopReason")).isFalse();
        assertThat(requester.path("practices")).isEmpty();
        var person = readLive(path, first);
        assertThat(person.path("practices")).hasSize(1);
        refused(path, Objects.requireNonNull(data.member(ws).getId()), HttpStatus.NOT_FOUND);
    }

    @Test
    void shouldGiveATeamReviewsPracticesToTheTeamAndOnlyItsStatusToOtherStaff() {
        var rows = new TeamReviewRows(client);
        rows.teamMentoring(ws, true);
        var team = rows.team(ws, first);
        rows.readBy(review.getId(), team);

        var member = readLive(teamPath(), first);
        assertThat(slugs(member)).hasSize(2);
        assertThat(member.path("practices").get(0).path("listed").asInt()).isOne();
        assertThat(member.path("practices").get(0).path("finished").asInt()).isZero();
        assertThat(readLive(staffPath(), admin).path("practices")).isEmpty();
        refused(teamPath(), second, HttpStatus.NOT_FOUND);
        refused(events(teamPath()), second, HttpStatus.NOT_FOUND);
        refused(events(teamPath()), admin, HttpStatus.NOT_FOUND);

        var teamStream = open(teamPath(), first);
        var staffStream = open(staffPath(), admin);
        change(practiceOfSecond, "RUNNING");
        await().atMost(WAIT)
                .untilAsserted(() -> assertThat(teamStream.changed()).hasSize(1));
        jdbc.update("DELETE FROM project_team_member WHERE team_id=? AND account_id=?", team, first);
        jdbc.update("UPDATE review SET cancel_requested=true WHERE id=?", review.getId());

        await().atMost(WAIT).untilAsserted(() -> {
            assertThat(teamStream.ended()).isTrue();
            assertThat(staffStream.changed()).hasSize(1);
        });
        assertThat(teamStream.changed()).as("no event after the access ended").hasSize(1);
        assertThat(readLive(staffPath(), admin).path("stopping").asBoolean()).isTrue();
    }

    @Test
    void shouldSendEachReaderOnlyTheChangesOfTheirOwnPart() {
        var ofFirst = open(ownPath(), first);
        var ofSecond = open(ownPath(), second);
        var ofStaff = open(staffPath(), admin);

        change(practiceOfSecond, "RUNNING");
        await().atMost(WAIT).untilAsserted(() -> {
            assertThat(ofSecond.changed()).hasSize(1);
            assertThat(ofStaff.changed()).hasSize(1);
        });
        // Comes after the other one, so an event about that would have arrived before it.
        change(practiceOfFirst, "RUNNING");

        await().atMost(WAIT).untilAsserted(() -> {
            assertThat(ofFirst.changed()).containsExactly(cursor(ownPath(), first));
            assertThat(ofStaff.changed()).hasSize(2).last().isEqualTo(cursor(staffPath(), admin));
        });
        assertThat(ofSecond.changed()).containsExactly(cursor(ownPath(), second));
    }

    /** The review can stop for a reason that comes from another person's practice. */
    @Test
    void shouldTellAPersonTheReasonOfTheirOwnPracticeAndNeverWhyTheReviewStopped() {
        change(practiceOfFirst, "DONE");
        jdbc.update(
                "UPDATE review_practice SET status='WITHHELD', reason='SOURCES_MOVED'"
                        + " WHERE review_id=? AND practice_id=?",
                review.getId(),
                practiceOfSecond);
        jdbc.update(
                "UPDATE review SET status='PARTIAL', stop_reason='SOURCES_MOVED', completed_at=now() WHERE id=?",
                review.getId());

        var read = readLive(ownPath(), first);
        assertThat(read.path("status").asString()).isEqualTo("PARTIAL");
        assertThat(read.path("practices").get(0).path("status").asString()).isEqualTo("DONE");
        assertThat(read.toString()).doesNotContain("SOURCES_MOVED", "stopReason");
        var affected = readLive(ownPath(), second);
        assertThat(affected.has("stopReason")).isFalse();
        assertThat(affected.path("practices").get(0).path("reason").asString()).isEqualTo("SOURCES_MOVED");
        assertThat(readLive(staffPath(), admin).path("stopReason").asString()).isEqualTo("SOURCES_MOVED");

        var ofFirst = open(ownPath(), first);
        var ofStaff = open(staffPath(), admin);
        jdbc.update("UPDATE review SET stop_reason='DEADLINE' WHERE id=?", review.getId());
        await().atMost(WAIT)
                .untilAsserted(() -> assertThat(ofStaff.changed()).containsExactly(cursor(staffPath(), admin)));
        // Comes after the change of the reason, so an event about that would have arrived before it.
        change(practiceOfFirst, "RUNNING");

        await().atMost(WAIT)
                .untilAsserted(() -> assertThat(ofFirst.changed()).containsExactly(cursor(ownPath(), first)));
    }

    @Test
    void shouldCatchUpAfterAReconnectAlsoOnAnotherServer() {
        String before = cursor(ownPath(), first);
        change(practiceOfFirst, "RUNNING");
        String now = cursor(ownPath(), first);
        assertThat(now)
                .as("a client without a stream sees the change when it reads again")
                .isNotEqualTo(before);

        // The browser repeats its first address, and the header holds what it saw last.
        var behind = stream(events(ownPath()) + "&after=" + now, first, before);
        var current = stream(events(ownPath()) + "&after=" + before, first, now);
        siblingHub.subscribe(reader(Route.OWN, first), before);
        siblingHub.subscribe(reader(Route.OWN, first), now);

        await().atMost(WAIT).untilAsserted(() -> {
            assertThat(behind.changed()).containsExactly(now);
            assertThat(current.events()).hasSize(1);
        });
        assertThat(current.changed()).isEmpty();
        assertThat(onSibling.stream().map(RecordedStream::changed)).containsExactly(List.of(now), List.of());
    }

    @Test
    void shouldReachMoreThanTwentyReadersOnTwoServersWithOneEventEach() {
        String staff = cursor(staffPath(), admin);
        String own = cursor(ownPath(), first);
        var here = new ArrayList<Stream>();
        for (int i = 0; i < 4; i++) here.add(open(staffPath(), admin));
        for (int i = 0; i < 10; i++) {
            siblingHub.subscribe(reader(Route.STAFF, admin), staff);
            siblingHub.subscribe(reader(Route.OWN, first), own);
        }

        change(practiceOfFirst, "RUNNING");

        await().atMost(WAIT).untilAsserted(() -> {
            assertThat(here).allSatisfy(stream -> assertThat(stream.changed()).hasSize(1));
            assertThat(onSibling)
                    .hasSize(20)
                    .allSatisfy(stream -> assertThat(stream.changed()).hasSize(1));
        });
    }

    @Test
    void shouldCheckTheStreamsOfEveryReviewWhenOneStatementChangedMany() {
        loseTheAccessToTwoReviewsWithoutAWake();

        jdbc.queryForList("SELECT pg_notify('review_progress','*')");

        await().atMost(WAIT).untilAsserted(() -> assertThat(onSibling).allMatch(RecordedStream::completed));
    }

    /** PostgreSQL keeps no notification for a listener that is away. */
    @Test
    void shouldCheckTheStreamsOfEveryReviewWhenTheListenerIsBack() {
        loseTheAccessToTwoReviewsWithoutAWake();

        for (var listener : listeners())
            if (!listenersBefore.contains(listener)) jdbc.queryForList("SELECT pg_terminate_backend(?)", listener);

        await().atMost(WAIT).untilAsserted(() -> assertThat(onSibling).allMatch(RecordedStream::completed));
    }

    /** The practice of both reviews goes to feedback mode Off. No trigger reports that, and the sibling has no heartbeat. */
    private void loseTheAccessToTwoReviewsWithoutAWake() {
        var other = data.continuingReview(data.onOtherWork(scenario), second, 0, 1);
        siblingHub.subscribe(reader(Route.OWN, first), null);
        siblingHub.subscribe(new Reader(Route.OWN, ws, other.getId(), other.getItemId(), second), null);
        assertThat(onSibling).hasSize(2).noneMatch(RecordedStream::completed);
        jdbc.update("UPDATE practice SET feedback_mode='OFF' WHERE id=?", practiceOfFirst);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "UPDATE membership SET left_at=now() WHERE account_id=?",
                "UPDATE account SET status='BLOCKED' WHERE id=?"
            })
    void shouldEndTheStreamOfAPersonWhoLeftOrWasBlockedAndKeepTheOthers(String loss) {
        var lost = open(ownPath(), first);
        var kept = open(staffPath(), admin);
        jdbc.update(loss, first);

        change(practiceOfFirst, "RUNNING");

        await().atMost(WAIT).untilAsserted(() -> {
            assertThat(lost.ended()).isTrue();
            assertThat(kept.changed()).hasSize(1);
        });
        assertThat(lost.changed()).isEmpty();
        assertThat(kept.ended()).isFalse();
    }

    @Test
    void shouldAnswerAReconnectWithoutAccessAsTheReadDoes() {
        var lost = open(staffPath(), admin);
        jdbc.update("UPDATE membership SET role='MEMBER' WHERE workspace_id=? AND account_id=?", ws, admin);

        hub.heartbeat();

        await().atMost(WAIT).untilAsserted(() -> assertThat(lost.ended()).isTrue());
        assertThat(lost.changed()).isEmpty();
        refused(staffPath(), admin, HttpStatus.FORBIDDEN);
        refused(events(staffPath()), admin, HttpStatus.FORBIDDEN);
    }

    /** Two accounts of one person become one. That change sends no wake, so the next heartbeat finds it. */
    @Test
    void shouldFollowTheNewAssignmentOfBothAccountsAtTheNextHeartbeat() {
        var claimed = open(ownPath(), first);
        var absorbed = open(ownPath(), second);
        absorption.absorb(first, second);
        assertThat(claimed.changed()).isEmpty();

        hub.heartbeat();

        await().atMost(WAIT).untilAsserted(() -> {
            assertThat(claimed.changed()).containsExactly(cursor(ownPath(), first));
            assertThat(absorbed.ended()).isTrue();
        });
        assertThat(absorbed.changed()).isEmpty();
        assertThat(slugs(readLive(ownPath(), first))).hasSize(2);
        refused(events(ownPath()), second, HttpStatus.NOT_FOUND);
    }

    @Test
    void shouldKeepTheReviewsOfTwoWorkspacesApart() {
        var other = data.inAnotherWorkspace(scenario);
        long theirAdmin = Objects.requireNonNull(other.account().getId());
        var theirs = data.continuingReview(other, theirAdmin, 0, 1);
        var here = open(staffPath(), admin);
        String slug = other.workspace().getWorkspaceSlug();

        assertThat(get("/workspaces/" + slug + "/practices/reviews/" + review.getId() + "/events", theirAdmin))
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(get("/workspaces/" + slug + "/practices/reviews/" + theirs.getId() + "/events", admin))
                .isIn(HttpStatus.NOT_FOUND, HttpStatus.FORBIDDEN);
        jdbc.update("UPDATE review SET cancel_requested=true WHERE id=?", theirs.getId());
        change(practiceOfFirst, "RUNNING");

        await().atMost(WAIT)
                .untilAsserted(() -> assertThat(here.changed()).containsExactly(cursor(staffPath(), admin)));
    }

    private void change(long practice, String status) {
        transactions.executeWithoutResult(tx -> assertThat(jdbc.update(
                        "UPDATE review_practice SET status=? WHERE review_id=? AND practice_id=?",
                        status,
                        review.getId(),
                        practice))
                .isOne());
    }

    private Reader reader(Route route, long account) {
        return new Reader(
                route, ws, review.getId(), route == Route.OWN ? scenario.item().getId() : null, account);
    }

    private String root() {
        return "/workspaces/" + scenario.workspace().getWorkspaceSlug();
    }

    private String staffPath() {
        return root() + "/practices/reviews/" + review.getId();
    }

    private String teamPath() {
        return root() + "/reviews/" + review.getId();
    }

    private String ownPath() {
        return ownPath(review);
    }

    private String ownPath(Review of) {
        return root() + "/practices/items/" + of.getItemId() + "/own-trace?reviewId=" + of.getId();
    }

    /** The stream beside a read. */
    private static String events(String read) {
        return read.contains("?") ? read.replace("?", "/events?") : read + "/events";
    }

    private JsonNode readLive(String path, long account) {
        String body = Objects.requireNonNull(http.get()
                .uri(path)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody());
        return json.readTree(body).path("live");
    }

    private String cursor(String path, long account) {
        return readLive(path, account).path("cursor").asString();
    }

    private static List<String> slugs(JsonNode live) {
        return StreamSupport.stream(live.path("practices").spliterator(), false)
                .map(practice -> practice.path("slug").asString())
                .toList();
    }

    private void refused(String path, long account, HttpStatus status) {
        assertThat(get(path, account)).as(path).isEqualTo(status);
    }

    private HttpStatus get(String path, long account) {
        return HttpStatus.valueOf(http.get()
                .uri(path)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .exchange()
                .expectBody(Void.class)
                .returnResult()
                .getStatus()
                .value());
    }

    /** Opens the stream beside {@code read} with the cursor that the read gives now. */
    private Stream open(String read, long account) {
        String path = events(read);
        return stream(path + (path.contains("?") ? "&" : "?") + "after=" + cursor(read, account), account, null);
    }

    private Stream stream(String path, long account, @Nullable String lastEventId) {
        List<ServerSentEvent<String>> events = new CopyOnWriteArrayList<>();
        var ended = new AtomicBoolean();
        var answer = http.get()
                .uri(path)
                .headers(headers -> {
                    headers.setBearerAuth("mock-jwt-member-" + account);
                    if (lastEventId != null) headers.set("Last-Event-ID", lastEventId);
                })
                .accept(MediaType.TEXT_EVENT_STREAM)
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .valueEquals("X-Accel-Buffering", "no")
                .returnResult(new ParameterizedTypeReference<ServerSentEvent<String>>() {});
        var subscription =
                answer.getResponseBody().subscribe(events::add, failure -> ended.set(true), () -> ended.set(true));
        var stream = new Stream(events, ended, subscription);
        opened.add(stream);
        await().atMost(WAIT).until(() -> !events.isEmpty());
        return stream;
    }
}
