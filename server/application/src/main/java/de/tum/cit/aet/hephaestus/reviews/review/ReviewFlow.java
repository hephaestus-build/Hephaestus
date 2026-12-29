package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.review.ReviewFlowQueries.Running;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewFlowDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewFlowDTO.Hour;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewFlowDTO.Verdict;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewQueueItemDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewQueueJob;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStageDelay;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

record ReviewFlow(
        List<Hour> pace,
        List<ReviewFlowDTO.Stage> stages,
        List<ReviewFlowDTO.Hold> holds,
        List<Running> preview,
        List<ReviewRepository.QueueGroup> distribution) {
    private static final Duration STALL_WINDOW = Duration.ofHours(2);

    static boolean stalled(long waiting, @Nullable Instant oldest, Instant now, Predicate<Instant> finishedSince) {
        var start = now.minus(STALL_WINDOW);
        return waiting > 0 && oldest != null && !oldest.isAfter(start) && !finishedSince.test(start);
    }

    static ReviewFlow read(ReviewRepository repo, long ws, UUID[] ids, Instant now) {
        Instant start = now.minusSeconds(21600);
        var traffic = repo.traffic(ws, start, now);
        var hours = new ArrayList<Hour>();
        long open = traffic.getLast().getPending();
        for (int i = 5; i >= 0; i--) {
            var point = traffic.get(i);
            hours.addFirst(new Hour(
                    start.plusSeconds(i * 3600L),
                    point.getArrived(),
                    point.getFinished(),
                    point.getFailed(),
                    point.getRemoved(),
                    open,
                    point.getTimeouts(),
                    point.getFailedTimeouts()));
            open += point.getFinished() + point.getFailed() + point.getRemoved() - point.getArrived();
        }
        var holds = repo.changeHolds(ws, start).stream()
                .collect(Collectors.groupingBy(ReviewFlowQueries.Hold::getCause))
                .entrySet()
                .stream()
                .map(entry -> summarize(entry.getKey(), entry.getValue()))
                .sorted(Comparator.comparing(ReviewFlowDTO.Hold::amount)
                        .reversed()
                        .thenComparing(ReviewFlowDTO.Hold::reason))
                .toList();
        var running = repo.activeSteps(ws, ids);
        var ranges = ids.length == 0
                ? Map.<String, ReviewFlowQueries.Range>of()
                : repo.stageRanges(ws, now.minusSeconds(30 * 86400L), now).stream()
                        .collect(Collectors.toMap(ReviewFlowQueries.Range::getStage, Function.identity()));
        var waitRange = ranges.get("WAITING");
        var distribution = repo.queueGroups(
                ws,
                ids,
                now,
                now.minusSeconds(60),
                now.minusSeconds(300),
                waitRange == null ? now : threshold(now, waitRange.getSlow()));
        var waiting = distribution.stream()
                .filter(group -> "WAITING".equals(group.getState()) && !"CALIBRATION".equals(group.getOperation()))
                .toList();
        var stages = new ArrayList<ReviewFlowDTO.Stage>();
        var oldestWait = waiting.stream()
                .map(ReviewRepository.QueueGroup::getOldest)
                .min(Instant::compareTo)
                .orElse(null);
        var usualWait = waitRange == null ? null : waitRange.getSlow();
        stages.add(new ReviewFlowDTO.Stage(
                "WAITING",
                waiting.stream()
                        .mapToLong(ReviewRepository.QueueGroup::getAmount)
                        .sum(),
                oldestWait,
                waitRange == null ? null : waitRange.getTypical(),
                usualWait,
                waitRange == null
                        ? null
                        : waiting.stream()
                                .mapToLong(ReviewRepository.QueueGroup::getLonger)
                                .sum(),
                ReviewStageDelay.delayed(now, oldestWait, usualWait)));
        stages.addAll(List.of("PREPARING", "REVIEW", "FEEDBACK").stream()
                .map(name -> {
                    var active = running.stream()
                            .filter(r -> name.equals(r.getStage()))
                            .toList();
                    var range = ranges.get(name);
                    var oldest = active.isEmpty() ? null : active.getFirst().getSince();
                    var usual = range == null ? null : range.getSlow();
                    return new ReviewFlowDTO.Stage(
                            name,
                            (long) active.size(),
                            oldest,
                            range == null ? null : range.getTypical(),
                            usual,
                            range == null
                                    ? null
                                    : active.stream()
                                            .filter(r -> r.getSince().isBefore(threshold(now, range.getSlow())))
                                            .count(),
                            ReviewStageDelay.delayed(now, oldest, usual));
                })
                .toList());
        var preview = running.stream()
                .sorted(Comparator.comparing((Running r) -> {
                    var range = ranges.get(r.getStage());
                    return r.getAttempt() < 3
                            && (range == null || !r.getSince().isBefore(threshold(now, range.getSlow())));
                }))
                .limit(5)
                .toList();
        return new ReviewFlow(hours, stages, holds, preview, distribution);
    }

    private static Instant threshold(Instant now, double seconds) {
        return now.minusNanos(Math.round(seconds * 1_000_000_000));
    }

    private static ReviewFlowDTO.Hold summarize(String reason, List<ReviewFlowQueries.Hold> buckets) {
        var hourly = new ArrayList<>(Collections.nCopies(6, 0L));
        long count = 0;
        var oldest = buckets.getFirst().getOldest();
        for (var bucket : buckets) {
            count += bucket.getAmount();
            if (bucket.getOldest().isBefore(oldest)) oldest = bucket.getOldest();
            if (bucket.getSlot() >= 0 && bucket.getSlot() < hourly.size()) {
                hourly.set(bucket.getSlot(), bucket.getAmount());
            }
        }
        return new ReviewFlowDTO.Hold(reason, count, oldest, hourly);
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
            Predicate<Instant> finishedSince,
            Map<UUID, ReviewQueueItemDTO> items) {
        var active = preview.stream()
                .filter(r -> items.containsKey(r.getJob()))
                .map(r -> new ReviewFlowDTO.Active(
                        r.getStage(), r.getSince(), Objects.requireNonNull(items.get(r.getJob()))))
                .toList();
        Hour last = pace.getLast();
        Hour prior = pace.get(4);
        long finished = prior.finished() + last.finished();
        long timeouts = prior.timeouts() + last.timeouts();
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
        else if (finished == 0 && stalled(waiting, oldest, now, finishedSince)) verdict = Verdict.STALLED;
        else if (waiting > 0 && growing != null && !growing.isAfter(prior.start())) verdict = Verdict.FALLING_BEHIND;
        else if (waiting > 0 && draining) {
            verdict = Verdict.RECOVERING;
            if (clean && timeouts < 3 && finished >= 10 && last.open() > 0 && last.open() <= net * 6)
                estimate = Math.round(last.open() * 7200.0 / net);
        } else if (waiting == 0 && running == 0 && last.open() == 0 && preview.isEmpty()) verdict = Verdict.IDLE;
        else if (finished > 0 && clean && net >= 0) verdict = Verdict.KEEPING_UP;
        else verdict = Verdict.ACTIVE;
        return new ReviewFlowDTO(verdict, pace, stages, holds, active, growing, estimate);
    }
}
