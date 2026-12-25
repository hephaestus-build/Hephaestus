package de.tum.cit.aet.hephaestus.mentor.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageSourceKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPlacePosts;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPost;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPostResult;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.workspaces.project.TeamProjectService;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** A team's removal beside a post of Hephaestus into its review discussion, on two connections and in both orders. */
class TeamProjectRemovalPostIntegrationTest extends AbstractTeamDiscussionStorageIntegrationTest {

    @Autowired
    private TeamPlacePosts posts;

    @Autowired
    private TeamProjectService teamProjects;

    @BeforeEach
    void turnTeamMentoringOn() {
        jdbc.update("UPDATE workspace SET team_mentor_enabled = TRUE WHERE id = ?", place.id());
    }

    @Test
    void shouldRedactAPostThatCameBeforeTheRemoval() throws Exception {
        var post = feedback();
        var result = new AtomicReference<TeamPostResult>();
        var held = HeldTransaction.holdIn(transactions, jdbc, () -> result.set(posts.post(post)));

        var removing =
                CompletableFuture.runAsync(() -> teamProjects.remove(place.id(), team), Thread::startVirtualThread);
        held.commitAfter(removing, () -> assertThat(removing).isNotDone());
        removing.get(20, TimeUnit.SECONDS);

        var written = (TeamPostResult.Written) Objects.requireNonNull(result.get());
        assertThat(row(written.messageId())).containsEntry("body", null);
        assertThat(removed()).isTrue();
    }

    @Test
    void shouldRefuseAPostThatComesAfterTheRemoval() throws Exception {
        var post = feedback();
        var held = HeldTransaction.holdIn(transactions, jdbc, () -> teamProjects.remove(place.id(), team));

        var posting = CompletableFuture.supplyAsync(
                () -> transactions.execute(status -> posts.post(post)), Thread::startVirtualThread);
        held.commitAfter(posting, () -> assertThat(posting).isNotDone());

        assertThatThrownBy(() -> posting.get(20, TimeUnit.SECONDS)).hasCauseInstanceOf(IllegalStateException.class);
        assertThat(count("request_id", post.requestId())).isZero();
        assertThat(removed()).isTrue();
    }

    /** A review's feedback that rests on a result and on a submitted version of the team. */
    private TeamPost feedback() {
        var seen = teamProblem(place, team, author);
        return new TeamPost(
                place.id(),
                team,
                teamReview(place, team),
                UUID.randomUUID(),
                TeamMessageKind.REVIEW_FEEDBACK,
                new TeamPost.Composed("Look at the label", null, List.of()),
                List.of(
                        source(0, TeamMessageSourceKind.RESULT, seen.result(), true),
                        source(1, TeamMessageSourceKind.VERSION, seen.version(), false)));
    }

    private static TeamPost.Source source(int ordinal, TeamMessageSourceKind kind, UUID id, boolean cited) {
        return new TeamPost.Source(ordinal, kind, id, "1", Instant.now(), cited, null);
    }

    private boolean removed() {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT removed_at IS NOT NULL FROM project_team WHERE id = ?", Boolean.class, team));
    }
}
