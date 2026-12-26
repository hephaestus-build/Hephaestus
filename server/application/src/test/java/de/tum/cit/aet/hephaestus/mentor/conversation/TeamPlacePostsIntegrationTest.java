package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageSourceKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPlacePosts;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPost;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPostResult;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamThreadSequence;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEndReason;
import de.tum.cit.aet.hephaestus.reviews.spi.Results;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Hephaestus's posts to the review discussions of project teams (ADR 0165), through the ports of the module. */
class TeamPlacePostsIntegrationTest extends AbstractTeamDiscussionStorageIntegrationTest {

    @Autowired
    private Results results;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    private TeamPlacePosts posts;

    @Autowired
    private TeamThreadSequence sequence;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void shouldWriteTheFirstMessageWithItsThreadAndSources() {
        var seen = teamProblem(place, team, author);
        UUID review = teamReview(place, team);
        var choice = new TeamPost.Choice(
                seen.problem(),
                seen.practice(),
                IDENTITY,
                List.of(new TeamPost.Option("a", "Keep it"), new TeamPost.Option("b", "Change it")),
                List.of(1));
        var revisit = new TeamPost.Revisit(
                UUID.randomUUID(),
                UUID.randomUUID(),
                TeamPost.Conclusion.STILL_UNCERTAIN,
                "The route is still unverified",
                List.of(0));
        var anchor = new TeamPost.Anchor(SNAPSHOT, "cell-1");
        var post = post(
                review,
                TeamMessageKind.REVIEW_FEEDBACK,
                new TeamPost.Composed("Look at the label", choice, List.of(revisit)),
                source(0, TeamMessageSourceKind.RESULT, seen.result(), true, anchor),
                source(1, TeamMessageSourceKind.PROBLEM, seen.problem(), true, null),
                source(2, TeamMessageSourceKind.VERSION, seen.version(), false, null));

        var written = written(post(post));

        assertThat(written.seq()).isOne();
        var message = row(written.messageId());
        assertThat(message)
                .containsEntry("thread_id", written.threadId())
                .containsEntry("team_id", team)
                .containsEntry("kind", "REVIEW_FEEDBACK")
                .containsEntry("status", "COMPOSED")
                .containsEntry("request_id", post.requestId())
                .containsEntry("author_account_id", null)
                .containsEntry("body", "Look at the label")
                // SHA-256 of the body.
                .containsEntry("body_digest", "dcedc49870255efa92e914adae54411d891139732036e5e17a141bbb7da2e54e")
                .containsEntry("choice_problem_id", seen.problem())
                .containsEntry("choice_problem_identity", IDENTITY);
        assertThat(jdbc.queryForObject(
                        "SELECT choice = ?::jsonb AND revisits -> 0 ->> 'conclusion' = 'STILL_UNCERTAIN'"
                                + " FROM team_message WHERE id = ?",
                        Boolean.class,
                        "{\"options\": [{\"id\": \"a\", \"text\": \"Keep it\"}, {\"id\": \"b\", \"text\":"
                                + " \"Change it\"}], \"citationOrdinals\": [1]}",
                        written.messageId()))
                .isTrue();
        assertThat(jdbc.queryForList(
                        "SELECT concat_ws(' ', ordinal, kind, ref_id, ref_revision, cited, anchor_element_id)"
                                + " FROM team_message_source WHERE message_id = ? ORDER BY ordinal",
                        String.class,
                        written.messageId()))
                .containsExactly(
                        "0 RESULT " + seen.result() + " 1 t cell-1",
                        "1 PROBLEM " + seen.problem() + " 1 t",
                        "2 VERSION " + seen.version() + " 1 f");
        assertThat(jdbc.queryForObject(
                        "SELECT m.created_at >= t.created_at AND t.last_seq = 1 AND t.review_id = ?"
                                + " FROM team_message m JOIN team_thread t ON t.id = m.thread_id WHERE m.id = ?",
                        Boolean.class,
                        review,
                        written.messageId()))
                .isTrue();
    }

    @Test
    void shouldGiveTheMessagesOfAThreadTheNextPositions() {
        UUID review = teamReview(place, team);
        var feedback = written(post(feedback(review, "Look at the label")));

        var first = written(post(answer(review, feedback.messageId(), "It does")));
        var second = written(post(answer(review, feedback.messageId(), "And the route")));

        assertThat(List.of(first.seq(), second.seq())).containsExactly(2L, 3L);
        assertThat(List.of(first.threadId(), second.threadId())).containsOnly(feedback.threadId());
    }

    @Test
    void shouldAnswerARepeatedRequestWithItsStoredMessage() {
        UUID review = teamReview(place, team);
        var post = feedback(review, "Look at the label");
        var written = written(post(post));
        var same = new TeamPostResult.AlreadyPosted(written.messageId(), written.threadId(), written.seq());

        assertThat(post(post)).isEqualTo(same);
        assertThat(post(changed(post, review, feedback(review, "Look elsewhere").content())))
                .isEqualTo(new TeamPostResult.Conflict());
        assertThat(post(silent(review, post.requestId()))).isEqualTo(new TeamPostResult.Conflict());
        UUID other = teamReview(place, team);
        assertThat(post(changed(post, other, post.content()))).isEqualTo(new TeamPostResult.Conflict());
        assertThat(count("thread_id", written.threadId())).isOne();
        assertThat(threadsOf(other)).isZero();

        // Removing the team withdraws its versions, which redacts the message: no body is left to compare.
        remove(team);
        assertThat(row(written.messageId())).containsEntry("body", null).containsEntry("body_digest", null);
        assertThat(post(post)).isEqualTo(same);
        assertThat(post(silent(review, post.requestId()))).isEqualTo(new TeamPostResult.Conflict());
        assertThat(lastSeq(written.threadId())).isOne();
    }

    @Test
    void shouldHoldOneReviewFeedbackInAThread() {
        UUID review = teamReview(place, team);
        var first = feedback(review, "Look at the label");
        var written = written(post(first));
        var same = new TeamPostResult.AlreadyPosted(written.messageId(), written.threadId(), written.seq());

        assertThat(post(new TeamPost(
                        first.workspaceId(),
                        team,
                        review,
                        UUID.randomUUID(),
                        first.kind(),
                        first.content(),
                        first.sources())))
                .isEqualTo(same);
        assertThat(post(feedback(review, "Look elsewhere"))).isEqualTo(new TeamPostResult.Conflict());
        assertThat(post(silent(review, UUID.randomUUID()))).isEqualTo(new TeamPostResult.Conflict());

        UUID quiet = teamReview(place, team);
        var line = written(post(silent(quiet, UUID.randomUUID())));
        assertThat(post(silent(quiet, UUID.randomUUID())))
                .isEqualTo(new TeamPostResult.AlreadyPosted(line.messageId(), line.threadId(), line.seq()));
        assertThat(post(feedback(quiet, "Look at the label"))).isEqualTo(new TeamPostResult.Conflict());
        assertThat(lastSeq(written.threadId())).isOne();
        assertThat(lastSeq(line.threadId())).isOne();
    }

    @Test
    void shouldPostOnlyTheLineWithoutContentToARemovedTeam() {
        var composed = feedback(teamReview(place, team), "Look at the label");
        UUID review = teamReview(place, team);
        UUID opened = teamReview(place, team);
        remove(team);

        assertThatThrownBy(() -> post(composed)).isInstanceOf(IllegalStateException.class);
        var line = written(post(silent(review, UUID.randomUUID())));

        assertThat(threadsOf(composed.reviewId())).isZero();
        assertThat(row(line.messageId()))
                .containsEntry("status", "NOT_COMPOSED")
                .containsEntry("body", null)
                .containsEntry("body_digest", null)
                .containsEntry("revisits", null);
        assertThat(sources(line.messageId())).isZero();
        assertThat(open(opened)).isNotNull();
    }

    @Test
    void shouldRefuseAReviewThatIsNotTheTeamsOwn() {
        UUID otherTeam = team(place, account(place, Account.Status.ACTIVE));
        Place elsewhere = place();
        UUID theirTeam = team(elsewhere, account(elsewhere, Account.Status.ACTIVE));

        for (UUID refused : new UUID[] {
            review(place, "PERSONAL", null, "ITEM_REVISION"),
            teamReview(place, otherTeam),
            teamReview(elsewhere, theirTeam)
        }) {
            assertRefused(() -> open(refused));
            assertRefused(() -> post(silent(refused, UUID.randomUUID())));
            assertThat(threadsOf(refused)).isZero();
        }
    }

    @Test
    void shouldRefuseAMarkedResultAlsoWhenOnlyItsProblemIsNamed() {
        var seen = teamProblem(place, team, author);
        UUID review = teamReview(place, team);
        var direct = resting(review, "Look at the label", seen);
        UUID otherReview = teamReview(place, team);
        var problem = post(
                otherReview,
                TeamMessageKind.REVIEW_FEEDBACK,
                new TeamPost.Composed("Check the label", null, List.of()),
                source(0, TeamMessageSourceKind.PROBLEM, seen.problem(), true, null),
                source(1, TeamMessageSourceKind.VERSION, seen.version(), false, null));
        jdbc.update(
                "INSERT INTO result_mark(id,workspace_id,result_id,reason) VALUES(gen_random_uuid(),?,?, 'Wrong label')",
                place.id(),
                seen.result());

        assertThatThrownBy(() -> post(direct)).isInstanceOf(TeamPlacePosts.SourceNotStanding.class);
        assertThatThrownBy(() -> post(problem)).isInstanceOf(TeamPlacePosts.SourceNotStanding.class);
        assertThat(threadsOf(review)).isZero();
        assertThat(threadsOf(otherReview)).isZero();
        jdbc.update(
                "UPDATE result_mark SET removed_at=now(), removal_reason='Checked' WHERE result_id=?", seen.result());
        assertThat(post(direct)).isInstanceOf(TeamPostResult.Written.class);
        assertThat(post(problem)).isInstanceOf(TeamPostResult.Written.class);
    }

    @Test
    void shouldLeaveNothingWhenASourceDoesNotStand() {
        var seen = teamProblem(place, team, author);
        UUID review = teamReview(place, team);
        end(seen.version(), "state = 'WITHDRAWN', title = NULL");

        assertThatThrownBy(() -> post(resting(review, "Look at the label", seen)))
                .isInstanceOf(TeamPlacePosts.SourceNotStanding.class);

        assertThat(threadsOf(review)).isZero();
    }

    /**
     * A source whose target goes after the writer checked it meets the same rule at its insert, after the database's
     * wait: the post fails as a source that does not stand, with the database's refusal as its cause.
     */
    @Test
    void shouldRefuseASourceThatGoesWhileTheInsertWaitsForIt() throws Exception {
        var seen = teamProblem(place, team, author);
        UUID earlier = earlierReview(seen);
        UUID review = teamReview(place, team);
        var resting = post(
                review,
                TeamMessageKind.REVIEW_FEEDBACK,
                new TeamPost.Composed("Look at the label", null, List.of()),
                source(0, TeamMessageSourceKind.RESULT, seen.result(), true, null),
                source(1, TeamMessageSourceKind.VERSION, seen.version(), false, null),
                source(2, TeamMessageSourceKind.REVIEW, earlier, false, null));
        var deleting = HeldTransaction.holdIn(
                transactions, jdbc, () -> jdbc.update("DELETE FROM review WHERE id = ?", earlier));

        var refused = CompletableFuture.supplyAsync(() -> post(resting));
        deleting.commitAfter(refused, () -> assertThat(refused).isNotDone());

        var failure = catchThrowable(refused::join);
        assertThat(failure).hasCauseInstanceOf(TeamPlacePosts.SourceNotStanding.class);
        assertThat(failure.getCause()).hasCauseInstanceOf(DataIntegrityViolationException.class);
        assertThat(threadsOf(review)).isZero();
    }

    /**
     * Only a target that does not stand fails as one: every other refusal of a source stays the database's own. A kind
     * without an admission rule is a defect, so the writer's check leaves it to the insert, which refuses it loudly.
     */
    @Test
    void shouldKeepEveryOtherRefusalOfASource() {
        var seen = teamProblem(place, team, author);
        UUID review = teamReview(place, team);
        var unruled = post(
                review,
                TeamMessageKind.REVIEW_FEEDBACK,
                new TeamPost.Composed("Look at the label", null, List.of()),
                source(0, TeamMessageSourceKind.RESULT, seen.result(), true, null),
                source(1, TeamMessageSourceKind.VERSION, seen.version(), false, null),
                source(2, TeamMessageSourceKind.SUMMARY, UUID.randomUUID(), false, null));

        assertThatThrownBy(() -> post(unruled))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("has no admission rule");
        assertThat(threadsOf(review)).isZero();
    }

    @Test
    void shouldRollBackWithItsCaller() {
        UUID review = teamReview(place, team);

        transactions.executeWithoutResult(status -> {
            assertThat(posts.post(feedback(review, "Look at the label"))).isInstanceOf(TeamPostResult.Written.class);
            posts.open(place.id(), team, teamReview(place, team));
            status.setRollbackOnly();
        });

        assertThat(threadsOf(review)).isZero();
        assertThat(threads(team)).isOne();
    }

    @Test
    void shouldRequireATransactionAtReadCommitted() {
        UUID review = teamReview(place, team);
        var line = silent(review, UUID.randomUUID());
        var repeatable = new TransactionTemplate(transactionManager);
        repeatable.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);

        assertThatThrownBy(() -> results.holdForTeam(place.id(), team, List.of(), List.of(), List.of()))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> repeatable.execute(
                        status -> results.holdForTeam(place.id(), team, List.of(), List.of(), List.of())))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> posts.post(line)).isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> posts.tryPost(line)).isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> posts.open(place.id(), team, review))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> sequence.next(place.id(), thread))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> repeatable.execute(status -> posts.post(line)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> repeatable.execute(status -> posts.tryPost(line)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(threadsOf(review)).isZero();
    }

    @Test
    void shouldWriteOneMessageForOneRequestOfTwoWriters() throws Exception {
        UUID review = teamReview(place, team);
        var post = feedback(review, "Look at the label");
        var first = new AtomicReference<@Nullable TeamPostResult>();
        var holding = HeldTransaction.holdIn(transactions, jdbc, () -> first.set(posts.post(post)));

        var second = CompletableFuture.supplyAsync(() -> post(post));
        holding.commitAfter(second, () -> assertThat(second).isNotDone());

        var written = written(Objects.requireNonNull(first.get()));
        assertThat(second.join())
                .isEqualTo(new TeamPostResult.AlreadyPosted(written.messageId(), written.threadId(), 1));
        assertThat(count("thread_id", written.threadId())).isOne();
        assertThat(threadsOf(review)).isOne();
    }

    @Test
    void shouldNotCreateAThreadForAConcurrentRequestThatConflicts() throws Exception {
        UUID winner = teamReview(place, team);
        UUID loser = teamReview(place, team);
        UUID request = UUID.randomUUID();
        var holding = HeldTransaction.holdIn(transactions, jdbc, () -> {
            jdbc.queryForList("SELECT id FROM review WHERE id = ? FOR UPDATE", loser);
            written(posts.post(silent(winner, request)));
        });

        var losingPost = CompletableFuture.supplyAsync(() -> post(silent(loser, request)));
        holding.commitAfter(losingPost, () -> assertThat(losingPost).isNotDone());

        assertThat(losingPost.join()).isEqualTo(new TeamPostResult.Conflict());
        assertThat(count("request_id", request)).isOne();
        assertThat(threadsOf(loser)).isZero();
    }

    @Test
    void shouldOrderTheMessagesOfTwoRequestsByTheirCommits() throws Exception {
        UUID review = teamReview(place, team);
        var feedback = written(post(feedback(review, "Look at the label")));
        var earlier = answer(review, feedback.messageId(), "It does");
        var later = answer(review, feedback.messageId(), "And the route");
        var first = new AtomicReference<@Nullable TeamPostResult>();
        var holding = HeldTransaction.holdIn(transactions, jdbc, () -> first.set(posts.post(earlier)));

        var second = CompletableFuture.supplyAsync(() -> post(later));
        holding.commitAfter(second, () -> assertThat(second).isNotDone());

        assertThat(written(Objects.requireNonNull(first.get())).seq()).isEqualTo(2);
        assertThat(written(second.join()).seq()).isEqualTo(3);
    }

    @Test
    void shouldHandTwoCallersTheSameThreadAndConsecutivePositions() throws Exception {
        UUID review = teamReview(place, team);
        var opened = new AtomicReference<@Nullable UUID>();
        var opening =
                HeldTransaction.holdIn(transactions, jdbc, () -> opened.set(posts.open(place.id(), team, review)));
        var again = CompletableFuture.supplyAsync(() -> open(review));
        opening.commitAfter(again, () -> assertThat(again).isNotDone());
        assertThat(again.join()).isEqualTo(opened.get()).isEqualTo(open(review));
        UUID discussion = again.join();

        var taken = new ArrayList<Long>();
        var taking = HeldTransaction.holdIn(transactions, jdbc, () -> taken.add(sequence.next(place.id(), discussion)));
        var following = CompletableFuture.supplyAsync(
                () -> Objects.requireNonNull(transactions.execute(status -> sequence.next(place.id(), discussion))));
        taking.commitAfter(following, () -> assertThat(following).isNotDone());

        assertThat(taken).containsExactly(1L);
        assertThat(following.join()).isEqualTo(2);
    }

    @Test
    void shouldRefuseThePositionOfAThreadThatTheWorkspaceDoesNotHave() {
        Place elsewhere = place();

        assertThatThrownBy(() -> transactions.execute(status -> sequence.next(place.id(), UUID.randomUUID())))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> transactions.execute(status -> sequence.next(elsewhere.id(), thread)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(lastSeq(thread)).isZero();
    }

    enum Change {
        MARK,
        END,
        DELETE
    }

    @ParameterizedTest
    @EnumSource(Change.class)
    void shouldOrderTheTeamHoldWithEachChangeInBothOrders(Change change) {
        var first = teamProblem(place, team, author, IDENTITY, false);
        var held = meetings.meet(
                Tx.stopping(() -> hold(first), "markedIncorrect"), Tx.running(() -> change(first, change)));
        assertThat(held.secondWaited()).isTrue();
        assertThat(held.first()).isEqualTo(new Results.Held.Stands());

        var second = teamProblem(place, team, author, IDENTITY, false);
        var changed = meetings.meet(
                Tx.stopping(
                        () -> change(second, change),
                        switch (change) {
                            case MARK -> "INSERT INTO result_mark";
                            case END -> "UPDATE result SET ended_at";
                            case DELETE -> "DELETE FROM result WHERE id";
                        }),
                Tx.running(() -> hold(second)));
        assertThat(changed.secondWaited()).isTrue();
        Results.Held expected = switch (change) {
            case MARK -> new Results.Held.MarkedIncorrect();
            case END -> new Results.Held.Ended(ResultEndReason.REPLACED);
            case DELETE -> new Results.Held.Deleted();
        };
        assertThat(changed.second()).isEqualTo(expected);
    }

    private Results.Held hold(Chosen seen) {
        var held = Objects.requireNonNull(transactions.execute(
                status -> results.holdForTeam(place.id(), team, List.of(), List.of(seen.result()), List.of())));
        return Objects.requireNonNull(held.get(seen.result()));
    }

    private int change(Chosen seen, Change change) {
        return Objects.requireNonNull(transactions.execute(status -> switch (change) {
            case MARK -> {
                jdbc.queryForList("SELECT id FROM result WHERE id = ? FOR UPDATE", seen.result());
                yield jdbc.update(
                        "INSERT INTO result_mark(id,workspace_id,result_id,reason) VALUES(gen_random_uuid(),?,?,'Wrong label')",
                        place.id(),
                        seen.result());
            }
            case END ->
                jdbc.update("UPDATE result SET ended_at=recorded_at, end_reason='REPLACED' WHERE id=?", seen.result());
            case DELETE -> jdbc.update("DELETE FROM result WHERE id=?", seen.result());
        }));
    }

    @Test
    void shouldHoldVersionsAndResultsBeforeTheThread() throws Exception {
        var seen = teamProblem(place, team, author);
        UUID review = teamReview(place, team);
        UUID discussion = open(review);

        for (String held : List.of(
                "SELECT 1 FROM team_item_version WHERE id = '" + seen.version() + "' FOR UPDATE",
                "SELECT 1 FROM result WHERE id = '" + seen.result() + "' FOR UPDATE")) {
            var holder = HeldTransaction.holdIn(transactions, jdbc, () -> jdbc.queryForList(held));
            var post = CompletableFuture.supplyAsync(() -> post(resting(review, "Look at the label", seen)));
            holder.commitAfter(post, () -> {
                assertThat(post).isNotDone();
                // The waiting post holds nothing of the thread yet.
                assertThat(jdbc.queryForList(
                                "SELECT id FROM team_thread WHERE id = ? FOR UPDATE NOWAIT", UUID.class, discussion))
                        .containsExactly(discussion);
            });
            assertThat(post.join()).isNotNull();
        }
    }

    @Test
    void shouldRefuseAnotherTeamsSourceWithoutWaitingForIt() throws Exception {
        long otherAuthor = account(place, Account.Status.ACTIVE);
        UUID otherTeam = team(place, otherAuthor);
        var foreign = teamProblem(place, otherTeam, otherAuthor);
        UUID review = teamReview(place, team);
        var wrongTeam = resting(review, "Look at the label", foreign);
        var holding = HeldTransaction.holdIn(transactions, jdbc, () -> {
            jdbc.queryForList("SELECT id FROM team_item_version WHERE id = ? FOR UPDATE", foreign.version());
            jdbc.queryForList("SELECT id FROM result WHERE id = ? FOR UPDATE", foreign.result());
        });

        var tried = CompletableFuture.completedFuture(catchThrowable(() -> transactions.executeWithoutResult(status -> {
            jdbc.queryForList("SELECT set_config('lock_timeout', '200ms', true)");
            posts.post(wrongTeam);
        })));
        holding.commitAfter(tried);

        // The writer refuses another team's sources without waiting for either row.
        assertThat(tried.join()).isInstanceOf(TeamPlacePosts.SourceNotStanding.class);
        assertThat(threadsOf(review)).isZero();
    }

    @Test
    void shouldRefuseOrRedactAPostBesideAWithdrawal() throws Exception {
        var withdrawn = teamProblem(place, team, author);
        UUID late = teamReview(place, team);
        var withdrawing = HeldTransaction.holdIn(
                transactions, jdbc, () -> end(withdrawn.version(), "state = 'WITHDRAWN', title = NULL"));
        var refused = CompletableFuture.supplyAsync(() -> post(resting(late, "Look at the label", withdrawn)));
        withdrawing.commitAfter(refused, () -> assertThat(refused).isNotDone());
        assertThatThrownBy(refused::join).hasCauseInstanceOf(TeamPlacePosts.SourceNotStanding.class);
        assertThat(threadsOf(late)).isZero();

        var seen = teamProblem(place, team, author);
        UUID review = teamReview(place, team);
        var first = new AtomicReference<@Nullable TeamPostResult>();
        var posting = HeldTransaction.holdIn(
                transactions, jdbc, () -> first.set(posts.post(resting(review, "Look at the label", seen))));
        var after = CompletableFuture.runAsync(() -> end(seen.version(), "state = 'WITHDRAWN', title = NULL"));
        posting.commitAfter(after, () -> assertThat(after).isNotDone());
        after.join();

        assertThat(row(written(Objects.requireNonNull(first.get())).messageId()))
                .containsEntry("body", null)
                .extractingByKey("redacted_at")
                .isNotNull();
    }

    @Test
    void shouldNotWaitForTheTeamOrTheThreadInTryPost() throws Exception {
        UUID review = teamReview(place, team);
        open(review);
        var line = silent(review, UUID.randomUUID());

        for (String held : List.of(
                "SELECT 1 FROM project_team WHERE id = '" + team + "' FOR NO KEY UPDATE",
                "SELECT 1 FROM project_team WHERE id = '" + team + "' FOR UPDATE",
                "SELECT 1 FROM team_thread WHERE review_id = '" + review + "' FOR NO KEY UPDATE")) {
            var holder = HeldTransaction.holdIn(transactions, jdbc, () -> jdbc.queryForList(held));
            // It answers while the other transaction still holds the row.
            var tried = CompletableFuture.completedFuture(tryPost(line));
            holder.commitAfter(tried);
            assertThat(tried.join()).as(held).isEqualTo(new TeamPostResult.Busy());
        }
        assertThat(count("request_id", line.requestId())).isZero();
        var written = written(tryPost(line));
        assertThat(tryPost(line))
                .isEqualTo(new TeamPostResult.AlreadyPosted(written.messageId(), written.threadId(), 1));
    }

    @Test
    void shouldSkipAnExistingThreadWithAnUncommittedPosition() throws Exception {
        UUID review = teamReview(place, team);
        UUID discussion = open(review);
        var line = silent(review, UUID.randomUUID());
        var advancing = HeldTransaction.holdIn(transactions, jdbc, () -> sequence.next(place.id(), discussion));

        var tried = CompletableFuture.supplyAsync(() -> tryPost(line));
        advancing.commitAfter(tried, () -> assertThat(tried).isCompletedWithValue(new TeamPostResult.Busy()));

        assertThat(tried.join()).isEqualTo(new TeamPostResult.Busy());
        assertThat(count("request_id", line.requestId())).isZero();
    }

    @Test
    void shouldGiveUpOnAThreadThatAnotherTransactionCreates() throws Exception {
        UUID review = teamReview(place, team);
        var line = silent(review, UUID.randomUUID());
        var opening = HeldTransaction.holdIn(transactions, jdbc, () -> posts.open(place.id(), team, review));

        var tried = CompletableFuture.completedFuture(tryPost(line));
        opening.commitAfter(tried);

        assertThat(tried.join()).isEqualTo(new TeamPostResult.Busy());
        assertThat(count("request_id", line.requestId())).isZero();
        assertThat(tryPost(line)).isInstanceOf(TeamPostResult.Written.class);
    }

    @Test
    void shouldKeepTheCallersLockTimeoutAndRefuseContentInTryPost() {
        UUID review = teamReview(place, team);

        transactions.executeWithoutResult(status -> {
            jdbc.queryForList("SELECT set_config('lock_timeout', '7s', true)");
            posts.tryPost(silent(review, UUID.randomUUID()));
            assertThat(jdbc.queryForObject("SELECT current_setting('lock_timeout')", String.class))
                    .isEqualTo("7s");
        });
        assertThatThrownBy(() -> tryPost(feedback(review, "Look at the label")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private TeamPostResult post(TeamPost post) {
        return inCallersTransaction(() -> posts.post(post));
    }

    private TeamPostResult tryPost(TeamPost post) {
        return inCallersTransaction(() -> posts.tryPost(post));
    }

    /** A caller rolls back after {@code Busy}. */
    private TeamPostResult inCallersTransaction(Supplier<TeamPostResult> write) {
        return Objects.requireNonNull(transactions.execute(status -> {
            var result = write.get();
            if (result instanceof TeamPostResult.Busy) status.setRollbackOnly();
            return result;
        }));
    }

    private UUID open(UUID review) {
        return Objects.requireNonNull(transactions.execute(status -> posts.open(place.id(), team, review)));
    }

    private static TeamPostResult.Written written(TeamPostResult result) {
        assertThat(result).isInstanceOf(TeamPostResult.Written.class);
        return (TeamPostResult.Written) result;
    }

    /** Feedback that cites a result of the team and rests on its version. Each call reads a result of its own. */
    private TeamPost feedback(UUID review, String body) {
        return resting(review, body, teamProblem(place, team, author));
    }

    private TeamPost resting(UUID review, String body, Chosen seen) {
        return post(
                review,
                TeamMessageKind.REVIEW_FEEDBACK,
                new TeamPost.Composed(body, null, List.of()),
                source(0, TeamMessageSourceKind.RESULT, seen.result(), true, null),
                source(1, TeamMessageSourceKind.VERSION, seen.version(), false, null));
    }

    private TeamPost answer(UUID review, UUID question, String body) {
        return post(
                review,
                TeamMessageKind.ANSWER,
                new TeamPost.Composed(body, null, List.of()),
                source(0, TeamMessageSourceKind.MESSAGE, question, true, null));
    }

    private TeamPost silent(UUID review, UUID request) {
        return new TeamPost(
                place.id(),
                team,
                review,
                request,
                TeamMessageKind.REVIEW_FEEDBACK,
                new TeamPost.NotComposed(),
                List.of());
    }

    private TeamPost post(UUID review, TeamMessageKind kind, TeamPost.Content content, TeamPost.Source... sources) {
        return new TeamPost(place.id(), team, review, UUID.randomUUID(), kind, content, Arrays.asList(sources));
    }

    /** The same request for this review with this content. */
    private static TeamPost changed(TeamPost post, UUID review, TeamPost.Content content) {
        return new TeamPost(
                post.workspaceId(), post.teamId(), review, post.requestId(), post.kind(), content, post.sources());
    }

    private static TeamPost.Source source(
            int ordinal, TeamMessageSourceKind kind, UUID id, boolean cited, TeamPost.@Nullable Anchor anchor) {
        return new TeamPost.Source(ordinal, kind, id, "1", Instant.now(), cited, anchor);
    }

    private long threadsOf(UUID review) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT count(*) FROM team_thread WHERE review_id = ?", Long.class, review));
    }

    private long lastSeq(UUID discussion) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT last_seq FROM team_thread WHERE id = ?", Long.class, discussion));
    }
}
