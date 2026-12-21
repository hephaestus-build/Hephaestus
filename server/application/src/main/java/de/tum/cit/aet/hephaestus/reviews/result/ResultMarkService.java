package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeTrustMeters;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultMark;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.TeamContent;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkChanged;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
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

    /**
     * A mark set on a staff route. A staff role reads no personal finding, so it cannot mark one either (ADR 0125,
     * amendment of 2026-12-06, item 5). The result store writes through {@link #create}.
     */
    @Transactional
    public ResultMark createAsStaff(long workspaceId, UUID resultId, ResultMarkKind kind, long actorId, String reason) {
        requireStaffResult(workspaceId, resultId);
        return mark(workspaceId, resultId, kind, actorId, reason);
    }

    /** A mark removed on a staff route, under the rule of {@link #createAsStaff}. */
    @Transactional
    public ResultMark removeAsStaff(long workspaceId, UUID resultId, UUID markId, long actorId, String reason) {
        requireStaffResult(workspaceId, resultId);
        return unmark(workspaceId, resultId, markId, actorId, reason);
    }

    @Transactional
    public ResultMark create(long workspaceId, UUID resultId, ResultMarkKind kind, long actorId, String reason) {
        return mark(workspaceId, resultId, kind, actorId, reason);
    }

    @Transactional
    public ResultMark remove(long workspaceId, UUID resultId, UUID markId, long actorId, String reason) {
        return unmark(workspaceId, resultId, markId, actorId, reason);
    }

    private ResultMark mark(long workspaceId, UUID resultId, ResultMarkKind kind, long actorId, String reason) {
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

    private ResultMark unmark(long workspaceId, UUID resultId, UUID markId, long actorId, String reason) {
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

    /** A team review's result reads as unknown here, also for a write (ADR 0167 decision 3). */
    private Result requireResult(long workspaceId, UUID resultId) {
        return results.findShown(resultId, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Result", resultId.toString()));
    }

    /** A staff route marks only operational results, even for a member of the result's team. */
    private void requireStaffResult(long workspaceId, UUID resultId) {
        if (results.findForStaff(
                        resultId,
                        workspaceId,
                        TeamContent.NONE.teamsParameter(),
                        TeamContent.NONE.endedReviewsParameter())
                .isEmpty()) throw new EntityNotFoundException("Result", resultId.toString());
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
