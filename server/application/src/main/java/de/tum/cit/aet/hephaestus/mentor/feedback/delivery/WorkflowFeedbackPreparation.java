package de.tum.cit.aet.hephaestus.mentor.feedback.delivery;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyInput;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackSupersession;
import de.tum.cit.aet.hephaestus.mentor.feedback.PracticePageFeedbackBody;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackBasisInput;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageDecision;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.result.ResultFactsQuery;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEndReason;
import de.tum.cit.aet.hephaestus.reviews.spi.Results;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
@RequiredArgsConstructor
@ConditionalOnServerRole
public class WorkflowFeedbackPreparation {
    private static final String NOTES_REPLY = "See the review notes on the changed files.";

    private final ReviewSnapshotQuery reviews;
    private final ResultRepository results;
    private final ResultFactsQuery facts;
    private final Results holds;
    private final ItemDescriptorRegistry catalog;
    private final Clock clock;
    private final Practices practices;
    private final RepeatedSummaryCheck repeated;
    private final FeedbackSupersession replacements;
    private final PracticePageSupportReader pageSupport;
    private final PracticePageAdmission pageAdmission;

    public record Preparation(FeedbackDraft draft, @Nullable UUID replacesId) {}

    public Preparation prepare(FeedbackDraft draft, Optional<Feedback> existing) {
        return prepare(proposal(draft, existing.isPresent()), Map.of(), existing);
    }

    /** @param held the current states of the cited results, locked before writing */
    public Preparation prepare(Proposal proposal, Map<UUID, Results.Held> held, Optional<Feedback> existing) {
        var draft = proposal.draft();
        var page = draft.page();
        String rendered = page == null
                ? draft.body()
                : PracticePageFeedbackBody.render(page.title(), page.body(), page.nextStep());
        if ((rendered != null && rendered.length() > PracticePageFeedbackBody.MAX_LENGTH)
                || draft.copies().stream()
                                .filter(copy -> copy.kind() == FeedbackCopyKind.LINE_NOTE
                                        || copy.kind() == FeedbackCopyKind.FILE_NOTE)
                                .count()
                        > 30
                || draft.copies().stream()
                        .anyMatch(copy -> copy.body() != null && copy.body().length() > 2000))
            throw new IllegalArgumentException("Composition exceeds its text bounds.");
        var snapshot = reviews.find(draft.workspaceId(), draft.reviewId()).orElseThrow();
        var descriptor = catalog.descriptorFor(snapshot.item().kind()).orElseThrow();
        var ids = draft.basis().stream()
                .map(FeedbackBasisInput::resultId)
                .distinct()
                .toList();
        var support = results.findByWorkspaceIdAndIdIn(draft.workspaceId(), ids);
        if (support.size() != ids.size()) throw conflict("A result that this feedback rests on does not exist.");
        if (support.stream()
                .anyMatch(row -> !Objects.equals(row.getDeveloperId(), draft.developerId())
                        || !row.getReviewId().equals(draft.reviewId())))
            throw conflict("Composition must use this review's admitted results for one developer.");
        var primary = support.stream()
                .filter(row -> row.getReviewId().equals(draft.reviewId()))
                .findFirst()
                .orElseThrow();
        String body = clean(rendered);
        FeedbackStopReason reason = draft.stopReason();
        UUID replacesId = null;
        var trace = draft.composition();
        if (draft.destination() == FeedbackDestination.PRACTICE_PAGE) {
            if (support.stream().anyMatch(row -> row.getPracticeId() != primary.getPracticeId()))
                throw conflict("A practice-page piece must address one practice.");
            if (existing.isEmpty()) {
                var card = proposal.card().orElseThrow();
                var selection = card.selection();
                var leftOut = card.leftOut();
                if (leftOut.stream()
                        .anyMatch(row -> !row.reviewId().equals(draft.reviewId()) && fall(held.get(row.id())) == null))
                    throw conflict("Historical support must come from the selected practice-page window.");
                support = selection.evidence();
                var prior = selection.previous();
                // The selection takes no result from before the previous card, whether it stands or not.
                var fallen = leftOut.stream()
                        .filter(row -> prior.isEmpty()
                                || row.recordedAt().isAfter(prior.get().nextEvidenceSince(Instant.EPOCH)))
                        .map(row -> fall(held.get(row.id())))
                        .filter(Objects::nonNull)
                        .collect(Collectors.toSet());
                var decision = pageAdmission.decide(primary, support, selection, card.at());
                if (!fallen.isEmpty() && lacksSupport(decision.decision(), support))
                    reason = fallen.contains(FeedbackStopReason.RESULT_MARKED_INCORRECT)
                            ? FeedbackStopReason.RESULT_MARKED_INCORRECT
                            : FeedbackStopReason.versionChange(fallen.contains(FeedbackStopReason.WORK_CHANGED), false);
                else if (decision.stopReason() != null) reason = decision.stopReason();
                else if (!leftOut.isEmpty()) reason = FeedbackStopReason.EVIDENCE_NOT_PERMITTED;
                if (prior.isPresent() && !prior.get().id().equals(draft.id())) {
                    if (prior.get().isOpen()) replacesId = prior.get().id();
                    else if (reason == null
                            && support.stream()
                                    .noneMatch(row -> row.getRecordedAt()
                                            .isAfter(prior.get().nextEvidenceSince(Instant.EPOCH))))
                        reason = FeedbackStopReason.NOTHING_NEW;
                }
            }
        }
        // Two requested reviews can point to different notes with the same words.
        boolean notesReply = draft.destination() == FeedbackDestination.ON_WORK
                && NOTES_REPLY.equals(body)
                && draft.copies().stream().anyMatch(copy -> copy.kind() == FeedbackCopyKind.LINE_NOTE)
                && reviews.requestedByComment(
                        draft.workspaceId(), draft.reviewId(), snapshot.item().itemId());
        if (draft.destination() == FeedbackDestination.ON_WORK) {
            var checked = practices.versions(
                    draft.workspaceId(),
                    support.stream()
                            .map(Result::getPracticeVersionId)
                            .filter(Objects::nonNull)
                            .collect(Collectors.toSet()));
            if (support.stream().anyMatch(row -> {
                Long versionId = row.getPracticeVersionId();
                var version = versionId == null ? null : checked.get(versionId);
                return version == null
                        || row.isMigratedHistory()
                        || !AboutRole.AUTHOR.name().equals(version.about());
            })) reason = FeedbackStopReason.PUBLIC_SUBJECT_INELIGIBLE;
            if (body != null
                    && !notesReply
                    && repeated.repeats(draft.workspaceId(), snapshot.item().itemId(), draft.developerId(), body))
                reason = FeedbackStopReason.REPEATS_DELIVERED_NOTE;
            if (!descriptor.copyCapabilities().contains(CopyCapability.SUMMARY)
                    && !descriptor.copyCapabilities().contains(CopyCapability.LINE_NOTE))
                reason = FeedbackStopReason.RECIPIENT_UNAVAILABLE;
        }
        if (draft.destination() == FeedbackDestination.ON_WORK
                && trace != null
                && draft.copies().stream()
                        .anyMatch(copy -> trace.copies().stream()
                                .noneMatch(
                                        entry -> entry.kind() == copy.kind() && entry.position() == copy.position())))
            throw conflict("A public copy needs its exact support.");
        List<FeedbackCopyInput> planned = new ArrayList<>();
        for (var copy : draft.copies()) {
            if ((copy.kind() == FeedbackCopyKind.LINE_NOTE || copy.kind() == FeedbackCopyKind.FILE_NOTE)
                    && !descriptor.copyCapabilities().contains(CopyCapability.LINE_NOTE))
                throw conflict("This item does not support anchored feedback.");
            String words = clean(copy.body());
            if (copy.kind() != FeedbackCopyKind.SUMMARY && words == null) continue;
            if (copy.kind() == FeedbackCopyKind.SUMMARY && body == null) continue;
            planned.add(new FeedbackCopyInput(
                    copy.id(),
                    copy.kind(),
                    copy.position(),
                    words,
                    copy.path(),
                    copy.startLine(),
                    copy.endLine(),
                    copy.side(),
                    copy.writeKey()));
        }
        // The removal of a mark makes the feedback ready that names the mark, also without a text. So feedback that
        // was withheld before keeps its own reason here. Every other reason of the server replaces it.
        if (draft.state() == FeedbackState.WITHHELD && reason == FeedbackStopReason.RESULT_MARKED_INCORRECT)
            reason = draft.stopReason();
        if (reason == null && (body == null || notesReply) && planned.stream().noneMatch(copy -> copy.body() != null))
            reason = FeedbackStopReason.EMPTY_AFTER_SANITIZE;
        return new Preparation(
                new FeedbackDraft(
                        draft.id(),
                        draft.workspaceId(),
                        draft.reviewId(),
                        draft.destination() == FeedbackDestination.PRACTICE_PAGE
                                ? null
                                : snapshot.item().itemId(),
                        draft.developerId(),
                        draft.destination(),
                        reason == null ? draft.state() : FeedbackState.WITHHELD,
                        reason,
                        body,
                        withSupport(draft.basis(), ids, support),
                        planned,
                        draft.checks(),
                        draft.composition(),
                        null,
                        draft.model(),
                        draft.copiedPeople()),
                replacesId);
    }

    private static List<FeedbackBasisInput> withSupport(
            List<FeedbackBasisInput> basis, List<UUID> cited, List<Result> support) {
        var known = new HashSet<>(cited);
        var edges = new ArrayList<>(basis);
        int ordinal = edges.stream().mapToInt(FeedbackBasisInput::ordinal).max().orElse(-1) + 1;
        for (var result : support) {
            if (known.add(result.getId())) edges.add(new FeedbackBasisInput(result.getId(), null, ordinal++));
        }
        return List.copyOf(edges);
    }

    /** What a mark or an end of a result gives as the reason, or null when the result has neither. */
    private static @Nullable FeedbackStopReason fall(Results.@Nullable Held held) {
        return switch (held) {
            case Results.Held.MarkedIncorrect _ -> FeedbackStopReason.RESULT_MARKED_INCORRECT;
            case Results.Held.Ended end ->
                FeedbackStopReason.versionChange(end.reason() == ResultEndReason.WORK_CHANGED, false);
            case null, default -> null;
        };
    }

    /**
     * Whether the decision has no other reason than the support that the selection found. A cited result that fell is
     * missing there, so its fall is the reason, and not the support.
     */
    private static boolean lacksSupport(PracticePageDecision decision, List<Result> support) {
        return switch (decision) {
            case ADMIT, NO_EVIDENCE, UNCORROBORATED -> true;
            // With support, it says that the previous card is too recent.
            case RECENTLY_SURFACED -> support.isEmpty();
            case FEEDBACK_OFF, GATE_REFUSED, BACKFILL_HELD, UNATTRIBUTABLE_SUBJECT -> false;
        };
    }

    /**
     * The support of a new practice-page piece, as {@link PracticePageSupportReader} selected it {@code at} that time.
     *
     * @param leftOut the results that the draft cites and the selection does not have
     */
    public record Card(
            PracticePageSupportReader.Selection selection,
            List<UUID> resultIds,
            List<ResultFacts> leftOut,
            Instant at) {}

    public record Proposal(FeedbackDraft draft, Optional<Card> card) {}

    /** A stored piece keeps the support that it was written with. */
    public Proposal proposal(FeedbackDraft draft, boolean stored) {
        return new Proposal(draft, stored ? Optional.empty() : card(draft));
    }

    /** Holds each cited result and the results used to decide whether a practice card may appear. */
    public Map<UUID, Results.Held> hold(long workspaceId, List<Proposal> proposals) {
        var cited = new HashSet<UUID>();
        for (var proposal : proposals) {
            proposal.draft().basis().forEach(input -> cited.add(input.resultId()));
            proposal.card().ifPresent(card -> cited.addAll(card.resultIds()));
        }
        return holds.hold(workspaceId, cited);
    }

    /** Empty when the draft cites no result of its own review, which {@link #prepare} then refuses. */
    private Optional<Card> card(FeedbackDraft draft) {
        if (draft.destination() != FeedbackDestination.PRACTICE_PAGE) return Optional.empty();
        var cited = draft.basis().stream()
                .map(FeedbackBasisInput::resultId)
                .distinct()
                .toList();
        var citedFacts = facts.facts(draft.workspaceId(), cited);
        return citedFacts.stream()
                .filter(result -> result.reviewId().equals(draft.reviewId()))
                .findFirst()
                .map(primary -> {
                    var now = clock.instant();
                    var selection = pageSupport.select(
                            draft.workspaceId(),
                            draft.developerId(),
                            primary.practiceId(),
                            draft.reviewId(),
                            now,
                            null);
                    var selectedIds =
                            selection.evidence().stream().map(Result::getId).toList();
                    return new Card(
                            selection,
                            selectedIds,
                            citedFacts.stream()
                                    .filter(result -> !selectedIds.contains(result.id()))
                                    .toList(),
                            now);
                });
    }

    public void recorded(Preparation preparation, Feedback row) {
        if (preparation.replacesId() != null
                && row.getState() == FeedbackState.READY
                && !replacements.replaceOpen(row.getWorkspaceId(), preparation.replacesId(), row.getId()))
            throw conflict("The queued feedback could not be replaced.");
    }

    private static @Nullable String clean(@Nullable String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
