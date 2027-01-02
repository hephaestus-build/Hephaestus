package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.metrics.PracticeTrustMeters;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckMarkChanged;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckMarkKind;
import de.tum.cit.aet.hephaestus.reviews.disputes.CheckMarkRepository;
import de.tum.cit.aet.hephaestus.reviews.disputes.model.CheckMark;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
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
public class CheckMarkService {

    private final CheckRepository checks;
    private final CheckMarkRepository marks;
    private final ReviewRepository reviews;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final PracticeTrustMeters trust;

    /** The marks on a check that staff read (ADR 0167 decision 3). */
    @Transactional(readOnly = true)
    public List<CheckMark> list(long workspaceId, UUID checkId) {
        if (checks.findForStaff(checkId, workspaceId).isEmpty())
            throw new EntityNotFoundException("ReviewCheck", checkId.toString());
        return marks.findByWorkspaceIdAndCheckIdOrderByCreatedAtDescIdDesc(workspaceId, checkId);
    }

    /** The caller already checked that the reader can read the check. */
    @Transactional(readOnly = true)
    public List<CheckMark> listOfReadableCheck(long workspaceId, UUID checkId) {
        return marks.findByWorkspaceIdAndCheckIdOrderByCreatedAtDescIdDesc(workspaceId, checkId);
    }

    /**
     * A mark set on a staff route. A staff role reads no personal finding, so it cannot mark one either (ADR 0125,
     * amendment of 2026-12-06, item 5). The check store writes through {@link #create}.
     */
    @Transactional
    public CheckMark createAsStaff(long workspaceId, UUID checkId, CheckMarkKind kind, long actorId, String reason) {
        requireStaffCheck(workspaceId, checkId);
        return mark(workspaceId, checkId, kind, actorId, reason);
    }

    @Transactional
    public CheckMark create(long workspaceId, UUID checkId, CheckMarkKind kind, long actorId, String reason) {
        return mark(workspaceId, checkId, kind, actorId, reason);
    }

    private CheckMark mark(long workspaceId, UUID checkId, CheckMarkKind kind, long actorId, String reason) {
        String validated = reason(reason);
        requireActor(actorId);
        lockCheck(workspaceId, checkId);
        if (marks.existsByWorkspaceIdAndCheckIdAndKindAndRemovedAtIsNull(workspaceId, checkId, kind)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This check already has this mark.");
        }
        CheckMark mark = marks.save(CheckMark.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspaceId)
                .checkId(checkId)
                .kind(kind)
                .reason(validated)
                .createdById(actorId)
                .createdAt(clock.instant())
                .build());
        events.publishEvent(new CheckMarkChanged(mark.getId(), workspaceId, checkId, kind, false, mark.getCreatedAt()));
        TransactionCallbacks.afterCommit(() -> trust.marked(kind, false));
        return mark;
    }

    /**
     * Removes a mark, also from a personal check: a mark that staff set before {@link #createAsStaff} refused one
     * still withholds feedback, and its removal returns the mark, never the finding.
     */
    @Transactional
    public CheckMark remove(long workspaceId, UUID checkId, UUID markId, long actorId, String reason) {
        String validated = reason(reason);
        requireActor(actorId);
        lockCheck(workspaceId, checkId);
        CheckMark mark = marks.findByIdAndCheckIdAndWorkspaceId(markId, checkId, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("CheckMark", markId.toString()));
        if (mark.getRemovedAt() != null) {
            return mark;
        }
        var at = clock.instant();
        mark.remove(actorId, validated, at);
        events.publishEvent(new CheckMarkChanged(markId, workspaceId, checkId, mark.getKind(), true, at));
        var kind = mark.getKind();
        TransactionCallbacks.afterCommit(() -> trust.marked(kind, true));
        return mark;
    }

    /** A board review's check reads as unknown here, also for a write (ADR 0167 decision 3). */
    private ReviewCheck requireCheck(long workspaceId, UUID checkId) {
        return checks.findShown(checkId, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("ReviewCheck", checkId.toString()));
    }

    /** A staff route marks only operational checks. */
    private void requireStaffCheck(long workspaceId, UUID checkId) {
        if (checks.findForStaff(checkId, workspaceId).isEmpty())
            throw new EntityNotFoundException("ReviewCheck", checkId.toString());
    }

    private ReviewCheck lockCheck(long workspaceId, UUID checkId) {
        ReviewCheck check = requireCheck(workspaceId, checkId);
        if (reviews.lockByIdAndWorkspaceId(check.getReviewId(), workspaceId).isEmpty())
            throw new EntityNotFoundException("Review", check.getReviewId().toString());
        return checks.lockByIdAndWorkspaceId(checkId, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("ReviewCheck", checkId.toString()));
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
