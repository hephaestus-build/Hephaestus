package de.tum.cit.aet.hephaestus.mentor.feedback.page;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCardService;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackStoreService;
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
import de.tum.cit.aet.hephaestus.practices.contract.PresentPractice;
import de.tum.cit.aet.hephaestus.reviews.feedback.dto.FeedbackResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.result.ResultVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.result.trend.WorkResolution;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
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
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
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
                workspaceId, () -> page(workspaceId, words.worded(workspaceId, locked, true), now)
                        .stream()
                        .filter(card -> card.withdrawn() || stays.contains(card.feedback().getId())
                                || card.closedAt() == null || !card.closedAt().plus(CLOSED_CARD_STAYS).isBefore(now))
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
                    shown.put(
                            piece.getId(),
                            new PracticePageCopyOnlyDTO(
                                    piece.getId(),
                                    copy.item(),
                                    piece.getCreatedAt(),
                                    new FeedbackCopySummaryDTO(
                                            copy.summary().state(),
                                            copy.summary().deadline(),
                                            copy.disagreeWith() != null),
                                    copy.disagreeWith()));
                });
        return shown.values().stream().sorted(NEWEST_FIRST).toList();
    }

    public record HomeFeedbackPreviewDTO(
            @org.jspecify.annotations.NonNull UUID id,
            @org.jspecify.annotations.NonNull String headline,
            @org.jspecify.annotations.NonNull String practice,
            @org.jspecify.annotations.NonNull String practiceSlug,
            @org.jspecify.annotations.NonNull Instant preparedAt,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean isNew,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean open) {}

    @Transactional(readOnly = true)
    public List<HomeFeedbackPreviewDTO> previews(long workspaceId, long accountId) {
        return resultVisibility.asOneRead(workspaceId, () -> page(workspaceId,
                        words.worded(workspaceId, feedbackRepository.findReadablePracticePage(workspaceId, List.of(accountId)), false),
                        clock.instant()).stream()
                .map(card -> {
                    var feedback = card.feedback();
                    var title = Objects.requireNonNull(card.practice().current().title());
                    var headline = card.withdrawn() ? null : PracticePageFeedbackBody.headlineOf(feedback.getBody());
                    return new HomeFeedbackPreviewDTO(feedback.getId(), headline == null ? title : headline,
                            title, card.practice().slug(), feedback.getCreatedAt(), feedback.getSeenAt() == null,
                            !card.withdrawn() && card.closedAt() == null && feedback.getState() != FeedbackState.REPLACED);
                }).toList());
    }

    @Transactional
    public PracticePageFeedbackDTO readCard(long workspaceId, UUID id) {
        long accountId = currentDeveloperLookup.currentDeveloperIdElseThrow();
        if (!removals.holdForAccount(accountId, Removals.AccountWrite.CONTENT)) {
            throw unknown(id);
        }
        var rows = lockedAsTheyStand(workspaceId, feedbackRepository.findShownByIds(List.of(id), workspaceId)
                .stream().filter(row -> row.getDeveloperId() == accountId
                        && row.getDestination() == FeedbackDestination.PRACTICE_PAGE
                        && (row.getState() == FeedbackState.READY || row.getState() == FeedbackState.DELIVERED
                                || (row.getState() == FeedbackState.REPLACED && row.getDeliveredAt() != null))).toList());
        var now = clock.instant();
        var card = resultVisibility.asOneRead(workspaceId,
                        () -> page(workspaceId, words.worded(workspaceId, rows, true), now))
                .stream().findFirst().orElseThrow(() -> unknown(id));
        var references = items.items(workspaceId, Stream.concat(
                        card.evidence().stream().map(ResultFacts::itemId),
                        card.resolution().cleanWork().stream().map(WorkResolution.Work::itemId))
                .collect(Collectors.toSet()));
        var copy = cards.copies(workspaceId, accountId, List.of(id), false).cards().get(id);
        var readAt = card.feedback().getDeliveredAt();
        if (!card.withdrawn() && card.feedback().getState() == FeedbackState.READY
                && store.recordFirstRead(card.feedback(), accountId, now)) {
            readAt = now;
        }
        return toCard(card, references, readAt, copy == null ? null : copy.summary());
    }

    @Transactional
    public void markSeen(long workspaceId, Collection<UUID> ids) {
        long accountId = currentDeveloperLookup.currentDeveloperIdElseThrow();
        if (!removals.holdForAccount(accountId, Removals.AccountWrite.RECORD)) return;
        var rows = feedbackRepository.findShownByIds(ids, workspaceId).stream()
                .filter(row -> row.getDeveloperId() == accountId
                        && row.getDestination() == FeedbackDestination.PRACTICE_PAGE
                        && (row.getState() == FeedbackState.READY || row.getState() == FeedbackState.DELIVERED
                                || (row.getState() == FeedbackState.REPLACED && row.getDeliveredAt() != null)))
                .toList();
        var shown = words.withWords(workspaceId, rows);
        if (!shown.isEmpty()) feedbackRepository.markSeen(workspaceId, accountId, shown, clock.instant());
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
                    page(workspaceId, byDeveloper.getOrDefault(developerId, List.of()), clock.instant())
                            .stream()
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
        String headline = PracticePageFeedbackBody.headlineOf(feedback.getBody());
        return new PracticePageFeedbackDTO(
                feedback.getState() == FeedbackState.REPLACED
                        ? PracticePageCardDTO.REPLACED
                        : PracticePageCardDTO.FEEDBACK,
                feedback.getId(),
                card.withdrawn() || headline == null ? name : headline,
                card.withdrawn() || feedback.getBody() == null
                        ? null
                        : PracticePageFeedbackBody.messageOf(feedback.getBody()),
                card.withdrawn() ? null : PracticePageFeedbackBody.nextStepOf(feedback.getBody()),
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
