package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.privacy.TestErasure;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamQuestions;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorIntake;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.ObjectMapper;

/**
 * A member's question with the mentor's real answering bean (RV3b4): the request, its source and its attempt that the
 * question opens, the limit of waiting questions, and what removes them. Nothing here calls a model; the agent runtime
 * is off in tests, so every request stays queued. The mentor's rows are read as the table owner: row-level security
 * shows the application role a team's rows only while the team is bound.
 */
class TeamQuestionAnsweringIntegrationTest extends AbstractTeamDiscussionStorageIntegrationTest {

    private static final String TEXT = "Is the label clear?";

    private static final int WAITING = MentorIntake.TEAM_QUESTIONS_WAITING;

    /** The table owner, which row-level security does not limit. */
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    @Autowired
    private WebTestClient web;

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private TeamQuestions questions;

    private long classmate;
    private UUID review;
    private UUID discussion;

    @BeforeEach
    void openADiscussion() {
        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", place.id());
        classmate = account(place, Account.Status.ACTIVE);
        addToTeam(place, team, classmate);
        review = availableTeamReview(classmate).review();
        discussion = thread(place, team, review);
    }

    @Test
    void shouldOpenARequestOfTheTeamThatNamesTheAskerAndTheAskedReview() {
        accepted(author, UUID.randomUUID(), TEXT);

        var request = owner.queryForMap(
                "SELECT * FROM mentor_request WHERE workspace_id = ? AND team_id = ?", place.id(), team);
        assertThat(request)
                .containsEntry("owner_kind", "TEAM")
                .containsEntry("kind", "MESSAGE")
                .containsEntry("state", "OPEN")
                .containsEntry("account_id", author)
                .containsEntry("review_id", review)
                .containsEntry("audience_transport", "APP")
                .containsEntry("audience_container_id", discussion.toString());
        var source = owner.queryForMap("SELECT * FROM mentor_source WHERE id = ?", request.get("source_id"));
        assertThat(source)
                .containsEntry("owner_kind", "TEAM")
                .containsEntry("team_id", team)
                .containsEntry("review_id", review)
                .containsEntry("account_id", author)
                .containsEntry("container_id", discussion.toString())
                .containsEntry(
                        "native_message_id",
                        jdbc.queryForObject(
                                "SELECT id::text FROM team_message WHERE thread_id = ?", String.class, discussion));
        assertThat(owner.queryForMap("SELECT * FROM mentor_attempt WHERE request_id = ?", request.get("id")))
                .containsEntry("work_class", "INTERACTIVE")
                .containsEntry("state", "QUEUED")
                .containsEntry("owner_kind", "TEAM");
    }

    @Test
    void shouldAnswerARepeatAtTheLimitBesideItsFirstRequestWithTheStoredQuestionAndNot429() throws Exception {
        for (int waiting = 1; waiting < WAITING; waiting++) {
            accepted(author, UUID.randomUUID(), "Question " + waiting);
        }
        UUID key = UUID.randomUUID();
        var holder = holdTheThread();
        var first = asking(author, key);
        var second = asking(author, key);

        // One request took the last place under the limit and waits for the thread; its repeat waits for the team.
        holder.commitAfter(CompletableFuture.anyOf(first, second), () -> holder.awaitBlocked(2));

        assertThat(mapper.readTree(first.get(20, TimeUnit.SECONDS)))
                .isEqualTo(mapper.readTree(second.get(20, TimeUnit.SECONDS)));
        assertThat(requests(author)).isEqualTo(WAITING);
        assertThat(count("thread_id", discussion)).isEqualTo(WAITING);
        assertThat(owner.queryForObject(
                        "SELECT count(*) FROM mentor_source WHERE team_id = ? AND native_message_id = ("
                                + "SELECT id::text FROM team_message WHERE thread_id = ? AND body = ?)",
                        Long.class,
                        team,
                        discussion,
                        TEXT))
                .as("one request for the question")
                .isOne();
    }

    @Test
    void shouldRefuseTheQuestionAfterTheLimitAndStoreNothingOfIt() {
        for (int waiting = 1; waiting <= WAITING; waiting++) {
            accepted(author, UUID.randomUUID(), "Question " + waiting);
        }

        ask(author, review, UUID.randomUUID(), TEXT).expectStatus().isEqualTo(HttpStatus.TOO_MANY_REQUESTS);

        assertThat(requests(author)).isEqualTo(WAITING);
        assertThat(count("thread_id", discussion)).isEqualTo(WAITING);
        accepted(classmate, UUID.randomUUID(), TEXT);
        assertThat(requests(classmate)).as("the limit is each member's own").isOne();
    }

    @Test
    void shouldGiveAnOutsiderTheAnswerOfAnUnknownReviewAndOpenNothing() {
        long outsider = account(place, Account.Status.ACTIVE);

        assertThat(refusal(ask(outsider, review, UUID.randomUUID(), TEXT)))
                .isEqualTo(refusal(ask(outsider, UUID.randomUUID(), UUID.randomUUID(), TEXT)));

        assertThat(mentorRows()).containsOnly(0L);
        assertThat(count("thread_id", discussion)).isZero();
    }

    @Test
    void shouldDeleteTheQuestionsSourceRequestAndAttemptWithTheAskedReview() {
        accepted(author, UUID.randomUUID(), TEXT);
        assertThat(mentorRows()).containsOnly(1L);

        jdbc.update("DELETE FROM review_item WHERE review_id = ?", review);
        jdbc.update("DELETE FROM review_job WHERE review_id = ?", review);
        jdbc.update("DELETE FROM review WHERE id = ?", review);

        assertThat(mentorRows()).containsOnly(0L);
        assertThat(threads(team)).as("the discussion went with its review").isOne();
    }

    @Test
    void shouldDeleteTheAskersRequestsWhenTheAskerIsErased() {
        accepted(author, UUID.randomUUID(), TEXT);
        accepted(classmate, UUID.randomUUID(), "And the colour?");

        erase(author);

        assertThat(requests(author)).isZero();
        assertThat(owner.queryForObject("SELECT count(*) FROM mentor_source WHERE account_id = ?", Long.class, author))
                .isZero();
        assertThat(owner.queryForObject("SELECT count(*) FROM mentor_attempt WHERE account_id = ?", Long.class, author))
                .isZero();
        assertThat(requests(classmate)).as("another member's question stays").isOne();
    }

    @Test
    void shouldOpenNoRequestForAMemberWhoLeavesWhileTheyAsk() throws Exception {
        var leaving = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.update(
                        "DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", team, author));
        var asking = CompletableFuture.supplyAsync(
                () -> refusal(ask(author, review, UUID.randomUUID(), TEXT)), Thread::startVirtualThread);

        leaving.commitAfter(asking, () -> assertThat(asking).isNotDone());

        asking.get(20, TimeUnit.SECONDS);
        assertThat(mentorRows()).containsOnly(0L);
    }

    /**
     * Condition (a): the mentor may use a result only while every current member reads it on the team review page. A
     * result that another team's review recorded is not read by a member outside that team, so the team does not read
     * it; and no result is read through a review of another team.
     */
    @Test
    void shouldReadAsTheTeamsOnlyTheResultsThatEveryCurrentMemberReads() {
        var ours = teamProblem(place, team, author);
        UUID otherTeam = team(place, classmate);
        var theirs = teamProblem(place, otherTeam, classmate);

        assertThat(readableByTheTeam(ours.review(), List.of(ours.result(), theirs.result())))
                .containsExactly(ours.result());
        assertThat(readableByTheTeam(theirs.review(), List.of(ours.result(), theirs.result())))
                .as("a review that the author cannot read")
                .isEmpty();
    }

    /** How many sources, requests and attempts of the team exist. */
    private List<Long> mentorRows() {
        return List.of(teamRows("mentor_source"), teamRows("mentor_request"), teamRows("mentor_attempt"));
    }

    private long teamRows(String table) {
        return Objects.requireNonNull(owner.queryForObject(
                "SELECT count(*) FROM " + table + " WHERE workspace_id = ? AND team_id = ?",
                Long.class,
                place.id(),
                team));
    }

    private Set<UUID> readableByTheTeam(UUID reviewId, List<UUID> results) {
        return Objects.requireNonNull(
                transactions.execute(status -> questions.readableByTheTeam(place.id(), team, reviewId, results)));
    }

    private long requests(long asker) {
        return Objects.requireNonNull(owner.queryForObject(
                "SELECT count(*) FROM mentor_request WHERE team_id = ? AND account_id = ?", Long.class, team, asker));
    }

    private void erase(long subject) {
        var administrator = AccountFixtures.withStatus("Operator", Account.Status.ACTIVE);
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        var personData = TestErasure.of(beans)
                .only(
                        "mentor_attempt_basis_edge",
                        "mentor_attempt_basis",
                        "mentor_attempt",
                        "mentor_request",
                        "mentor_source",
                        "team_message")
                .build();
        UUID request = personData
                .preview(administratorId, subject, List.of())
                .request()
                .getId();
        personData.requestErasure(request, administratorId, true, false);
        ErasureFixtures.run(personData, request);
    }

    private HeldTransaction holdTheThread() throws InterruptedException {
        return HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.queryForList("SELECT id FROM team_thread WHERE id = ? FOR UPDATE", discussion));
    }

    private CompletableFuture<byte[]> asking(long asker, UUID key) {
        return CompletableFuture.supplyAsync(() -> accepted(asker, key, TEXT), Thread::startVirtualThread);
    }

    private static String refusal(WebTestClient.ResponseSpec answer) {
        return shapeOf(Objects.requireNonNull(
                answer.expectStatus().isNotFound().expectBody().returnResult().getResponseBody()));
    }

    private byte[] accepted(long asker, UUID key, String text) {
        return Objects.requireNonNull(ask(asker, review, key, text)
                .expectStatus()
                .isAccepted()
                .expectBody()
                .returnResult()
                .getResponseBody());
    }

    private WebTestClient.ResponseSpec ask(long asker, UUID reviewId, @Nullable UUID key, @Nullable String text) {
        Map<String, @Nullable Object> body = new HashMap<>();
        body.put("requestKey", key);
        body.put("text", text);
        return web.post()
                .uri(
                        "/workspaces/{slug}/reviews/{id}/discussion/questions",
                        place.workspace().getWorkspaceSlug(),
                        reviewId)
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + asker))
                .bodyValue(body)
                .exchange();
    }
}
