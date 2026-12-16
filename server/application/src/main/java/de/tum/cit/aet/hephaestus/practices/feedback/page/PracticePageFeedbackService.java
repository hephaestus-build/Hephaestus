package de.tum.cit.aet.hephaestus.practices.feedback.page;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.practices.feedback.Feedback;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackCardService;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackGate;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackStoreService;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackVisibilityService;
import de.tum.cit.aet.hephaestus.practices.feedback.PracticePageFeedbackBody;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.FeedbackCopySummaryDTO;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.FeedbackResponseDTO;
import de.tum.cit.aet.hephaestus.practices.feedback.page.dto.PracticePageCardDTO;
import de.tum.cit.aet.hephaestus.practices.feedback.page.dto.PracticePageCleanWorkDTO;
import de.tum.cit.aet.hephaestus.practices.feedback.page.dto.PracticePageCopyOnlyDTO;
import de.tum.cit.aet.hephaestus.practices.feedback.page.dto.PracticePageEvidenceDTO;
import de.tum.cit.aet.hephaestus.practices.feedback.page.dto.PracticePageFeedbackDTO;
import de.tum.cit.aet.hephaestus.practices.feedback.response.FeedbackResponse;
import de.tum.cit.aet.hephaestus.practices.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.model.Result;
import de.tum.cit.aet.hephaestus.practices.result.ResultVisibilityPolicy;
import de.tum.cit.aet.hephaestus.practices.result.trend.WorkResolution;
import de.tum.cit.aet.hephaestus.practices.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.practices.review.feedbackmode.FeedbackModeResolver;
import de.tum.cit.aet.hephaestus.practices.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCheck;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackClosedBy;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackPlaces;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackState;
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
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

@Service
@RequiredArgsConstructor
@ConditionalOnServerRole
public class PracticePageFeedbackService {

    /** How long the page shows a closed card, and a replaced card after its newest command was refused. */
    public static final Duration CLOSED_CARD_STAYS = Duration.ofDays(30);

    /** Newest first, as {@link FeedbackRepository#findReadablePracticePage} orders the feedback. */
    private static final Comparator<PracticePageCardDTO> NEWEST_FIRST = Comparator.comparing(
                    PracticePageCardDTO::preparedAt)
            .thenComparing(card -> card.id().toString())
            .reversed();

    private final FeedbackRepository feedbackRepository;
    private final PracticePageFeedbackBasis basis;
    private final FeedbackResponseRepository responses;
    private final FeedbackVisibilityService visibility;
    private final ResultVisibilityPolicy resultVisibility;
    private final ProductReferenceQuery items;
    private final CurrentDeveloperLookup currentDeveloperLookup;
    private final Clock clock;
    private final FeedbackGate gate;
    private final PersonDataWriteFence privacy;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    private final FeedbackStoreService store;
    private final FeedbackCardService cards;

    /**
     * The person's cards, newest first. A card whose words the page shows is {@code FEEDBACK}, or {@code REPLACED} when
     * the page keeps replaced feedback for its answer. A card whose words it cannot show, but whose copy on the work is
     * live, shows only that copy ({@code COPY_ONLY}): no card leaves the page while its copy offers a command. Only a
     * card that shows its words records a first read.
     */
    @Transactional
    public List<PracticePageCardDTO> getOwnPracticePageFeedback(long workspaceId) {
        var current = currentDeveloperLookup.currentDeveloperId();
        if (current.isEmpty()) {
            return List.of();
        }
        long developerId = current.orElseThrow();
        if (!privacy.holdForAccountWrite(developerId)) {
            return List.of();
        }
        var locked = lockedAsTheyStand(
                workspaceId, feedbackRepository.findReadablePracticePage(workspaceId, List.of(developerId)));
        // Also the replaced feedback that only its copy keeps on the page, read without a lock: it records nothing.
        var copies = cards.copies(
                workspaceId, developerId, locked.stream().map(Feedback::getId).toList(), true);
        var live = copies.cards().entrySet().stream()
                .filter(entry -> entry.getValue().live())
                .map(Map.Entry::getKey)
                .collect(Collectors.toUnmodifiableSet());
        Instant now = clock.instant();
        // The gate and the page check the same evidence, so they share one read of its sources.
        var page = resultVisibility.asOneRead(
                workspaceId, () -> page(workspaceId, eligibleReady(workspaceId, locked, true), now, live));
        var itemIds = page.stream()
                .flatMap(card -> Stream.concat(
                        card.evidence().stream().map(Result::getItemId),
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
            shown.put(
                    card.feedback().getId(),
                    toCard(card, references, readAt, copy == null ? null : copy.summary()));
        }
        Stream.concat(locked.stream().filter(piece -> live.contains(piece.getId())), copies.copyOnly().stream())
                .filter(piece -> !shown.containsKey(piece.getId()))
                .forEach(piece -> {
                    var copy = Objects.requireNonNull(copies.cards().get(piece.getId()));
                    shown.put(
                            piece.getId(),
                            new PracticePageCopyOnlyDTO(
                                    piece.getId(), copy.item(), piece.getCreatedAt(), copy.summary()));
                });
        return shown.values().stream().sorted(NEWEST_FIRST).toList();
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
        var feedback = eligibleReady(
                workspaceId, feedbackRepository.findReadablePracticePage(workspaceId, developerIds), false);
        var byDeveloper = feedback.stream().collect(Collectors.groupingBy(Feedback::getDeveloperId));
        Map<Long, Integer> counts = new LinkedHashMap<>();
        for (long developerId : developerIds) {
            counts.put(developerId, (int)
                    page(workspaceId, byDeveloper.getOrDefault(developerId, List.of()), clock.instant(), Set.of())
                            .stream()
                            .filter(card -> !card.withdrawn() && card.closedAt() == null)
                            .count());
        }
        return counts;
    }

    /**
     * When each unread card on the developer's Practice page was created: the page would show it now, it is
     * {@code READY} and it is not withdrawn. A weekly digest written before the digest was retired still shows how many of these wait.
     */
    @Transactional(readOnly = true)
    public List<Instant> unreadCreatedAt(long workspaceId, long developerId) {
        var feedback = eligibleReady(
                workspaceId,
                feedbackRepository.findReadablePracticePage(workspaceId, List.of(developerId)),
                false);
        return page(workspaceId, feedback, clock.instant(), Set.of()).stream()
                .filter(card -> !card.withdrawn() && card.feedback().getState() == FeedbackState.READY)
                .map(card -> card.feedback().getCreatedAt())
                .toList();
    }

    private record Card(
            Feedback feedback,
            List<Result> evidence,
            Practice practice,
            WorkResolution resolution,
            @Nullable FeedbackResponseDTO response,
            @Nullable Instant closedAt,
            @Nullable FeedbackClosedBy closedBy,
            boolean withdrawn) {}

    /**
     * The cards that show their words. A card leaves once it has been closed for longer than {@link #CLOSED_CARD_STAYS},
     * unless its ID is in {@code stays}: its copy on the work is live.
     */
    private List<Card> page(long workspaceId, List<Feedback> feedback, Instant now, Set<UUID> stays) {
        if (feedback.isEmpty()) {
            return List.of();
        }
        var ids = feedback.stream().map(Feedback::getId).toList();
        var evidence = basis.cardEvidence(workspaceId, feedback);
        var practices = basis.practices(
                workspaceId,
                evidence.values().stream().flatMap(Collection::stream).toList());
        var changed = basis.practiceChangedAt(evidence);
        var resolutions = basis.workResolutions(workspaceId, feedback, evidence, changed, now);
        var withdrawn = visibility.withdrawnAt(workspaceId, ids);
        var answers = responses.findCurrentForFeedbackIds(workspaceId, ids).stream()
                .collect(Collectors.toMap(FeedbackResponse::getFeedbackId, FeedbackResponseDTO::from));
        var replaced = feedback.stream()
                .filter(row -> row.getState() == FeedbackState.REPLACED)
                .map(Feedback::getId)
                .toList();
        var answersAtReplacement = replaced.isEmpty()
                ? Map.<UUID, FeedbackResponseDTO>of()
                : responses.findAtReplacement(workspaceId, replaced).stream()
                        .collect(Collectors.toMap(FeedbackResponse::getFeedbackId, FeedbackResponseDTO::from));
        FeedbackMode workspaceMode = basis.workspaceFeedbackMode(workspaceId);
        return feedback.stream()
                .filter(piece -> evidence.containsKey(piece.getId()))
                .map(piece -> {
                    var support = Objects.requireNonNull(evidence.get(piece.getId()));
                    Practice practice = practices.get(support.getFirst().getPracticeId());
                    // A card shows only while its practice's mode allows the page unasked, so a narrowing hides
                    // cards already read (ADR 0137 decision 13).
                    if (practice == null
                            || !FeedbackPlaces.of(FeedbackModeResolver.effectiveModeOf(practice, workspaceMode))
                                    .allowsUnasked(FeedbackDestination.PRACTICE_PAGE)) {
                        return null;
                    }
                    boolean hidden = withdrawn.containsKey(piece.getId());
                    if (hidden && piece.getDeliveredAt() == null) {
                        return null;
                    }
                    var resolution = resolutions.getOrDefault(piece.getId(), WorkResolution.NONE);
                    var answer = answers.get(piece.getId());
                    var closureAnswer = piece.getState() == FeedbackState.REPLACED
                            ? answersAtReplacement.get(piece.getId())
                            : answer;
                    FeedbackClosure closure = FeedbackClosure.of(
                            resolution.resolvedAt(),
                            PracticePageFeedbackBasis.resolvedByDeveloperAt(closureAnswer),
                            changed.get(piece.getId()));
                    if (!hidden
                            && !stays.contains(piece.getId())
                            && closure != null
                            && closure.at().plus(CLOSED_CARD_STAYS).isBefore(now)) {
                        return null;
                    }
                    return new Card(
                            piece,
                            support,
                            practice,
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
        var group = practice.getGroup();
        String name = Objects.requireNonNull(practice.getCurrentVersion().getName());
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
                practice.getSlug(),
                name,
                group == null ? null : group.getSlug(),
                group == null ? null : group.getName(),
                guidance(practice, "whyItMatters"),
                guidance(practice, "whatGoodLooksLike"),
                card.withdrawn()
                        ? List.of()
                        : card.evidence().stream()
                                .map(result -> new PracticePageEvidenceDTO(
                                        result.getId(),
                                        result.getReviewId(),
                                        Objects.requireNonNull(references.get(result.getItemId())),
                                        result.getSummary(),
                                        result.getRecordedAt()))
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
                Result.includesEarlierReviews(card.evidence()),
                copy);
    }

    private static @Nullable String guidance(Practice practice, String key) {
        JsonNode value =
                practice.getCurrentVersion().getDefinition().path("guidance").get(key);
        return value != null && value.isString() ? value.asString() : null;
    }

    /** The pieces the page may show: every one already delivered, and each unread one the egress gate admits now. */
    private List<Feedback> eligibleReady(long workspaceId, List<Feedback> pieces, boolean record) {
        var unread = pieces.stream()
                .filter(piece -> piece.getState() == FeedbackState.READY)
                .toList();
        if (unread.isEmpty()) return pieces;
        var checks = record
                ? store.checkAll(workspaceId, unread, false)
                : gate.evaluateAll(workspaceId, unread, FeedbackCheckStage.EGRESS, false);
        return pieces.stream()
                .filter(piece -> piece.getState() != FeedbackState.READY
                        || Optional.ofNullable(checks.get(piece.getId()))
                                .map(FeedbackCheck::allowed)
                                .orElse(false))
                .toList();
    }
}
