package de.tum.cit.aet.hephaestus.mentor.feedback.delivery;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyInput;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentor.feedback.DeveloperTextSanitizer;
import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackBasisRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackSupersession;
import de.tum.cit.aet.hephaestus.mentor.feedback.PracticePageFeedbackBody;
import de.tum.cit.aet.hephaestus.mentor.feedback.TextSource;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.ComposedFeedback;
import de.tum.cit.aet.hephaestus.mentor.spi.ConversationDecision;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackBasisInput;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStore.PageAnswerWindow;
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
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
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
import java.util.Set;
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
public class FeedbackPreparationService {
    private final ReviewSnapshotQuery reviews;
    private final ResultRepository results;
    private final ResultFactsQuery facts;
    private final Results holds;
    private final FeedbackBasisRepository basis;
    private final ItemDescriptorRegistry catalog;
    private final Clock clock;
    private final Practices practices;
    private final RepeatedSummaryCheck repeated;
    private final FeedbackSupersession replacements;
    private final PracticePageSupportReader pageSupport;
    private final FeedbackCompositionContextService composition;

    public record Preparation(FeedbackDraft draft, @Nullable UUID replacesId, List<Integer> omittedEvidenceOrdinals) {}

    public Preparation prepare(FeedbackDraft draft, Optional<Feedback> existing) {
        return prepare(draft, existing, false);
    }

    public Preparation prepare(FeedbackDraft draft, Optional<Feedback> existing, boolean repair) {
        return prepare(draft, existing, repair, null);
    }

    public Preparation prepare(
            FeedbackDraft draft, Optional<Feedback> existing, boolean repair, @Nullable PageAnswerWindow window) {
        var card = existing.isPresent() ? Optional.<Card>empty() : card(draft);
        return prepare(new Proposal(draft, Optional.empty(), card), Map.of(), existing, repair, window);
    }

    /** @param held what {@link #hold} answered. Empty for a check, which holds nothing and stores nothing. */
    public Preparation prepare(
            Proposal proposal,
            Map<UUID, Results.Held> held,
            Optional<Feedback> existing,
            boolean repair,
            @Nullable PageAnswerWindow window) {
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
                        || (draft.destination() != FeedbackDestination.PRACTICE_PAGE
                                && !row.getReviewId().equals(draft.reviewId()))))
            throw conflict("Composition must use this review's admitted results for one developer.");
        var primary = support.stream()
                .filter(row -> row.getReviewId().equals(draft.reviewId()))
                .findFirst()
                .orElseThrow();
        String body = clean(rendered);
        FeedbackStopReason reason = draft.stopReason();
        UUID replacesId = null;
        var trace = draft.composition();
        if (trace != null && trace.replacesId() != null) {
            if (draft.destination() != FeedbackDestination.CONVERSATION || trace.primaryResultId() == null)
                throw conflict("Only conversation feedback can replace a queued conversation concern.");
            var primaryResult = support.stream()
                    .filter(row -> row.getId().equals(trace.primaryResultId()))
                    .findFirst()
                    .orElseThrow(() -> conflict("Replacement needs its current primary practice."));
            if (existing.isEmpty()
                    && !replacements.canReplaceConversation(
                            draft.workspaceId(),
                            trace.replacesId(),
                            draft.developerId(),
                            primaryResult.getPracticeId()))
                throw conflict("The conversation target is no longer queued for this developer and practice.");
            replacesId = trace.replacesId();
        }
        if (draft.destination() == FeedbackDestination.PRACTICE_PAGE) {
            if (support.stream().anyMatch(row -> row.getPracticeId() != primary.getPracticeId()))
                throw conflict("A practice-page piece must address one practice.");
            if (existing.isPresent()) {
                var retainedIds =
                        basis
                                .findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(draft.workspaceId(), draft.id())
                                .stream()
                                .map(TextSource::getResultId)
                                .distinct()
                                .toList();
                if (support.stream()
                        .anyMatch(row ->
                                !row.getReviewId().equals(draft.reviewId()) && !retainedIds.contains(row.getId())))
                    throw conflict("A replay must use its retained historical basis.");
                var retainedRows = results.findByWorkspaceIdAndIdIn(draft.workspaceId(), retainedIds).stream()
                        .collect(Collectors.toMap(Result::getId, row -> row));
                support = retainedIds.stream()
                        .map(retainedRows::get)
                        .filter(Objects::nonNull)
                        .toList();
            } else {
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
                var decision = composition.pageDecision(primary, support, selection, card.at());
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
        if (draft.destination() == FeedbackDestination.CONVERSATION && existing.isEmpty()) {
            for (var result : support) {
                if (result.getOutcome() != ResultOutcome.NOT_MET)
                    throw conflict("Conversation feedback requires NOT_MET results.");
                var decision = composition.conversationDecision(snapshot, result);
                if (decision.decision() != ConversationDecision.ADMIT) {
                    reason = Objects.requireNonNull(decision.stopReason());
                    break;
                }
            }
            if (reason == null && replacesId == null)
                replacesId = proposal.queued()
                        .filter(queued -> replacements.canReplaceConversation(
                                draft.workspaceId(), queued.id(), draft.developerId(), queued.practiceId()))
                        .map(FeedbackSupersession.Queued::id)
                        .orElse(null);
        }
        // Two requested reviews can point to different notes with the same words.
        boolean notesReply = draft.destination() == FeedbackDestination.ON_WORK
                && ComposedFeedback.NOTES_REPLY.equals(body)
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
            if (!repair
                    && body != null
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
        var edges = withSupport(draft, ids, support);
        List<FeedbackCopyInput> planned = new ArrayList<>();
        for (var copy : draft.copies()) {
            if ((copy.kind() == FeedbackCopyKind.LINE_NOTE || copy.kind() == FeedbackCopyKind.FILE_NOTE)
                    && !descriptor.copyCapabilities().contains(CopyCapability.LINE_NOTE))
                throw conflict("This item does not support anchored feedback.");
            String words = clean(copy.body());
            if (copy.kind() != FeedbackCopyKind.SUMMARY && copy.kind() != FeedbackCopyKind.CHAT_TURN && words == null)
                continue;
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
        var omitted = window != null
                        && draft.destination() == FeedbackDestination.PRACTICE_PAGE
                        && existing.isEmpty()
                        && reason == null
                ? edges.stream()
                        .filter(edge -> !ids.contains(edge.resultId())
                                && !window.occurrenceIds().contains(edge.resultId()))
                        .map(FeedbackBasisInput::ordinal)
                        .toList()
                : List.<Integer>of();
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
                        edges,
                        planned,
                        draft.checks(),
                        draft.composition(),
                        null,
                        draft.model(),
                        draft.copiedPeople(),
                        draft.edit()),
                replacesId,
                omitted);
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

    /**
     * A draft with what its preparation adds to it: the queued piece that it replaces, and the support of a new
     * practice-page piece. Each is selected once, before the store holds the results of all of them in one statement.
     */
    public record Proposal(FeedbackDraft draft, Optional<FeedbackSupersession.Queued> queued, Optional<Card> card) {
        public Optional<UUID> replaced() {
            var trace = draft.composition();
            return trace != null && trace.replacesId() != null
                    ? Optional.of(trace.replacesId())
                    : queued.map(FeedbackSupersession.Queued::id);
        }
    }

    /** The proposal of {@code draft}. A {@code stored} piece keeps the support that it was stored with. */
    public Proposal proposal(FeedbackDraft draft, boolean stored) {
        return new Proposal(draft, queued(draft), stored ? Optional.empty() : card(draft));
    }

    /**
     * Holds, in one statement, every result that the drafts cite, that preparation adds to a practice-page piece, and
     * that a replaced conversation piece cites. A mark and an end wait for the hold, or it answers for them. It leaves
     * out what only a replaced practice-page piece cites.
     */
    public Map<UUID, Results.Held> hold(long workspaceId, List<Proposal> proposals) {
        return hold(workspaceId, proposals, Set.of());
    }

    /** Hold the whole call in the same order as the pieces that cite some of it. */
    public Map<UUID, Results.Held> hold(long workspaceId, List<Proposal> proposals, Set<UUID> read) {
        var cited = new HashSet<>(read);
        for (var proposal : proposals) {
            proposal.draft().basis().forEach(input -> cited.add(input.resultId()));
            proposal.card().ifPresent(card -> cited.addAll(card.resultIds()));
            proposal.replaced()
                    .ifPresent(replaced -> basis.findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(
                                    workspaceId, replaced)
                            .forEach(edge -> cited.add(edge.getResultId())));
        }
        var held = holds.hold(workspaceId, cited);
        for (var id : read) {
            var state = held.get(id);
            if (!(state instanceof Results.Held.Stands || state instanceof Results.Held.Ended))
                throw conflict("A source of this composition is no longer available.");
        }
        return held;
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

    /**
     * A practice keeps one queued conversation piece across reviews. The composer names the one it replaces, but its
     * page of the private history can end before an older queued piece, so the server looks for it itself.
     */
    private Optional<FeedbackSupersession.Queued> queued(FeedbackDraft draft) {
        var trace = draft.composition();
        if (draft.destination() != FeedbackDestination.CONVERSATION
                || draft.state() != FeedbackState.READY
                || trace == null
                || trace.replacesId() != null
                || trace.primaryResultId() == null) return Optional.empty();
        return replacements.queuedConversation(
                draft.workspaceId(), draft.developerId(), trace.primaryResultId(), draft.reviewId());
    }

    private static List<FeedbackBasisInput> withSupport(
            FeedbackDraft draft, List<UUID> explicit, List<Result> support) {
        var edges = new ArrayList<>(draft.basis());
        int ordinal = edges.stream().mapToInt(FeedbackBasisInput::ordinal).max().orElse(-1) + 1;
        for (var row : support)
            if (!explicit.contains(row.getId())) edges.add(new FeedbackBasisInput(row.getId(), null, ordinal++));
        return List.copyOf(edges);
    }

    public void recorded(Preparation preparation, Feedback row) {
        if (preparation.replacesId() != null
                && row.getState() == FeedbackState.READY
                && !replacements.replaceOpen(row.getWorkspaceId(), preparation.replacesId(), row.getId()))
            throw conflict("The queued feedback could not be replaced.");
    }

    private static @Nullable String clean(@Nullable String text) {
        if (text == null) return null;
        var sanitized = DeveloperTextSanitizer.sanitize(text);
        return sanitized.isBlank() ? null : sanitized;
    }

    private static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }
}
