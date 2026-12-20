package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredMessageDeletions;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamQuestionAnswers;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamQuestionAnswers.AnswerState;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamQuestionAnswers.Opening;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionSynchronization;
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
    private RestoredMessageDeletions restored;

    @Autowired
    private TeamQuestionWithdrawals withdrawals;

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
        body.jsonPath("$.member.author.displayName").isEqualTo("Student");
        body.jsonPath("$.member.author.you").isEqualTo(true);
        body.jsonPath("$.member.author.former").isEqualTo(false);
        body.jsonPath("$.mentor").doesNotExist();
        var question = answers.only();
        assertThat(question)
                .isEqualTo(new TeamQuestionAnswers.Question(
                        place.id(), team, review, discussion, question.messageId(), author));
        assertThat(answers.commits()).containsExactly(true);
        assertThat(row(question.messageId()))
                .containsEntry("thread_id", discussion)
                .containsEntry("author_account_id", author)
                .containsEntry("body", text);
    }

    @Test
    void shouldShowTheQuestionToTheRestOfTheTeamInTheOrderItWasAsked() {
        accepted(author, UUID.randomUUID(), "First");
        accepted(classmate, UUID.randomUUID(), "Second");

        discussion(classmate)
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
        UUID otherReview = availableTeamReview(place, otherTeam, classmate).review();
        thread(place, otherTeam, otherReview);
        Place elsewhere = place();
        memberships.createMembership(elsewhere.workspace(), author, WorkspaceRole.MEMBER);
        UUID theirTeam = team(elsewhere, author);
        UUID theirReview = availableTeamReview(elsewhere, theirTeam, author).review();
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
        assertInvalid(UUID.randomUUID(), "\uD83D\uDE42".repeat(4001));

        accepted(author, UUID.randomUUID(), "a".repeat(4000));
        accepted(author, UUID.randomUUID(), "\uD83D\uDE42".repeat(4000));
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

        // Both have looked for the question once and found none.
        holder.commitAfter(CompletableFuture.anyOf(first, second), this::awaitTwoWaitingWriters);

        assertThat(mapper.readTree(first.get(20, TimeUnit.SECONDS)))
                .isEqualTo(mapper.readTree(second.get(20, TimeUnit.SECONDS)));
        assertThat(answers.questions())
                .as("both opened the request of one message")
                .hasSize(2);
        assertThat(Set.copyOf(answers.questions())).hasSize(1);
        assertThat(count("thread_id", discussion)).isOne();
        assertThat(lastSeq()).isOne();
    }

    @Test
    void shouldRefuseAMemberWhoLeavesWhileTheyAsk() throws Exception {
        var leaving = HeldTransaction.holdIn(transactions, jdbc, () -> leave(author));
        var asking = CompletableFuture.supplyAsync(() -> refusal(ask(author, review, UUID.randomUUID(), TEXT)));

        leaving.commitAfter(asking, () -> assertThat(asking).isNotDone());

        assertThat(asking.get(20, TimeUnit.SECONDS)).isEqualTo(unknown(classmate));
        assertThat(answers.commits())
                .as("the request rolled back with the question")
                .containsExactly(false);
        assertThat(count("thread_id", discussion)).isZero();
        assertThat(lastSeq()).isZero();
    }

    @Test
    void shouldRefuseWhenTheReviewedVersionEndsWhileAMemberWaits() throws Exception {
        var withdrawing = HeldTransaction.holdIn(transactions, jdbc, () -> {
            jdbc.queryForList("SELECT id FROM team_thread WHERE id = ? FOR UPDATE", discussion);
            end(version, "state = 'WITHDRAWN', title = NULL");
        });
        var asking = CompletableFuture.supplyAsync(() -> refusal(ask(author, review, UUID.randomUUID(), TEXT)));

        withdrawing.commitAfter(asking, () -> assertThat(asking).isNotDone());

        assertThat(asking.get(20, TimeUnit.SECONDS)).isEqualTo(unknown(author));
        assertThat(answers.commits())
                .as("the request rolled back with the question")
                .containsExactly(false);
        assertThat(count("thread_id", discussion)).isZero();
    }

    @Test
    void shouldStoreAQuestionBeforeAWithdrawalThatCameAfterIt() throws Exception {
        var holder = holdTheThread();
        var asking = asking(author, UUID.randomUUID());
        var withdrawing = new CompletableFuture<Boolean>();

        // The question waits for the thread, its last lock, and the withdrawal waits for the question.
        holder.commitAfter(asking, () -> {
            withdrawing.completeAsync(() -> {
                end(version, "state = 'WITHDRAWN', title = NULL");
                return true;
            });
            awaitTwoWaitingWriters();
            assertThat(withdrawing).isNotDone();
        });

        asking.get(20, TimeUnit.SECONDS);
        withdrawing.get(20, TimeUnit.SECONDS);
        assertThat(count("thread_id", discussion)).isOne();
        assertRefused(author, review);
    }

    @Test
    void shouldNotTellAMemberWhoseVersionWasWithdrawnThatTheyWaitForTooManyAnswers() throws Exception {
        answers.answer(Opening.TOO_MANY);
        var withdrawing =
                HeldTransaction.holdIn(transactions, jdbc, () -> end(version, "state = 'WITHDRAWN', title = NULL"));
        var asking = CompletableFuture.supplyAsync(() -> refusal(ask(author, review, UUID.randomUUID(), TEXT)));

        withdrawing.commitAfter(asking, () -> assertThat(asking).isNotDone());

        assertThat(asking.get(20, TimeUnit.SECONDS)).isEqualTo(unknown(author));
    }

    @Test
    void shouldRefuseAMemberWhoseErasureStartsWhileTheyAsk() throws Exception {
        var erasing = HeldTransaction.holdIn(transactions, jdbc, () -> deleting(author));
        var asking = CompletableFuture.supplyAsync(() -> refusal(ask(author, review, UUID.randomUUID(), TEXT)));

        erasing.commitAfter(asking, () -> assertThat(asking).isNotDone());

        assertThat(asking.get(20, TimeUnit.SECONDS)).isEqualTo(unknown(classmate));
        assertNothingStored();
    }

    @Test
    void shouldRefuseWhenTheWorkspaceIsSuspendedWhileAMemberAsks() throws Exception {
        var suspending = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", place.id()));
        var asking = CompletableFuture.runAsync(() -> refusal(ask(author, review, UUID.randomUUID(), TEXT)));

        suspending.commitAfter(asking, () -> assertThat(asking).isNotDone());
        asking.get(20, TimeUnit.SECONDS);

        assertNothingStored();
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

    @Test
    void shouldShowWhatBecomesOfAQuestionUntilItsAnswerIsThere() {
        UUID key = UUID.randomUUID();
        accepted(author, key, TEXT);
        UUID question = answers.only().messageId();

        ask(author, review, key, TEXT)
                .expectBody()
                .jsonPath("$.member.answerState")
                .isEqualTo("WAITING");
        discussion(classmate)
                .jsonPath("$.entries.content[0].member.answerState")
                .isEqualTo("WAITING");

        answers.tell(question, AnswerState.NOT_ANSWERED);
        discussion(classmate)
                .jsonPath("$.entries.content[0].member.answerState")
                .isEqualTo("NOT_ANSWERED");

        answers.tell(question, null);
        discussion(classmate)
                .jsonPath("$.entries.content[0].member.answerState")
                .doesNotExist();
    }

    @Test
    void shouldTakeBackTheAskersQuestionWithTheAnswerAndTheRequest() {
        UUID key = UUID.randomUUID();
        accepted(author, key, TEXT);
        UUID question = answers.only().messageId();
        UUID answer = answered(question);

        withdraw(author, review, question).expectStatus().isNoContent().expectBody(Void.class);

        assertThat(answers.withdrawn()).containsExactly(question);
        assertThat(row(question))
                .containsEntry("author_account_id", null)
                .containsEntry("body", null)
                .doesNotContainEntry("redacted_at", null);
        assertThat(row(answer)).containsEntry("body", null).doesNotContainEntry("redacted_at", null);
        var read = discussion(classmate);
        read.jsonPath("$.entries.content[0].member.deleted").isEqualTo(true);
        read.jsonPath("$.entries.content[0].member.author").doesNotExist();
        read.jsonPath("$.entries.content[0].member.text").doesNotExist();
        read.jsonPath("$.entries.content[0].member.answerState").doesNotExist();
        read.jsonPath("$.entries.content[1].mentor.status").isEqualTo("STALE");
        withdraw(author, review, question).expectStatus().isNoContent().expectBody(Void.class);
        assertThat(refusal(withdraw(classmate, review, question)))
                .as("the repeat of another member learns nothing about the question")
                .isEqualTo(unknownWithdrawal(classmate));
        assertThat(refusal(ask(author, review, key, TEXT))).isEqualTo(unknown(author));
        assertThat(withdrawalFacts(question))
                .as("a restore of an older backup empties it again")
                .isOne();
        assertThat(jdbc.queryForObject(
                        "SELECT refs->>'accountId' FROM privacy_journal WHERE refs->>'entryId' = ?",
                        String.class,
                        question.toString()))
                .isEqualTo(Long.toString(author));
        jdbc.update("DELETE FROM privacy_journal WHERE refs->>'entryId' = ?", question.toString());
        assertThat(refusal(withdraw(author, review, question)))
                .as("an empty question without the author's record")
                .isEqualTo(unknownWithdrawal(author));
    }

    @Test
    void shouldNotStoreAgainAQuestionThatARestoreLacksButTheJournalKept() {
        UUID key = UUID.randomUUID();
        UUID question = UUID.nameUUIDFromBytes((discussion + ":" + key).getBytes(StandardCharsets.UTF_8));
        // As recovery leaves it after restoring a backup from before the question: the fact, but no row.
        jdbc.update(
                "INSERT INTO privacy_journal(entry_id, kind, refs, recorded_at, requires_shipping, shipped_at)"
                        + " VALUES (gen_random_uuid(), 'ENTRY_DELETED', CAST(? AS jsonb), now(), false, now())",
                "{\"workspaceId\": " + place.id() + ", \"entryId\": \"" + question + "\"}");

        assertThat(refusal(ask(author, review, key, TEXT))).isEqualTo(unknown(author));

        assertThat(answers.questions()).isEmpty();
        assertThat(count("thread_id", discussion)).isZero();
        accepted(author, UUID.randomUUID(), TEXT);
    }

    @Test
    void shouldEmptyAQuestionAgainWhenARestoreBringsItBack() {
        accepted(author, UUID.randomUUID(), TEXT);
        UUID question = answers.only().messageId();
        UUID answer = answered(question);

        // The restored database holds the question as it was before its author took it back.
        assertThat(restored.deleteAgain(place.id(), question)).isTrue();

        assertThat(answers.withdrawn()).containsExactly(question);
        assertThat(row(question))
                .containsEntry("author_account_id", null)
                .containsEntry("body", null)
                .doesNotContainEntry("redacted_at", null);
        assertThat(row(answer)).containsEntry("body", null);
        assertThat(restored.deleteAgain(place.id(), question))
                .as("a replay changes nothing")
                .isFalse();
        assertThat(restored.deleteAgain(place.id(), UUID.randomUUID())).isFalse();
        assertThat(withdrawalFacts(question)).as("a replay records no new fact").isZero();
    }

    @Test
    void shouldLetNobodyElseTakeAQuestionBack() {
        accepted(author, UUID.randomUUID(), TEXT);
        UUID question = answers.only().messageId();
        UUID answer = answered(question);
        UUID otherReview = availableTeamReview(classmate).review();
        thread(place, team, otherReview);
        long owner = outsider(place, WorkspaceRole.OWNER);

        assertThat(refusal(withdraw(classmate, review, question))).isEqualTo(unknownWithdrawal(classmate));
        assertThat(refusal(withdraw(owner, review, question))).isEqualTo(unknownWithdrawal(owner));
        assertThat(refusal(withdraw(author, otherReview, question))).isEqualTo(unknownWithdrawal(author));
        assertThat(refusal(withdraw(author, review, answer))).isEqualTo(unknownWithdrawal(author));
        assertThat(refusal(withdraw(author, review, UUID.randomUUID()))).isEqualTo(unknownWithdrawal(author));
        leave(author);
        assertThat(refusal(withdraw(author, review, question))).isEqualTo(unknownWithdrawal(classmate));

        assertThat(answers.withdrawn()).isEmpty();
        assertThat(row(question)).containsEntry("body", TEXT);
        assertThat(row(answer)).containsEntry("redacted_at", null);
    }

    /**
     * While team mentoring is off, nobody reads the discussion, but the author still takes back their own words. The
     * exception is for the author alone: a classmate and an owner get the answer for an unknown question.
     */
    @Test
    void shouldTakeAQuestionBackWhileTeamMentoringIsOffAndLetNobodyElse() {
        accepted(author, UUID.randomUUID(), TEXT);
        UUID question = answers.only().messageId();
        long owner = outsider(place, WorkspaceRole.OWNER);
        teamAi(false);

        assertThat(refusal(withdraw(classmate, review, question))).isEqualTo(unknownWithdrawal(classmate));
        assertThat(refusal(withdraw(owner, review, question))).isEqualTo(unknownWithdrawal(owner));
        assertThat(row(question)).containsEntry("body", TEXT);

        withdraw(author, review, question).expectStatus().isNoContent().expectBody(Void.class);

        assertThat(row(question)).containsEntry("body", null);
        assertThat(answers.withdrawn()).containsExactly(question);
    }

    @Test
    void shouldTakeAQuestionBackAlsoWithoutTeamAiAndAfterTheVersionEnded() {
        accepted(author, UUID.randomUUID(), TEXT);
        UUID question = answers.only().messageId();
        teamAi(false);
        end(version, "state = 'WITHDRAWN', title = NULL");

        withdraw(author, review, question).expectStatus().isNoContent().expectBody(Void.class);

        assertThat(row(question)).containsEntry("body", null);
    }

    @Test
    void shouldAnswerTheAuthorsRetryAsTheFirstWithdrawalThatItWaitedFor() throws Exception {
        accepted(author, UUID.randomUUID(), TEXT);
        UUID question = answers.only().messageId();
        // The first request holds its withdrawal uncommitted, so the retry still finds the question with its author.
        var first = HeldTransaction.holdIn(
                transactions, jdbc, () -> withdrawals.withdraw(place.id(), review, question, author));
        var retry = CompletableFuture.runAsync(() ->
                withdraw(author, review, question).expectStatus().isNoContent().expectBody(Void.class));

        first.commitAfter(retry, () -> assertThat(retry).isNotDone());
        retry.get(20, TimeUnit.SECONDS);

        assertThat(row(question)).containsEntry("body", null);
        assertThat(withdrawalFacts(question)).isOne();
    }

    @Test
    void shouldRedactAnAnswerThatIsPostedWhileItsQuestionIsTakenBack() throws Exception {
        accepted(author, UUID.randomUUID(), TEXT);
        UUID question = answers.only().messageId();
        var answer = new AtomicReference<UUID>();
        // A writer of an answer holds the thread first and then the redaction lock in shared mode.
        var posting = HeldTransaction.holdIn(transactions, jdbc, () -> {
            jdbc.queryForList("SELECT id FROM team_thread WHERE id = ? FOR NO KEY UPDATE", discussion);
            jdbc.query("SELECT public.lock_team_redaction_shared()", rs -> {});
            UUID id = insertRow(with(composed("ANSWER", 2), "thread_id", discussion));
            insertSource(source(id, 0, "MESSAGE", question));
            answer.set(id);
        });
        var withdrawing = CompletableFuture.runAsync(() ->
                withdraw(author, review, question).expectStatus().isNoContent().expectBody(Void.class));

        posting.commitAfter(withdrawing, () -> assertThat(withdrawing).isNotDone());
        withdrawing.get(20, TimeUnit.SECONDS);

        assertThat(row(question)).containsEntry("body", null);
        assertThat(row(Objects.requireNonNull(answer.get()))).containsEntry("body", null);
    }

    private long withdrawalFacts(UUID question) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM privacy_journal WHERE kind = 'ENTRY_DELETED' AND refs->>'workspaceId' = ?"
                        + " AND refs->>'entryId' = ?",
                Long.class,
                Long.toString(place.id()),
                question.toString()));
    }

    private UUID answered(UUID question) {
        return Objects.requireNonNull(transactions.execute(status -> {
            UUID id = insertRow(with(composed("ANSWER", 2), "thread_id", discussion));
            insertSource(source(id, 0, "MESSAGE", question));
            return id;
        }));
    }

    private WebTestClient.ResponseSpec withdraw(long asker, UUID reviewId, UUID question) {
        return web.delete()
                .uri("/workspaces/{slug}/reviews/{id}/discussion/questions/{question}", slug(), reviewId, question)
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + asker))
                .exchange();
    }

    private String unknownWithdrawal(long asker) {
        return refusal(withdraw(asker, UUID.randomUUID(), UUID.randomUUID()));
    }

    private WebTestClient.BodyContentSpec discussion(long reader) {
        return web.get()
                .uri("/workspaces/{slug}/reviews/{id}/discussion", slug(), review)
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + reader))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody();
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

    private void awaitTwoWaitingWriters() {
        Awaitility.await().atMost(20, TimeUnit.SECONDS).until(() -> {
            jdbc.execute("SELECT pg_stat_clear_snapshot()");
            return Objects.requireNonNull(jdbc.queryForObject(
                            "SELECT count(*) FROM pg_stat_activity WHERE datname = current_database()"
                                    + " AND wait_event_type = 'Lock'",
                            Long.class))
                    >= 2;
        });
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
            assertThat(invalid(asker, review, key, text)).isEqualTo(invalid(asker, UUID.randomUUID(), key, text));
        }
        assertNothingStored();
    }

    private String invalid(long asker, UUID reviewId, @Nullable UUID key, @Nullable String text) {
        return shapeOf(Objects.requireNonNull(ask(asker, reviewId, key, text)
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .returnResult()
                .getResponseBody()));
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
        /** It stands in for the mentor's answering bean, which the server also has. */
        @Bean
        @Primary
        RecordedAnswers recordedAnswers() {
            return new RecordedAnswers();
        }
    }

    /** Records each call, also one that the caller rolls back. */
    static class RecordedAnswers implements TeamQuestionAnswers {
        private final List<Question> taken = new CopyOnWriteArrayList<>();
        private final List<Boolean> commits = new CopyOnWriteArrayList<>();
        private final Map<UUID, AnswerState> answerStates = new ConcurrentHashMap<>();
        private final Set<UUID> withdrawn = ConcurrentHashMap.newKeySet();
        private volatile Opening answer = Opening.OPENED;

        @Override
        public Opening open(Question question) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .as("the question and its request commit together")
                    .isTrue();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    commits.add(status == STATUS_COMMITTED);
                }
            });
            taken.add(question);
            answerStates.put(question.messageId(), AnswerState.WAITING);
            return answer;
        }

        /** Whether the transaction that opened each request committed. */
        List<Boolean> commits() {
            return List.copyOf(commits);
        }

        @Override
        public Map<UUID, AnswerState> states(long workspaceId, UUID teamId, Collection<UUID> messageIds) {
            var states = new HashMap<>(answerStates);
            states.keySet().retainAll(messageIds);
            return states;
        }

        @Override
        public void withdraw(long workspaceId, UUID teamId, UUID messageId, long askerId) {
            assertThat(taken)
                    .filteredOn(question -> question.messageId().equals(messageId))
                    .first()
                    .extracting(Question::workspaceId, Question::teamId, Question::askerId)
                    .containsExactly(workspaceId, teamId, askerId);
            withdrawn.add(messageId);
        }

        void tell(UUID question, @Nullable AnswerState answerState) {
            if (answerState == null) answerStates.remove(question);
            else answerStates.put(question, answerState);
        }

        List<UUID> withdrawn() {
            return List.copyOf(withdrawn);
        }

        void reset() {
            taken.clear();
            commits.clear();
            answerStates.clear();
            withdrawn.clear();
            answer = Opening.OPENED;
        }

        void answer(Opening next) {
            answer = next;
        }

        List<Question> questions() {
            return List.copyOf(taken);
        }

        Question only() {
            assertThat(taken).hasSize(1);
            return taken.getFirst();
        }
    }
}
