package de.tum.cit.aet.hephaestus.mentor.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.SoftAssertions.assertSoftly;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackQueryRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackHistoryEntry;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackHistoryQuery;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultHistoryRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.TeamReviewRows;
import de.tum.cit.aet.hephaestus.reviews.reviewoutput.dto.ReasonCountDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * The admin feedback readers serve a team review's feedback, and feedback that rests on a team result, to the readers
 * that the content audience guard lets read the team, and to no one else: once the team is removed, lists and counts
 * leave it out, and a read by id answers as for an unknown id (ADR 0167 decision 3). A write stays refused: only the team
 * decides on its feedback. The person routes and the histories that a review job or a conversation reads still serve no
 * team feedback. The tests use a workspace owner before and after joining the team.
 */
class TeamReviewFeedbackReadersIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private FeedbackRepository feedback;

    @Autowired
    private FeedbackQueryRepository queries;

    @Autowired
    private DeliveredWorkFeedbackRepository delivered;

    @Autowired
    private FeedbackHistoryQuery feedbackHistory;

    @Autowired
    private ResultHistoryQuery resultHistory;

    @Autowired
    private ResultHistoryRepository historyRows;

    @Autowired
    private ResultRepository results;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private WebTestClient http;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository identityProviders;

    private Scenario scm;
    private Scenario teamWork;
    private TeamReviewRows rows;
    private UUID team;
    private long ws;
    private long developer;
    private Result shown;
    private Result ofTeam;
    private UUID shownOnWork;
    private UUID teamOnWork;
    private UUID restsOnTeam;
    private UUID shownPage;
    private UUID teamPage;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scm = data.scenario();
        ws = scm.workspace().getId();
        developer = identify(scm.account());
        rows = new TeamReviewRows(jdbc);
        rows.teamMentoring(ws, true);
        team = rows.team(ws, Objects.requireNonNull(data.member(ws).getId()));
        var at = Instant.now().truncatedTo(ChronoUnit.SECONDS).minusSeconds(3600);
        shown = data.operationalResult(scm, ResultOutcome.NOT_MET, at);
        teamWork = data.onOtherWork(scm);
        ofTeam = data.result(teamWork, ResultOutcome.NOT_MET, at.plusSeconds(60));
        rows.readBy(ofTeam.getReviewId(), team);
        shownOnWork = rows.feedback(shown.getReviewId(), shown, "ON_WORK", "DELIVERED", null, true);
        rows.postedCopy(shown, shownOnWork);
        teamOnWork = rows.feedback(ofTeam.getReviewId(), ofTeam, "ON_WORK", "DELIVERED", null, true);
        rows.postedCopy(ofTeam, teamOnWork);
        // Feedback of a shown review that rests on a team's result. The database refuses it now.
        // The upgrade made the stored ones private.
        restsOnTeam = rows.feedbackAcrossTheBoundary(shown.getReviewId(), ofTeam, "ON_WORK", "DELIVERED", null, true);
        jdbc.sql("UPDATE feedback SET audience = 'PRIVATE' WHERE id = :id")
                .param("id", restsOnTeam)
                .update();
        shownPage = rows.feedback(shown.getReviewId(), shown, "PRACTICE_PAGE", "READY", null, false);
        teamPage = rows.feedback(ofTeam.getReviewId(), ofTeam, "PRACTICE_PAGE", "READY", null, false);
        rows.feedback(shown.getReviewId(), shown, "PRACTICE_PAGE", "WITHHELD", "WORKSPACE_DELIVERY_PAUSED", false);
        rows.feedback(ofTeam.getReviewId(), ofTeam, "PRACTICE_PAGE", "WITHHELD", "VOLUME_CAPPED", false);
    }

    @Test
    void shouldListAndCountATeamReviewsFeedbackOnlyForTeamMembers() {
        assertThat(body("/practices/reviews/feedback?size=100"))
                .contains(shownOnWork.toString())
                .doesNotContain(teamOnWork.toString(), teamPage.toString(), restsOnTeam.toString());
        get("/practices/reviews/feedback?reviewId=" + ofTeam.getReviewId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(0);
        assertThat(body("/practices/reviews/feedback/reasons"))
                .contains("WORKSPACE_DELIVERY_PAUSED")
                .doesNotContain("VOLUME_CAPPED");

        rows.join(ws, team, developer);
        assertThat(body("/practices/reviews/feedback?size=100"))
                .contains(shownOnWork.toString(), teamOnWork.toString(), teamPage.toString())
                .doesNotContain(restsOnTeam.toString());
        get("/practices/reviews/feedback?reviewId=" + ofTeam.getReviewId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(3);
        assertThat(body("/practices/reviews/feedback/reasons")).contains("WORKSPACE_DELIVERY_PAUSED", "VOLUME_CAPPED");
    }

    @Test
    void shouldListAndCountNoFeedbackOfARemovedTeamsReviewOrOnItsResult() {
        removeTeam();
        assertThat(body("/practices/reviews/feedback?size=100"))
                .contains(shownOnWork.toString(), shownPage.toString())
                .doesNotContain(teamOnWork.toString(), teamPage.toString(), restsOnTeam.toString());
        get("/practices/reviews/feedback?reviewId=" + ofTeam.getReviewId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(0);
        assertThat(body("/practices/reviews/feedback/reasons"))
                .contains("WORKSPACE_DELIVERY_PAUSED")
                .doesNotContain("VOLUME_CAPPED");
    }

    /**
     * The counts by location and by reason stay exact, also for fewer than 5 reviews (ADR 0167, update of 2026-12-15).
     * Each count is the total of the feedback list with the same filter, for the same reader. A row that the list leaves
     * out for a reader is left out of the counts too.
     */
    @Test
    void shouldCountByLocationAndReasonWhatTheListShowsTheSameReader() {
        long outside = countsMatchTheList();
        rows.join(ws, team, developer);
        long member = countsMatchTheList();
        assertThat(member).isGreaterThan(outside);
    }

    @Test
    void shouldShowATeamReviewsFeedbackByIdOnlyToTeamMembers() {
        readsAsUnknown("/practices/reviews/feedback/%s", teamOnWork);
        readsAsUnknown("/practices/reviews/feedback/%s", restsOnTeam);
        readsAsUnknown("/practices/reviews/feedback/%s/decisions", teamOnWork);
        readsAsUnknown("/practices/reviews/%s/feedback-checks", ofTeam.getReviewId());

        rows.join(ws, team, developer);
        for (var path : List.of(
                "/practices/reviews/feedback/" + teamOnWork,
                "/practices/reviews/feedback/" + teamOnWork + "/decisions",
                "/practices/reviews/" + ofTeam.getReviewId() + "/feedback-checks"))
            get(path).expectStatus().isOk().expectBody(Void.class);
        readsAsUnknown("/practices/reviews/feedback/%s", restsOnTeam);
        writesAsUnknown(HttpMethod.POST, "/practices/feedback/practice-page/%s/read", Map.of());
    }

    @Test
    void shouldAnswerFeedbackOfARemovedTeamsReviewByIdAsUnknown() {
        removeTeam();
        readsAsUnknown("/practices/reviews/feedback/%s", teamOnWork);
        readsAsUnknown("/practices/reviews/feedback/%s", restsOnTeam);
        readsAsUnknown("/practices/reviews/feedback/%s/decisions", teamOnWork);
        readsAsUnknown("/practices/reviews/%s/feedback-checks", ofTeam.getReviewId());
        writesAsUnknown(HttpMethod.POST, "/practices/feedback/practice-page/%s/read", Map.of());
        get("/practices/reviews/feedback/" + shownOnWork).expectStatus().isOk().expectBody(Void.class);
        answer(shownOnWork, ReviewIntegrationData.memberToken(scm))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    @Test
    void shouldWriteNothingForFeedbackOfATeamReview() {
        rows.join(ws, team, developer);
        writesAsUnknown(HttpMethod.POST, "/practices/reviews/feedback/%s/retry", Map.of());
        writesAsUnknown(HttpMethod.POST, "/practices/reviews/feedback/%s/recheck", Map.of());
        writesAsUnknown(HttpMethod.PUT, "/practices/feedback/%s/answer", Map.of("resolution", "ADDRESSED"));
        writesAsUnknown(HttpMethod.DELETE, "/practices/feedback/%s/rating", Map.of());

        for (var table : List.of("feedback_decision", "feedback_response"))
            assertThat(jdbc.sql("SELECT count(*) FROM " + table + " WHERE feedback_id = :id")
                            .param("id", teamOnWork)
                            .query(Long.class)
                            .single())
                    .as(table)
                    .isZero();
    }

    @Test
    void shouldShowTheAddresseeNoFeedbackOfATeamReviewOnTheirPagesOrTheWork() {
        assertThat(feedback.findReadablePracticePage(ws, List.of(developer)))
                .extracting(Feedback::getId)
                .contains(shownPage)
                .doesNotContain(teamPage);
        assertThat(feedback.findLatestPracticePage(
                        ws, developer, scm.practice().getId(), scm.practice().getStoppedAt()))
                .as("the newer team card is no review job's previous card")
                .extracting(Feedback::getId)
                .containsExactly(shownPage);
        assertThat(delivered.delivered(ws, developer, teamWork.item().getId())).isEmpty();
        assertThat(delivered.delivered(ws, developer, scm.item().getId()))
                .extracting(row -> row.getId())
                .contains(shownOnWork);

        var ofPerson = data.result(data.onOtherWork(scm), ResultOutcome.NOT_MET, shown.getRecordedAt());
        // A private board review names no person and is always requested. This row differs from ofPerson only
        // in the kind of version, so only the audience condition of the query can leave it out.
        var ofPrivateBoard = data.result(data.onOtherWork(scm), ResultOutcome.NOT_MET, shown.getRecordedAt());
        rows.audience(ofPrivateBoard.getReviewId(), "SUBMITTED_VERSION", ReviewAudience.PERSONAL, null);
        jdbc.sql("UPDATE review SET origin = 'EVENT', requested_by_id = NULL WHERE id IN (:ids)")
                .param(
                        "ids",
                        List.of(
                                shown.getReviewId(),
                                ofTeam.getReviewId(),
                                ofPerson.getReviewId(),
                                ofPrivateBoard.getReviewId()))
                .update();
        assertThat(results.findLaterOpportunities(
                        ws,
                        new Long[] {developer},
                        new Long[] {scm.practice().getId()},
                        Instant.EPOCH,
                        Instant.now().plusSeconds(60)))
                .extracting(Result::getId)
                .contains(shown.getId(), ofPerson.getId())
                .doesNotContain(ofTeam.getId(), ofPrivateBoard.getId());
    }

    @Test
    void shouldGiveAJobOrAConversationNoFeedbackOrResultOfATeamReview() {
        assertThat(feedbackHistory.deliveredOnWork(ws, teamWork.item().getId(), developer, UUID.randomUUID(), 50))
                .isEmpty();
        assertThat(feedbackHistory.deliveredOnWork(ws, scm.item().getId(), developer, UUID.randomUUID(), 50))
                .extracting(FeedbackHistoryEntry::feedbackId)
                .contains(shownOnWork)
                .doesNotContain(restsOnTeam);
        assertThat(feedbackHistory.forDeveloper(ws, developer, Instant.EPOCH, 50))
                .extracting(FeedbackHistoryEntry::feedbackId)
                .doesNotContain(teamOnWork, teamPage, restsOnTeam);
        assertThat(feedbackHistory.find(ws, teamOnWork, developer)).isEmpty();

        long practice = Objects.requireNonNull(scm.practice().getId());
        assertThat(historyRows.forItem(ws, teamWork.item().getId(), practice, PageRequest.of(0, 10)))
                .isEmpty();
        assertThat(historyRows.forItem(ws, scm.item().getId(), practice, PageRequest.of(0, 10)))
                .extracting(Result::getId)
                .contains(shown.getId());
        assertThat(historyRows.forDeveloper(ws, developer, Instant.EPOCH, PageRequest.of(0, 10)))
                .extracting(Result::getId)
                .contains(shown.getId())
                .doesNotContain(ofTeam.getId());
        assertThat(resultHistory.forItem(ws, teamWork.item().getId(), practice, 10))
                .isEmpty();
        assertThat(resultHistory.find(ws, ofTeam.getId(), developer, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isEmpty();
        assertThat(resultHistory
                        .findAll(
                                ws,
                                List.of(shown.getId(), ofTeam.getId()),
                                developer,
                                SourceUsePurpose.CONVERSATIONAL_MENTORING)
                        .keySet())
                .doesNotContain(ofTeam.getId());
        assertThat(queries.findPageSupport(ws, developer, practice, Instant.EPOCH, ResultMarkKind.INCORRECT))
                .extracting(Result::getId)
                .contains(shown.getId())
                .doesNotContain(ofTeam.getId());

        var onlyInTeams = data.member(ws);
        long other = Objects.requireNonNull(onlyInTeams.getId());
        var theirs = data.result(
                new Scenario(scm.workspace(), onlyInTeams, scm.practice(), teamWork.item()),
                ResultOutcome.NOT_MET,
                Instant.now().minusSeconds(60));
        rows.readBy(theirs.getReviewId(), team);
        assertThat(results.existsShownOfDeveloperBetween(ws, other, Instant.EPOCH, Instant.now()))
                .isFalse();
        assertThat(results.existsShownOfDeveloperBetween(ws, developer, Instant.EPOCH, Instant.now()))
                .isTrue();
        assertThat(resultHistory.recordedBetween(ws, other, Instant.EPOCH, Instant.now()))
                .isFalse();
    }

    @Test
    void shouldKeepConversationDeliveryOutOfReviewCountsAndLineageForEveryRole() {
        long admin = identify(data.member(ws));
        role(admin, "ADMIN");
        var staff = List.of(ReviewIntegrationData.memberToken(scm), "mock-jwt-member-" + admin);
        var before = staff.stream().map(this::reviewAnswers).toList();
        var delivered = rows.feedback(shown.getReviewId(), shown, "CONVERSATION", "DELIVERED", null, true);
        rows.feedback(shown.getReviewId(), shown, "CONVERSATION", "WITHHELD", "VOLUME_CAPPED", false);

        assertThat(staff.stream().map(this::reviewAnswers).toList()).isEqualTo(before);
        for (String token : staff) {
            assertThat(body("/practices/reviews/feedback", token)).contains(shownOnWork.toString());
            get("/practices/reviews/feedback/" + delivered, token)
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
            get("/practices/reviews/lineage?kind=FEEDBACK&feedbackId=" + delivered, token)
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
        }
        answer(delivered, ReviewIntegrationData.memberToken(scm))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        var member = "mock-jwt-member-" + identify(data.member(ws));
        get("/practices/reviews/feedback/" + delivered, member)
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        for (var token : List.of(member, "mock-jwt-member-" + admin))
            answer(delivered, token).expectStatus().isNotFound().expectBody(Void.class);
    }

    private List<String> reviewAnswers(String token) {
        return List.of(
                        "",
                        "/" + shown.getReviewId(),
                        "/tab-counts",
                        "/results?reviewId=" + shown.getReviewId(),
                        "/results/" + shown.getId(),
                        "/lineage?kind=REVIEW&reviewId=" + shown.getReviewId(),
                        "/lineage?kind=RESULT&resultId=" + shown.getId(),
                        "/feedback",
                        "/feedback/reasons",
                        "/feedback/locations")
                .stream()
                .map(path -> body("/practices/reviews" + path, token))
                .toList();
    }

    /**
     * An instance admin who enters by elevation reads no feedback about a person's work, its decisions, its checks or
     * its counts (ADR 0164, amendment of 2026-12-06). An instance admin whose own membership is a plain member reads
     * none either, and neither can decide, retry or recheck it. The owner, and a workspace admin by explicit
     * membership, read it, and team feedback only as a member of the team. An instance admin who holds the admin role
     * reads it too, until the role is taken away.
     */
    @Test
    void shouldServePersonalFeedbackOnlyToAnExplicitWorkspaceAdmin() {
        var content = List.of(
                "/practices/reviews/feedback?size=100",
                "/practices/reviews/feedback/" + shownOnWork,
                "/practices/reviews/feedback/" + shownOnWork + "/decisions",
                "/practices/reviews/" + shown.getReviewId() + "/feedback-checks",
                "/practices/reviews/feedback/reasons",
                "/practices/reviews/feedback/locations");
        var elevated = "mock-jwt-admin-"
                + accounts.save(new Account("Elevated instance admin")).getId();
        var memberOnly = "mock-jwt-admin-" + data.member(ws).getId();

        assertSoftly(softly -> {
            for (var token : List.of(elevated, memberOnly))
                for (var path : content) {
                    var read = get(path, token).expectBody(String.class).returnResult();
                    // A refusal's problem instance echoes the requested path, ids included.
                    softly.assertThat(Objects.requireNonNullElse(read.getResponseBody(), "")
                                    .replaceAll("\"instance\":\"[^\"]*\"", ""))
                            .as(path)
                            .doesNotContain(shownOnWork.toString(), shownPage.toString(), "WORKSPACE_DELIVERY_PAUSED");
                    softly.assertThat(read.getStatus().value()).as(path).isEqualTo(403);
                }
        });
        for (var token : List.of(elevated, memberOnly))
            get("/practices/reviews/queue", token).expectStatus().isOk().expectBody(Void.class);

        var before = feedbackState(shownOnWork);
        for (var token : List.of(elevated, memberOnly))
            for (var write : List.of("/retry", "/recheck"))
                send(HttpMethod.POST, "/practices/reviews/feedback/" + shownOnWork + write, Map.of(), token)
                        .expectStatus()
                        .isForbidden()
                        .expectBody(Void.class);
        assertThat(feedbackState(shownOnWork))
                .as("the feedback after the refused writes")
                .isEqualTo(before);

        assertThat(body("/practices/reviews/feedback?size=100")).as("the owner").contains(shownOnWork.toString());

        long admin = Objects.requireNonNull(data.member(ws).getId());
        role(admin, "ADMIN");
        var explicit = "mock-jwt-member-" + admin;
        var instanceAdmin = "mock-jwt-admin-" + admin;
        assertThat(body("/practices/reviews/feedback?size=100", explicit))
                .contains(shownOnWork.toString())
                .doesNotContain(teamOnWork.toString());
        assertThat(body("/practices/reviews/feedback?size=100", instanceAdmin))
                .as("an instance admin who holds the admin role")
                .contains(shownOnWork.toString());
        rows.join(ws, team, admin);
        assertThat(body("/practices/reviews/feedback?size=100", explicit))
                .contains(shownOnWork.toString(), teamOnWork.toString());

        role(admin, "MEMBER");
        for (var token : List.of(explicit, instanceAdmin))
            get("/practices/reviews/feedback?size=100", token)
                    .expectStatus()
                    .isForbidden()
                    .expectBody(Void.class);
    }

    /**
     * Staff read an observation behind feedback only where Practice reviews lists it (ADR 0125, amendment of
     * 2026-12-06): one of an operational review, or of a team while they belong to it. The rest leaves no count, no
     * history label, no practice and no gap in the order.
     */
    @Test
    void shouldLeaveNoTraceOfAPersonalObservationBehindFeedback() {
        var personal = data.result(data.onOtherWork(scm), ResultOutcome.NOT_MET, Instant.now());
        var onWork = rows.feedback(personal.getReviewId(), personal, "ON_WORK", "DELIVERED", null, true);
        var page = rows.feedback(personal.getReviewId(), personal, "PRACTICE_PAGE", "READY", null, false);
        var mixed = rows.feedback(shown.getReviewId(), personal, "ON_WORK", "DELIVERED", null, true);
        rows.basisAcrossTheBoundary(mixed, shown, 1);
        var practice = "&practiceSlug=" + scm.practice().getSlug();
        long admin = Objects.requireNonNull(data.member(ws).getId());
        role(admin, "ADMIN");
        for (var reader : List.of(ReviewIntegrationData.memberToken(scm), "mock-jwt-member-" + admin)) {
            for (var id : List.of(onWork, page)) {
                assertThat(body("/practices/reviews/feedback/" + id, reader))
                        .doesNotContain(personal.getId().toString());
                feedbackDetail(id, reader)
                        .jsonPath("$.resultCount")
                        .isEqualTo(0)
                        .jsonPath("$.basis")
                        .isEmpty();
            }
            feedbackDetail(mixed, reader)
                    .jsonPath("$.resultCount")
                    .isEqualTo(1)
                    .jsonPath("$.basis.length()")
                    .isEqualTo(1)
                    .jsonPath("$.basis[0].resultId")
                    .isEqualTo(shown.getId().toString())
                    .jsonPath("$.basis[0].ordinal")
                    .isEqualTo(0);
            var personalReview = "/practices/reviews/feedback?reviewId=" + personal.getReviewId();
            get(personalReview, reader)
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.totalElements")
                    .isEqualTo(2)
                    .jsonPath("$.content[?(@.resultCount!=0)]")
                    .isEmpty();
            get(personalReview + practice, reader)
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.totalElements")
                    .isEqualTo(0);
            assertThat(body("/practices/reviews/feedback?size=100" + practice, reader))
                    .contains(shownOnWork.toString(), mixed.toString())
                    .doesNotContain(onWork.toString(), page.toString(), teamOnWork.toString());
        }

        rows.join(ws, team, admin);
        var member = "mock-jwt-member-" + admin;
        feedbackDetail(teamOnWork, member)
                .jsonPath("$.basis[0].resultId")
                .isEqualTo(ofTeam.getId().toString());
        assertThat(body("/practices/reviews/feedback?size=100" + practice, member))
                .contains(teamOnWork.toString())
                .doesNotContain(onWork.toString());
        jdbc.sql(
                        "DELETE FROM project_team_member WHERE workspace_id = :ws AND team_id = :team AND account_id = :account")
                .param("ws", ws)
                .param("team", team)
                .param("account", admin)
                .update();
        get("/practices/reviews/feedback/" + teamOnWork, member)
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(body("/practices/reviews/feedback?size=100" + practice, member))
                .doesNotContain(teamOnWork.toString());
    }

    private WebTestClient.BodyContentSpec feedbackDetail(UUID id, String token) {
        return get("/practices/reviews/feedback/" + id, token)
                .expectStatus()
                .isOk()
                .expectBody();
    }

    /** Each count by location and by reason equals the list total with that filter. Returns the list total. */
    private long countsMatchTheList() {
        var locations = counts("/practices/reviews/feedback/locations");
        var reasons = counts("/practices/reviews/feedback/reasons");
        long total = total("");
        assertThat(locations).isNotEmpty();
        assertThat(reasons).isNotEmpty();
        assertSoftly(softly -> {
            for (var row : locations)
                softly.assertThat(total("&location=" + row.reason()))
                        .as(row.reason())
                        .isEqualTo(row.count());
            for (var row : reasons)
                softly.assertThat(total("&stopReason=" + row.reason()))
                        .as(row.reason())
                        .isEqualTo(row.count());
            softly.assertThat(
                            locations.stream().mapToLong(ReasonCountDTO::count).sum())
                    .as("locations")
                    .isEqualTo(total);
        });
        return total;
    }

    private List<ReasonCountDTO> counts(String path) {
        return Objects.requireNonNull(get(path)
                .expectStatus()
                .isOk()
                .expectBodyList(ReasonCountDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private long total(String query) {
        return Objects.requireNonNull(get("/practices/reviews/feedback?size=1" + query)
                        .expectStatus()
                        .isOk()
                        .expectBody(new ParameterizedTypeReference<OffsetPageDTO<Map<String, Object>>>() {})
                        .returnResult()
                        .getResponseBody())
                .totalElements();
    }

    private void role(long account, String role) {
        jdbc.sql("UPDATE membership SET role = :role WHERE workspace_id = :ws AND account_id = :account")
                .param("role", role)
                .param("ws", ws)
                .param("account", account)
                .update();
    }

    /** The feedback row and its decisions, as text, to compare before and after a write. */
    private String feedbackState(UUID feedback) {
        return jdbc.sql("SELECT row_to_json(f)::text || (SELECT count(*) FROM feedback_decision d"
                        + " WHERE d.feedback_id = f.id) FROM feedback f WHERE f.id = :id")
                .param("id", feedback)
                .query(String.class)
                .single();
    }

    /** A team row's id reads as an unknown id does: the same status and the same body, but for the id and request. */
    private void readsAsUnknown(String path, UUID teamId) {
        UUID unknown = UUID.randomUUID();
        String ofTeam = notFound(path.formatted(teamId)).replace(teamId.toString(), "ID");
        String ofNothing = notFound(path.formatted(unknown)).replace(unknown.toString(), "ID");
        assertThat(ofTeam).as(path).isEqualTo(ofNothing);
    }

    /** A write to a team row's id answers as one to an unknown id: the same status and body, but for the id. */
    private void writesAsUnknown(HttpMethod method, String path, Map<String, String> body) {
        UUID unknown = UUID.randomUUID();
        var ofTeam = send(method, path.formatted(teamOnWork), body)
                .expectBody(String.class)
                .returnResult();
        var ofNothing = send(method, path.formatted(unknown), body)
                .expectBody(String.class)
                .returnResult();
        assertThat(ofTeam.getStatus()).as(path).isEqualTo(ofNothing.getStatus());
        assertThat(ofTeam.getStatus().is2xxSuccessful()).as(path).isFalse();
        assertThat(withoutRequest(ofTeam.getResponseBody(), teamOnWork))
                .as(path)
                .isEqualTo(withoutRequest(ofNothing.getResponseBody(), unknown));
    }

    private static String withoutRequest(@Nullable String body, UUID id) {
        return Objects.requireNonNullElse(body, "")
                .replace(id.toString(), "ID")
                .replaceAll("\"requestId\":\"[^\"]*\"", "");
    }

    private String notFound(String path) {
        return Objects.requireNonNull(get(path)
                        .expectStatus()
                        .isNotFound()
                        .expectBody(String.class)
                        .returnResult()
                        .getResponseBody())
                .replaceAll("\"requestId\":\"[^\"]*\"", "");
    }

    private String body(String path, String token) {
        return Objects.requireNonNull(get(path, token)
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody());
    }

    private String body(String path) {
        return Objects.requireNonNull(get(path)
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody());
    }

    private WebTestClient.ResponseSpec send(HttpMethod method, String path, Map<String, String> body) {
        return send(method, path, body, ReviewIntegrationData.memberToken(scm));
    }

    private WebTestClient.ResponseSpec send(HttpMethod method, String path, Map<String, String> body, String token) {
        return http.method(method)
                .uri(root() + path)
                .headers(h -> h.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }

    private WebTestClient.ResponseSpec answer(UUID id, String token) {
        return send(HttpMethod.PUT, "/practices/feedback/" + id + "/answer", Map.of("resolution", "ADDRESSED"), token);
    }

    private long identify(Account account) {
        long id = Objects.requireNonNull(account.getId());
        var identity = new Identity();
        identity.setAccount(account);
        identity.setProviderId(Objects.requireNonNull(
                IdentityProviderFixtures.gitHub(identityProviders).getId()));
        identity.setProviderUserKey(Long.toString(id));
        identities.saveAndFlush(identity);
        return id;
    }

    private WebTestClient.ResponseSpec get(String path) {
        return get(path, ReviewIntegrationData.memberToken(scm));
    }

    private WebTestClient.ResponseSpec get(String path, String token) {
        return http.get()
                .uri(root() + path)
                .headers(h -> h.setBearerAuth(token))
                .exchange();
    }

    private String root() {
        return "/workspaces/" + scm.workspace().getWorkspaceSlug();
    }

    private void removeTeam() {
        jdbc.sql("UPDATE project_team SET removed_at = now() WHERE id = :team")
                .param("team", team)
                .update();
    }
}
