package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Which mentor messages of a team lose their content when something that they rest on goes (ADR 0165, ADR 0128). A
 * message that goes with its team or review needs no redaction; one that stays must not keep a quote.
 */
class TeamMessageRedactionIntegrationTest extends AbstractTeamDiscussionStorageIntegrationTest {

    @Autowired
    private PersonDataService personData;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    /** A member of the team who submits the versions, so that the author's erasure does not reach them. */
    private long classmate;

    @BeforeEach
    void addAClassmate() {
        classmate = account(place, Account.Status.ACTIVE);
        addToTeam(place, team, classmate);
    }

    @Test
    void shouldRedactWhenASubmittedVersionEndsInAnyWayButNotWhenItStaysAvailable() {
        for (String end : new String[] {
            "state = 'WITHDRAWN', title = NULL",
            "state = 'EXPIRED', title = NULL",
            "state = 'ERASED', title = NULL, submitted_by = NULL"
        }) {
            var seen = teamProblem(place, team, classmate);
            UUID message = insert(composedElsewhere());
            rest(
                    anchored(with(source(message, 0, "RESULT", seen.result()), "cited", true)),
                    source(message, 1, "VERSION", seen.version()));
            end(seen.version(), "expires_at = expires_at - interval '1 day'");
            assertStands(message);

            end(seen.version(), end);

            assertRedacted(message);
            assertThat(sources(message)).isEqualTo(2);
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM team_message_source WHERE message_id = ? AND anchor_element_id IS NOT NULL",
                            Long.class,
                            message))
                    .isZero();
        }
    }

    @Test
    void shouldRedactOnlyWhatRestsOnTheResultThatGoes() {
        var gone = teamProblem(place, team, classmate);
        var stays = teamProblem(place, team, classmate);
        UUID onResult = feedbackOn(gone, "RESULT", gone.result());
        UUID onProblem = feedbackOn(gone, "PROBLEM", gone.problem());
        UUID bystander = feedbackOn(stays, "RESULT", stays.result());
        UUID bare = insert(composedElsewhere());
        Place elsewhere = place();
        long stranger = account(elsewhere, Account.Status.ACTIVE);
        UUID theirTeam = team(elsewhere, stranger);
        UUID theirThread = thread(elsewhere, theirTeam, teamReview(elsewhere, theirTeam));
        var answer = with(with(composed(), "workspace_id", elsewhere.id()), "team_id", theirTeam);
        UUID theirs = insert(with(answer, "thread_id", theirThread));

        jdbc.update("DELETE FROM result WHERE id = ?", gone.result());

        assertRedacted(onResult, onProblem);
        assertStands(bystander, bare, theirs);
    }

    @Test
    void shouldRedactWhenAProblemGoesFromAResultThatStays() {
        var seen = teamProblem(place, team, classmate);
        jdbc.update("""
                INSERT INTO problem SELECT (jsonb_populate_record(NULL::problem, to_jsonb(p) || jsonb_build_object(
                  'id', gen_random_uuid(), 'position', 1, 'key', 'problem-2'))).*
                FROM problem p WHERE p.id = ?
                """, seen.problem());
        UUID onProblem = feedbackOn(seen, "PROBLEM", seen.problem());
        UUID onResult = feedbackOn(seen, "RESULT", seen.result());

        jdbc.update("DELETE FROM problem WHERE id = ?", seen.problem());

        assertRedacted(onProblem);
        assertStands(onResult);
    }

    @Test
    void shouldRedactWhenAReviewGoesAndDropItsThread() {
        var seen = teamProblem(place, team, classmate);
        UUID review = earlierReview(seen);
        UUID earlier = thread(place, team, review);
        insert(with(composed(), "thread_id", earlier));
        UUID onReview = feedbackOn(seen, "REVIEW", review);

        jdbc.update("DELETE FROM review WHERE id = ?", review);

        assertThat(count("thread_id", earlier)).isZero();
        assertRedacted(onReview);
    }

    @Test
    void shouldLeaveAMessageThatWasNotComposed() {
        var seen = teamProblem(place, team, classmate);
        UUID onVersion = feedbackOn(seen, "VERSION", seen.version());
        var notComposed = with(composed(), "status", "NOT_COMPOSED");
        UUID message = insert(with(with(notComposed, "body", null), "body_digest", null));

        end(seen.version(), "state = 'WITHDRAWN', title = NULL");

        assertRedacted(onVersion);
        assertThat(row(message)).containsEntry("redacted_at", null);
    }

    @Test
    void shouldRedactAnAnswerOnTheTargetThatAWriterAddsBesideTheChange() throws Exception {
        for (Cause cause : causes()) {
            var added = new ArrayList<UUID>();
            var writing = HeldTransaction.holdIn(
                    transactions, jdbc, () -> added.add(feedbackOn(cause.seen(), cause.kind(), cause.target())));

            var changing = CompletableFuture.runAsync(cause.change());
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
            UUID id = insertRow(composed());
            rest(
                    source(id, 0, "RESULT", first.result()),
                    source(id, 1, "VERSION", first.version()),
                    source(id, 2, "RESULT", second.result()),
                    source(id, 3, "VERSION", second.version()));
            return id;
        }));
        var deleting = HeldTransaction.holdIn(
                transactions, jdbc, () -> jdbc.update("DELETE FROM result WHERE id = ?", first.result()));

        var beside = CompletableFuture.runAsync(() -> jdbc.update("DELETE FROM result WHERE id = ?", second.result()));
        deleting.commitAfter(beside, () -> assertThat(beside).isNotDone());
        beside.join();

        assertRedacted(message);
    }

    /** K3: the submitter's erasure keeps the version, so what rests on its results and review stands. */
    @Test
    void shouldKeepResultAndReviewCitersWhenTheSubmitterIsErased() {
        var seen = teamProblem(place, team, classmate);
        UUID onResult = feedbackOn(seen, "RESULT", seen.result());
        UUID onReview = feedbackOn(seen, "REVIEW", seen.review());

        deleting(classmate);
        personData.eraseForAccount(classmate);

        assertStands(onResult, onReview);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM result WHERE id = ?", Long.class, seen.result()))
                .isOne();
    }

    @Test
    void shouldRefuseToRedactAboveReadCommitted() {
        var seen = teamProblem(place, team, classmate);
        UUID answer = feedbackOn(seen, "RESULT", seen.result());
        for (int isolation :
                new int[] {TransactionDefinition.ISOLATION_REPEATABLE_READ, TransactionDefinition.ISOLATION_SERIALIZABLE
                }) {
            var higher = new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager()));
            higher.setIsolationLevel(isolation);
            for (Runnable change : List.<Runnable>of(
                    () -> end(seen.version(), "state = 'WITHDRAWN', title = NULL"),
                    () -> jdbc.update("DELETE FROM result WHERE id = ?", seen.result()))) {
                assertThatThrownBy(() -> higher.executeWithoutResult(status -> change.run()))
                        .isInstanceOf(DataAccessException.class)
                        .hasStackTraceContaining("read committed");
            }
        }

        assertStands(answer);
    }

    @Test
    void shouldLeaveADeleteOfAPersonsOwnWorkAtAnyIsolation() {
        var personal = data.result(data.onOtherWork(place.scenario()), ResultOutcome.NOT_MET, Instant.now());
        UUID review = review(place, "PERSONAL", null, "ITEM_REVISION");
        var higher = new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager()));
        higher.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);

        higher.executeWithoutResult(status -> {
            // The review's listed item restricts a delete of its result.
            jdbc.update(
                    "DELETE FROM review_item WHERE (workspace_id,review_id,practice_id,item_id)=(SELECT workspace_id,review_id,practice_id,item_id FROM result WHERE id=?)",
                    personal.getId());
            jdbc.update("DELETE FROM result WHERE id = ?", personal.getId());
            jdbc.update("DELETE FROM review WHERE id = ?", review);
        });

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM problem WHERE result_id = ?", Long.class, personal.getId()))
                .isZero();
    }

    @Test
    void shouldRefuseAPlainRedactionAfterTheFunctionRanInTheSameTransaction() {
        var seen = teamProblem(place, team, classmate);
        UUID cited = feedbackOn(seen, "RESULT", seen.result());
        UUID other = insert(composed());

        assertRefused(() -> transactions.executeWithoutResult(status -> {
            jdbc.update("DELETE FROM result WHERE id = ?", seen.result());
            set(other, "body = NULL, body_digest = NULL, redacted_at = now()");
        }));

        assertStands(cited, other);
    }

    /** K1: a leave keeps the member's versions, so what rests on them stands. */
    @Test
    void shouldKeepWhatRestsOnTheVersionsOfAMemberWhoLeaves() {
        var theirs = teamProblem(place, team, classmate);
        var mine = teamProblem(place, team, author);
        UUID onTheirs = feedbackOn(theirs, "RESULT", theirs.result());
        UUID onMine = feedbackOn(mine, "RESULT", mine.result());

        jdbc.update("DELETE FROM project_team_member WHERE team_id = ? AND account_id = ?", team, classmate);

        assertStands(onTheirs, onMine);
    }

    @Test
    void shouldRedactWhatRestsOnTheVersionsThatATeamRemovalWithdraws() {
        var seen = teamProblem(place, team, classmate);
        UUID onResult = feedbackOn(seen, "RESULT", seen.result());
        UUID bare = insert(composed());

        remove(team);

        assertRedacted(onResult);
        assertStands(bare);
    }

    @Test
    void shouldDeleteADiscussionWithItsTeamOrWorkspace() {
        UUID otherTeam = team(place, account(place, Account.Status.ACTIVE));
        UUID theirThread = thread(place, otherTeam, teamReview(place, otherTeam));
        var theirs = with(with(composed(), "team_id", otherTeam), "thread_id", theirThread);
        UUID bystander = insert(theirs);
        var seen = teamProblem(place, team, classmate);
        feedbackOn(seen, "RESULT", seen.result());

        jdbc.update("DELETE FROM project_team WHERE id = ?", team);

        assertThat(count("team_id", team)).isZero();
        assertThat(threads(team)).isZero();
        assertStands(bystander);

        UUID again = team(place, classmate);
        team = again;
        thread = thread(place, again, teamReview(place, again));
        var next = teamProblem(place, again, classmate);
        feedbackOn(next, "RESULT", next.result());
        lifecycle.purgeWorkspace(place.workspace().getWorkspaceSlug());

        assertThat(count("workspace_id", place.id())).isZero();
    }

    /** A change that takes something away, with the kind of source that names it. */
    private record Cause(Chosen seen, String kind, UUID target, Runnable change) {}

    private List<Cause> causes() {
        var resultGoes = teamProblem(place, team, classmate);
        var problemGoes = teamProblem(place, team, classmate);
        var reviewGoes = teamProblem(place, team, classmate);
        UUID earlier = earlierReview(reviewGoes);
        var versionEnds = teamProblem(place, team, classmate);
        return List.of(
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
