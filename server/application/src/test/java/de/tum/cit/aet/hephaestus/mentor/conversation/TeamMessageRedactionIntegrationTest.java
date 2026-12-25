package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.TestErasure;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Which mentor messages of a team lose their content when something that they rest on goes (ADR 0165, ADR 0128). A
 * message that goes with its team or review needs no redaction; one that stays must not keep a quote.
 */
class TeamMessageRedactionIntegrationTest extends AbstractTeamDiscussionStorageIntegrationTest {

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    /** A member of the team who submits the versions, so that the author's erasure does not reach them. */
    private long classmate;

    private int position;

    @BeforeEach
    void addAClassmate() {
        classmate = account(place, Account.Status.ACTIVE);
        addToTeam(place, team, classmate);
        position = 0;
    }

    /**
     * The erasure of a person empties what rests on their message. K3: it keeps the version that they submitted, so
     * what rests on its results and review stands.
     */
    @Test
    void shouldEmptyWhatRestsOnAnErasedMembersMessageAndKeepWhatRestsOnAnErasedSubmittersVersion() {
        var seen = teamProblem(place, team, classmate);
        UUID question = question();
        var kept = teamProblem(place, team, classmate);
        UUID onResult = answerResting(kept, "RESULT", kept.result());
        UUID onReview = answerResting(kept, "REVIEW", kept.review());
        var feedback = withChoice(composed("REVIEW_FEEDBACK", ++position), seen);
        UUID message = Objects.requireNonNull(transactions.execute(status -> {
            UUID id = insertRow(with(feedback, "revisits", "[]"));
            rest(
                    anchored(with(source(id, 0, "RESULT", seen.result()), "cited", true)),
                    source(id, 1, "PROBLEM", seen.problem()),
                    source(id, 2, "VERSION", seen.version()),
                    // A basis edge that the message does not cite counts as well.
                    source(id, 3, "MESSAGE", question));
            return id;
        }));

        deleting(author);
        ErasureFixtures.eraseAccount(TestErasure.of(beans).only("team_message").build(), author);

        assertRedacted(message);
        assertThat(row(message))
                .containsEntry("choice", null)
                .containsEntry("revisits", null)
                .containsEntry("choice_problem_id", seen.problem())
                .containsEntry("choice_problem_identity", IDENTITY);
        assertThat(sources(message)).isEqualTo(4);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM team_message_source WHERE message_id = ? AND anchor_element_id IS NOT NULL",
                        Long.class,
                        message))
                .isZero();
        assertStands(onResult, onReview);

        deleting(classmate);
        // Every store, because none of them may reach the version.
        ErasureFixtures.eraseAccount(personData, classmate);

        assertStands(onResult, onReview);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM result WHERE id = ?", Long.class, kept.result()))
                .as("the result of the erased submitter's version")
                .isOne();
    }

    @Test
    void shouldFollowEveryStepOfAChainThroughARedactedMessageAndEndInACycle() {
        UUID question = question();
        UUID first = answerOn("MESSAGE", question);
        UUID second = answerOn("MESSAGE", first);
        UUID third = answerOn("MESSAGE", second);
        // Two messages that name each other.
        insertSource(source(second, 1, "MESSAGE", third));
        UUID redacted = answerOn("MESSAGE", question);
        UUID later = answerOn("MESSAGE", redacted);
        redact(redacted);
        var before = row(redacted);
        var notComposed = with(composed("REVIEW_FEEDBACK", ++position), "status", "NOT_COMPOSED");
        UUID empty = insert(with(with(notComposed, "body", null), "body_digest", null));

        tombstone(question);

        assertRedacted(first, second, third);
        assertRedacted(later);
        assertThat(row(redacted)).as("a message that was already redacted").isEqualTo(before);
        assertThat(row(empty)).as("a message that was not composed").containsEntry("redacted_at", null);
    }

    @Test
    void shouldRedactAChainOfFiveHundredAnswersWithOneTombstone() {
        UUID question = question();
        transactions.executeWithoutResult(status -> {
            UUID previous = question;
            for (int i = 0; i < 500; i++) {
                UUID next = insertRow(composed("ANSWER", ++position));
                insertSource(source(next, 0, "MESSAGE", previous));
                previous = next;
            }
        });

        tombstone(question);

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM team_message WHERE thread_id = ? AND kind = 'ANSWER'"
                                + " AND redacted_at IS NOT NULL AND body IS NULL",
                        Long.class,
                        thread))
                .isEqualTo(500);
    }

    @Test
    void shouldRedactWhenASubmittedVersionEndsInAnyWayButNotWhenItStaysAvailable() {
        for (String end : new String[] {
            "state = 'WITHDRAWN', title = NULL",
            "state = 'EXPIRED', title = NULL",
            "state = 'ERASED', title = NULL, submitted_by = NULL"
        }) {
            var seen = teamProblem(place, team, classmate);
            UUID message = answerOn("VERSION", seen.version());
            UUID later = answerOn("MESSAGE", message);
            end(seen.version(), "expires_at = expires_at - interval '1 day'");
            assertStands(message, later);

            end(seen.version(), end);

            assertRedacted(message, later);
        }
    }

    /** A problem, a result, a review, and a review after its results go in turn, and each takes only what rests on it. */
    @Test
    void shouldRedactOnlyWhatRestsOnTheProblemResultOrReviewThatGoes() {
        var gone = teamProblem(place, team, classmate);
        var stays = teamProblem(place, team, classmate);
        UUID onResult = answerResting(gone, "RESULT", gone.result());
        UUID onProblem = answerResting(gone, "PROBLEM", gone.problem());
        UUID bystander = answerResting(stays, "RESULT", stays.result());
        UUID question = question();
        UUID unrelated = answerOn("MESSAGE", question);
        UUID bare = insert(composed("ANSWER", ++position));
        Place elsewhere = place();
        long stranger = account(elsewhere, Account.Status.ACTIVE);
        UUID theirTeam = team(elsewhere, stranger);
        UUID theirThread = thread(elsewhere, theirTeam, teamReview(elsewhere, theirTeam));
        var answer = with(with(composed("ANSWER", 1), "workspace_id", elsewhere.id()), "team_id", theirTeam);
        UUID theirs = insert(with(answer, "thread_id", theirThread));

        var narrowed = teamProblem(place, team, classmate);
        jdbc.update("""
                INSERT INTO problem SELECT (jsonb_populate_record(NULL::problem, to_jsonb(p) || jsonb_build_object(
                  'id', gen_random_uuid(), 'position', 1, 'key', 'problem-2'))).*
                FROM problem p WHERE p.id = ?
                """, narrowed.problem());
        UUID onNarrowedProblem = answerResting(narrowed, "PROBLEM", narrowed.problem());
        UUID onNarrowedResult = answerResting(narrowed, "RESULT", narrowed.result());

        jdbc.update("DELETE FROM problem WHERE id = ?", narrowed.problem());

        assertRedacted(onNarrowedProblem);
        assertStands(onNarrowedResult, onResult, onProblem);

        jdbc.update("DELETE FROM result WHERE id = ?", gone.result());

        assertRedacted(onResult, onProblem);
        assertStands(bystander, unrelated, bare, theirs, onNarrowedResult);

        var reviewed = teamProblem(place, team, classmate);
        UUID review = earlierReview(reviewed);
        UUID earlier = thread(place, team, review);
        UUID inItsThread = insert(with(composed("ANSWER", ++position), "thread_id", earlier));
        UUID onReview = answerResting(reviewed, "REVIEW", review);
        UUID onItsMessage = answerOn("MESSAGE", inItsThread);

        jdbc.update("DELETE FROM review WHERE id = ?", review);

        assertThat(count("thread_id", earlier)).as("the thread of the review").isZero();
        assertRedacted(onReview, onItsMessage);

        var deleted = teamProblem(place, team, classmate);
        UUID discussion = thread(place, team, deleted.review());
        UUID inDiscussion = insert(with(composed("ANSWER", ++position), "thread_id", discussion));
        UUID onDeletedResult = answerResting(deleted, "RESULT", deleted.result());
        UUID onDiscussion = answerOn("MESSAGE", inDiscussion);

        jdbc.update("DELETE FROM result WHERE review_id = ?", deleted.review());
        jdbc.update("DELETE FROM review WHERE id = ?", deleted.review());

        assertThat(count("thread_id", discussion))
                .as("the thread of the review whose results went first")
                .isZero();
        assertRedacted(onDeletedResult, onDiscussion);
        assertStands(bystander, unrelated, bare, theirs, onNarrowedResult);
    }

    @Test
    void shouldAlsoRedactAnAnswerThatAWriterAddsBesideTheChange() throws Exception {
        for (Cause cause : causes()) {
            UUID citer = answerResting(cause.seen(), cause.kind(), cause.target());
            var added = new ArrayList<UUID>();
            // The writer cites the message that rests on the target, and has not committed when the target goes.
            var writing = HeldTransaction.holdIn(transactions, jdbc, () -> added.add(answerOn("MESSAGE", citer)));

            var changing = CompletableFuture.runAsync(cause.change(), Thread::startVirtualThread);
            writing.commitAfter(changing, () -> assertThat(changing).isNotDone());
            changing.join();

            assertRedacted(citer, added.getFirst());
        }
    }

    @Test
    void shouldRedactAnAnswerOnTheTargetThatAWriterAddsBesideTheChange() throws Exception {
        for (Cause cause : causes()) {
            var added = new ArrayList<UUID>();
            var writing = HeldTransaction.holdIn(
                    transactions, jdbc, () -> added.add(answerResting(cause.seen(), cause.kind(), cause.target())));

            var changing = CompletableFuture.runAsync(cause.change(), Thread::startVirtualThread);
            writing.commitAfter(changing, () -> assertThat(changing).isNotDone());
            changing.join();

            assertRedacted(added.getFirst());
        }
    }

    @Test
    void shouldEndWithNoContentWhenTwoDeletesRedactTheSameCiterAtOnce() throws Exception {
        var first = teamProblem(place, team, classmate);
        var second = teamProblem(place, team, classmate);
        UUID message = Objects.requireNonNull(transactions.execute(status -> {
            UUID id = insertRow(composed("ANSWER", ++position));
            rest(
                    source(id, 0, "RESULT", first.result()),
                    source(id, 1, "VERSION", first.version()),
                    source(id, 2, "RESULT", second.result()),
                    source(id, 3, "VERSION", second.version()));
            return id;
        }));
        UUID later = answerOn("MESSAGE", message);
        var deleting = HeldTransaction.holdIn(
                transactions, jdbc, () -> jdbc.update("DELETE FROM result WHERE id = ?", first.result()));

        var beside = CompletableFuture.runAsync(
                () -> jdbc.update("DELETE FROM result WHERE id = ?", second.result()), Thread::startVirtualThread);
        deleting.commitAfter(beside, () -> assertThat(beside).isNotDone());
        beside.join();

        assertRedacted(message, later);
    }

    @Test
    void shouldRefuseToRedactAboveReadCommittedOrPlainlyButLeaveADeleteOfAPersonsOwnWork() {
        var seen = teamProblem(place, team, classmate);
        UUID question = question();
        UUID answer = answerOn("MESSAGE", question);
        for (int isolation :
                new int[] {TransactionDefinition.ISOLATION_REPEATABLE_READ, TransactionDefinition.ISOLATION_SERIALIZABLE
                }) {
            var higher = new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager()));
            higher.setIsolationLevel(isolation);
            for (Runnable change : List.<Runnable>of(
                    () -> tombstone(question), () -> jdbc.update("DELETE FROM result WHERE id = ?", seen.result()))) {
                assertThatThrownBy(() -> higher.executeWithoutResult(status -> change.run()))
                        .isInstanceOf(DataAccessException.class)
                        .hasStackTraceContaining("read committed");
            }
        }

        assertStands(answer);
        assertThat(row(question)).containsEntry("redacted_at", null);

        // A plain redaction after the function ran in the same transaction takes the whole transaction back.
        UUID other = insert(composed("ANSWER", ++position));

        assertRefused(() -> transactions.executeWithoutResult(status -> {
            tombstone(question);
            set(other, "body = NULL, body_digest = NULL, redacted_at = now()");
        }));

        assertStands(answer, other);

        // A delete of a person's own work redacts nothing of a team, so it runs at any isolation.
        var personal = data.result(data.onOtherWork(place.scenario()), ResultOutcome.NOT_MET, Instant.now());
        UUID review = review(place, "PERSONAL", null, "ITEM_REVISION");
        var repeatable = new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager()));
        repeatable.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);

        repeatable.executeWithoutResult(status -> {
            // The review's listed item restricts a delete of its result.
            jdbc.update("DELETE FROM review_item WHERE result_id = ?", personal.getId());
            jdbc.update("DELETE FROM result WHERE id = ?", personal.getId());
            jdbc.update("DELETE FROM review WHERE id = ?", review);
        });

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM problem WHERE result_id = ?", Long.class, personal.getId()))
                .isZero();
    }

    /** K1: a leave keeps the member's versions, so what rests on them stands. A team removal withdraws them. */
    @Test
    void shouldKeepWhatRestsOnTheVersionsOfAMemberWhoLeavesUntilTheTeamIsRemoved() {
        var theirs = teamProblem(place, team, classmate);
        var mine = teamProblem(place, team, author);
        UUID question = question();
        UUID onTheirs = answerResting(theirs, "RESULT", theirs.result());
        UUID onMine = answerResting(mine, "RESULT", mine.result());
        UUID onQuestion = answerOn("MESSAGE", question);
        var before = row(question);

        jdbc.update("DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", team, classmate);

        assertStands(onTheirs, onMine, onQuestion);
        assertThat(row(question)).isEqualTo(before);

        remove(team);

        assertRedacted(onMine);
        assertStands(onQuestion);
        assertThat(row(question)).containsEntry("body", "We keep it");
    }

    @Test
    void shouldDeleteADiscussionWithCitationsAcrossThreadsWithItsTeamOrWorkspace() {
        UUID otherTeam = team(place, account(place, Account.Status.ACTIVE));
        UUID theirThread = thread(place, otherTeam, teamReview(place, otherTeam));
        var theirs = with(with(composed("ANSWER", 1), "team_id", otherTeam), "thread_id", theirThread);
        UUID bystander = insert(theirs);
        citationsAcrossThreads();

        jdbc.update("DELETE FROM project_team WHERE id = ?", team);

        assertThat(count("team_id", team)).isZero();
        assertThat(threads(team)).isZero();
        assertStands(bystander);

        UUID again = team(place, classmate);
        team = again;
        thread = thread(place, again, teamReview(place, again));
        citationsAcrossThreads();
        lifecycle.purgeWorkspace(place.workspace().getWorkspaceSlug());

        assertThat(count("workspace_id", place.id())).isZero();
    }

    /** Messages of two threads of the team that cite each other and a result, with a decision and a member's words. */
    private void citationsAcrossThreads() {
        var seen = teamProblem(place, team, classmate);
        UUID second = thread(place, team, teamReview(place, team));
        UUID asked = insert(with(member(++position), "author_account_id", classmate));
        UUID first = answerOn("MESSAGE", asked);
        UUID other = Objects.requireNonNull(transactions.execute(status -> {
            UUID id = insertRow(with(composed("ANSWER", ++position), "thread_id", second));
            rest(
                    source(id, 0, "MESSAGE", first),
                    source(id, 1, "RESULT", seen.result()),
                    source(id, 2, "VERSION", seen.version()));
            return id;
        }));
        insertSource(source(first, 1, "MESSAGE", other));
    }

    /** A change that takes something away, with the kind of source that names it. */
    private record Cause(Chosen seen, String kind, UUID target, Runnable change) {}

    private List<Cause> causes() {
        var tombstoned = teamProblem(place, team, classmate);
        UUID question = question();
        var resultGoes = teamProblem(place, team, classmate);
        var problemGoes = teamProblem(place, team, classmate);
        var reviewGoes = teamProblem(place, team, classmate);
        UUID earlier = earlierReview(reviewGoes);
        var versionEnds = teamProblem(place, team, classmate);
        return List.of(
                new Cause(tombstoned, "MESSAGE", question, () -> tombstone(question)),
                new Cause(
                        resultGoes,
                        "RESULT",
                        resultGoes.result(),
                        () -> jdbc.update("DELETE FROM result WHERE id = ?", resultGoes.result())),
                // The problem goes with its result.
                new Cause(
                        problemGoes,
                        "PROBLEM",
                        problemGoes.problem(),
                        () -> jdbc.update("DELETE FROM result WHERE id = ?", problemGoes.result())),
                new Cause(reviewGoes, "REVIEW", earlier, () -> jdbc.update("DELETE FROM review WHERE id = ?", earlier)),
                new Cause(
                        versionEnds,
                        "VERSION",
                        versionEnds.version(),
                        () -> end(versionEnds.version(), "state = 'WITHDRAWN', title = NULL")));
    }

    private UUID question() {
        return insert(member(++position));
    }

    /** An answer of the thread that rests on one target. */
    private UUID answerOn(String kind, UUID target) {
        return Objects.requireNonNull(transactions.execute(status -> {
            UUID id = insertRow(composed("ANSWER", ++position));
            insertSource(source(id, 0, kind, target));
            return id;
        }));
    }

    /** An answer that rests on the target, with the version that a result, problem or review needs beside it. */
    private UUID answerResting(Chosen seen, String kind, UUID target) {
        if (!Set.of("RESULT", "PROBLEM", "REVIEW").contains(kind)) {
            return answerOn(kind, target);
        }
        return Objects.requireNonNull(transactions.execute(status -> {
            UUID id = insertRow(composed("ANSWER", ++position));
            rest(source(id, 0, kind, target), source(id, 1, "VERSION", seen.version()));
            return id;
        }));
    }

    private void tombstone(UUID question) {
        set(question, "author_account_id = NULL, body = NULL, redacted_at = now()");
    }

    private void assertRedacted(UUID... messages) {
        for (UUID message : messages) {
            assertThat(row(message))
                    .containsEntry("body", null)
                    .containsEntry("body_digest", null)
                    .doesNotContainEntry("redacted_at", null);
        }
    }

    private void assertStands(UUID... messages) {
        for (UUID message : messages) {
            assertThat(row(message)).containsEntry("redacted_at", null).doesNotContainEntry("body", null);
        }
    }
}
