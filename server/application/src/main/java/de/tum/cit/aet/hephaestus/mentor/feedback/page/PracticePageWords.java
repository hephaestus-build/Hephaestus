package de.tum.cit.aet.hephaestus.mentor.feedback.page;

import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackGate;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackStoreService;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackVisibilityService;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheck;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackPlaces;
import de.tum.cit.aet.hephaestus.practices.contract.PresentPractice;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Which practice-page feedback the page shows with its words. Its card shows the words when the egress gate admits
 * the feedback, the page may show its evidence, the practice sends feedback to the page unasked, and no admin withdrew
 * it before it was delivered. Any other card that the page keeps for its copy shows only that copy: the page and the
 * card read both take this decision from here.
 */
@Component
@RequiredArgsConstructor
@ConditionalOnServerRole
public class PracticePageWords {

    private final PracticePageFeedbackBasis basis;
    private final FeedbackVisibilityService visibility;
    private final FeedbackGate gate;
    private final FeedbackStoreService store;

    /** Feedback whose words the page shows: the evidence it shows with them, the practice, and an admin's withdrawal. */
    record Worded(Feedback feedback, List<ResultFacts> evidence, PresentPractice practice, boolean withdrawn) {}

    /** The IDs of these practice-page feedback whose words the page shows. It records nothing. */
    public Set<UUID> withWords(long workspaceId, List<Feedback> pieces) {
        return worded(workspaceId, pieces, false).stream()
                .map(worded -> worded.feedback().getId())
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * The feedback among these whose words the page shows, in their order. With {@code record}, the egress check of each
     * unread piece is recorded, as the person's own page read records it.
     */
    List<Worded> worded(long workspaceId, List<Feedback> pieces, boolean record) {
        return worded(workspaceId, pieces, record, null);
    }

    List<Worded> worded(long workspaceId, List<Feedback> pieces, boolean record, @Nullable Long practiceId) {
        List<Feedback> candidates = pieces;
        if (practiceId != null) {
            var scoped = basis.cardEvidence(workspaceId, pieces);
            candidates = pieces.stream()
                    .filter(piece -> {
                        var evidence = scoped.get(piece.getId());
                        return evidence != null && evidence.getFirst().practiceId() == practiceId;
                    })
                    .toList();
        }
        var admitted = admitted(workspaceId, candidates, record);
        if (admitted.isEmpty()) return List.of();
        var evidence = basis.cardEvidence(workspaceId, admitted);
        var practices = basis.practices(
                workspaceId,
                evidence.values().stream().flatMap(Collection::stream).toList());
        var withdrawn = visibility.withdrawnAt(
                workspaceId, admitted.stream().map(Feedback::getId).toList());
        FeedbackMode workspaceMode = basis.workspaceFeedbackMode(workspaceId);
        return admitted.stream()
                .filter(piece -> evidence.containsKey(piece.getId()))
                .map(piece -> {
                    var support = Objects.requireNonNull(evidence.get(piece.getId()));
                    var practice = practices.get(support.getFirst().practiceId());
                    // A card shows only while its practice's mode allows the page unasked, so a narrowing hides
                    // cards already read (ADR 0137 decision 13).
                    if (practice == null
                            || !FeedbackPlaces.of(mode(practice, workspaceMode))
                                    .allowsUnasked(FeedbackDestination.PRACTICE_PAGE)) {
                        return null;
                    }
                    boolean hidden = withdrawn.containsKey(piece.getId());
                    if (hidden && piece.getDeliveredAt() == null) {
                        return null;
                    }
                    return new Worded(piece, support, practice, hidden);
                })
                .filter(Objects::nonNull)
                .toList();
    }

    private static FeedbackMode mode(PresentPractice practice, FeedbackMode workspaceMode) {
        return switch (practice.feedbackMode()) {
            case NOT_DECIDED, OFF -> FeedbackMode.OFF;
            case FOLLOWS_WORKSPACE -> workspaceMode;
            case ON_REQUEST -> FeedbackMode.ON_REQUEST;
            case AUTOMATIC -> FeedbackMode.AUTOMATIC;
        };
    }

    /** The pieces the page may show: every one already delivered, and each unread one the egress gate admits now. */
    private List<Feedback> admitted(long workspaceId, List<Feedback> pieces, boolean record) {
        var unread = pieces.stream()
                .filter(piece -> piece.getState() == FeedbackState.READY)
                .toList();
        if (unread.isEmpty()) return pieces;
        var checks = record
                ? store.checkAll(workspaceId, unread)
                : gate.evaluateAll(workspaceId, unread, FeedbackCheckStage.EGRESS);
        return pieces.stream()
                .filter(piece -> piece.getState() != FeedbackState.READY
                        || Optional.ofNullable(checks.get(piece.getId()))
                                .map(FeedbackCheck::allowed)
                                .orElse(false))
                .toList();
    }
}
