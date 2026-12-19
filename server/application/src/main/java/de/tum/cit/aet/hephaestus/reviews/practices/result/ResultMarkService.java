package de.tum.cit.aet.hephaestus.reviews.practices.result;

import de.tum.cit.aet.hephaestus.core.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.practices.metrics.PracticeTrustMeters;
import de.tum.cit.aet.hephaestus.reviews.practices.model.Result;
import de.tum.cit.aet.hephaestus.reviews.practices.model.ResultMark;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.practices.review.TeamContent;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultMarkChanged;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultMarkKind;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ResultMarkService {

    private final ResultRepository results;
    private final ResultMarkRepository marks;
    private final ReviewRepository reviews;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final PracticeTrustMeters trust;

    /**
     * The marks on operational results and results of teams in {@code content} (ADR 0167 decision 3).
     * A mark changes the team's trust signals, so a write keeps refusing a team review's result.
     * The marks of a result of an ended submitted version read as gone (410).
     */
    @Transactional(readOnly = true)
    public List<ResultMark> list(long workspaceId, UUID resultId, TeamContent content) {
        content.require(
                ended -> results.findForStaff(resultId, workspaceId, content.teamsParameter(), ended),
                "Result",
                resultId);
        return marks.findByWorkspaceIdAndResultIdOrderByCreatedAtDescIdDesc(workspaceId, resultId);
    }

    /** The caller already checked that the reader can read the result. */
    @Transactional(readOnly = true)
    public List<ResultMark> listOfReadableResult(long workspaceId, UUID resultId) {
        return marks.findByWorkspaceIdAndResultIdOrderByCreatedAtDescIdDesc(workspaceId, resultId);
    }

    @Transactional
    public ResultMark create(long workspaceId, UUID resultId, ResultMarkKind kind, long actorId, String reason) {
        String validated = reason(reason);
        requireActor(actorId);
        lockResult(workspaceId, resultId);
        if (marks.existsByWorkspaceIdAndResultIdAndKindAndRemovedAtIsNull(workspaceId, resultId, kind)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This result already has this mark.");
        }
        ResultMark mark = marks.save(ResultMark.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspaceId)
                .resultId(resultId)
                .kind(kind)
                .reason(validated)
                .createdById(actorId)
                .createdAt(clock.instant())
                .build());
        events.publishEvent(
                new ResultMarkChanged(mark.getId(), workspaceId, resultId, kind, false, mark.getCreatedAt()));
        TransactionCallbacks.afterCommit(() -> trust.marked(kind, false));
        return mark;
    }

    @Transactional
    public ResultMark remove(long workspaceId, UUID resultId, UUID markId, long actorId, String reason) {
        String validated = reason(reason);
        requireActor(actorId);
        lockResult(workspaceId, resultId);
        ResultMark mark = marks.findByIdAndResultIdAndWorkspaceId(markId, resultId, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("ResultMark", markId.toString()));
        if (mark.getRemovedAt() != null) {
            return mark;
        }
        var at = clock.instant();
        mark.remove(actorId, validated, at);
        events.publishEvent(new ResultMarkChanged(markId, workspaceId, resultId, mark.getKind(), true, at));
        var kind = mark.getKind();
        TransactionCallbacks.afterCommit(() -> trust.marked(kind, true));
        return mark;
    }

    /** Staff can mark only operational results, even if they belong to the team. */
    private Result requireResult(long workspaceId, UUID resultId) {
        return results.findForStaff(
                        resultId,
                        workspaceId,
                        TeamContent.NONE.teamsParameter(),
                        TeamContent.NONE.endedReviewsParameter())
                .orElseThrow(() -> new EntityNotFoundException("Result", resultId.toString()));
    }

    private Result lockResult(long workspaceId, UUID resultId) {
        Result result = requireResult(workspaceId, resultId);
        if (reviews.lockByIdAndWorkspaceId(result.getReviewId(), workspaceId).isEmpty())
            throw new EntityNotFoundException("Review", result.getReviewId().toString());
        return results.lockByIdAndWorkspaceId(resultId, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Result", resultId.toString()));
    }

    private static String reason(String reason) {
        if (reason.isBlank() || reason.length() > 500) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a reason of 1 to 500 characters.");
        }
        return reason.strip();
    }

    private static void requireActor(long actorId) {
        if (actorId <= 0) {
            throw new IllegalArgumentException("A mark requires an authenticated account");
        }
    }
}
