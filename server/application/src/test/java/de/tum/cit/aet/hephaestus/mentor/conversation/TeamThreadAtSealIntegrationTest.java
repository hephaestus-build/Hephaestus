package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSealed;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;

/** The discussion that a team review gets when it seals (ADR 0165). */
class TeamThreadAtSealIntegrationTest extends AbstractTeamDiscussionStorageIntegrationTest {

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private ResultRepository results;

    @Autowired
    private TeamThreadAtSeal listener;

    @Test
    void shouldOpenTheDiscussionWhenATeamReviewSeals() {
        var seen = teamProblem(place, team, author);
        UUID job = data.job(results.findById(seen.result()).orElseThrow());

        transactions.executeWithoutResult(
                status -> events.publishEvent(new ReviewSealed(seen.review(), place.id(), job)));

        assertThat(threadsOf(seen.review())).containsExactly(team);
    }

    @Test
    void shouldKeepOneDiscussionAcrossRepeatedAndConcurrentSeals() throws Exception {
        UUID review = teamReview(place, team);
        var sealing = HeldTransaction.holdIn(transactions, jdbc, () -> listener.on(sealed(review)));

        var second = CompletableFuture.runAsync(() -> seal(review), Thread::startVirtualThread);
        sealing.commitAfter(second, () -> assertThat(second).isNotDone());
        second.join();
        seal(review);

        assertThat(threadsOf(review)).containsExactly(team);
    }

    @Test
    void shouldOpenNoDiscussionForAnotherAudienceOrWorkspace() {
        UUID personal = review(place, "PERSONAL", null, "ITEM_REVISION");
        UUID operational = review(place, "OPERATIONAL", null, "ITEM_REVISION");
        Place elsewhere = place();
        UUID review = teamReview(place, team);

        List.of(personal, operational).forEach(this::seal);
        transactions.executeWithoutResult(
                status -> listener.on(new ReviewSealed(review, elsewhere.id(), UUID.randomUUID())));

        for (UUID refused : List.of(personal, operational, review)) {
            assertThat(threadsOf(refused)).isEmpty();
        }
    }

    @Test
    void shouldOpenADiscussionForARemovedTeamAndNoneAfterARollback() {
        UUID kept = teamReview(place, team);
        UUID undone = teamReview(place, team);
        transactions.executeWithoutResult(status -> {
            listener.on(sealed(undone));
            status.setRollbackOnly();
        });
        remove(team);

        seal(kept);

        assertThat(threadsOf(kept)).containsExactly(team);
        assertThat(threadsOf(undone)).isEmpty();
    }

    @Test
    void shouldSealBesideADeletionOfTheTeam() throws Exception {
        UUID late = teamReview(place, team);
        var deleting = HeldTransaction.holdIn(
                transactions, jdbc, () -> jdbc.update("DELETE FROM project_team WHERE id = ?", team));
        var seal = CompletableFuture.runAsync(() -> seal(late), Thread::startVirtualThread);
        // The seal holds rows that a team delete takes next, so it passes the delete instead of waiting for it.
        deleting.commitAfter(seal, () -> assertThat(seal).isCompleted());
        assertThat(threadsOf(late)).isEmpty();

        UUID other = team(place, author);
        UUID first = teamReview(place, other);
        var sealing = HeldTransaction.holdIn(transactions, jdbc, () -> listener.on(sealed(first)));
        var deletion = CompletableFuture.runAsync(
                () -> jdbc.update("DELETE FROM project_team WHERE id = ?", other), Thread::startVirtualThread);
        sealing.commitAfter(deletion, () -> assertThat(deletion).isNotDone());
        deletion.join();
        assertThat(threadsOf(first)).isEmpty();
    }

    @Test
    void shouldNotWaitForARemovalOrALeaveNorMakeThemWait() throws Exception {
        for (String change : List.of(
                "UPDATE project_team SET removed_at = now() WHERE id = ?",
                "DELETE FROM project_team_member WHERE team_id = ?")) {
            UUID changed = team(place, author);
            UUID during = teamReview(place, changed);
            var changing = HeldTransaction.holdIn(transactions, jdbc, () -> jdbc.update(change, changed));
            var seal = CompletableFuture.runAsync(() -> seal(during), Thread::startVirtualThread);
            changing.commitAfter(seal, () -> assertThat(seal).as(change).isCompleted());
            assertThat(threadsOf(during)).containsExactly(changed);

            UUID again = team(place, author);
            UUID first = teamReview(place, again);
            var sealing = HeldTransaction.holdIn(transactions, jdbc, () -> listener.on(sealed(first)));
            var after = CompletableFuture.runAsync(() -> jdbc.update(change, again), Thread::startVirtualThread);
            sealing.commitAfter(after, () -> assertThat(after).as(change).isCompleted());
            assertThat(threadsOf(first)).containsExactly(again);
        }
    }

    private ReviewSealed sealed(UUID review) {
        return new ReviewSealed(review, place.id(), UUID.randomUUID());
    }

    private void seal(UUID review) {
        transactions.executeWithoutResult(status -> listener.on(sealed(review)));
    }

    /** The team of each discussion of the review. */
    private List<@Nullable UUID> threadsOf(UUID review) {
        return jdbc.queryForList("SELECT team_id FROM team_thread WHERE review_id = ?", UUID.class, review);
    }
}
