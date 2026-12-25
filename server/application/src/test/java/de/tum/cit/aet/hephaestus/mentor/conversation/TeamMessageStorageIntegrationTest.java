package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.TestErasure;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import java.time.Instant;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * Which team threads and messages the database admits, how a message changes, and how both go (ADR 0165). Nothing writes
 * them yet, so the rows are written with SQL.
 */
class TeamMessageStorageIntegrationTest extends AbstractTeamDiscussionStorageIntegrationTest {

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Test
    void shouldAdmitOneThreadForEachTeamReviewOfItsOwnTeamAndWorkspace() {
        UUID otherTeam = team(place, account(place, Account.Status.ACTIVE));
        Place elsewhere = place();
        UUID theirTeam = team(elsewhere, account(elsewhere, Account.Status.ACTIVE));
        UUID own = teamReview(place, team);
        UUID earlier = teamReview(place, team);

        assertThreadRefused("a personal review", place, team, review(place, "PERSONAL", null, "ITEM_REVISION"));
        assertThreadRefused("an operational review", place, team, review(place, "OPERATIONAL", null, "ITEM_REVISION"));
        assertThreadRefused("a review of another team", place, team, teamReview(place, otherTeam));
        assertThreadRefused("a review of another workspace", place, team, teamReview(elsewhere, theirTeam));
        assertThreadRefused("a thread in another workspace", elsewhere, team, own);
        assertThreadRefused("a thread of another workspace's team", place, theirTeam, own);
        assertThreadRefused("another kind", place, team, "TOPIC", own, 0);
        assertThreadRefused("no review", place, team, "REVIEW", null, 0);
        assertThreadRefused("a negative position", place, team, "REVIEW", own, -1);
        assertThat(threads(team)).isOne();

        thread(place, team, own);
        assertThreadRefused("a second thread of the review", place, team, own);

        remove(team);
        thread(place, team, earlier);
        assertThat(threads(team)).as("an earlier review of a removed team").isEqualTo(3);
    }

    private void assertThreadRefused(String shape, Place in, UUID teamId, UUID review) {
        assertThreadRefused(shape, in, teamId, "REVIEW", review, 0);
    }

    private void assertThreadRefused(
            String shape, Place in, UUID teamId, String kind, @Nullable UUID review, long lastSeq) {
        assertThatThrownBy(() -> insertThread(UUID.randomUUID(), in, teamId, kind, review, lastSeq))
                .as(shape)
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    /** As {@link #assertInsertRefused(Map)}, and names the shape that the database admitted. */
    private void assertInsertRefused(String shape, Map<String, @Nullable Object> row) {
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
                    insertRow(row);
                    status.setRollbackOnly();
                }))
                .as(shape)
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void shouldChangeAThreadOnlyByRaisingItsLastPosition() {
        assertThat(jdbc.update("UPDATE team_thread SET last_seq = 3 WHERE id = ?", thread))
                .isOne();

        UUID otherReview = teamReview(place, team);
        for (String change : new String[] {
            "last_seq = 3",
            "last_seq = 2",
            "last_seq = 4, created_at = created_at + interval '1 second'",
            "last_seq = 4, review_id = '" + otherReview + "'",
            "created_at = created_at + interval '1 second'"
        }) {
            assertRefused(() -> jdbc.update("UPDATE team_thread SET " + change + " WHERE id = ?", thread));
        }
    }

    @Test
    void shouldAdmitAMemberMessageOnlyFromAnActiveMemberOfItsStandingTeam() {
        long classmate = account(place, Account.Status.ACTIVE);
        UUID otherTeam = team(place, classmate);
        Place elsewhere = place();
        long stranger = account(elsewhere, Account.Status.ACTIVE);
        team(elsewhere, stranger);

        assertInsertRefused("another team than its thread's", with(composed("ANSWER", 1), "team_id", otherTeam));
        assertInsertRefused(
                "another workspace than its thread's", with(composed("ANSWER", 1), "workspace_id", elsewhere.id()));
        assertInsertRefused("position 0", with(composed("ANSWER", 1), "seq", 0));
        assertInsertRefused("an empty body", with(member(1), "body", ""));
        assertInsertRefused("a body over the limit", with(member(1), "body", "a".repeat(4001)));
        assertInsertRefused("no body", with(member(1), "body", null));
        assertInsertRefused("no author", with(member(1), "author_account_id", null));
        assertInsertRefused(
                "words with a redaction time",
                with(member(1), "redacted_at", Instant.now().toString()));
        assertInsertRefused(
                "redacted at its insert",
                with(with(with(member(1), "author_account_id", null), "body", null), "redacted_at", "now"));
        Map<String, Object> mentorColumns = Map.of(
                "status",
                "COMPOSED",
                "request_id",
                UUID.randomUUID(),
                "body_digest",
                DIGEST,
                "choice_problem_id",
                UUID.randomUUID(),
                "choice_practice_id",
                1L,
                "choice_problem_identity",
                "key:a",
                "choice",
                TWO_OPTIONS,
                "revisits",
                "[]");
        mentorColumns.forEach((column, value) -> assertInsertRefused(column, with(member(1), column, value)));
        assertInsertRefused("a member of another team", with(member(1), "author_account_id", classmate));
        assertInsertRefused("someone of another workspace", with(member(1), "author_account_id", stranger));
        for (var status : new Account.Status[] {
            Account.Status.UNCLAIMED, Account.Status.BLOCKED, Account.Status.DELETING, Account.Status.DELETED
        }) {
            long account = account(place, Account.Status.ACTIVE);
            addToTeam(place, team, account);
            jdbc.update(
                    "UPDATE account SET status = ?, deleted_at = CASE WHEN ? IN ('DELETING', 'DELETED') THEN now() END"
                            + " WHERE id = ?",
                    status.name(),
                    status.name(),
                    account);

            assertInsertRefused(status + " account", with(member(1), "author_account_id", account));
        }

        insert(with(member(1), "body", "a"));
        insert(with(member(2), "body", "a".repeat(4000)));
        assertInsertRefused("a position that is taken", composed("ANSWER", 1));
        assertThat(count("team_id", team)).isEqualTo(2);

        remove(team);
        assertInsertRefused("a removed team", member(3));
    }

    /** Each refused row differs in the named part alone from a row that the database then admits. */
    @Test
    void shouldAdmitOnlyACompleteMentorMessage() {
        for (String kind : new String[] {"REVIEW_FEEDBACK", "ANSWER"}) {
            assertInsertRefused(kind + " with an author", with(composed(kind, 1), "author_account_id", author));
            assertInsertRefused(kind + " without a request", with(composed(kind, 1), "request_id", null));
            assertInsertRefused(kind + " without a status", with(composed(kind, 1), "status", null));
            assertInsertRefused(kind + " of an unknown status", with(composed(kind, 1), "status", "STALE"));
            assertInsertRefused(kind + " without a body", with(composed(kind, 1), "body", null));
            assertInsertRefused(kind + " without a digest", with(composed(kind, 1), "body_digest", null));
            assertInsertRefused(
                    kind + " with a capital digest", with(composed(kind, 1), "body_digest", "A".repeat(64)));
            assertInsertRefused(kind + " with a short digest", with(composed(kind, 1), "body_digest", "a".repeat(63)));
        }
        assertInsertRefused("another kind", with(composed("ANSWER", 1), "kind", "TOPIC"));

        var notComposed = with(
                with(with(composed("REVIEW_FEEDBACK", 1), "status", "NOT_COMPOSED"), "body", null),
                "body_digest",
                null);
        var choice = teamProblem(place, team, author);
        assertInsertRefused("not composed, with a body", with(notComposed, "body", "text"));
        assertInsertRefused("not composed, with a digest", with(notComposed, "body_digest", DIGEST));
        assertInsertRefused("not composed, with a choice", withChoice(notComposed, choice));
        assertInsertRefused("not composed, with revisits", with(notComposed, "revisits", "[]"));
        assertInsertRefused("an answer that was not composed", with(notComposed, "kind", "ANSWER"));

        assertInsertRefused("an answer with a choice", withChoice(composed("ANSWER", 1), choice));
        assertInsertRefused("an answer with revisits", with(composed("ANSWER", 1), "revisits", "[]"));
        assertInsertRefused("revisits that are no list", with(composed("REVIEW_FEEDBACK", 1), "revisits", "{}"));

        insert(composed("ANSWER", 1));
        var feedback = with(notComposed, "seq", 2);
        insert(feedback);

        assertInsertRefused("a second review feedback in the thread", composed("REVIEW_FEEDBACK", 3));
        assertInsertRefused(
                "a second message for the request",
                with(composed("ANSWER", 3), "request_id", feedback.get("request_id")));
    }

    @Test
    void shouldPairAChoiceOfTwoOrThreeOptionsWithItsProblem() {
        var chosen = withChoice(composed("REVIEW_FEEDBACK", 1));
        long foreignPractice = Objects.requireNonNull(data.scenario().practice().getId());

        assertInsertRefused("a problem without a choice", with(chosen, "choice", null));
        for (String column : new String[] {"choice_problem_id", "choice_practice_id", "choice_problem_identity"}) {
            assertInsertRefused("a choice without " + column, with(chosen, column, null));
            assertInsertRefused(column + " alone", with(composed("REVIEW_FEEDBACK", 1), column, chosen.get(column)));
        }
        assertInsertRefused("a practice of another workspace", with(chosen, "choice_practice_id", foreignPractice));
        String option = "{\"id\": \"a\", \"text\": \"Keep it\"}";
        for (String refused : new String[] {
            "{}",
            "[]",
            "{\"options\": {}}",
            "{\"options\": [" + option + "]}",
            "{\"options\": [" + String.join(",", Collections.nCopies(4, option)) + "]}"
        }) {
            assertInsertRefused(refused, with(chosen, "choice", refused));
        }

        insert(with(chosen, "revisits", "[]"));
        UUID next = thread(place, team, teamReview(place, team));
        var three = with(withChoice(composed("REVIEW_FEEDBACK", 1)), "thread_id", next);
        insert(with(three, "choice", "{\"options\": [" + String.join(",", option, option, option) + "]}"));
    }

    @Test
    void shouldAdmitOnlyAChoiceForAProblemOfItsTeamsOwnResultAndKeepItsIdsAfterTheProblem() {
        long classmate = account(place, Account.Status.ACTIVE);
        UUID otherTeam = team(place, classmate);
        Place elsewhere = place();
        long stranger = account(elsewhere, Account.Status.ACTIVE);
        UUID theirTeam = team(elsewhere, stranger);
        var personal = data.result(data.onOtherWork(place.scenario()), ResultOutcome.NOT_MET, Instant.now());
        UUID personalProblem = Objects.requireNonNull(
                jdbc.queryForObject("SELECT id FROM problem WHERE result_id = ?", UUID.class, personal.getId()));
        jdbc.update("UPDATE problem SET identity = ? WHERE id = ?", IDENTITY, personalProblem);
        var own = teamProblem(place, team, author);
        var feedback = composed("REVIEW_FEEDBACK", 1);

        assertInsertRefused("another team", withChoice(feedback, teamProblem(place, otherTeam, classmate)));
        assertInsertRefused("another workspace", withChoice(feedback, teamProblem(elsewhere, theirTeam, stranger)));
        assertInsertRefused(
                "a personal result",
                withChoice(
                        feedback,
                        new Chosen(
                                personalProblem,
                                personal.getId(),
                                personal.getPracticeId(),
                                personal.getReviewId(),
                                own.version(),
                                IDENTITY)));
        assertInsertRefused(
                "an unknown problem",
                withChoice(
                        feedback,
                        new Chosen(
                                UUID.randomUUID(),
                                own.result(),
                                own.practice(),
                                own.review(),
                                own.version(),
                                IDENTITY)));
        assertInsertRefused(
                "another identity", with(withChoice(feedback, own), "choice_problem_identity", "key:other"));
        UUID message = insert(withChoice(feedback, own));

        // The delete redacts the message, whose choice rests on the problem.
        jdbc.update("DELETE FROM result WHERE id = ?", own.result());

        assertThat(row(message))
                .containsEntry("choice", null)
                .containsEntry("choice_problem_id", own.problem())
                .containsEntry("choice_practice_id", own.practice())
                .containsEntry("choice_problem_identity", IDENTITY);
    }

    @Test
    void shouldEmptyAMessageThatIsInsertedBeforeTheAccountStartsToGo() throws Exception {
        var held = HeldTransaction.holdIn(transactions, jdbc, () -> insert(member(1)));

        var leaving = CompletableFuture.runAsync(() -> deleting(author), Thread::startVirtualThread);
        held.commitAfter(leaving, () -> assertThat(leaving).isNotDone());
        leaving.join();
        ErasureFixtures.eraseAccount(TestErasure.of(beans).only("team_message").build(), author);

        assertThat(count("author_account_id", author)).isZero();
        assertThat(count("thread_id", thread)).isOne();
    }

    @Test
    void shouldRefuseAMessageThatWaitsForTheAccountToStartToGo() throws Exception {
        var held = HeldTransaction.holdIn(transactions, jdbc, () -> deleting(author));

        var insert = CompletableFuture.runAsync(() -> insert(member(1)), Thread::startVirtualThread);
        held.commitAfter(insert, () -> assertThat(insert).isNotDone());

        assertRefusedLater(insert);
    }

    @Test
    void shouldOrderALeaveAndAMessageOfTheSameMember() throws Exception {
        Runnable leave =
                () -> jdbc.update("DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", team, author);

        var inserting = HeldTransaction.holdIn(transactions, jdbc, () -> insert(member(1)));
        var waiting = CompletableFuture.runAsync(leave, Thread::startVirtualThread);
        inserting.commitAfter(waiting, () -> assertThat(waiting).isNotDone());
        waiting.join();
        assertThat(count("author_account_id", author)).isOne();

        addToTeam(place, team, author);
        var leaving = HeldTransaction.holdIn(transactions, jdbc, leave);
        var insert = CompletableFuture.runAsync(() -> insert(member(2)), Thread::startVirtualThread);
        leaving.commitAfter(insert, () -> assertThat(insert).isNotDone());
        assertRefusedLater(insert);
    }

    @Test
    void shouldOrderATeamRemovalAndAMessageToThatTeam() throws Exception {
        var inserting = HeldTransaction.holdIn(transactions, jdbc, () -> insert(member(1)));
        var removal = CompletableFuture.runAsync(() -> remove(team), Thread::startVirtualThread);
        inserting.commitAfter(removal, () -> assertThat(removal).isNotDone());
        removal.join();
        assertThat(count("thread_id", thread)).isOne();

        UUID standing = team(place, author);
        UUID standingThread = thread(place, standing, teamReview(place, standing));
        var removing = HeldTransaction.holdIn(transactions, jdbc, () -> remove(standing));
        var insert = CompletableFuture.runAsync(
                () -> insert(with(with(member(1), "team_id", standing), "thread_id", standingThread)),
                Thread::startVirtualThread);
        removing.commitAfter(insert, () -> assertThat(insert).isNotDone());
        assertRefusedLater(insert);
    }

    @Test
    void shouldEmptyEveryMessageOfAnErasedMemberAndKeepEachPosition() {
        Place elsewhere = place();
        memberships.createMembership(elsewhere.workspace(), author, WorkspaceRole.MEMBER);
        UUID theirTeam = team(elsewhere, author);
        UUID theirThread = thread(elsewhere, theirTeam, teamReview(elsewhere, theirTeam));
        UUID here = insert(with(member(1), "body", "We keep the cups"));
        var abroad = with(with(member(1), "workspace_id", elsewhere.id()), "team_id", theirTeam);
        UUID there = insert(with(with(abroad, "thread_id", theirThread), "body", "We keep the cups too"));
        long classmate = account(place, Account.Status.ACTIVE);
        addToTeam(place, team, classmate);
        UUID theirs = insert(with(with(member(2), "author_account_id", classmate), "body", "I agree with the cups"));
        var before = Map.of(here, row(here), there, row(there));
        var untouched = row(theirs);

        ErasureFixtures.eraseAccount(personData, author);

        before.forEach((message, earlier) -> {
            var after = row(message);
            assertThat(after.get("author_account_id")).isNull();
            assertThat(after.get("body")).isNull();
            assertThat(after.get("redacted_at")).isNotNull();
            for (String column : new String[] {"author_account_id", "body", "redacted_at"}) {
                after.remove(column);
                earlier.remove(column);
            }
            assertThat(after).isEqualTo(earlier);
        });
        // Nothing that the message or its thread still holds names the member or repeats their words.
        assertThat(jdbc.queryForList(
                        "SELECT (to_jsonb(m) || to_jsonb(t) - 'id' - 'workspace_id' - 'seq' - 'last_seq')::text"
                                + " FROM team_message m JOIN team_thread t ON t.id = m.thread_id WHERE m.id IN (?, ?)",
                        String.class,
                        here,
                        there))
                .hasSize(2)
                .allSatisfy(text -> assertThat(text).doesNotContain("cups", "author_account_id\": " + author));
        assertThat(row(theirs)).isEqualTo(untouched);
    }

    @Test
    void shouldEmptyAMessageWhenItsAccountRowGoes() {
        UUID message = insert(member(1));
        var before = row(message);
        // The membership restricts the account row; its end removes the team membership with it.
        jdbc.update("DELETE FROM membership WHERE workspace_id = ? AND account_id = ?", place.id(), author);

        assertThat(jdbc.update("DELETE FROM account WHERE id = ?", author)).isOne();

        var after = row(message);
        assertThat(after.get("author_account_id")).isNull();
        assertThat(after.get("body")).isNull();
        assertThat(after.get("redacted_at")).isNotNull();
        for (String column : new String[] {"author_account_id", "body", "redacted_at"}) {
            after.remove(column);
            before.remove(column);
        }
        assertThat(after).isEqualTo(before);
    }

    @Test
    void shouldRefuseEveryOtherChangeOfAMemberMessage() {
        UUID message = insert(member(1));
        long classmate = account(place, Account.Status.ACTIVE);
        UUID otherThread = thread(place, team, teamReview(place, team));
        String tombstone = "author_account_id = NULL, body = NULL, redacted_at = now()";
        for (String change : new String[] {
            "body = 'Edited'",
            "author_account_id = " + classmate,
            "author_account_id = NULL",
            "seq = 2",
            "redacted_at = now()",
            tombstone + ", seq = 2",
            tombstone + ", created_at = created_at - interval '1 day'",
            tombstone + ", thread_id = '" + otherThread + "'",
            tombstone + ", kind = 'ANSWER', request_id = gen_random_uuid(), status = 'COMPOSED'"
        }) {
            assertRefused(() -> set(message, change));
        }

        set(message, tombstone);

        for (String change : new String[] {
            "body = 'Back', author_account_id = " + classmate + ", redacted_at = NULL",
            "redacted_at = redacted_at + interval '1 second'",
            "redacted_at = redacted_at"
        }) {
            assertRefused(() -> set(message, change));
        }
    }

    @Test
    void shouldRefuseEveryChangeOfAMentorMessageButItsMarkedRedaction() {
        UUID message = insert(composed("ANSWER", 1));
        var before = row(message);

        for (String change : new String[] {"body = 'Edited'", "seq = 2", "redacted_at = now()"}) {
            assertRefused(() -> set(message, change));
            assertRefused(() -> marked(() -> set(message, change)));
        }
        assertRefused(() -> marked(() ->
                set(message, "body = NULL, body_digest = NULL, redacted_at = now(), request_id = gen_random_uuid()")));
        // A redaction without the mark of the redaction function.
        assertRefused(() -> set(message, "body = NULL, body_digest = NULL, redacted_at = now()"));
        assertThat(row(message)).isEqualTo(before);

        var feedback = withChoice(composed("REVIEW_FEEDBACK", 2));
        UUID chosen = insert(with(feedback, "revisits", "[]"));
        String redaction = "body = NULL, body_digest = NULL, revisits = NULL, redacted_at = now()";
        // A redacted row keeps no choice.
        assertRefused(() -> marked(() -> set(chosen, redaction)));

        marked(() -> set(chosen, redaction + ", choice = NULL"));

        assertThat(row(chosen))
                .containsEntry("body", null)
                .containsEntry("choice", null)
                .containsEntry("choice_problem_id", feedback.get("choice_problem_id"))
                .containsEntry("choice_practice_id", feedback.get("choice_practice_id"))
                .containsEntry("choice_problem_identity", feedback.get("choice_problem_identity"));
    }

    @Test
    void shouldDeleteADiscussionWithItsReviewAndThoseOfADeletedTeamOnly() {
        UUID review = teamReview(place, team);
        UUID gone = thread(place, team, review);
        insert(with(member(1), "thread_id", gone));
        insert(with(composed("ANSWER", 2), "thread_id", gone));
        insert(member(1));

        jdbc.update("DELETE FROM review WHERE id = ?", review);

        assertThat(count("thread_id", gone)).isZero();
        assertThat(threads(team)).isOne();
        assertThat(count("thread_id", thread)).isOne();

        insert(composed("ANSWER", 2));
        UUID otherTeam = team(place, author);
        UUID otherThread = thread(place, otherTeam, teamReview(place, otherTeam));
        insert(with(with(member(1), "team_id", otherTeam), "thread_id", otherThread));

        jdbc.update("DELETE FROM project_team WHERE id = ?", team);

        assertThat(threads(team)).isZero();
        assertThat(count("team_id", team)).isZero();
        assertThat(count("team_id", otherTeam)).isOne();
    }

    @Test
    void shouldDeleteTheDiscussionsOfAPurgedWorkspace() {
        insert(member(1));
        insert(composed("ANSWER", 2));

        lifecycle.purgeWorkspace(place.workspace().getWorkspaceSlug());

        assertThat(threads(team)).isZero();
        assertThat(count("team_id", team)).isZero();
    }
}
