package de.tum.cit.aet.hephaestus.mentor.feedback.page;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCardService;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackStoreService;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackVisibilityService;
import de.tum.cit.aet.hephaestus.mentor.feedback.PracticePageFeedbackBody;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackCopySummaryDTO;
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
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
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
                        .filter(card -> card.withdrawn()
                                || stays.contains(card.feedback().getId())
                                || card.closedAt() == null
                                || !card.closedAt().plus(CLOSED_CARD_STAYS).isBefore(now))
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

            @Nullable String workItemId) {}

    @Transactional(readOnly = true)
    public List<HomeFeedbackPreviewDTO> previews(long workspaceId, long accountId) {
        return resultVisibility.asOneRead(workspaceId, () -> {
            var pages = feedbackRepository.findReadablePracticePage(workspaceId, List.of(accountId));
            var patterns = page(workspaceId, words.worded(workspaceId, pages, false), clock.instant());
            var withWords =
                    patterns.stream().map(card -> card.feedback().getId()).collect(Collectors.toSet());
            var copies = cards.copies(
                    workspaceId, accountId, pages.stream().map(Feedback::getId).toList(), true);
            var onlyCopies = Stream.concat(pages.stream(), copies.copyOnly().stream())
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
                                        copy.item().id()))
                                : Stream.empty();
                    });
            var work = onWork(workspaceId, feedbackRepository.findDeliveredOnWork(workspaceId, accountId));
            return Stream.concat(
                            Stream.concat(patterns.stream(), work.stream()).map(PracticePageFeedbackService::preview),
                            onlyCopies)
                    .toList();
        });
    }

    @Transactional(readOnly = true)
    public boolean hasNew(long workspaceId, long accountId) {
        return resultVisibility.asOneRead(workspaceId, () -> {
            var patterns = feedbackRepository.findReadablePracticePage(workspaceId, List.of(accountId)).stream()
                    .filter(row -> row.getSeenAt() == null)
                    .toList();
            if (words.worded(workspaceId, patterns, false).stream().anyMatch(row -> !row.withdrawn())) return true;
            return !onWork(
                            workspaceId,
                            feedbackRepository.findDeliveredOnWork(workspaceId, accountId).stream()
                                    .filter(row -> row.getSeenAt() == null)
                                    .toList())
                    .isEmpty();
        });
    }

    private static HomeFeedbackPreviewDTO preview(Card card) {
        var feedback = card.feedback();
        var title = Objects.requireNonNull(card.practice().current().title());
        var headline = card.withdrawn() || feedback.getDestination() == FeedbackDestination.ON_WORK
                ? null
                : PracticePageFeedbackBody.headlineOf(feedback.getBody());
        return new HomeFeedbackPreviewDTO(
                feedback.getId(),
                headline == null ? title : headline,
                title,
                card.practice().slug(),
                feedback.getCreatedAt(),
                feedback.getSeenAt() == null,
                !card.withdrawn() && card.closedAt() == null && feedback.getState() != FeedbackState.REPLACED,
                feedback.getDestination() == FeedbackDestination.ON_WORK
                        ? Long.toString(feedback.getReviewedItemId())
                        : null);
    }

    private List<Card> onWork(long workspaceId, List<Feedback> rows) {
        if (rows.isEmpty()) return List.of();
        var evidence = basis.cardEvidence(workspaceId, rows);
        var practices = basis.practices(
                workspaceId, evidence.values().stream().flatMap(List::stream).toList());
        var ids = rows.stream().map(Feedback::getId).toList();
        var withdrawn = visibility.withdrawnAt(workspaceId, ids);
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
                    var withdrawnAt = withdrawn.get(row.getId());
                    return Stream.of(new Card(
                            row,
                            support,
                            Objects.requireNonNull(
                                    practices.get(support.getFirst().practiceId())),
                            WorkResolution.NONE,
                            answer,
                            closure == null ? null : closure.at(),
                            closure == null ? null : closure.by(),
                            withdrawnAt != null));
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
        var patterns = rows.stream()
                .filter(row -> row.getDestination() == FeedbackDestination.PRACTICE_PAGE)
                .toList();
        var work = rows.stream()
                .filter(row -> row.getDestination() == FeedbackDestination.ON_WORK)
                .toList();
        return Stream.concat(
                        page(workspaceId, words.worded(workspaceId, patterns, recordRead), now).stream(),
                        onWork(workspaceId, work).stream())
                .toList();
    }

    /** The signed-in person's words about this work, including cards closed by their answer. */
    @Transactional
    public List<PracticePageCardDTO> getOwnWorkFeedback(long workspaceId, long itemId) {
        var current = currentDeveloperLookup.currentDeveloperId();
        if (current.isEmpty()) return List.of();
        long accountId = current.orElseThrow();
        if (!removals.holdForAccount(accountId, Removals.AccountWrite.CONTENT)) return List.of();
        var rows = lockedAsTheyStand(
                workspaceId,
                feedbackRepository.findOnOwnWorkPage(workspaceId, accountId, itemId).stream()
                        .filter(row -> eligible(row, accountId))
                        .toList());
        Instant now = clock.instant();
        var page = resultVisibility.asOneRead(workspaceId, () -> ownCards(workspaceId, rows, now, true));
        var references = items.items(
                workspaceId,
                page.stream()
                        .flatMap(card -> Stream.concat(
                                card.evidence().stream().map(ResultFacts::itemId),
                                card.resolution().cleanWork().stream().map(WorkResolution.Work::itemId)))
                        .collect(Collectors.toSet()));
        var copies = cards.copies(
                workspaceId, accountId, rows.stream().map(Feedback::getId).toList(), false);
        return page.stream()
                .<PracticePageCardDTO>map(card -> {
                    var copy = copies.cards().get(card.feedback().getId());
                    var summary = card.feedback().getDestination() == FeedbackDestination.ON_WORK
                            ? cards.onWorkSummary(card.feedback())
                            : copy == null ? null : copy.summary();
                    return toCard(card, references, recordFirstRead(card, accountId, now), summary);
                })
                .sorted(NEWEST_FIRST)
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
        var references = items.items(
                workspaceId,
                Stream.concat(
                                card.evidence().stream().map(ResultFacts::itemId),
                                card.resolution().cleanWork().stream().map(WorkResolution.Work::itemId))
                        .collect(Collectors.toSet()));
        var summary = card.feedback().getDestination() == FeedbackDestination.ON_WORK
                ? cards.onWorkSummary(card.feedback())
                : copy == null ? null : copy.summary();
        return toCard(card, references, recordFirstRead(card, accountId, now), summary);
    }

    private @Nullable Instant recordFirstRead(Card card, long accountId, Instant now) {
        if (!card.withdrawn()
                && card.feedback().getState() == FeedbackState.READY
                && store.recordFirstRead(card.feedback(), accountId, now)) {
            return now;
        }
        return card.feedback().getDeliveredAt();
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
        var rows = feedbackRepository.findShownByIds(ids, workspaceId).stream()
                .filter(row -> eligible(row, accountId))
                .toList();
        var now = clock.instant();
        var shown = resultVisibility.asOneRead(workspaceId, () -> ownCards(workspaceId, rows, now, false)).stream()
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
            boolean withdrawn) {}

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
                            hidden);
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
                card.withdrawn() || headline == null ? name : headline,
                card.withdrawn() || feedback.getBody() == null
                        ? null
                        : onWork ? feedback.getBody() : PracticePageFeedbackBody.messageOf(feedback.getBody()),
                card.withdrawn() || onWork ? null : PracticePageFeedbackBody.nextStepOf(feedback.getBody()),
                practice.slug(),
                name,
                group == null ? null : group.slug(),
                group == null ? null : group.name(),
                practice.current().whyItMatters(),
                practice.current().whatGoodLooksLike(),
                card.withdrawn()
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
                card.withdrawn()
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
                card.withdrawn() ? null : card.response(),
                card.withdrawn(),
                card.evidence().stream().anyMatch(ResultFacts::migratedHistory),
                copy);
    }
}
