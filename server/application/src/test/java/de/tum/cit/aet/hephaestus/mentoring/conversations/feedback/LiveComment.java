package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.context.actions.spi.IntegrationActions;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter.Finding;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Cause;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Intent;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Place;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.testconfig.BoardAnswerRows;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** What the tool shows now of the comment that {@code ReviewIntegrationData.commentAt} recorded for a review. */
final class LiveComment {
    private LiveComment() {}

    static SessionComments.Comment of(Review review, long person, String text) {
        long workspace = review.getWorkspaceId();
        var id = BoardAnswerRows.findingVersionOf(review.getId());
        var version = new ItemVersion(Objects.requireNonNull(review.getItemVersion()), null).provider();
        var found = Set.of(new Finding(id.toString(), version));
        var receipt = "comment:" + id;
        var entry = new EntryKey(BoardAnswerRows.findingOf(review.getId()), Long.toString(person), Place.WORK);
        var intent = new Intent(
                "comment",
                "shared:" + review.getItemId(),
                Intent.Kind.TELL,
                List.of(entry),
                List.of(List.of("summary")),
                List.of(),
                1,
                Intent.State.CONFIRMED,
                null,
                receipt);
        var original = new IntegrationActions.Original(
                new IntegrationActions.Source(
                        new Principal(workspace, 3, 4, "github", "team", "bot"),
                        new Cause(new Receiver(workspace, 3), Optional.empty(), "review", Instant.EPOCH),
                        "session",
                        "comment",
                        Long.toString(review.getItemId()),
                        Optional.empty(),
                        new Integration.State(version, "readers", "last", "open"),
                        "comment",
                        "comment",
                        false,
                        List.of(found)),
                new Location(receipt, "summary"),
                found);
        return new SessionComments.Comment(receipt, text, original, intent, false);
    }
}
