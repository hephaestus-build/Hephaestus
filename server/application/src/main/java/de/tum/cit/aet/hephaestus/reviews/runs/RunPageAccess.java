package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.requests.dto.ReviewRequestOutcomeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.workflows.RuntimePackages;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class RunPageAccess {
    private final RunReaders readers;
    private final ReviewRequestTransactions transactions;
    private final ReviewRunRepository runs;
    private final ReviewRepository reviews;
    private final ReviewTermination termination;
    private final RuntimePackages packages;
    private final ReviewRequestService requests;

    private static EntityNotFoundException missing() {
        return new EntityNotFoundException("Run", "unavailable");
    }

    RunPageDataDTO page(RunHistory.Reader reader, UUID run) {
        long ws = reader.workspace();
        readers.requireOpen(reader, run);
        return transactions.writeOfWorkspace(ws, () -> {
            var review = readers.require(reader, run);
            var pin = runs.findByWorkspaceIdAndRunId(ws, run)
                    .orElseThrow(RunPageAccess::missing)
                    .getVersion();
            var state = readers.availability(reader, run, review);
            return new RunPageDataDTO(
                    state,
                    !review.getStatus().isTerminal() && !review.isCancelRequested() && ownsReview(reader, review),
                    graph(ws, pin));
        });
    }

    private @Nullable JsonNode graph(long workspace, JsonNode pin) {
        if (!pin.has("id")) return null;
        return packages.published(workspace, Long.parseLong(pin.required("id").asString()))
                .filter(published -> published.version().equals(pin))
                .map(published -> published.content().path("graph"))
                .filter(graph -> graph.path("sequence").isArray())
                .map(RunPageAccess::outline)
                .orElse(null);
    }

    // Published packages can include source, roles, input declarations and locations.
    static JsonNode outline(JsonNode graph) {
        var result = RuntimeProtocol.object().put("name", graph.path("name").asString(""));
        result.set("sequence", sequence(graph.path("sequence")));
        return result;
    }

    private static ArrayNode sequence(JsonNode nodes) {
        var result = JsonNodeFactory.instance.arrayNode();
        for (var node : nodes) {
            var step = result.addObject()
                    .put("kind", node.required("kind").asString())
                    .put("label", node.required("label").asString());
            if (node.has("id")) step.put("id", node.required("id").asString());
            step.set("body", sequence(node.path("body")));
            if (node.has("otherwise")) step.set("otherwise", sequence(node.path("otherwise")));
        }
        return result;
    }

    private boolean ownsReview(RunHistory.Reader reader, Review review) {
        return review.getAudience() == ReviewAudience.PERSONAL
                && readers.isAlone(review, reader.account())
                && runs.isAuthor(reader.workspace(), review.getId(), reader.account());
    }

    void stop(RunHistory.Reader reader, UUID run) {
        long ws = reader.workspace();
        transactions.writeOfWorkspace(ws, () -> {
            // The lock comes first, so the review that the checks read is the one that stops.
            var id = runs.review(ws, run).orElseThrow(RunPageAccess::missing);
            if (reviews.lockByIdAndWorkspaceId(id, ws).isEmpty()) throw missing();
            if (!ownsReview(reader, readers.require(reader, run))) throw missing();
            return termination.cancel(ws, id);
        });
    }

    /** Asks the Workflow of an ended run again. The run is the key of the request, so a second click starts nothing. */
    ReviewRequestOutcomeDTO again(RunHistory.Reader reader, UUID run) {
        long ws = reader.workspace();
        var ended = transactions.writeOfWorkspace(ws, () -> {
            var review = readers.require(reader, run);
            if (review.getAudience() != ReviewAudience.PERSONAL) throw missing();
            var workflow = runs.findByWorkspaceIdAndRunId(ws, run)
                    .filter(row -> row.getEndedAt() != null && review.getKind() == ReviewKind.ITEM)
                    .map(row -> row.getVersion().path("workflow").asString(""))
                    .orElseThrow(RunPageAccess::missing);
            return new Ended(review.getItemId(), workflow);
        });
        return requests.again(ws, ended.item(), reader.account(), ended.workflow(), run);
    }

    private record Ended(long item, String workflow) {}
}
