package de.tum.cit.aet.hephaestus.reviews.runtime;

import de.tum.cit.aet.hephaestus.actions.action.IntegrationActions;
import de.tum.cit.aet.hephaestus.actions.action.IntegrationActions.Source;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackReviews;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.work.api.ObservedItems;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingUse;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewActions implements IntegrationActions.Authority {
    private final ConnectionClients clients;
    private final ReviewRepository reviews;
    private final ReviewRunRepository runs;
    private final FeedbackReviews coverage;
    private final Members members;
    private final ObservedItems items;

    @Override
    public String name() {
        return "review";
    }

    @Override
    public ConnectionClient client(Principal owner) {
        return clients.open(owner);
    }

    @Override
    public boolean answering(Source source) {
        return reviews.findByIdAndWorkspaceId(
                        UUID.fromString(source.decision()), source.owner().workspace())
                .filter(review -> !review.getStatus().isTerminal() && !review.isCancelRequested())
                .isPresent();
    }

    @Override
    public boolean hold(Source source) {
        long ws = source.owner().workspace();
        var id = UUID.fromString(source.decision());
        var before = runs.audience(ws, id).orElse(null);
        if (before == null || before.getAudience() != ReviewAudience.PERSONAL) return false;
        var people = runs.people(ws, id);
        if (!source.undo()) {
            Members.Audience audience = people.isEmpty() ? new Members.Nobody() : new Members.People(people);
            if (!(members.mayServeHeld(new Members.Work(ws, audience, ServingUse.STARTED_REVIEW, before.getCreatedAt()))
                    instanceof ServingAnswer.Go)) return false;
        }
        var review = reviews.lockByIdAndWorkspaceId(id, ws).orElse(null);
        if (review == null
                || review.getKind() != ReviewKind.ITEM
                || review.getAudience() != before.getAudience()
                || !source.item().equals(Long.toString(review.getItemId()))) return false;
        if (source.undo()) return true;
        if (review.isCancelRequested() || !people.equals(runs.people(ws, id)) || !coverage.admitsWork(ws, id))
            return false;
        return (review.getStatus() == ReviewStatus.RUNNING
                        || review.getStatus() == ReviewStatus.COMPLETE
                        || review.getStatus() == ReviewStatus.PARTIAL)
                && source.seen().version().equals(review.getItemVersion())
                && items.hold(source.owner(), review.getItemId()).isPresent();
    }
}
