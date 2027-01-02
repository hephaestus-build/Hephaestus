package de.tum.cit.aet.hephaestus.evaluation.traces;

import de.tum.cit.aet.hephaestus.evaluation.traces.dto.ReviewCallDTO;
import de.tum.cit.aet.hephaestus.evaluation.traces.dto.ReviewCallDetailDTO;
import de.tum.cit.aet.hephaestus.evaluation.traces.dto.ReviewCallsDTO;
import de.tum.cit.aet.hephaestus.evaluation.traces.step.ReviewStepKind;
import de.tum.cit.aet.hephaestus.evaluation.traces.step.ReviewStepView.State;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewCallAccess;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewContentState;
import de.tum.cit.aet.hephaestus.reviews.history.dto.ReviewCostDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.RunCall;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class TraceCalls {
    private final ReviewCallAccess steps;
    private final JsonMapper json;

    ReviewCallsDTO ofReview(long workspace, UUID review, long account) {
        var calls = steps.ofReview(workspace, review, account);
        return calls == null
                ? new ReviewCallsDTO(review, ReviewContentState.HIDDEN, List.of(), List.of())
                : new ReviewCallsDTO(
                        review,
                        ReviewContentState.SHOWN,
                        calls.stream().map(TraceCalls::row).toList(),
                        List.of());
    }

    ReviewCallDetailDTO one(long workspace, UUID review, UUID id, long account) {
        var read = steps.one(workspace, review, id, account);
        var call = read.call();
        var link = read.contentState() == RunCall.Content.KEPT
                ? json.createObjectNode().put("run", call.run().toString()).put("detailId", call.detail())
                : null;
        return new ReviewCallDetailDTO(row(read), null, List.of(), link, List.of(), List.of(), null, List.of(), null);
    }

    private static ReviewCallDTO row(RunCall.Read read) {
        var call = read.call();
        var cost = call.cost();
        State state =
                call.ended() == null ? State.RUNNING : "usable".equals(call.end()) ? State.SUCCEEDED : State.FAILED;
        return new ReviewCallDTO(
                call.id(),
                call.key(),
                null,
                call.attempt(),
                ReviewStepKind.AGENT,
                List.of(),
                call.node(),
                call.node(),
                state,
                null,
                call.model(),
                null,
                call.asked(),
                call.dispatched(),
                call.ended(),
                call.dispatched() == null ? 0L : 1L,
                call.input(),
                call.cached(),
                call.output(),
                new ReviewCostDTO(cost == null ? null : cost.toPlainString(), cost != null, false),
                null,
                null,
                ReviewCallDTO.ContentState.valueOf(read.contentState().name()));
    }
}
