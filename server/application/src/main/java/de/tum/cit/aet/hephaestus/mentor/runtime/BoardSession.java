package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.agentruns.run.model.ModelRoute;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.aimodels.runtime.SessionCallbacks.Binding;
import de.tum.cit.aet.hephaestus.mentor.board.BoardFeedbackStore;
import de.tum.cit.aet.hephaestus.mentor.board.BoardPost;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.AcceptedResultAccess;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardFeedbackPort;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultAccepted;
import de.tum.cit.aet.hephaestus.reviews.spi.Results;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewedBoards;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads;
import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/** One board result, with no access to the requester's personal conversation. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@Transactional
public class BoardSession {
    private final PersonDataCopyFence copies;
    private final WorkspaceLocks workspaces;
    private final OwnerScope owners;
    private final ReviewSnapshotQuery reviews;
    private final ReviewedBoards boards;
    private final AcceptedResultAccess access;
    private final Results results;
    private final SealedReviewReads reads;
    private final BoardFeedbackCommit policy;
    private final RunModelRoutes routes;
    private final BoardFeedbackStore store;
    private final BoardFeedbackPort feedback;

    private record Held(
            long board, ResultAccepted event, SealedReviewReads.SealedBoardResult row, Set<DataHandlingTier> models) {}

    private Held hold(Binding b) {
        long ws = b.workspace();
        var review = b.review();
        var result = b.result();
        if (review == null
                || result == null
                || ws <= 0
                || b.account() <= 0
                || b.generation() != 1
                || !b.audience().equals("BOARD")
                || !b.owner().equals("mentor:" + b.account())) throw new SecurityException();
        copies.holdForCapture();
        if (!workspaces.holdActive(ws)) throw new SecurityException();
        var item = reviews.audienceFacts(ws, review)
                .orElseThrow(SecurityException::new)
                .item();
        var board = item.sourceId();
        if (board == null || !item.kind().isCapturedWork() || !boards.hold(ws, board)) throw new SecurityException();
        owners.ofBoardJob(ws, board);
        var event = new ResultAccepted(ws, review, result, b.account());
        var models = access.holdBoard(event);
        var row = reads.forBoard(ws, board, review).stream()
                .filter(r -> result.equals(r.result().id()))
                .findFirst()
                .orElseThrow(SecurityException::new);
        var candidate = row.result().candidate();
        if (candidate.about().accountId() != null
                || candidate.itemId() != item.itemId()
                || !(results.holdForBoard(ws, List.of(row.versionId()), List.of(result), List.of())
                                .get(result)
                        instanceof Results.Held.Stands)
                || !boards.endedVersions(ws, board, List.of(row.versionId())).isEmpty()
                || !policy.allows(ws, review, Set.of(candidate.practiceId()))) throw new SecurityException();
        return new Held(board, event, row, models);
    }

    public JsonNode pay(Binding b, String op, Function<ModelRoute, JsonNode> charge) {
        if (!op.equals("reserve") && !op.equals("dispatch")) throw new SecurityException();
        var held = hold(b);
        var route = routes.route(b.workspace(), RunModelUse.CONVERSATION, null)
                .filter(model -> held.models().contains(model.tier()))
                .orElseThrow(() -> new IllegalArgumentException("unbound"));
        return charge.apply(route);
    }

    public JsonNode invoke(Binding b, String op, JsonNode body) {
        var held = hold(b);
        var event = held.event();
        var reply = JsonNodeFactory.instance.objectNode();
        var review = event.reviewId().toString();
        var result = event.resultId().toString();
        if (op.equals("context")
                && "result".equals(body.path("op").asString(""))
                && review.equals(body.path("review").asString(""))
                && result.equals(body.path("id").asString(""))) {
            var candidate = held.row().result().candidate();
            return reply.put("review", review)
                    .put("result", result)
                    .put("work", Long.toString(candidate.itemId()))
                    .put("revision", candidate.revision())
                    .put("outcome", candidate.outcome().name())
                    .put("summary", candidate.summary())
                    .put("explanation", candidate.explanation());
        }
        if (!op.equals("deliver")) throw new SecurityException();
        var action = body.path("action");
        check(action, event, held.row().recordedAt().toString());
        long ws = event.workspaceId();
        var id = event.reviewId();
        var existing = store.recorded(ws, held.board(), id);
        if (action.has("quiet")) {
            if (!action.path("quiet").isBoolean()
                    || !action.path("quiet").booleanValue()
                    || !action.path("reason").isString()
                    || action.path("reason").asString().isBlank()) throw new SecurityException();
            if (existing.isPresent()) return refused();
            feedback.withheld(ws, id, Reason.NO_UPDATE);
            return reply.put("state", "confirmed")
                    .put("nativeId", "quiet:" + action.path("decision").asString());
        }
        var text = action.path("text");
        if (!text.isString() || text.asString().isBlank() || text.asString().length() > 12000)
            throw new SecurityException();
        var post = new BoardPost(
                ws,
                held.board(),
                id,
                FeedbackIds.boardDecision(
                        ws,
                        event.accountId(),
                        event.resultId(),
                        action.path("decision").asString()),
                text.asString(),
                Set.of(id),
                List.of(
                        new BoardPost.Source(BoardPost.Kind.VERSION, held.row().versionId(), false),
                        new BoardPost.Source(BoardPost.Kind.RESULT, event.resultId(), true)));
        if (existing.isPresent()) {
            var prior = existing.orElseThrow();
            if (!prior.request().equals(post.requestId()) || !prior.text().equals(post.body())) return refused();
            return reply.put("state", "confirmed").put("nativeId", prior.id().toString());
        }
        if (feedback.wasWithheld(ws, id)) return refused();
        feedback.delivered(ws, id);
        return reply.put("state", "confirmed").put("nativeId", store.write(post).toString());
    }

    private static void check(JsonNode action, ResultAccepted event, String at) {
        String review = event.reviewId().toString();
        String result = event.resultId().toString();
        if (action.size() != (action.has("quiet") ? 7 : 6)
                || action.path("cause").size() != 3
                || action.path("destination").size() != 2
                || !review.equals(action.path("review").asString(""))
                || !result.equals(action.path("result").asString(""))
                || !"review".equals(action.at("/cause/source").asString(""))
                || !(result + "/" + event.accountId())
                        .equals(action.at("/cause/id").asString(""))
                || !at.equals(action.at("/cause/at").asString(""))
                || !"app".equals(action.at("/destination/kind").asString(""))
                || !("board:" + review).equals(action.at("/destination/id").asString(""))
                || !action.path("decision").isString()
                || !action.path("decision").asString().matches("[1-9][0-9]{0,18}")) throw new SecurityException();
    }

    private static JsonNode refused() {
        return JsonNodeFactory.instance
                .objectNode()
                .put("state", "refused")
                .put("reason", "Board feedback already decided");
    }

    private enum Reason {
        NO_UPDATE
    }
}
