package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.learning.contract.Practices;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireWorkspaceAdminMembership;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckCommunicationRepository;
import de.tum.cit.aet.hephaestus.reviews.checks.PageReadSnapshot;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewAssignmentId;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckFactsQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckVisibilityPolicy;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** An attempt is one requested practice on one item. The daily totals and the links use the same visible rows. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewSignals {
    // Bound the keys passed between Reviews, Work and Mentoring. Never return counts for a partial selection.
    static final int MAX_ROWS = 4096;

    private final ReviewRepository reviews;
    private final WorkReadAccess access;
    private final CheckCommunicationRepository communication;
    private final CheckFactsQuery checks;
    private final CheckVisibilityPolicy visibility;
    private final OwnerScope owners;
    private final Practices practices;

    public enum Signal {
        ATTEMPT,
        NO_CHECK,
        INCORRECT,
        MET,
        NOT_MET,
        DOES_NOT_APPLY,
        COULD_NOT_DETERMINE,
        ANSWERED,
        DISAGREE,
        NOT_APPLICABLE,
        ADDRESSED,
        UNHELPFUL,
        HELPFUL;

        boolean answer() {
            return switch (this) {
                case ANSWERED, DISAGREE, NOT_APPLICABLE, ADDRESSED, UNHELPFUL, HELPFUL -> true;
                default -> false;
            };
        }
    }

    public record Attempt(
            UUID reviewId,
            Instant createdAt,
            String status,
            long itemId,
            long practiceId,
            @Nullable Long versionId,
            String practiceStatus,
            @Nullable String itemState,
            @Nullable UUID checkId,
            @Nullable String outcome) {}

    public record Match(
            UUID reviewId,
            Instant createdAt,
            String status,
            String itemId,
            @Nullable String practiceSlug,
            @Nullable String practiceVersionId,
            String practiceStatus,
            @Nullable String itemState,
            @Nullable UUID checkId,
            @Nullable String outcome,
            @Nullable UUID feedbackId) {}

    public record Filter(
            ReviewFilterParams reviews,
            Signal signal,
            @Nullable Long practiceVersionId) {}

    public record Day(LocalDate day, long reviews, long attempts, long checks, long feedback) {}

    public record Page(List<Match> reviews, List<Day> days, int page, boolean hasMore) {}

    @RequireWorkspaceAdminMembership
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = PageReadSnapshot.TIMEOUT_SECONDS)
    public Page find(long ws, long account, Filter filter, boolean daily, PageRequest page) {
        var signal = filter.signal();
        var matches = new ArrayList<Attempt>();
        var links = new LinkedHashMap<UUID, List<UUID>>();
        int rowsMatched = 0;
        // Bound each read separately. The public limit counts only rows this admin can see.
        for (var batch = PageRequest.of(0, 512); ; batch = batch.next()) {
            var candidates = reviews.attempts(ws, filter.reviews(), signal, filter.practiceVersionId(), batch);
            if (candidates.isEmpty()) break;
            var readable = access.readable(
                    ws, candidates.stream().map(ReviewSignals::reviewed).collect(Collectors.toSet()), account);
            var visible = candidates.stream()
                    .filter(a -> readable.contains(reviewed(a)))
                    .toList();
            if (signal.answer()) links.putAll(answers(ws, visible, signal));
            for (var attempt : visible) {
                var feedback = links.get(attempt.checkId());
                if (signal.answer() && feedback == null) continue;
                matches.add(attempt);
                rowsMatched += feedback == null ? 1 : feedback.size();
                checkSize(rowsMatched);
            }
            if (candidates.size() < batch.getPageSize()) break;
        }
        if (daily) {
            var days = matches.stream()
                    .collect(Collectors.groupingBy(
                            a -> LocalDate.ofInstant(a.createdAt(), ZoneOffset.UTC),
                            LinkedHashMap::new,
                            Collectors.toList()));
            var counts = days.entrySet().stream()
                    .skip(page.getOffset())
                    .limit(page.getPageSize())
                    .map(entry -> count(entry.getKey(), entry.getValue(), links))
                    .toList();
            return new Page(List.of(), counts, page.getPageNumber(), days.size() > page.getOffset() + counts.size());
        }
        var names = practices.practices(
                ws, matches.stream().map(Attempt::practiceId).collect(Collectors.toSet()));
        var rows = new ArrayList<Match>();
        for (var attempt : matches) {
            var practice = names.get(attempt.practiceId());
            var feedback =
                    attempt.checkId() == null ? List.<UUID>of() : links.getOrDefault(attempt.checkId(), List.of());
            for (int i = 0; i < Math.max(1, feedback.size()); i++) {
                rows.add(new Match(
                        attempt.reviewId(),
                        attempt.createdAt(),
                        attempt.status(),
                        Long.toString(attempt.itemId()),
                        practice == null ? null : practice.slug(),
                        Objects.toString(attempt.versionId(), null),
                        attempt.practiceStatus(),
                        attempt.itemState(),
                        attempt.checkId(),
                        attempt.outcome(),
                        feedback.isEmpty() ? null : feedback.get(i)));
            }
        }
        return new Page(
                rows.stream().skip(page.getOffset()).limit(page.getPageSize()).toList(),
                List.of(),
                page.getPageNumber(),
                rows.size() > page.getOffset() + page.getPageSize());
    }

    private static WorkReadAccess.Reviewed reviewed(Attempt attempt) {
        return new WorkReadAccess.Reviewed(attempt.reviewId(), attempt.itemId());
    }

    private Map<UUID, List<UUID>> answers(long ws, List<Attempt> attempts, Signal signal) {
        var ids =
                attempts.stream().map(Attempt::checkId).filter(Objects::nonNull).collect(Collectors.toSet());
        if (ids.isEmpty()) return Map.of();
        var permitted =
                visibility.permitsHistory(ws, checks.facts(ws, ids), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        if (permitted.isEmpty()) return Map.of();
        owners.keepWorkspaceJob(ws);
        return communication.matchingAnswers(ws, permitted, signal.name(), PageRequest.ofSize(MAX_ROWS + 1)).stream()
                .collect(Collectors.groupingBy(
                        CheckCommunicationRepository.Answer::getCheckId,
                        Collectors.mapping(CheckCommunicationRepository.Answer::getFindingId, Collectors.toList())));
    }

    private static Day count(LocalDate day, List<Attempt> attempts, Map<UUID, List<UUID>> links) {
        var checks =
                attempts.stream().map(Attempt::checkId).filter(Objects::nonNull).collect(Collectors.toSet());
        var feedback = new HashSet<UUID>();
        checks.forEach(id -> feedback.addAll(links.getOrDefault(id, List.of())));
        return new Day(
                day,
                attempts.stream().map(Attempt::reviewId).distinct().count(),
                attempts.stream()
                        .map(a -> new ReviewAssignmentId(a.reviewId(), a.practiceId(), a.itemId()))
                        .distinct()
                        .count(),
                checks.size(),
                feedback.size());
    }

    private static void checkSize(int size) {
        if (size > MAX_ROWS)
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "Too many matches. Narrow the time window with from and to, or specify practiceSlug.");
    }
}
