package de.tum.cit.aet.hephaestus.conversation;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.conversation.spi.TeamChoicePoints;
import de.tum.cit.aet.hephaestus.conversation.spi.TeamChoicePoints.Point;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** Which choice points a team's discussions already offered (V50), kept after a redaction. */
class TeamChoicePointsIntegrationTest extends AbstractTeamDiscussionStorageIntegrationTest {

    @Autowired
    private TeamChoicePoints choices;

    @Test
    void shouldReadTheChoicePointsOfTheseReviewsWhenOneMessageWasRedacted() {
        UUID first = teamReview(place, team);
        UUID second = teamReview(place, team);
        UUID unlisted = teamReview(place, team);
        var kept = offer(first, "key:first");
        var redacted = offer(second, "key:second");
        offer(unlisted, "key:unlisted");

        marked(() -> set(
                redacted.message(),
                "body = NULL, body_digest = NULL, choice = NULL, draft_note = NULL, redacted_at = now()"));

        assertThat(choices.earlier(place.id(), team, List.of(first, second)))
                .containsExactlyInAnyOrder(
                        new Point(kept.practice(), "key:first"), new Point(redacted.practice(), "key:second"));
    }

    @Test
    void shouldNameAPointOnceWhenTwoReviewsOfferedIt() {
        UUID first = teamReview(place, team);
        UUID second = teamReview(place, team);
        var offered = offer(first, "key:same");
        assertThat(offer(second, "key:same").practice())
                .as("both problems are of one practice")
                .isEqualTo(offered.practice());

        assertThat(choices.earlier(place.id(), team, List.of(first, second)))
                .containsExactly(new Point(offered.practice(), "key:same"));
    }

    @Test
    void shouldReadNothingWhenTheTeamOrWorkspaceDiffersOrNoReviewIsGiven() {
        UUID review = teamReview(place, team);
        offer(review, "key:first");
        UUID otherTeam = team(place, author);
        var otherPlace = place();

        assertThat(choices.earlier(place.id(), otherTeam, List.of(review))).isEmpty();
        assertThat(choices.earlier(otherPlace.id(), team, List.of(review))).isEmpty();
        assertThat(choices.earlier(place.id(), team, List.of())).isEmpty();
    }

    /** A review feedback with a choice on the thread of the review, about a new problem of the team. */
    private Offered offer(UUID review, String identity) {
        UUID offeredOn = thread(place, team, review);
        var chosen = teamProblem(place, team, author);
        var row = with(withChoice(composed("REVIEW_FEEDBACK", 1), chosen), "thread_id", offeredOn);
        return new Offered(insert(with(row, "choice_problem_identity", identity)), chosen.practice());
    }

    private record Offered(UUID message, long practice) {}
}
