package de.tum.cit.aet.hephaestus.conversation;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.conversation.spi.TeamQuestionAnswers;
import de.tum.cit.aet.hephaestus.conversation.spi.TeamQuestionAnswers.Opening;
import de.tum.cit.aet.hephaestus.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.core.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.workspace.Membership.WorkspaceRole;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

/**
 * A member's question in a team review's discussion (ADR 0165): who may ask, what a repeat answers, and that a question
 * is stored only with the request that answers it. Every refusal answers as an unknown review does.
 */
@Import(TeamQuestionIntegrationTest.Answering.class)
class TeamQuestionIntegrationTest extends AbstractTeamDiscussionStorageIntegrationTest {

    private static final String TEXT = "Is the label clear?";

    @Autowired
    private WebTestClient web;

    @Autowired
    private RecordedAnswers answers;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private ObjectMapper mapper;

    private long classmate;
    private UUID review;
    private UUID version;
    private UUID discussion;

    @BeforeEach
    void openADiscussion() {
        answers.reset();
        teamAi(true);
        classmate = account(place, Account.Status.ACTIVE);
        addToTeam(place, team, classmate);
        var reviewed = availableTeamReview(classmate);
        review = reviewed.review();
        version = reviewed.version();
        discussion = thread(place, team, review);
    }

    @Test
    void shouldStoreAQuestionUnderTheMembersNameWithTheRequestThatAnswersIt() {
        String text = "  Is the label clear? 🙂\n\nI think so.  ";

        var body = ask(author, review, UUID.randomUUID(), text)
                .expectStatus()
                .isAccepted()
                .expectBody();

        body.jsonPath("$.kind").isEqualTo("MEMBER");
        body.jsonPath("$.seq").isEqualTo(1);
        body.jsonPath("$.member.text").isEqualTo(text);
        body.jsonPath("$.member.deleted").isEqualTo(false);
        body.jsonPath("$.member.author.accountId").isEqualTo(author);
        body.jsonPath("$.member.author.you").isEqualTo(true);
        body.jsonPath("$.member.author.former").isEqualTo(false);
        body.jsonPath("$.mentor").doesNotExist();
        var question = answers.only();
        assertThat(question)
                .isEqualTo(new TeamQuestionAnswers.Question(
                        place.id(), team, review, discussion, question.messageId(), author));
        assertThat(row(question.messageId()))
                .containsEntry("thread_id", discussion)
                .containsEntry("author_account_id", author)
                .containsEntry("body", text);
    }

    @Test
    void shouldShowTheQuestionToTheRestOfTheTeamInTheOrderItWasAsked() {
        accepted(author, UUID.randomUUID(), "First");
        accepted(classmate, UUID.randomUUID(), "Second");

        web.get()
                .uri("/workspaces/{slug}/reviews/{id}/discussion", slug(), review)
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + classmate))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.entries.content[*].member.text")
                .value(texts -> assertThat(texts).isEqualTo(List.of("First", "Second")));
    }

    @Test
    void shouldRefuseEveryoneOutsideTheTeamAsForAnUnknownReview() {
        long outsider = account(place, Account.Status.ACTIVE);
        long admin = outsider(place, WorkspaceRole.ADMIN);
        long owner = outsider(place, WorkspaceRole.OWNER);
        long former = account(place, Account.Status.ACTIVE);
        addToTeam(place, team, former);
        leave(former);

        for (long other : new long[] {outsider, admin, owner, former}) {
            assertRefused(other, review);
        }
        assertNothingStored();
    }

    @Test
    void shouldRefuseAReviewOfAnotherTeamAndOfAnotherWorkspace() {
        UUID otherTeam = team(place, classmate);
        UUID otherReview = teamReview(place, otherTeam);
        thread(place, otherTeam, otherReview);
        Place elsewhere = place();
        memberships.createMembership(elsewhere.workspace(), author, WorkspaceRole.MEMBER);
        UUID theirTeam = team(elsewhere, author);
        UUID theirReview = teamReview(elsewhere, theirTeam);
        thread(elsewhere, theirTeam, theirReview);

        assertRefused(author, otherReview);
        assertRefused(author, theirReview);
        assertNothingStored();
    }

    @Test
    void shouldRefuseWhenTheReviewedVersionEnded() {
        end(version, "state = 'WITHDRAWN', title = NULL");

        assertRefused(author, review);
        assertNothingStored();
    }

    @Test
    void shouldRefuseWhenTheReviewedVersionExpired() {
        end(version, "expires_at = now() - interval '1 minute'");

        assertRefused(author, review);
        assertNothingStored();
    }

    @Test
    void shouldRefuseInARemovedTeam() {
        remove(team);

        assertRefused(author, review);
        assertNothingStored();
    }

    @Test
    void shouldRefuseAReviewWithoutADiscussionAndCreateNone() {
        UUID silent = availableTeamReview(classmate).review();
        long before = threads(team);

        assertRefused(author, silent);

        assertThat(threads(team)).isEqualTo(before);
    }

    @Test
    void shouldRefuseWhileTheWorkspaceAllowsNoAiForTeamWork() {
        teamAi(false);

        assertRefused(author, review);
        assertNothingStored();
    }

    @Test
    void shouldStoreNoQuestionThatHephaestusWillNotAnswer() {
        answers.answer(Opening.REFUSED);

        assertRefused(author, review);

        assertThat(answers.questions()).as("the mentor was asked").hasSize(1);
        assertThat(count("thread_id", discussion)).isZero();
        assertThat(lastSeq()).isZero();
    }

    @Test
    void shouldTellAMemberWhoWaitsForTooManyAnswersAndAnswerARepeatStill() {
        UUID key = UUID.randomUUID();
        accepted(author, key, TEXT);
        answers.answer(Opening.TOO_MANY);

        ask(author, review, UUID.randomUUID(), "And the colour?")
                .expectStatus()
                .isEqualTo(HttpStatus.TOO_MANY_REQUESTS)
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo(
                        "Hephaestus has not answered your earlier questions yet. Ask again when it has answered one.");
        accepted(author, key, TEXT);

        assertThat(count("thread_id", discussion)).isOne();
        assertThat(lastSeq()).isOne();
    }

    @Test
    void shouldNotTellAMemberWhoLeftThatTheyWaitForTooManyAnswers() throws Exception {
        answers.answer(Opening.TOO_MANY);
        var leaving = HeldTransaction.holdIn(transactions, jdbc, () -> leave(author));
        var asking = CompletableFuture.supplyAsync(() -> refusal(ask(author, review, UUID.randomUUID(), TEXT)));

        leaving.commitAfter(asking, () -> assertThat(asking).isNotDone());

        assertThat(asking.get(20, TimeUnit.SECONDS)).isEqualTo(unknown(classmate));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " \n\t", "  ", "​", "a\u0000b"})
    void shouldRefuseTextWithoutWordsOrThatStorageRefuses(String text) {
        assertInvalid(UUID.randomUUID(), text);
    }

    @Test
    void shouldCountTheLengthInCharactersUpToTheLimit() {
        assertInvalid(UUID.randomUUID(), "a".repeat(4001));

        accepted(author, UUID.randomUUID(), "a".repeat(4000));
    }

    @Test
    void shouldRefuseARequestWithoutAKeyOrText() {
        assertInvalid(null, TEXT);
        assertInvalid(UUID.randomUUID(), null);
    }

    @Test
    void shouldAnswerARepeatWithTheStoredQuestionAndAskOnce() {
        UUID key = UUID.randomUUID();
        byte[] first = accepted(author, key, TEXT);

        byte[] repeat = accepted(author, key, TEXT);

        assertThat(mapper.readTree(repeat)).isEqualTo(mapper.readTree(first));
        assertThat(answers.questions()).hasSize(1);
        assertThat(count("thread_id", discussion)).isOne();
        assertThat(lastSeq()).isOne();
    }

    @Test
    void shouldRefuseAKeyOfAnotherQuestionWhoeverAskedIt() {
        UUID key = UUID.randomUUID();
        accepted(author, key, TEXT);

        assertThat(refusal(ask(author, review, key, "Another question"))).isEqualTo(unknown(author));
        assertThat(refusal(ask(classmate, review, key, TEXT))).isEqualTo(unknown(classmate));

        assertThat(count("thread_id", discussion)).isOne();
    }

    @Test
    void shouldKeepTheSameKeyInTwoDiscussionsApart() {
        UUID key = UUID.randomUUID();
        UUID other = availableTeamReview(classmate).review();
        UUID otherThread = thread(place, team, other);

        accepted(author, key, TEXT);
        ask(author, other, key, TEXT).expectStatus().isAccepted().expectBody(Void.class);

        assertThat(count("thread_id", discussion)).isOne();
        assertThat(count("thread_id", otherThread)).isOne();
    }

    @Test
    void shouldStoreOneQuestionWhenARepeatRunsBesideTheFirst() throws Exception {
        UUID key = UUID.randomUUID();
        var holder = holdTheThread();
        var first = asking(author, key);
        var second = asking(author, key);

        holder.commitAfter(CompletableFuture.anyOf(first, second));

        assertThat(mapper.readTree(first.get(20, TimeUnit.SECONDS)))
                .isEqualTo(mapper.readTree(second.get(20, TimeUnit.SECONDS)));
        assertThat(count("thread_id", discussion)).isOne();
        assertThat(lastSeq()).isOne();
    }

    @Test
    void shouldRefuseAMemberWhoLeavesWhileTheyAsk() throws Exception {
        var leaving = HeldTransaction.holdIn(transactions, jdbc, () -> leave(author));
        var asking = CompletableFuture.supplyAsync(() -> refusal(ask(author, review, UUID.randomUUID(), TEXT)));

        leaving.commitAfter(asking, () -> assertThat(asking).isNotDone());

        assertThat(asking.get(20, TimeUnit.SECONDS)).isEqualTo(unknown(classmate));
        assertThat(count("thread_id", discussion)).isZero();
        assertThat(lastSeq()).isZero();
    }

    @Test
    void shouldRefuseWhenTheTeamIsRemovedWhileAMemberAsks() throws Exception {
        var removing = HeldTransaction.holdIn(transactions, jdbc, () -> remove(team));
        var asking = CompletableFuture.supplyAsync(() -> refusal(ask(author, review, UUID.randomUUID(), TEXT)));

        removing.commitAfter(asking, () -> assertThat(asking).isNotDone());

        assertThat(asking.get(20, TimeUnit.SECONDS)).isEqualTo(unknown(classmate));
        assertThat(count("thread_id", discussion)).isZero();
    }

    @Test
    void shouldEmptyTheQuestionWhenItsAuthorIsErasedAndStoreNothingAgainUnderItsKey() {
        UUID key = UUID.randomUUID();
        accepted(author, key, TEXT);
        UUID question = answers.only().messageId();

        erase(author);

        assertThat(row(question))
                .containsEntry("author_account_id", null)
                .containsEntry("body", null)
                .doesNotContainEntry("redacted_at", null);
        assertThat(refusal(ask(classmate, review, key, TEXT))).isEqualTo(unknown(classmate));
        assertThat(count("thread_id", discussion)).isOne();
    }

    private void erase(long subject) {
        var administrator = AccountFixtures.withStatus("Operator", Account.Status.ACTIVE);
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long administratorId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        UUID request = personData
                .preview(administratorId, subject, List.of())
                .request()
                .getId();
        personData.requestErasure(request, administratorId, true, false);
        personData.run(request);
    }

    private HeldTransaction holdTheThread() throws InterruptedException {
        return HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.queryForList("SELECT id FROM team_thread WHERE id = ? FOR UPDATE", discussion));
    }

    private CompletableFuture<byte[]> asking(long asker, UUID key) {
        return CompletableFuture.supplyAsync(() -> accepted(asker, key, TEXT));
    }

    private void teamAi(boolean enabled) {
        jdbc.update("UPDATE workspace SET team_mentor_enabled = ? WHERE id = ?", enabled, place.id());
    }

    private void leave(long member) {
        jdbc.update("DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", team, member);
    }

    private long outsider(Place in, WorkspaceRole role) {
        long id = Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Staff", Account.Status.ACTIVE))
                .getId());
        memberships.createMembership(in.workspace(), id, role);
        return id;
    }

    private long lastSeq() {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT last_seq FROM team_thread WHERE id = ?", Long.class, discussion));
    }

    private void assertNothingStored() {
        assertThat(answers.questions()).isEmpty();
        assertThat(Objects.requireNonNull(jdbc.queryForObject("SELECT count(*) FROM team_message", Long.class)))
                .isZero();
        assertThat(Objects.requireNonNull(
                        jdbc.queryForObject("SELECT coalesce(max(last_seq), 0) FROM team_thread", Long.class)))
                .isZero();
    }

    private void assertRefused(long asker, UUID reviewId) {
        assertThat(refusal(ask(asker, reviewId, UUID.randomUUID(), TEXT))).isEqualTo(unknown(asker));
    }

    /** The body alone decides a 400, so it says nothing about the review to someone outside the team. */
    private void assertInvalid(@Nullable UUID key, @Nullable String text) {
        long outsider = account(place, Account.Status.ACTIVE);
        for (long asker : new long[] {author, outsider}) {
            ask(asker, review, key, text).expectStatus().isBadRequest().expectBody(Void.class);
        }
        assertNothingStored();
    }

    private String unknown(long asker) {
        return refusal(ask(asker, UUID.randomUUID(), UUID.randomUUID(), TEXT));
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
        var body = new HashMap<String, @Nullable Object>();
        body.put("requestKey", key);
        body.put("text", text);
        return web.post()
                .uri("/workspaces/{slug}/reviews/{id}/discussion/questions", slug(), reviewId)
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + asker))
                .bodyValue(body)
                .exchange();
    }

    private String slug() {
        return place.workspace().getWorkspaceSlug();
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Answering {
        @Bean
        RecordedAnswers recordedAnswers() {
            return new RecordedAnswers();
        }
    }

    /** Takes each question once, as the contract asks, and keeps it also when the caller rolls back. */
    static class RecordedAnswers implements TeamQuestionAnswers {
        private final Map<UUID, Question> taken = new ConcurrentHashMap<>();
        private volatile Opening answer = Opening.OPENED;

        @Override
        public Opening open(Question question) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .as("the question and its request commit together")
                    .isTrue();
            taken.put(question.messageId(), question);
            return answer;
        }

        void reset() {
            taken.clear();
            answer = Opening.OPENED;
        }

        void answer(Opening next) {
            answer = next;
        }

        List<Question> questions() {
            return List.copyOf(taken.values());
        }

        Question only() {
            assertThat(taken).hasSize(1);
            return taken.values().iterator().next();
        }
    }
}
