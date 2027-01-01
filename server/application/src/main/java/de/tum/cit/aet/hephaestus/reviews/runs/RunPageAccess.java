package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.learning.version.RuntimePackages;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTermination;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewRequestOutcomeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import java.util.Objects;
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
    private final ReviewTargetRepository targets;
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
        var all = targets.findByWorkspaceIdAndReviewIdOrderById(reader.workspace(), review.getId());
        return reader.ownReview() != null
                && !all.isEmpty()
                && all.stream().allMatch(target -> Objects.equals(target.getPerson(), reader.account()))
                && all.stream().anyMatch(target -> "AUTHOR".equals(target.getRole()));
    }

    void stop(RunHistory.Reader reader, UUID run) {
        long ws = reader.workspace();
        var id = Objects.requireNonNull(reader.ownReview());
        transactions.writeOfWorkspace(ws, () -> {
            if (reviews.lockByIdAndWorkspaceId(id, ws).isEmpty()) throw missing();
            if (!ownsReview(reader, readers.require(reader, run))) throw missing();
            return termination.cancel(ws, id);
        });
    }

    ReviewRequestOutcomeDTO again(RunHistory.Reader reader, UUID run, UUID target) {
        long ws = reader.workspace();
        var selected = transactions.writeOfWorkspace(ws, () -> {
            var review = readers.require(reader, run);
            return targets.findByWorkspaceIdAndReviewIdOrderById(ws, review.getId()).stream()
                    .filter(t -> t.getId().equals(target)
                            && t.getRunId().equals(run)
                            && t.getClosedAt() != null
                            && Objects.equals(t.getPerson(), reader.account()))
                    .findFirst()
                    .orElseThrow(RunPageAccess::missing);
        });
        return requests.again(ws, selected.getItemId(), reader.account(), selected.getPracticeId(), target);
    }
}
