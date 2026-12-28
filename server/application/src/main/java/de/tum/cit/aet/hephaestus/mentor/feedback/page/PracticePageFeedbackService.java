package de.tum.cit.aet.hephaestus.mentor.feedback.page;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCardService;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackStoreService;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackVisibilityService;
import de.tum.cit.aet.hephaestus.mentor.feedback.PracticePageFeedbackBody;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackCardCopyState;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackCopySummaryDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.page.HomeFeedbackSearch.HomeFeedbackSummaryDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.page.dto.PracticePageCardDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.page.dto.PracticePageCleanWorkDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.page.dto.PracticePageCopyOnlyDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.page.dto.PracticePageEvidenceDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.page.dto.PracticePageFeedbackDTO;
import de.tum.cit.aet.hephaestus.mentor.feedback.response.FeedbackResponse;
import de.tum.cit.aet.hephaestus.mentor.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.response.FeedbackResponses;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackClosedBy;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.TimeUuidCursor;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.contract.PresentPractice;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.FeedbackResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.result.ResultVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.result.trend.WorkResolution;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.work.spi.RecipientWork;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@ConditionalOnServerRole
public class PracticePageFeedbackService {

    public static final Duration CLOSED_CARD_STAYS = Duration.ofDays(30);

    /** Newest first, as {@link FeedbackRepository#findReadablePracticePage} orders the feedback. */
    private static final Comparator<PracticePageCardDTO> NEWEST_FIRST = Comparator.comparing(
                    PracticePageCardDTO::preparedAt)
            .thenComparing(card -> card.id().toString())
            .reversed();

    private final FeedbackRepository feedbackRepository;
    private final PracticePageFeedbackBasis basis;
    private final FeedbackResponseRepository responses;
    private final ResultVisibilityPolicy resultVisibility;
    private final ProductReferenceQuery items;
    private final CurrentDeveloperLookup currentDeveloperLookup;
    private final Clock clock;
    private final Removals removals;
    private final PracticePageWords words;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    private final FeedbackStoreService store;
    private final FeedbackCardService cards;
    private final FeedbackVisibilityService visibility;
    private final RecipientWork recipientWork;

    /**
     * The person's cards, newest first. A card whose words the page shows is {@code FEEDBACK}, or {@code REPLACED} when
     * the page keeps replaced feedback for its answer. A card whose words it cannot show ({@link PracticePageWords}),
     * but whose copy on the work stays ({@link FeedbackCardService.CardCopy#stays}), shows only that copy
     * ({@code COPY_ONLY}): no card leaves the page while its copy is on the work or a send of it runs. Only a card
     * that shows its words records a first read.
     */
    @Transactional
    public List<PracticePageCardDTO> getOwnPracticePageFeedback(long workspaceId) {
        var current = currentDeveloperLookup.currentDeveloperId();
        if (current.isEmpty()) {
            return List.of();
        }
        long developerId = current.orElseThrow();
        if (!removals.holdForAccount(developerId, Removals.AccountWrite.CONTENT)) {
            return List.of();
        }
        var locked = lockedAsTheyStand(
                workspaceId, feedbackRepository.findReadablePracticePage(workspaceId, List.of(developerId)));
        // Also the replaced feedback that only its copy keeps on the page, read without a lock: it records nothing.
        var copies = cards.copies(
                workspaceId, developerId, locked.stream().map(Feedback::getId).toList(), true);
        var stays = copies.cards().entrySet().stream()
                .filter(entry -> entry.getValue().stays())
                .map(Map.Entry::getKey)
                .collect(Collectors.toUnmodifiableSet());
        Instant now = clock.instant();
        var page = resultVisibility.asOneRead(
                workspaceId,
                () -> page(workspaceId, words.worded(workspaceId, locked, true), now).stream()
                        .filter(card -> stillOnPage(card, now)
                                || stays.contains(card.feedback().getId()))
                        .toList());
        var itemIds = page.stream()
                .flatMap(card -> Stream.concat(
                        card.evidence().stream().map(ResultFacts::itemId),
                        card.resolution().cleanWork().stream().map(WorkResolution.Work::itemId)))
                .collect(Collectors.toSet());
        var references = items.items(workspaceId, itemIds);
        var shown = new HashMap<UUID, PracticePageCardDTO>();
        for (var card : page) {
            Instant readAt = card.feedback().getDeliveredAt();
            if (!card.withdrawn()
                    && card.feedback().getState() == FeedbackState.READY
                    && store.recordFirstRead(card.feedback(), developerId, now)) {
                readAt = now;
            }
            var copy = copies.cards().get(card.feedback().getId());
            shown.put(card.feedback().getId(), toCard(card, references, readAt, copy == null ? null : copy.summary()));
        }
        Stream.concat(locked.stream().filter(piece -> stays.contains(piece.getId())), copies.copyOnly().stream())
                .filter(piece -> !shown.containsKey(piece.getId()))
                .forEach(piece -> {
                    var copy = Objects.requireNonNull(copies.cards().get(piece.getId()));
                    shown.put(piece.getId(), copyOnlyCard(piece, copy));
                });
        return shown.values().stream().sorted(NEWEST_FIRST).toList();
    }

    public record HomeFeedbackPatternDTO(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            int cleanCount,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            int cleanNeeded) {}

    public enum HomeFeedbackClosedState {
        RESOLVED,
        MARKED,
        CLOSED,
        WORK_FINISHED,
        REMOVED,
        WITHDRAWN,
        COPY_ONLY
    }

    public record HomeFeedbackPreviewDTO(
            @NonNull UUID id,
            @NonNull String headline,
            @NonNull String practice,
            @NonNull String practiceSlug,
            @NonNull Instant preparedAt,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean isNew,

            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            boolean open,

            @Nullable String workItemId,

            @Nullable HomeFeedbackPatternDTO pattern,

            @Nullable HomeFeedbackClosedState closedState) {}

    public record HomePage(
            List<HomeFeedbackPreviewDTO> cards, @Nullable HomeFeedbackSummaryDTO summary) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public HomePage homePage(
            long workspaceId,
            String slug,
            long accountId,
            @Nullable TimeUuidCursor before,
            int limit,
            HomeFeedbackSearch search) {
        var matches = search.new Matches(before == null, slug);
        var found = new ArrayList<HomeFeedbackPreviewDTO>();
        int batchSize = matches.summarize() ? 100 : limit;
        while (matches.summarize() || found.size() < limit) {
            var batch = positions(workspaceId, accountId, before, false, batchSize);
            if (batch.isEmpty()) break;
            var rows =
                    previews(
                                    workspaceId,
                                    accountId,
                                    batch.stream().map(TimeUuidCursor::id).toList(),
                                    matches)
                            .stream()
                            .collect(Collectors.toMap(HomeFeedbackPreviewDTO::id, Function.identity()));
            batch.stream()
                    .map(row -> rows.get(row.id()))
                    .filter(Objects::nonNull)
                    .limit(limit - found.size())
                    .forEach(found::add);
            if (batch.size() < batchSize) break;
            before = batch.getLast();
        }
        if (!matches.summarize()) return new HomePage(found, null);
        var references = items.items(workspaceId, matches.itemIds);
        var work = matches.itemIds.stream()
                .map(references::get)
                .filter(Objects::nonNull)
                .toList();
        return new HomePage(found, matches.summary(work));
    }

    private List<TimeUuidCursor> positions(
            long workspaceId, long accountId, @Nullable TimeUuidCursor before, boolean unseen, int limit) {
        return feedbackRepository
                .findHomePositions(
                        workspaceId,
                        accountId,
                        before == null ? null : before.at(),
                        before == null ? null : before.id(),
                        unseen,
                        limit)
                .stream()
                .map(row -> new TimeUuidCursor(row.getCreatedAt(), row.getId()))
                .toList();
    }

    private List<HomeFeedbackPreviewDTO> previews(
            long workspaceId, long accountId, List<UUID> ids, @Nullable HomeFeedbackSearch.Matches matches) {
        if (ids.isEmpty()) return List.of();
        return resultVisibility.asOneRead(workspaceId, () -> {
            var rows = feedbackRepository.findShownByIds(ids, workspaceId).stream()
                    .filter(row -> eligible(row, accountId)
                            || row.getDeveloperId() == accountId
                                    && row.getDestination() == FeedbackDestination.PRACTICE_PAGE
                                    && row.getState() == FeedbackState.REPLACED)
                    .toList();
            var pages = rows.stream()
                    .filter(row -> row.getDestination() == FeedbackDestination.PRACTICE_PAGE)
                    .toList();
            var copies = cards.copies(
                    workspaceId, accountId, pages.stream().map(Feedback::getId).toList(), false);
            var now = clock.instant();
            var shown = ownCards(workspaceId, rows, now, false).stream()
                    .filter(card -> stillOnPage(card, now) || hasLiveCopy(card, copies))
                    .toList();
            var withWords = shown.stream().map(card -> card.feedback().getId()).collect(Collectors.toSet());
            var onlyCopies = pages.stream()
                    .filter(piece -> !withWords.contains(piece.getId()))
                    .flatMap(piece -> {
                        var copy = copies.cards().get(piece.getId());
                        return copy != null && copy.stays()
                                ? Stream.of(new HomeFeedbackPreviewDTO(
                                        piece.getId(),
                                        "This page no longer shows this feedback",
                                        copy.item().label(),
                                        "",
                                        piece.getCreatedAt(),
                                        false,
                                        false,
                                        copy.item().id(),
                                        null,
                                        HomeFeedbackClosedState.COPY_ONLY))
                                : Stream.empty();
                    });
            var visible = shown.stream().flatMap(card -> {
                var preview = preview(card);
                if (matches == null) return Stream.of(preview);
                var source = card.feedback().getDestination() == FeedbackDestination.ON_WORK
                        ? HomeFeedbackSearch.Destination.ON_WORK
                        : HomeFeedbackSearch.Destination.PRACTICE_PAGE;
                var evidence = card.hideWords()
                        ? List.<Long>of()
                        : card.evidence().stream()
                                .map(ResultFacts::itemId)
                                .distinct()
                                .toList();
                return matches.include(preview, source, evidence, card.response())
                        ? Stream.of(preview)
                        : Stream.<HomeFeedbackPreviewDTO>empty();
            });
            return Stream.concat(
                            visible,
                            onlyCopies.filter(copy -> matches == null
                                    || matches.include(
                                            copy,
                                            HomeFeedbackSearch.Destination.ON_WORK,
                                            List.of(Long.parseLong(Objects.requireNonNull(copy.workItemId()))),
                                            null)))
                    .toList();
        });
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public boolean hasNew(long workspaceId, long accountId) {
        TimeUuidCursor before = null;
        int size = 25;
        while (true) {
            var batch = positions(workspaceId, accountId, before, true, size);
            if (batch.isEmpty()) return false;
            if (previews(
                            workspaceId,
                            accountId,
                            batch.stream().map(TimeUuidCursor::id).toList(),
                            null)
                    .stream()
                    .anyMatch(HomeFeedbackPreviewDTO::isNew)) return true;
            if (batch.size() < size) return false;
            before = batch.getLast();
        }
    }

    private static HomeFeedbackPreviewDTO preview(Card card) {
        var feedback = card.feedback();
        var title = Objects.requireNonNull(card.practice().current().title());
        var headline = card.hideWords() || feedback.getDestination() == FeedbackDestination.ON_WORK
                ? null
                : PracticePageFeedbackBody.headlineOf(feedback.getBody());
        boolean open = isOpen(card);
        boolean onWork = feedback.getDestination() == FeedbackDestination.ON_WORK;
        return new HomeFeedbackPreviewDTO(
                feedback.getId(),
                headline == null ? title : headline,
                title,
                card.practice().slug(),
                feedback.getCreatedAt(),
                isNew(card),
                open,
                onWork ? Long.toString(feedback.getReviewedItemId()) : null,
                open && !onWork
                        ? new HomeFeedbackPatternDTO(
                                card.resolution().cleanWork().size(), WorkResolution.CLEAN_NEEDED)
                        : null,
                open ? null : closedState(card));
    }

    private static boolean isOpen(Card card) {
        return !card.hideWords() && card.closedAt() == null && card.feedback().getState() != FeedbackState.REPLACED;
    }

    private static boolean isNew(Card card) {
        return isOpen(card) && card.feedback().getSeenAt() == null;
    }

    private static boolean stillOnPage(Card card, Instant now) {
        return card.feedback().getDestination() == FeedbackDestination.ON_WORK
                || card.withdrawn()
                || card.closedAt() == null
                || !card.closedAt().plus(CLOSED_CARD_STAYS).isBefore(now);
    }

    private static boolean hasLiveCopy(Card card, FeedbackCardService.Copies copies) {
        var copy = copies.cards().get(card.feedback().getId());
        return copy != null && copy.stays();
    }

    private static HomeFeedbackClosedState closedState(Card card) {
        if (card.withdrawn()) {
            return HomeFeedbackClosedState.WITHDRAWN;
        }
        if (card.removed()) {
            return HomeFeedbackClosedState.REMOVED;
        }
        return switch (card.closedBy()) {
            case WORK -> HomeFeedbackClosedState.RESOLVED;
            case WORK_FINISHED -> HomeFeedbackClosedState.WORK_FINISHED;
            case DEVELOPER -> HomeFeedbackClosedState.MARKED;
            case PRACTICE_CHANGED, DISAGREED -> HomeFeedbackClosedState.CLOSED;
            case null -> HomeFeedbackClosedState.CLOSED;
        };
    }

    private List<Card> onWork(long workspaceId, List<Feedback> rows, Instant now) {
        if (rows.isEmpty()) return List.of();
        var evidence = basis.cardEvidence(workspaceId, rows);
        var practices = basis.practices(
                workspaceId, evidence.values().stream().flatMap(List::stream).toList());
        var ids = rows.stream().map(Feedback::getId).toList();
        var withdrawn = visibility.withdrawnAt(workspaceId, ids);
        long accountId = rows.getFirst().getDeveloperId();
        var copies = cards.onWorkSummaries(workspaceId, accountId, rows);
        var finished = recipientWork
                .read(
                        workspaceId,
                        accountId,
                        rows.stream()
                                .map(Feedback::getReviewedItemId)
                                .distinct()
                                .toList())
                .finishedAt();
        var answers = responses.findCurrentForFeedbackIds(workspaceId, ids).stream()
                .collect(Collectors.toMap(FeedbackResponse::getFeedbackId, FeedbackResponses::dto));
        return rows.stream()
                .flatMap(row -> {
                    var support = evidence.getOrDefault(row.getId(), List.of());
                    if (support.isEmpty()
                            || support.stream().anyMatch(result -> !practices.containsKey(result.practiceId()))) {
                        return Stream.empty();
                    }
                    var answer = answers.get(row.getId());
                    var closure = FeedbackClosure.onOwnPage(
                            null,
                            PracticePageFeedbackBasis.resolvedByDeveloperAt(answer),
                            null,
                            PracticePageFeedbackBasis.disagreedAt(answer));
                    var endedAt = finished.get(row.getReviewedItemId());
                    if (endedAt != null && closure == null) {
                        var visibleAt = Objects.requireNonNullElse(row.getDeliveredAt(), row.getCreatedAt());
                        var expiresAt = visibleAt.plus(CLOSED_CARD_STAYS);
                        var closedAt = endedAt.isAfter(expiresAt) ? endedAt : expiresAt;
                        if (!now.isBefore(closedAt)) {
                            closure = new FeedbackClosure(closedAt, FeedbackClosedBy.WORK_FINISHED);
                        }
                    }
                    var copy = copies.get(row.getId());
                    boolean removed = copy != null && copy.state() == FeedbackCardCopyState.REMOVED;
                    return Stream.of(new Card(
                            row,
                            support,
                            Objects.requireNonNull(
                                    practices.get(support.getFirst().practiceId())),
                            WorkResolution.NONE,
                            answer,
                            closure == null ? null : closure.at(),
                            closure == null ? null : closure.by(),
                            withdrawn.containsKey(row.getId()),
                            removed));
                })
                .toList();
    }

    private static boolean eligible(Feedback row, long accountId) {
        if (row.getDeveloperId() != accountId) return false;
        return switch (row.getDestination()) {
            case PRACTICE_PAGE ->
                row.getState() == FeedbackState.READY
                        || row.getState() == FeedbackState.DELIVERED
                        || (row.getState() == FeedbackState.REPLACED && row.getDeliveredAt() != null);
            case ON_WORK ->
                row.getDeliveredAt() != null
                        && (FeedbackState.VISIBLE_TO_DEVELOPER.contains(row.getState())
                                || row.getState() == FeedbackState.REPLACED);
            default -> false;
        };
    }

    private List<Card> ownCards(long workspaceId, List<Feedback> rows, Instant now, boolean recordRead) {
        var replaced = rows.stream()
                .filter(row -> row.getDestination() == FeedbackDestination.PRACTICE_PAGE
                        && row.getState() == FeedbackState.REPLACED)
                .map(Feedback::getId)
                .toList();
        var kept = replaced.isEmpty()
                ? Set.<UUID>of()
                : Set.copyOf(feedbackRepository.findKeptForItsAnswer(workspaceId, replaced));
        var patterns = rows.stream()
                .filter(row -> row.getDestination() == FeedbackDestination.PRACTICE_PAGE)
                .filter(row -> row.getState() != FeedbackState.REPLACED || kept.contains(row.getId()))
                .toList();
        var work = rows.stream()
                .filter(row -> row.getDestination() == FeedbackDestination.ON_WORK)
                .toList();
        return Stream.concat(
                        page(workspaceId, words.worded(workspaceId, patterns, recordRead), now).stream(),
                        onWork(workspaceId, work, now).stream())
                .toList();
    }

    @Transactional
    public PracticePageCardDTO readCard(long workspaceId, UUID id) {
        long accountId = currentDeveloperLookup.currentDeveloperIdElseThrow();
        if (!removals.holdForAccount(accountId, Removals.AccountWrite.CONTENT)) {
            throw unknown(id);
        }
        var owned = feedbackRepository.findShownByIds(List.of(id), workspaceId).stream()
                .filter(row -> row.getDeveloperId() == accountId)
                .findFirst()
                .orElseThrow(() -> unknown(id));
        var rows = eligible(owned, accountId) ? lockedAsTheyStand(workspaceId, List.of(owned)) : List.<Feedback>of();
        var now = clock.instant();
        var card = resultVisibility.asOneRead(workspaceId, () -> ownCards(workspaceId, rows, now, true)).stream()
                .findFirst()
                .orElse(null);
        var copy =
                cards.copies(workspaceId, accountId, List.of(id), false).cards().get(id);
        if (card == null) {
            if (copy == null || !copy.stays()) throw unknown(id);
            return copyOnlyCard(owned, copy);
        }
        if (!stillOnPage(card, now) && (copy == null || !copy.stays())) throw unknown(id);
        var references = items.items(
                workspaceId,
                Stream.concat(
                                card.evidence().stream().map(ResultFacts::itemId),
                                card.resolution().cleanWork().stream().map(WorkResolution.Work::itemId))
                        .collect(Collectors.toSet()));
        var readAt = card.feedback().getDeliveredAt();
        if (!card.withdrawn()
                && card.feedback().getState() == FeedbackState.READY
                && store.recordFirstRead(card.feedback(), accountId, now)) {
            readAt = now;
        }
        var summary = card.feedback().getDestination() == FeedbackDestination.ON_WORK
                ? cards.onWorkSummary(card.feedback())
                : copy == null ? null : copy.summary();
        return toCard(card, references, readAt, summary);
    }

    private static PracticePageCopyOnlyDTO copyOnlyCard(Feedback piece, FeedbackCardService.CardCopy copy) {
        return new PracticePageCopyOnlyDTO(
                piece.getId(),
                copy.item(),
                piece.getCreatedAt(),
                new FeedbackCopySummaryDTO(
                        copy.summary().state(), copy.summary().deadline(), copy.disagreeWith() != null),
                copy.disagreeWith());
    }

    @Transactional
    public void markSeen(long workspaceId, Collection<UUID> ids) {
        long accountId = currentDeveloperLookup.currentDeveloperIdElseThrow();
        if (!removals.holdForAccount(accountId, Removals.AccountWrite.RECORD)) return;
        var owned = feedbackRepository.findShownByIds(ids, workspaceId).stream()
                .filter(row -> eligible(row, accountId))
                .toList();
        var rows = lockedAsTheyStand(workspaceId, owned).stream()
                .filter(row -> eligible(row, accountId))
                .toList();
        var now = clock.instant();
        var copies = cards.copies(
                workspaceId,
                accountId,
                rows.stream()
                        .filter(row -> row.getDestination() == FeedbackDestination.PRACTICE_PAGE)
                        .map(Feedback::getId)
                        .toList(),
                false);
        var shown = resultVisibility.asOneRead(workspaceId, () -> ownCards(workspaceId, rows, now, false)).stream()
                .filter(card -> isNew(card) && (stillOnPage(card, now) || hasLiveCopy(card, copies)))
                .map(card -> card.feedback().getId())
                .toList();
        if (!shown.isEmpty()) feedbackRepository.markSeen(workspaceId, accountId, shown, now);
    }

    private static EntityNotFoundException unknown(UUID id) {
        return new EntityNotFoundException("Feedback", id.toString());
    }

    /**
     * The same feedback, locked for the first-read record and read as it stands under the lock. The rows leave the
     * persistence context first, because a query hands back a managed entity as it was loaded, not as the lock found it.
     */
    private List<Feedback> lockedAsTheyStand(long workspaceId, List<Feedback> feedback) {
        if (feedback.isEmpty()) {
            return feedback;
        }
        var entities = Objects.requireNonNull(entityManager);
        feedback.forEach(entities::detach);
        var locked =
                feedbackRepository
                        .lockAllByIdInAndWorkspaceId(
                                feedback.stream().map(Feedback::getId).toList(), workspaceId)
                        .stream()
                        .collect(Collectors.toMap(Feedback::getId, Function.identity()));
        return feedback.stream()
                .map(piece -> locked.get(piece.getId()))
                .filter(Objects::nonNull)
                .toList();
    }

    @Transactional(readOnly = true)
    public Map<Long, Integer> countOpen(long workspaceId, Collection<Long> developerIds) {
        if (developerIds.isEmpty()) {
            return Map.of();
        }
        var feedback = words.worded(
                workspaceId, feedbackRepository.findReadablePracticePage(workspaceId, developerIds), false);
        var byDeveloper = feedback.stream()
                .collect(Collectors.groupingBy(worded -> worded.feedback().getDeveloperId()));
        Map<Long, Integer> counts = new LinkedHashMap<>();
        for (long developerId : developerIds) {
            counts.put(developerId, (int)
                    page(workspaceId, byDeveloper.getOrDefault(developerId, List.of()), clock.instant()).stream()
                            .filter(card -> !card.withdrawn() && card.closedAt() == null)
                            .count());
        }
        return counts;
    }

    private record Card(
            Feedback feedback,
            List<ResultFacts> evidence,
            PresentPractice practice,
            WorkResolution resolution,
            @Nullable FeedbackResponseDTO response,
            @Nullable Instant closedAt,
            @Nullable FeedbackClosedBy closedBy,
            boolean withdrawn,
            boolean removed) {

        boolean hideWords() {
            return withdrawn
                    || removed
                    || (feedback.getDestination() == FeedbackDestination.ON_WORK
                            && feedback.getState() == FeedbackState.REPLACED);
        }
    }

    private List<Card> page(long workspaceId, List<PracticePageWords.Worded> worded, Instant now) {
        if (worded.isEmpty()) {
            return List.of();
        }
        var feedback = worded.stream().map(PracticePageWords.Worded::feedback).toList();
        var ids = feedback.stream().map(Feedback::getId).toList();
        var evidence = worded.stream()
                .collect(Collectors.toMap(piece -> piece.feedback().getId(), PracticePageWords.Worded::evidence));
        var changed = basis.practiceChangedAt(evidence);
        var resolutions = basis.workResolutions(workspaceId, feedback, evidence, changed, now);
        var answers = responses.findCurrentForFeedbackIds(workspaceId, ids).stream()
                .collect(Collectors.toMap(FeedbackResponse::getFeedbackId, FeedbackResponses::dto));
        var replaced = feedback.stream()
                .filter(row -> row.getState() == FeedbackState.REPLACED)
                .map(Feedback::getId)
                .toList();
        var answersAtReplacement = replaced.isEmpty()
                ? Map.<UUID, FeedbackResponseDTO>of()
                : responses.findAtReplacement(workspaceId, replaced).stream()
                        .collect(Collectors.toMap(FeedbackResponse::getFeedbackId, FeedbackResponses::dto));
        return worded.stream()
                .map(shown -> {
                    var piece = shown.feedback();
                    boolean hidden = shown.withdrawn();
                    var resolution = resolutions.getOrDefault(piece.getId(), WorkResolution.NONE);
                    var answer = answers.get(piece.getId());
                    var closureAnswer = piece.getState() == FeedbackState.REPLACED
                            ? answersAtReplacement.get(piece.getId())
                            : answer;
                    FeedbackClosure closure = FeedbackClosure.onOwnPage(
                            resolution.resolvedAt(),
                            PracticePageFeedbackBasis.resolvedByDeveloperAt(closureAnswer),
                            changed.get(piece.getId()),
                            PracticePageFeedbackBasis.disagreedAt(closureAnswer));
                    return new Card(
                            piece,
                            shown.evidence(),
                            shown.practice(),
                            resolution,
                            answer,
                            closure == null ? null : closure.at(),
                            closure == null ? null : closure.by(),
                            hidden,
                            false);
                })
                .filter(Objects::nonNull)
                .toList();
    }

    private PracticePageFeedbackDTO toCard(
            Card card,
            Map<Long, ItemRefDTO> references,
            @Nullable Instant readAt,
            @Nullable FeedbackCopySummaryDTO copy) {
        var feedback = card.feedback();
        var practice = card.practice();
        var group = practice.group();
        String name = Objects.requireNonNull(practice.current().title());
        boolean onWork = feedback.getDestination() == FeedbackDestination.ON_WORK;
        String headline = onWork ? null : PracticePageFeedbackBody.headlineOf(feedback.getBody());
        return new PracticePageFeedbackDTO(
                feedback.getState() == FeedbackState.REPLACED
                        ? PracticePageCardDTO.REPLACED
                        : PracticePageCardDTO.FEEDBACK,
                feedback.getId(),
                card.hideWords() || headline == null ? name : headline,
                card.hideWords() || feedback.getBody() == null
                        ? null
                        : onWork ? feedback.getBody() : PracticePageFeedbackBody.messageOf(feedback.getBody()),
                card.hideWords() || onWork ? null : PracticePageFeedbackBody.nextStepOf(feedback.getBody()),
                practice.slug(),
                name,
                group == null ? null : group.slug(),
                group == null ? null : group.name(),
                practice.current().whyItMatters(),
                practice.current().whatGoodLooksLike(),
                card.hideWords()
                        ? List.of()
                        : card.evidence().stream()
                                .map(result -> new PracticePageEvidenceDTO(
                                        result.id(),
                                        result.reviewId(),
                                        Objects.requireNonNull(references.get(result.itemId())),
                                        result.summary(),
                                        result.recordedAt()))
                                .toList(),
                feedback.getCreatedAt(),
                readAt,
                WorkResolution.CLEAN_NEEDED,
                card.hideWords()
                        ? List.of()
                        : card.resolution().cleanWork().stream()
                                .map(work -> new PracticePageCleanWorkDTO(
                                        work.resultId(),
                                        work.reviewId(),
                                        Objects.requireNonNull(references.get(work.itemId())),
                                        work.at()))
                                .toList(),
                card.withdrawn() ? null : card.closedAt(),
                card.withdrawn() ? null : card.closedBy(),
                card.response(),
                card.withdrawn(),
                card.evidence().stream().anyMatch(ResultFacts::migratedHistory),
                copy);
    }
}
