package de.tum.cit.aet.hephaestus.workspaces.review.setup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.practices.contract.ReviewedByKind;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeState;
import de.tum.cit.aet.hephaestus.practices.practice.dto.PracticeDTO;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.ReviewedBy;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.review.setup.SetupReviewRequests;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewedItem;
import de.tum.cit.aet.hephaestus.reviews.spi.SetupReviewRequest;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.LongStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

/** A workspace admin offers a team project a set of practices as its review setup, replaces it and withdraws it. */
class TeamReviewSetupControllerIntegrationTest extends BaseIntegrationTest {

    private static final String ROUTE = "/workspaces/{slug}/admin/team-projects/{team}/review-setup";

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private WebTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private TeamReviewSetupService teamSetups;

    @Autowired
    private SetupReviewRequests setupReviews;

    @Autowired
    private PracticeVersionService practiceVersions;

    private Scenario course;
    private String admin;
    private long practice;
    private UUID team;

    @BeforeEach
    void setUp() {
        course = data.scenario();
        teamMentoring(course, true);
        admin = ReviewIntegrationData.memberToken(course);
        // A team review pins a submitted version, so a team is offered a practice for team work.
        practice = practice(course, PracticeState.ACTIVE);
        team = team(course, "Cups");
    }

    @Test
    void shouldOfferAPracticeToATeamAsATeamSetupAndRecordIt() {
        var setup = offered(team, List.of(practice), UUID.randomUUID());

        assertThat(setup.practiceIds()).containsExactly(practice);
        assertThat(jdbc.queryForMap(
                        "SELECT workspace_id, name, item_kind, audience, enabled, removed_at FROM review_setup"
                                + " WHERE id = ?",
                        setup.id()))
                .containsEntry("workspace_id", workspace(course))
                .containsEntry(
                        "name", jdbc.queryForObject("SELECT slug FROM practice WHERE id = ?", String.class, practice))
                .containsEntry("item_kind", "team.board")
                .containsEntry("audience", "TEAM")
                .containsEntry("enabled", true)
                .containsEntry("removed_at", null);
        assertThat(practicesOf(setup.id())).containsExactly(practice);
        assertThat(teamsOf(setup.id())).containsExactly(team);
        assertThat(standing(team)).containsExactly(setup.id());
        assertThat(audit(team)).singleElement().satisfies(row -> {
            assertThat(row).containsEntry("action", "UPDATED").containsEntry("workspace_id", workspace(course));
            assertThat((String) row.get("new_value")).contains(setup.id().toString());
        });
    }

    @Test
    void shouldOfferThreePracticesInIdOrderAndRecordTheWholeSetOnReplacement() {
        long second = practice(course, PracticeState.ACTIVE);
        long third = practice(course, PracticeState.ACTIVE);

        var first = offered(team, List.of(third, practice, second), UUID.randomUUID());

        assertThat(first.practiceIds()).containsExactly(practice, second, third);
        assertThat(practicesOf(first.id())).containsExactly(practice, second, third);
        assertThat(standing(team)).containsExactly(first.id());
        String snapshot =
                "{\"reviewSetupId\":\"%s\",\"practiceIds\":[%d,%d,%d]}".formatted(first.id(), practice, second, third);
        assertThat(audit(team))
                .singleElement()
                .satisfies(row -> assertThat(row)
                        .containsEntry("old_value", "{\"reviewSetupId\":null,\"practiceIds\":null}")
                        .containsEntry("new_value", snapshot));

        var replacement = offered(team, List.of(third, second), UUID.randomUUID());

        assertThat(practicesOf(first.id())).containsExactly(practice, second, third);
        assertThat(practicesOf(replacement.id())).containsExactly(second, third);
        assertThat(audit(team))
                .last()
                .satisfies(row -> assertThat(row)
                        .containsEntry("old_value", snapshot)
                        .containsEntry(
                                "new_value",
                                "{\"reviewSetupId\":\"%s\",\"practiceIds\":[%d,%d]}"
                                        .formatted(replacement.id(), second, third)));
    }

    @Test
    void shouldRejectAnEmptyDuplicateNonPositiveOrOversizedList() {
        for (var ids : List.of(
                List.<Long>of(),
                List.of(practice, practice),
                List.of(0L),
                List.of(-1L),
                LongStream.rangeClosed(1, 21).boxed().toList())) {
            offer(team, ids, UUID.randomUUID()).expectStatus().isBadRequest().expectBody(Void.class);
        }
        assertThat(setupsOf(team)).isEmpty();
        assertThat(audit(team)).isEmpty();
    }

    @Test
    void shouldAnswerARepeatedOfferInAnotherOrderWithItsSetupAndWriteNothing() {
        UUID key = UUID.randomUUID();
        long another = practice(course, PracticeState.ACTIVE);
        var first = offered(team, List.of(practice, another), key);

        var again = offered(team, List.of(another, practice), key);

        AuditedRequestCheck.acceptUnchanged(TeamReviewSetupController.class, "offer");
        assertThat(again).isEqualTo(first);
        assertThat(setupsOf(team)).containsExactly(first.id());
        assertThat(audit(team))
                .singleElement()
                .satisfies(row -> assertThat((String) row.get("new_value"))
                        .contains(first.id().toString()));
    }

    @Test
    void shouldRefuseARequestKeyThatOfferedAnotherSetOrAnotherTeam() {
        UUID key = UUID.randomUUID();
        long another = practice(course, PracticeState.ACTIVE);
        var ids = List.of(practice, another);
        var first = offered(team, ids, key);
        UUID otherTeam = team(course, "Mugs");

        offer(team, List.of(practice, practice(course, PracticeState.ACTIVE)), key)
                .expectStatus()
                .isEqualTo(409)
                .expectBody(Void.class);
        offer(team, List.of(practice), key).expectStatus().isEqualTo(409).expectBody(Void.class);
        offer(otherTeam, ids, key).expectStatus().isEqualTo(409).expectBody(Void.class);

        assertThat(standing(team)).containsExactly(first.id());
        assertThat(practicesOf(first.id())).containsExactlyElementsOf(ids);
        assertThat(setupsOf(otherTeam)).isEmpty();
        assertThat(audit(team)).hasSize(1);
        assertThat(audit(otherTeam)).isEmpty();
    }

    @Test
    void shouldRefuseARequestKeyWhoseSetupWasReplacedOrWithdrawn() {
        UUID replacedKey = UUID.randomUUID();
        var replaced = offered(team, List.of(practice), replacedKey);
        var current = offered(team, List.of(practice), UUID.randomUUID());
        offer(team, List.of(practice), replacedKey)
                .expectStatus()
                .isEqualTo(409)
                .expectBody(Void.class);

        UUID otherTeam = team(course, "Mugs");
        UUID withdrawnKey = UUID.randomUUID();
        offered(otherTeam, List.of(practice), withdrawnKey);
        withdraw(admin, otherTeam).expectStatus().isNoContent().expectBody(Void.class);
        offer(otherTeam, List.of(practice), withdrawnKey)
                .expectStatus()
                .isEqualTo(409)
                .expectBody(Void.class);

        assertThat(removed(replaced.id())).isTrue();
        assertThat(standing(team)).containsExactly(current.id());
        assertThat(standing(otherTeam)).isEmpty();
    }

    @Test
    void shouldReplaceTheLastSetupWithANewVersionAndKeepTheLastAsItWas() {
        var first = offered(team, List.of(practice), UUID.randomUUID());
        long next = practice(course, PracticeState.ACTIVE);

        var second = offered(team, List.of(next), UUID.randomUUID());

        assertThat(second.id()).isNotEqualTo(first.id());
        assertThat(standing(team)).containsExactly(second.id());
        assertThat(removed(first.id())).isTrue();
        assertThat(practicesOf(first.id())).containsExactly(practice);
        assertThat(teamsOf(first.id())).containsExactly(team);
        assertThat(practicesOf(second.id())).containsExactly(next);
        assertThat(audit(team)).hasSize(2).last().satisfies(row -> {
            assertThat((String) row.get("old_value")).contains(first.id().toString());
            assertThat((String) row.get("new_value")).contains(second.id().toString());
        });
    }

    @Test
    void shouldLeaveAReviewThatStartedOnTheLastSetupWithItAndStartNoMoreOnIt() {
        var first = offered(team, List.of(practice), UUID.randomUUID());
        var started = data.resultInSetup(course, ResultOutcome.MET, Instant.now(), "v1", first.id(), true);
        UUID review = started.getReviewId();

        var second = offered(team, List.of(practice), UUID.randomUUID());

        assertThat(jdbc.queryForMap("SELECT setup_id, lineage_setup_id FROM review WHERE id = ?", review))
                .containsEntry("setup_id", first.id())
                .containsEntry("lineage_setup_id", first.id());
        assertThat(practicesOf(first.id())).containsExactly(practice);
        assertThat(jdbc.queryForObject(
                        "SELECT ended_at IS NULL FROM result WHERE id = ?", Boolean.class, started.getId()))
                .isTrue();
        assertThatThrownBy(() -> setupReviews.request(new SetupReviewRequest(
                        workspace(course),
                        first.id(),
                        new ReviewedItem.RepositoryCommit(
                                Objects.requireNonNull(course.item().getId()), null, null),
                        UUID.randomUUID(),
                        Objects.requireNonNull(course.account().getId()))))
                .isInstanceOfSatisfying(
                        ReviewRequestRejected.class,
                        refusal ->
                                assertThat(refusal.reason()).isEqualTo(ReviewRequestRejected.Reason.SETUP_UNAVAILABLE));
        assertThat(standing(team)).containsExactly(second.id());
    }

    @Test
    void shouldFindNoUnknownRemovedOrOtherWorkspaceTeam() {
        Scenario other = data.scenario();
        UUID elsewhere = team(other, "Cups");
        UUID removedTeam = team(course, "Mugs");
        jdbc.update("UPDATE project_team SET removed_at = now() WHERE id = ?", removedTeam);

        for (UUID target : List.of(UUID.randomUUID(), elsewhere, removedTeam)) {
            offer(target, List.of(practice), UUID.randomUUID())
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
            withdraw(admin, target).expectStatus().isNotFound().expectBody(Void.class);
            assertThat(setupsOf(target)).isEmpty();
            assertThat(audit(target)).isEmpty();
        }
    }

    @Test
    void shouldFindNoUnknownDraftOrOtherWorkspacePractice() {
        long elsewhere = Objects.requireNonNull(data.scenario().practice().getId());
        long draft = practice(course, PracticeState.DRAFT);

        for (long target : List.of(Long.MAX_VALUE, elsewhere, draft)) {
            offer(team, List.of(practice, target), UUID.randomUUID())
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
        }

        assertThat(setupsOf(team)).isEmpty();
        assertThat(audit(team)).isEmpty();
    }

    @Test
    void shouldRefuseMixedKindsWithoutReplacingTheTeamsSetup() {
        long pullRequests = Objects.requireNonNull(course.practice().getId());
        var earlier = offered(team, List.of(practice), UUID.randomUUID());

        offer(team, List.of(practice, pullRequests), UUID.randomUUID())
                .expectStatus()
                .isEqualTo(422)
                .expectBody(Void.class);

        assertThat(standing(team)).containsExactly(earlier.id());
        assertThat(setupsOf(team)).containsExactly(earlier.id());
    }

    @Test
    void shouldRefuseAPracticeThatDoesNotReviewTeamWorkAndOfferNothing() {
        long pullRequests = Objects.requireNonNull(course.practice().getId());
        var earlier = offered(team, List.of(practice), UUID.randomUUID());

        offer(team, List.of(pullRequests), UUID.randomUUID())
                .expectStatus()
                .isEqualTo(422)
                .expectBody(Void.class);

        assertThat(standing(team)).containsExactly(earlier.id());
        assertThat(setupsOf(team)).containsExactly(earlier.id());
        assertThat(audit(team)).hasSize(1);
    }

    @Test
    void shouldRefuseASetWithAPracticeThatHephaestusDoesNotReviewAndOfferNothing() {
        var earlier = offered(team, List.of(practice), UUID.randomUUID());
        var board = DefinitionTestFixtures.teamBoard();
        long reviewedByNobody = practice(
                course,
                PracticeState.ACTIVE,
                new PracticeDefinition(
                        board.name(),
                        board.reviewOn(),
                        board.appliesWhen(),
                        board.about(),
                        board.reads(),
                        new ReviewedBy(ReviewedByKind.NOBODY, null, List.of()),
                        board.criteria(),
                        board.script(),
                        board.scan(),
                        board.lineNotes(),
                        board.guidance(),
                        null));

        offer(team, List.of(practice, reviewedByNobody), UUID.randomUUID())
                .expectStatus()
                .isEqualTo(422)
                .expectBody(Void.class);

        assertThat(standing(team)).containsExactly(earlier.id());
        assertThat(setupsOf(team)).containsExactly(earlier.id());
        assertThat(audit(team)).hasSize(1);
    }

    @Test
    void shouldRefuseAMemberWithoutTheAdminRoleAndACallerWithoutAToken() {
        String member = "mock-jwt-member-" + data.member(workspace(course)).getId();

        send(member, team, List.of(practice), UUID.randomUUID())
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        withdraw(member, team).expectStatus().isForbidden().expectBody(Void.class);
        // Without a token the CSRF pair is needed, or the CSRF check answers first.
        String csrf = TestAuthUtils.fetchCsrfToken(client);
        client.post()
                .uri(ROUTE, course.workspace().getWorkspaceSlug(), team)
                .headers(TestAuthUtils.withCsrf(csrf))
                .bodyValue(Map.of("practiceIds", List.of(practice), "requestKey", UUID.randomUUID()))
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);

        assertThat(setupsOf(team)).isEmpty();
    }

    @Test
    void shouldAnswerBothRoutesWithNotFoundWhileTeamMentoringIsOffAndKeepTheSetup() {
        var setup = offered(team, List.of(practice), UUID.randomUUID());
        teamMentoring(course, false);

        offer(team, List.of(practice), UUID.randomUUID())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        withdraw(admin, team).expectStatus().isNotFound().expectBody(Void.class);

        assertThat(standing(team)).containsExactly(setup.id());
        assertThat(audit(team)).hasSize(1);
    }

    @Test
    void shouldWithdrawTheSetupOnceAndAnswerARepeatWithoutARecord() {
        var setup = offered(team, List.of(practice), UUID.randomUUID());

        withdraw(admin, team).expectStatus().isNoContent().expectBody(Void.class);
        withdraw(admin, team).expectStatus().isNoContent().expectBody(Void.class);
        AuditedRequestCheck.acceptUnchanged(TeamReviewSetupController.class, "withdraw");

        assertThat(standing(team)).isEmpty();
        assertThat(removed(setup.id())).isTrue();
        assertThat(practicesOf(setup.id())).containsExactly(practice);
        assertThat(audit(team)).hasSize(2).last().satisfies(row -> {
            assertThat((String) row.get("old_value")).contains(setup.id().toString());
            assertThat((String) row.get("new_value")).doesNotContain(setup.id().toString());
        });
    }

    @Test
    void shouldRecordTheRemainingSetThenWithdrawItWhenTheLastPracticeIsDeleted() {
        long second = practice(course, PracticeState.ACTIVE);
        var setup = offered(team, List.of(practice, second), UUID.randomUUID());
        String both = "{\"reviewSetupId\":\"%s\",\"practiceIds\":[%d,%d]}".formatted(setup.id(), practice, second);
        String remaining = "{\"reviewSetupId\":\"%s\",\"practiceIds\":[%d]}".formatted(setup.id(), practice);

        String uri = practiceUri(second);
        client.delete()
                .uri(uri)
                .headers(h -> h.setBearerAuth(admin))
                .exchange()
                .expectStatus()
                .isEqualTo(428)
                .expectBody(Void.class);
        client.delete()
                .uri(uri)
                .headers(h -> h.setBearerAuth(admin))
                .header("If-Match", "\"old\"")
                .exchange()
                .expectStatus()
                .isEqualTo(412)
                .expectBody(Void.class);
        assertThat(standing(team)).containsExactly(setup.id());
        assertThat(practicesOf(setup.id())).containsExactlyInAnyOrder(practice, second);

        deletePractice(second).expectStatus().isNoContent().expectBody(Void.class);

        assertThat(standing(team)).containsExactly(setup.id());
        assertThat(practicesOf(setup.id())).containsExactly(practice);
        assertThat(audit(team))
                .last()
                .satisfies(
                        row -> assertThat(row).containsEntry("old_value", both).containsEntry("new_value", remaining));

        deletePractice(practice).expectStatus().isNoContent().expectBody(Void.class);

        assertWithdrawn(team, setup.id(), practice);
    }

    @Test
    void shouldWithdrawEachTeamsSinglePracticeSetupEvenWhenTeamMentoringIsOff() {
        UUID other = team(course, "Mugs");
        var first = offered(team, List.of(practice), UUID.randomUUID());
        var second = offered(other, List.of(practice), UUID.randomUUID());
        teamMentoring(course, false);

        deletePractice(practice).expectStatus().isNoContent().expectBody(Void.class);

        assertWithdrawn(team, first.id(), practice);
        assertWithdrawn(other, second.id(), practice);
    }

    @Test
    void shouldLeaveTheTeamAndItsAuditUnchangedWhenOnlyAReplacedSetupOfferedThePractice() {
        offered(team, List.of(practice), UUID.randomUUID());
        long other = practice(course, PracticeState.ACTIVE);
        var current = offered(team, List.of(other), UUID.randomUUID());
        var before = audit(team);

        long neverOffered = practice(course, PracticeState.ACTIVE);
        deletePractice(neverOffered).expectStatus().isNoContent().expectBody(Void.class);
        deletePractice(practice).expectStatus().isNoContent().expectBody(Void.class);

        assertThat(standing(team)).containsExactly(current.id());
        assertThat(practicesOf(current.id())).containsExactly(other);
        assertThat(audit(team)).isEqualTo(before);
    }

    @Test
    void shouldRollBackWithdrawalAndAuditWhenReviewHistoryPreventsDeletion(@Autowired PracticeRepository practices) {
        var setup = offered(team, List.of(practice), UUID.randomUUID());
        var board =
                practices.findByIdAndWorkspaceId(practice, workspace(course)).orElseThrow();
        var reviewed = new Scenario(course.workspace(), course.account(), board, course.item());
        data.resultInSetup(reviewed, ResultOutcome.MET, Instant.now(), "v1", setup.id(), true);
        var before = audit(team);

        deletePractice(practice)
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.PRACTICE_HAS_REVIEW_HISTORY.uri().toString());

        assertThat(standing(team)).containsExactly(setup.id());
        assertThat(practicesOf(setup.id())).containsExactly(practice);
        assertThat(audit(team)).isEqualTo(before);
        assertThat(jdbc.queryForList(
                        "SELECT id FROM config_audit_event WHERE workspace_id = ? AND entity_type = 'PRACTICE_DEFINITION'"
                                + " AND entity_id = ? AND action = 'DELETED'",
                        workspace(course),
                        Long.toString(practice)))
                .isEmpty();
    }

    @Test
    void shouldWaitForAnOfferAndWithdrawItsSetupWhenDeletingThePractice() throws Exception {
        var held = new TeamReviewSetupDTO[1];
        var holder = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> held[0] = teamSetups.offer(workspace(course), team, List.of(practice), UUID.randomUUID()));

        var deletion = CompletableFuture.runAsync(
                () -> deletePractice(practice).expectStatus().isNoContent().expectBody(Void.class));
        holder.commitAfter(deletion, () -> assertThat(deletion).isNotDone());
        deletion.get(25, TimeUnit.SECONDS);

        assertWithdrawn(team, Objects.requireNonNull(held[0]).id(), practice);
    }

    private void assertWithdrawn(UUID target, UUID setup, long lastPractice) {
        assertThat(standing(target)).isEmpty();
        assertThat(removed(setup)).isTrue();
        assertThat(audit(target))
                .last()
                .satisfies(row -> assertThat(row)
                        .containsEntry("action", "UPDATED")
                        .containsEntry("workspace_id", workspace(course))
                        .containsEntry(
                                "old_value",
                                "{\"reviewSetupId\":\"%s\",\"practiceIds\":[%d]}".formatted(setup, lastPractice))
                        .containsEntry("new_value", "{\"reviewSetupId\":null,\"practiceIds\":null}"));
    }

    private String practiceUri(long id) {
        String slug =
                Objects.requireNonNull(jdbc.queryForObject("SELECT slug FROM practice WHERE id = ?", String.class, id));
        return "/workspaces/" + course.workspace().getWorkspaceSlug() + "/practices/" + slug;
    }

    private WebTestClient.ResponseSpec deletePractice(long id) {
        String uri = practiceUri(id);
        var practice = Objects.requireNonNull(client.get()
                .uri(uri)
                .headers(h -> h.setBearerAuth(admin))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(PracticeDTO.class)
                .returnResult()
                .getResponseBody());
        return client.delete()
                .uri(uri)
                .header("If-Match", practice.etag())
                .headers(headers -> headers.setBearerAuth(admin))
                .exchange();
    }

    @Test
    void shouldRunTwoOffersToOneTeamOneAfterTheOtherAndLeaveOneSetup() throws Exception {
        long next = practice(course, PracticeState.ACTIVE);
        var held = new TeamReviewSetupDTO[1];
        var holder = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> held[0] = teamSetups.offer(workspace(course), team, List.of(next, practice), UUID.randomUUID()));

        var later = CompletableFuture.supplyAsync(() -> offered(team, List.of(practice, next), UUID.randomUUID()));
        holder.commitAfter(later);
        var second = later.get(25, TimeUnit.SECONDS);

        var first = Objects.requireNonNull(held[0]);
        assertThat(standing(team)).containsExactly(second.id());
        assertThat(removed(first.id())).isTrue();
        assertThat(audit(team)).hasSize(2);
    }

    @Test
    void shouldWaitForARemovalOfTheTeamAndThenFindNoTeam() throws Exception {
        // The removal holds the team row as a staff removal does.
        var holder = HeldTransaction.holdIn(
                transactions, jdbc, () -> jdbc.update("UPDATE project_team SET removed_at = now() WHERE id = ?", team));

        var waiting = CompletableFuture.runAsync(() -> offer(team, List.of(practice), UUID.randomUUID())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class));
        holder.commitAfter(waiting);
        waiting.get(25, TimeUnit.SECONDS);

        assertThat(setupsOf(team)).isEmpty();
    }

    private TeamReviewSetupDTO offered(UUID target, List<Long> practiceIds, UUID key) {
        return Objects.requireNonNull(offer(target, practiceIds, key)
                .expectStatus()
                .isCreated()
                .expectBody(TeamReviewSetupDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private WebTestClient.ResponseSpec offer(UUID target, List<Long> practiceIds, UUID key) {
        return send(admin, target, practiceIds, key);
    }

    private WebTestClient.ResponseSpec send(String token, UUID target, List<Long> practiceIds, UUID key) {
        return client.post()
                .uri(ROUTE, course.workspace().getWorkspaceSlug(), target)
                .headers(headers -> headers.setBearerAuth(token))
                .bodyValue(Map.of("practiceIds", practiceIds, "requestKey", key))
                .exchange();
    }

    private WebTestClient.ResponseSpec withdraw(String token, UUID target) {
        return client.delete()
                .uri(ROUTE, course.workspace().getWorkspaceSlug(), target)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange();
    }

    private long practice(Scenario s, PracticeState state) {
        return practice(s, state, DefinitionTestFixtures.teamBoard());
    }

    private long practice(Scenario s, PracticeState state, PracticeDefinition definition) {
        return Objects.requireNonNull(transactions.execute(status -> practiceVersions
                .create(new PracticeVersionService.NewPractice(
                        workspace(s),
                        "offer-" + UUID.randomUUID().toString().substring(0, 8),
                        new ItemKind("team.board"),
                        definition,
                        null,
                        0,
                        s.account().getId(),
                        state,
                        null))
                .getId()));
    }

    private UUID team(Scenario s, String name) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, ?, now())",
                id,
                workspace(s),
                name);
        return id;
    }

    private void teamMentoring(Scenario s, boolean enabled) {
        jdbc.update("UPDATE workspace SET team_mentor_enabled = ? WHERE id = ?", enabled, workspace(s));
    }

    private static long workspace(Scenario s) {
        return Objects.requireNonNull(s.workspace().getId());
    }

    private List<@Nullable UUID> setupsOf(UUID target) {
        return jdbc.queryForList(
                "SELECT setup_id FROM review_setup_team WHERE team_id = ? ORDER BY setup_id", UUID.class, target);
    }

    private List<@Nullable UUID> standing(UUID target) {
        return jdbc.queryForList(
                "SELECT s.id FROM review_setup s JOIN review_setup_team t ON t.setup_id = s.id"
                        + " WHERE t.team_id = ? AND s.removed_at IS NULL",
                UUID.class,
                target);
    }

    private List<@Nullable Long> practicesOf(UUID setup) {
        return jdbc.queryForList(
                "SELECT practice_id FROM review_setup_practice WHERE setup_id = ? ORDER BY practice_id",
                Long.class,
                setup);
    }

    private List<@Nullable UUID> teamsOf(UUID setup) {
        return jdbc.queryForList("SELECT team_id FROM review_setup_team WHERE setup_id = ?", UUID.class, setup);
    }

    private boolean removed(UUID setup) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT removed_at IS NOT NULL FROM review_setup WHERE id = ?", Boolean.class, setup));
    }

    /** The team's audit rows, oldest first. */
    private List<Map<String, @Nullable Object>> audit(UUID target) {
        return jdbc.queryForList(
                "SELECT workspace_id, action, old_value, new_value FROM config_audit_event"
                        + " WHERE entity_type = 'TEAM_PROJECT' AND entity_id = ? ORDER BY occurred_at, id",
                target.toString());
    }
}
