package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.review.ReviewFlowQueries.Running;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewFlowDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewFlowDTO.Hour;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewFlowDTO.Verdict;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewQueueItemDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewQueueJob;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

record ReviewFlow(
        List<Hour> pace,
        List<ReviewFlowDTO.Stage> stages,
        List<ReviewFlowDTO.Hold> holds,
        List<Running> preview,
        long timeouts) {
    static ReviewFlow read(ReviewRepository repo, long ws, UUID[] ids, Instant now) {
        Instant start = now.minusSeconds(21600);
        var traffic = repo.traffic(ws, start, now);
        var hours = new ArrayList<Hour>();
        long open = traffic.getLast().getPending();
        long timeouts = 0;
        for (int i = 5; i >= 0; i--) {
            var point = traffic.get(i);
            if (i >= 4) timeouts += point.getTimeouts();
            hours.addFirst(new Hour(
                    start.plusSeconds(i * 3600L),
                    point.getArrived(),
                    point.getFinished(),
                    point.getFailed(),
                    point.getRemoved(),
                    open));
            open += point.getFinished() + point.getFailed() + point.getRemoved() - point.getArrived();
        }
        var holds = repo.changeHolds(ws, start).stream()
                .map(h -> new ReviewFlowDTO.Hold(h.getCause(), h.getAmount(), h.getOldest(), h.getRecent()))
                .toList();
        var running = repo.activeSteps(ws, ids);
        var ranges = ids.length == 0
                ? Map.<String, ReviewFlowQueries.Range>of()
                : repo.stageRanges(ws, now.minusSeconds(30 * 86400L), now).stream()
                        .collect(Collectors.toMap(ReviewFlowQueries.Range::getStage, Function.identity()));
        var stages = List.of("WAITING", "PREPARING", "REVIEW", "FEEDBACK").stream()
                .map(name -> {
                    var active = running.stream()
                            .filter(r -> name.equals(r.getStage()))
                            .toList();
                    var range = ranges.get(name);
                    return new ReviewFlowDTO.Stage(
                            name,
                            (long) active.size(),
                            active.isEmpty() ? null : active.getFirst().getSince(),
                            range == null ? null : range.getTypical(),
                            range == null ? null : range.getSlow());
                })
                .toList();
        var preview = running.stream()
                .sorted(Comparator.comparing((Running r) -> {
                    var range = ranges.get(r.getStage());
                    return r.getAttempt() < 3
                            && (range == null
                                    || !r.getSince().isBefore(now.minusSeconds((long) Math.ceil(range.getSlow()))));
                }))
                .limit(5)
                .toList();
        return new ReviewFlow(hours, stages, holds, preview, timeouts);
    }

    List<ReviewQueueJob> jobs() {
        return preview.stream()
                .map(r -> new ReviewQueueJob(
                        r.getJob(),
                        r.getReview(),
                        r.getItem(),
                        ReviewJobStatus.RUNNING,
                        false,
                        r.getSince(),
                        "FEEDBACK".equals(r.getStage()),
                        null))
                .toList();
    }

    ReviewFlowDTO describe(
            Instant now,
            @Nullable Instant oldest,
            long waiting,
            long running,
            long held,
            Map<UUID, ReviewQueueItemDTO> items) {
        var active = preview.stream()
                .filter(r -> items.containsKey(r.getJob()))
                .map(r -> new ReviewFlowDTO.Active(
                        r.getStage(), r.getSince(), Objects.requireNonNull(items.get(r.getJob()))))
                .toList();
        Hour last = pace.getLast();
        Hour prior = pace.get(4);
        long finished = prior.finished() + last.finished();
        long net = finished - prior.arrived() - last.arrived();
        Instant growing = null;
        for (int i = 5; i >= 0; i--) {
            var h = pace.get(i);
            if (h.arrived() <= h.finished() + h.failed() + h.other()) break;
            growing = h.start();
        }
        boolean draining = net > 0 && prior.finished() > prior.arrived() && last.finished() > last.arrived();
        boolean clean = prior.other() + last.other() + prior.failed() + last.failed() == 0;
        Verdict verdict;
        Long estimate = null;
        if (!holds.isEmpty() || held > 0) verdict = Verdict.BLOCKED;
        else if (waiting > 0 && finished == 0 && oldest != null && !oldest.isAfter(now.minusSeconds(7200)))
            verdict = Verdict.STALLED;
        else if (timeouts >= 3 || (waiting > 0 && growing != null && !growing.isAfter(prior.start())))
            verdict = Verdict.FALLING_BEHIND;
        else if (waiting > 0 && draining) {
            verdict = Verdict.RECOVERING;
            if (clean && finished >= 10 && last.open() > 0 && last.open() <= net * 6)
                estimate = Math.round(last.open() * 7200.0 / net);
        } else if (waiting == 0 && running == 0 && last.open() == 0 && preview.isEmpty()) verdict = Verdict.IDLE;
        else if (finished > 0 && clean && net >= 0) verdict = Verdict.KEEPING_UP;
        else verdict = Verdict.ACTIVE;
        return new ReviewFlowDTO(verdict, pace, stages, holds, active, timeouts, growing, estimate);
    }
}
