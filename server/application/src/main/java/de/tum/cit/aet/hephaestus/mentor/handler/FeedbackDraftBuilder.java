package de.tum.cit.aet.hephaestus.mentor.handler;

import de.tum.cit.aet.hephaestus.delivery.spi.CommentAnchor;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyInput;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentor.feedback.CommentSides;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.ComposedFeedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.FeedbackTextPolicy;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.FeedbackTextRefusedException;
import de.tum.cit.aet.hephaestus.mentor.handler.composition.FeedbackPackage;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackBasisInput;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.handler.AdmissionConflictException;
import de.tum.cit.aet.hephaestus.reviews.handler.SealedAdmissions;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryEntry;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Allocates drafts only from this attempt's admitted results, verified anchors and permitted text. */
public final class FeedbackDraftBuilder {
    private static final Logger log = LoggerFactory.getLogger(FeedbackDraftBuilder.class);

    private FeedbackDraftBuilder() {}

    /**
     * @param publicResults the admitted results that may speak on the work: only their quotes supply a link, and only
     *     their quotes and words a number, to a text there, so that no text on the work shows what a private result found
     */
    public static List<FeedbackDraft> build(
            ReviewJob job,
            FeedbackPackage request,
            List<AdmittedResultSnapshot> admitted,
            Set<UUID> publicResults,
            List<ResultHistoryEntry> historical,
            Map<ComposedFeedback.Anchor, CommentAnchor> anchors) {
        return build(
                new Source(
                        job.getId(),
                        job.getWorkspaceId(),
                        job.getReviewId(),
                        job.getInput().itemId(),
                        SealedAdmissions.composerModel(job)),
                request,
                admitted,
                publicResults,
                historical,
                anchors);
    }

    public static List<FeedbackDraft> build(
            Source job,
            FeedbackPackage request,
            List<AdmittedResultSnapshot> admitted,
            Set<UUID> publicResults,
            List<ResultHistoryEntry> historical,
            Map<ComposedFeedback.Anchor, CommentAnchor> anchors) {
        var allowedResults = Set.copyOf(request.basisResultIds());
        @Nullable String publicationContext = request.publicComposition() ? request.publicationContext() : null;
        var byId = admitted.stream().collect(Collectors.toMap(AdmittedResultSnapshot::id, Function.identity()));
        var historyById =
                historical.stream().collect(Collectors.toMap(ResultHistoryEntry::resultId, Function.identity()));
        var privateTexts = new FeedbackTextPolicy(admitted);
        var publicTexts = new FeedbackTextPolicy(admitted.stream()
                .filter(row -> publicResults.contains(row.id()))
                .toList());
        var drafts = new ArrayList<FeedbackDraft>();
        for (var piece : request.composition()) {
            if (!allowedResults.containsAll(piece.resultIds())) throw new AdmissionConflictException();
            var texts = piece.destination() == FeedbackDestination.ON_WORK ? publicTexts : privateTexts;
            var refusal = texts.refusal(piece, verifiedCounts(piece, byId, historical));
            if (refusal != null) {
                log.info(
                        "Refused composed {} feedback of review job {}: {} in {}",
                        piece.destination(),
                        job.jobId(),
                        refusal.rule(),
                        refusal.field());
                // The model has only a few tries for the package, so it learns of every refused piece at once.
                var corrections = new ArrayList<String>();
                for (var other : request.composition()) {
                    var policy = other.destination() == FeedbackDestination.ON_WORK ? publicTexts : privateTexts;
                    var refused = policy.refusal(other, verifiedCounts(other, byId, historical));
                    if (refused == null) continue;
                    // A title that repeats a credential names no card, because the correction would repeat it too.
                    var card = request.composition().size() == 1
                                    || (refused.kind() != null
                                            && refused.field().equals("page.title"))
                            ? null
                            : other.page();
                    corrections.add(
                            card == null
                                    ? refused.correction()
                                    : "Card \"" + card.title() + "\": " + refused.correction());
                }
                throw new FeedbackTextRefusedException(
                        piece.destination(),
                        new FeedbackTextPolicy.Refusal(
                                refusal.rule(), refusal.field(), refusal.kind(), String.join(" ", corrections)));
            }
            var support = piece.resultIds().stream()
                    .filter(byId::containsKey)
                    .map(id -> Objects.requireNonNull(byId.get(id)))
                    .toList();
            if (support.isEmpty()) throw new AdmissionConflictException();
            var prior = piece.resultIds().stream()
                    .filter(id -> !byId.containsKey(id))
                    .map(id -> Objects.requireNonNull(historyById.get(id)))
                    .toList();
            if ((!prior.isEmpty() && piece.destination() != FeedbackDestination.PRACTICE_PAGE)
                    || (!piece.notes().isEmpty() && piece.destination() != FeedbackDestination.ON_WORK))
                throw new AdmissionConflictException();
            Long developer = support.getFirst().candidate().developerId();
            if (developer == null
                    || support.stream()
                            .anyMatch(row -> !developer.equals(row.candidate().developerId()))) {
                throw new AdmissionConflictException();
            }
            if (prior.stream()
                            .anyMatch(row -> !developer.equals(row.developerAccountId())
                                    || row.practiceId()
                                            != support.getFirst().candidate().practiceId())
                    || (piece.destination() == FeedbackDestination.PRACTICE_PAGE
                            && support.stream()
                                    .anyMatch(row -> row.candidate().practiceId()
                                            != support.getFirst().candidate().practiceId())))
                throw new AdmissionConflictException();
            UUID first = support.getFirst().id();
            UUID id = piece.withheldReason() != null
                    ? FeedbackIds.withheld(job.workspaceId(), job.reviewId(), developer, piece.destination(), first)
                    : switch (piece.destination()) {
                        case ON_WORK -> FeedbackIds.onWork(job.workspaceId(), job.reviewId(), developer);
                        case PRACTICE_PAGE ->
                            FeedbackIds.practicePage(job.workspaceId(), job.reviewId(), developer, first);
                        case CONVERSATION ->
                            FeedbackIds.conversation(job.workspaceId(), job.reviewId(), developer, piece.resultIds());
                    };
            var trace = piece.trace()
                    .withPublicationContext(
                            piece.destination() == FeedbackDestination.ON_WORK ? publicationContext : null);
            var allRefs = new ArrayList<FeedbackCompositionTrace.Support>();
            trace.copies().forEach(copy -> allRefs.addAll(copy.basedOn()));
            trace.withheld().forEach(decision -> allRefs.addAll(decision.basedOn()));
            if (!Set.copyOf(piece.resultIds())
                    .equals(allRefs.stream()
                            .map(FeedbackCompositionTrace.Support::resultId)
                            .collect(Collectors.toSet()))) throw new AdmissionConflictException();
            for (var ref : allRefs) {
                if (ref.problemId() != null
                        && (byId.get(ref.resultId()) == null
                                || byId.get(ref.resultId()).problems().stream()
                                        .noneMatch(problem -> problem.id().equals(ref.problemId()))))
                    throw new AdmissionConflictException();
            }
            var communicated = trace.copies().stream()
                    .flatMap(copy -> copy.basedOn().stream())
                    .distinct()
                    .toList();
            var retained = communicated.isEmpty() ? allRefs.stream().distinct().toList() : communicated;
            if (piece.destination() == FeedbackDestination.ON_WORK && piece.withheldReason() != null)
                // A quiet review keeps basis edges in admission order, independent of how each result closed.
                retained = piece.resultIds().stream()
                        .flatMap(resultId -> allRefs.stream()
                                .filter(ref -> resultId.equals(ref.resultId()))
                                .distinct())
                        .toList();
            var basis = new ArrayList<FeedbackBasisInput>();
            for (var ref : retained) basis.add(new FeedbackBasisInput(ref.resultId(), ref.problemId(), basis.size()));
            var copies = new ArrayList<FeedbackCopyInput>();
            if (piece.destination() == FeedbackDestination.CONVERSATION) {
                copies.add(copy(id, FeedbackCopyKind.CHAT_TURN, 0, null, null));
            } else if (piece.destination() == FeedbackDestination.ON_WORK) {
                if (piece.summary() != null) copies.add(copy(id, FeedbackCopyKind.SUMMARY, 0, null, null));
                for (var note : piece.notes()) {
                    var anchor = anchors.get(new ComposedFeedback.Anchor(note.problemId(), note.citationIndex()));
                    if (anchor == null) throw new AdmissionConflictException();

                    copies.add(copy(id, FeedbackCopyKind.LINE_NOTE, copies.size(), note.body(), anchor));
                }
            }
            if (piece.withheldReason() == null) {
                if (piece.destination() == FeedbackDestination.PRACTICE_PAGE) {
                    if (trace.copies().size() != 1
                            || trace.copies().getFirst().kind() != FeedbackCopyKind.SUMMARY
                            || trace.copies().getFirst().position() != 0) throw new AdmissionConflictException();
                } else if (copies.size() != trace.copies().size()) throw new AdmissionConflictException();
                for (var planned : copies) {
                    var exact = trace.copies().stream()
                            .filter(copy -> copy.kind() == planned.kind() && copy.position() == planned.position())
                            .findFirst()
                            .orElseThrow(AdmissionConflictException::new);
                    if (exact.basedOn().isEmpty()) throw new AdmissionConflictException();
                    if (planned.kind() == FeedbackCopyKind.LINE_NOTE) {
                        var note = piece.notes().get(planned.position() - (piece.summary() == null ? 0 : 1));
                        if (exact.basedOn().stream()
                                .noneMatch(ref -> note.problemId().equals(ref.problemId())))
                            throw new AdmissionConflictException();
                    }
                }
            } else if (!trace.copies().isEmpty()) throw new AdmissionConflictException();
            if (drafts.stream().anyMatch(draft -> draft.id().equals(id))) throw new AdmissionConflictException();
            drafts.add(new FeedbackDraft(
                    id,
                    job.workspaceId(),
                    job.reviewId(),
                    piece.destination() == FeedbackDestination.PRACTICE_PAGE ? null : job.itemId(),
                    developer,
                    piece.destination(),
                    piece.withheldReason() == null ? FeedbackState.READY : FeedbackState.WITHHELD,
                    piece.withheldReason(),
                    piece.summary(),
                    basis,
                    copies,
                    Map.of(),
                    trace,
                    piece.page() == null
                            ? null
                            : new FeedbackDraft.Page(
                                    piece.page().title(),
                                    piece.page().body(),
                                    piece.page().nextStep(),
                                    historyById.keySet()),
                    job.composerModel(),
                    null));
        }
        return List.copyOf(drafts);
    }

    /**
     * The sealed job that the drafts come from, as values.
     *
     * @param itemId the reviewed item, which every draft but a practice page's names
     * @param composerModel the model that the job froze at admission ({@link SealedAdmissions#composerModel})
     */
    public record Source(
            UUID jobId,
            long workspaceId,
            UUID reviewId,
            long itemId,
            @Nullable String composerModel) {}

    private static FeedbackCopyInput copy(
            UUID feedbackId,
            FeedbackCopyKind kind,
            int position,
            @Nullable String body,
            @Nullable CommentAnchor anchor) {
        UUID id = FeedbackIds.copy(feedbackId, kind, position);
        return new FeedbackCopyInput(
                id,
                kind,
                position,
                body,
                anchor == null ? null : anchor.path(),
                anchor == null ? null : anchor.startLine(),
                anchor == null ? null : anchor.endLine(),
                anchor == null ? null : CommentSides.forCitation(anchor.side()),
                id.toString());
    }

    /**
     * The count that the server verified for a piece: the distinct items that a practice page pattern spans. They are
     * the items of the piece's admitted rows and of the support history of the same practice and developer, because a
     * card cites only this run's result. No other destination states such a count.
     */
    private static Set<String> verifiedCounts(
            ComposedFeedback piece, Map<UUID, AdmittedResultSnapshot> admitted, List<ResultHistoryEntry> history) {
        if (piece.destination() != FeedbackDestination.PRACTICE_PAGE) return Set.of();
        var rows = piece.resultIds().stream()
                .map(admitted::get)
                .filter(Objects::nonNull)
                .toList();
        if (rows.isEmpty()) return Set.of();
        long practice = rows.getFirst().candidate().practiceId();
        Long developer = rows.getFirst().candidate().developerId();
        var items = new HashSet<Long>();
        rows.forEach(row -> items.add(row.candidate().itemId()));
        history.stream()
                .filter(entry ->
                        entry.practiceId() == practice && Objects.equals(entry.developerAccountId(), developer))
                .forEach(entry -> items.add(entry.itemId()));
        return Set.of(Integer.toString(items.size()));
    }
}
