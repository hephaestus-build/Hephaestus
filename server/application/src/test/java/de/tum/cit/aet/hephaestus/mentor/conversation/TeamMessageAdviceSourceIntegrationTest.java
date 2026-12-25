package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.reviews.review.TeamStorageData;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * A team message that rests on the team's guidance (ADR 0165): it names a revision of the team's guidance that has its
 * text, and it loses its text when that revision loses its text or goes. Retiring or replacing the guidance leaves the
 * message as it was, so a revision that was replaced or retired can still be a source while it has its text.
 */
class TeamMessageAdviceSourceIntegrationTest extends AbstractTeamDiscussionStorageIntegrationTest {

    private static final String WITHDRAW = "state = 'WITHDRAWN', title = NULL";

    @Autowired
    private TeamStorageData teams;

    /** A team member who submits the version, so that its end is not the author's. */
    private long classmate;

    private Chosen seen;
    private UUID advice;
    private UUID revision;

    @BeforeEach
    void writeGuidance() {
        classmate = account(place, Account.Status.ACTIVE);
        addToTeam(place, team, classmate);
        seen = teamProblem(place, team, classmate);
        advice = teams.advice(place.workspace(), team, seen.practice());
        revision = teams.revision(place.workspace(), team, advice);
        teams.source(place.workspace(), team, revision, seen.result(), seen.problem(), seen.version());
    }

    @Test
    void shouldAdmitTheLatestRevisionOfCurrentGuidance() {
        UUID answer = insert(composed("ANSWER", 1));

        rest(source(answer, 0, "ADVICE", revision));

        assertThat(sources(answer)).isEqualTo(1);
    }

    /**
     * A seal can read the guidance and then replace or retire it in the commit of its own post. The revision that it
     * read keeps its text, so the post can still rest on it.
     */
    @Test
    void shouldAdmitARevisionWithItsTextAfterItsGuidanceIsReplacedOrRetired() {
        UUID onReplaced = insert(composed("ANSWER", 1));
        UUID next = teams.revision(place.workspace(), team, advice);
        rest(source(onReplaced, 0, "ADVICE", revision));

        retire(advice);
        UUID onRetired = insert(composed("ANSWER", 2));
        rest(source(onRetired, 0, "ADVICE", next), source(onRetired, 1, "ADVICE", revision));

        assertThat(sources(onReplaced)).isEqualTo(1);
        assertThat(sources(onRetired)).isEqualTo(2);
    }

    @Test
    void shouldRefuseGuidanceOfAnotherTeamOrWorkspaceOrWithoutItsText() {
        UUID answer = insert(composed("ANSWER", 1));
        UUID otherTeam = team(place, classmate);
        UUID theirs = teams.revision(
                place.workspace(), otherTeam, teams.advice(place.workspace(), otherTeam, seen.practice()));
        assertRefused(() -> rest(source(answer, 0, "ADVICE", theirs)));
        assertRefused(() -> rest(source(answer, 0, "ADVICE", foreignRevision())));
        assertRefused(() -> rest(source(answer, 0, "ADVICE", UUID.randomUUID())));

        UUID next = teams.revision(place.workspace(), team, advice);
        jdbc.update("UPDATE team_advice_revision SET text = NULL, stale_at = now() WHERE id = ?", next);
        assertRefused(() -> rest(source(answer, 0, "ADVICE", next)));

        UUID last = teams.revision(place.workspace(), team, advice);
        jdbc.update("UPDATE team_advice_revision SET text = NULL, stale_at = now() WHERE id = ?", last);
        retire(advice);
        assertRefused(() -> rest(source(answer, 0, "ADVICE", last)));

        assertThat(sources(answer)).isZero();
    }

    @Test
    void shouldRedactWhenTheWorkBehindTheGuidanceEnds() {
        UUID answer = resting();

        end(seen.version(), WITHDRAW);

        assertThat(guidanceText()).isNull();
        assertRedacted(answer);
    }

    @Test
    void shouldRedactWhenTheGuidanceGoes() {
        UUID answer = resting();

        jdbc.update("DELETE FROM team_advice WHERE id = ?", advice);

        assertRedacted(answer);
        assertThat(sources(answer)).isEqualTo(1);
    }

    @Test
    void shouldKeepTheMessageWhenTheGuidanceIsRetiredOrReplaced() {
        UUID onReplaced = resting();
        teams.revision(place.workspace(), team, advice);
        UUID onRetired = insert(composed("ANSWER", 2));
        UUID latest = latestRevision();
        rest(source(onRetired, 0, "ADVICE", latest));

        retire(advice);

        assertThat(row(onReplaced).get("body")).isNotNull();
        assertThat(row(onRetired).get("body")).isNotNull();
    }

    @Test
    void shouldRefuseASourceThatWaitsForItsGuidanceToLoseItsText() throws Exception {
        UUID answer = insert(composed("ANSWER", 1));

        var ending = HeldTransaction.holdIn(transactions, jdbc, () -> end(seen.version(), WITHDRAW));
        var citing = CompletableFuture.runAsync(
                () -> rest(source(answer, 0, "ADVICE", revision)), Thread::startVirtualThread);
        ending.commitAfter(citing, () -> assertThat(citing).isNotDone());

        assertRefusedLater(citing);
        assertThat(row(answer).get("body")).isNotNull();
    }

    @Test
    void shouldRedactAMessageThatTheEndWaitedFor() throws Exception {
        UUID answer = insert(composed("ANSWER", 1));

        var citing =
                HeldTransaction.holdIn(transactions, jdbc, () -> insertSource(source(answer, 0, "ADVICE", revision)));
        var ending = CompletableFuture.runAsync(() -> end(seen.version(), WITHDRAW), Thread::startVirtualThread);
        citing.commitAfter(ending, () -> assertThat(ending).isNotDone());
        ending.join();

        assertRedacted(answer);
    }

    /** A revision of a team's guidance in another workspace. */
    private UUID foreignRevision() {
        Place elsewhere = place();
        long stranger = account(elsewhere, Account.Status.ACTIVE);
        UUID theirTeam = team(elsewhere, stranger);
        long practice = teamProblem(elsewhere, theirTeam, stranger).practice();
        return teams.revision(
                elsewhere.workspace(), theirTeam, teams.advice(elsewhere.workspace(), theirTeam, practice));
    }

    /** A new answer that rests on the guidance's revision. */
    private UUID resting() {
        UUID answer = insert(composed("ANSWER", 1));
        rest(source(answer, 0, "ADVICE", revision));
        return answer;
    }

    private void retire(UUID entry) {
        jdbc.update(
                "UPDATE team_advice SET state = 'RETIRED', retire_reason = 'RESOLVED', retired_at = now(),"
                        + " version = version + 1 WHERE id = ?",
                entry);
    }

    private UUID latestRevision() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT r.id FROM team_advice_revision r JOIN team_advice a ON a.id = r.advice_id"
                        + " WHERE a.id = ? AND r.number = a.latest_revision",
                UUID.class,
                advice));
    }

    private @Nullable String guidanceText() {
        return jdbc.queryForObject("SELECT text FROM team_advice_revision WHERE id = ?", String.class, revision);
    }

    private void assertRedacted(UUID message) {
        assertThat(row(message)).containsEntry("body", null).containsEntry("body_digest", null);
        assertThat(row(message).get("redacted_at")).isNotNull();
    }
}
