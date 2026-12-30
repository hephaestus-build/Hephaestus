package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyInput;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.OnWorkCopyDeadline;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.WorkflowFeedbackPreparation;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackBasisInput;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultAccepted;
import de.tum.cit.aet.hephaestus.reviews.spi.Results;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.work.contract.ItemOrigins;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

@Service
@Transactional
@RequiredArgsConstructor
@ConditionalOnServerRole
public class WorkflowFeedbackStore {
    private static final int MAX_REVIEW_CHECK_BYTES = 65_536;
    private final FeedbackRepository feedback;
    private final FeedbackBasisRepository basis;
    private final FeedbackCopyRepository copies;
    private final ResultRepository results;
    private final ProblemRepository problems;
    private final ReviewRepository reviews;
    private final Clock clock;
    private final Removals removals;
    private final WorkflowFeedbackPreparation preparation;
    private final FeedbackLedgerRecorder ledger;
    private final FeedbackDeliveryPolicy policy;

    /** Records the feedback, its sources and its delivery work in the caller's transaction. */
    public void write(long workspaceId, UUID reviewId, List<FeedbackDraft> drafts) {
        store(workspaceId, reviewId, drafts, false);
    }

    /** The caller holds the audience and the accepted result through this write and its Delivery actions. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void accepted(ResultAccepted event, long item, String page, @Nullable String comment) {
        long workspace = event.workspaceId();
        long account = event.accountId();
        var review = event.reviewId();
        var basis = List.of(new FeedbackBasisInput(event.resultId(), null, 0));
        var pieces = new ArrayList<FeedbackDraft>();
        if (comment != null
                && feedback.findByWorkspaceIdAndReviewIdOrderByCreatedAtAscIdAsc(workspace, review).stream()
                        .noneMatch(row -> row.getDestination() == FeedbackDestination.ON_WORK)) {
            var id = FeedbackIds.onWork(workspace, review, account);
            var copy = FeedbackIds.copy(id, FeedbackCopyKind.SUMMARY, 0);
            pieces.add(new FeedbackDraft(
                    id,
                    workspace,
                    review,
                    item,
                    account,
                    FeedbackDestination.ON_WORK,
                    FeedbackState.READY,
                    null,
                    comment,
                    basis,
                    List.of(new FeedbackCopyInput(
                            copy, FeedbackCopyKind.SUMMARY, 0, null, null, null, null, null, copy.toString())),
                    Map.of(),
                    null,
                    null));
        }
        pieces.add(new FeedbackDraft(
                FeedbackIds.practicePage(workspace, review, account, event.resultId()),
                workspace,
                review,
                null,
                account,
                FeedbackDestination.PRACTICE_PAGE,
                FeedbackState.READY,
                null,
                page,
                basis,
                List.of(),
                Map.of(),
                null,
                null));
        store(workspace, review, pieces, true);
    }

    private void store(long workspaceId, UUID reviewId, List<FeedbackDraft> drafts, boolean accepted) {
        if (workspaceId <= 0
                || drafts.stream()
                        .anyMatch(draft -> draft.workspaceId() != workspaceId
                                || !draft.reviewId().equals(reviewId)
                                || draft.destination() == FeedbackDestination.CONVERSATION)
                || drafts.stream().map(FeedbackDraft::id).distinct().count() != drafts.size())
            throw new IllegalArgumentException("Feedback needs one review and distinct work or page destinations.");
        var review = reviews.lockByIdAndWorkspaceId(reviewId, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Review", reviewId.toString()));
        if (review.getKind() != ReviewKind.ITEM) throw conflict("A scan cannot prepare developer feedback.");
        if (!accepted
                && review.getStatus() != ReviewStatus.RUNNING
                && drafts.stream()
                        .anyMatch(draft -> feedback.findByIdAndWorkspaceId(draft.id(), workspaceId)
                                .isEmpty())) throw conflict("This review is no longer running.");
        var proposals = drafts.stream()
                .map(draft -> preparation.proposal(
                        draft,
                        feedback.findByIdAndWorkspaceId(draft.id(), workspaceId).isPresent()))
                .toList();
        var itemId = review.getItemId();
        for (var selected : proposals) {
            var proposal = selected.draft();
            if (proposal.destination() == FeedbackDestination.ON_WORK && !Objects.equals(proposal.itemId(), itemId))
                throw conflict("The feedback must address this review's item.");
        }
        var origin = ledger.origin(workspaceId, itemId, drafts);
        // Keep the review and the results ahead of the feedback rows in the eraser's lock order.
        var held = preparation.hold(workspaceId, proposals);
        Instant acceptedAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
        var copied = ledger.copiedPeople(drafts);
        for (int i = 0; i < proposals.size(); i++)
            writePiece(review, origin, proposals.get(i), held, copied.get(i), acceptedAt);
        // Delivery can withhold a piece, so record the state after the delivery policy runs.
        ledger.recordForReview(workspaceId, reviewId, drafts);
    }

    private static void appendComposition(ObjectNode checks, FeedbackDraft proposal) {
        if (proposal.composition() == null) return;
        var compositions = checks.withObject("feedbackComposition");
        var incoming = new JsonMapper().valueToTree(proposal.composition());
        var retained = compositions.path(proposal.id().toString());
        if (!retained.isMissingNode() && !retained.equals(incoming))
            throw conflict("The prepared composition support and quiet decisions are immutable.");
        compositions.set(proposal.id().toString(), incoming);
        if (checks.toString().getBytes(StandardCharsets.UTF_8).length > MAX_REVIEW_CHECK_BYTES) {
            String detail = "Composition history exceeds the review checks limit.";
            throw conflict(detail);
        }
    }

    private void writePiece(
            Review review,
            ItemOrigins.@Nullable Origin origin,
            WorkflowFeedbackPreparation.Proposal selected,
            Map<UUID, Results.Held> held,
            FeedbackCopiedIdentities.CopiedPeople copied,
            Instant preparedAt) {
        var proposal = selected.draft();
        var existing = feedback.findByIdAndWorkspaceId(proposal.id(), proposal.workspaceId());
        if (proposal.composition() != null) {
            var checks = (ObjectNode) review.getChecks().deepCopy();
            appendComposition(checks, proposal);
            review.setChecks(checks);
            reviews.saveAndFlush(review);
        }
        if (proposal.developerId() <= 0 || proposal.workspaceId() <= 0)
            throw new IllegalArgumentException("Feedback needs positive workspace and developer ids.");
        if (proposal.state() != FeedbackState.READY && proposal.state() != FeedbackState.WITHHELD)
            throw new IllegalArgumentException("Preparation cannot claim a provider write.");
        if (proposal.state() == FeedbackState.WITHHELD && proposal.stopReason() == null)
            throw new IllegalArgumentException("Withheld feedback needs a reason.");
        if (proposal.basis().isEmpty()) throw new IllegalArgumentException("Feedback needs an admitted result basis.");
        var prepared = preparation.prepare(selected, held, existing);
        var draft = prepared.draft();
        if (draft.state() != FeedbackState.WITHHELD
                && (draft.body() == null && draft.copies().isEmpty()))
            throw new IllegalArgumentException("Prepared feedback needs its body and result basis.");
        var support = results.findByWorkspaceIdAndIdIn(
                draft.workspaceId(),
                draft.basis().stream()
                        .map(FeedbackBasisInput::resultId)
                        .distinct()
                        .toList());
        var byId = support.stream().collect(Collectors.toMap(Result::getId, r -> r));
        var edges = draft.basis().stream()
                .map(input -> {
                    var result = byId.get(input.resultId());
                    if (result == null) throw conflict("A result that this feedback rests on does not exist.");
                    if (!Objects.equals(result.getDeveloperId(), draft.developerId()))
                        throw conflict("Feedback basis belongs to another developer.");
                    UUID problemId = input.problemId();
                    if (problemId != null
                            && problems.findByIdAndWorkspaceId(problemId, draft.workspaceId())
                                    .filter(problem -> problem.getResultId().equals(result.getId()))
                                    .isEmpty()) throw conflict("A cited problem does not belong to the result.");
                    if (input.ordinal() < 0) throw new IllegalArgumentException("Basis order must be nonnegative.");
                    return TextSource.builder()
                            .id(FeedbackIds.basis(draft.id(), input.resultId(), problemId))
                            .workspaceId(draft.workspaceId())
                            .feedbackId(draft.id())
                            .resultId(input.resultId())
                            .problemId(problemId)
                            .developerId(draft.developerId())
                            .ordinal(input.ordinal())
                            .build();
                })
                .toList();
        var planned =
                draft.copies().stream().map(input -> planned(draft, input)).toList();
        if (planned.stream().map(FeedbackCopy::getPosition).distinct().count() != planned.size()
                || edges.stream().map(TextSource::getId).distinct().count() != edges.size())
            throw new IllegalArgumentException("Feedback references must be distinct.");
        if (draft.destination() == FeedbackDestination.PRACTICE_PAGE && !planned.isEmpty())
            throw new IllegalArgumentException("Practice-page feedback has no physical copy.");
        if (draft.destination() == FeedbackDestination.ON_WORK) {
            long summaries = planned.stream()
                    .filter(c -> c.getKind() == FeedbackCopyKind.SUMMARY)
                    .count();
            if (planned.stream().anyMatch(c -> c.getKind() == FeedbackCopyKind.CHAT_TURN)
                    || summaries > 1
                    || (draft.state() != FeedbackState.WITHHELD && (draft.body() != null) != (summaries == 1)))
                throw new IllegalArgumentException("On-work copies must match their summary and anchored text.");
        }
        var composition = JsonNodeFactory.instance.objectNode();
        var source = draft.itemId() == null ? null : origin;
        var row = Feedback.builder()
                .id(draft.id())
                .workspaceId(draft.workspaceId())
                .reviewId(draft.reviewId())
                .itemId(draft.itemId())
                .itemKind(source == null ? null : source.kind())
                .itemTool(source == null ? null : source.tool())
                .developerId(draft.developerId())
                .destination(draft.destination())
                .state(draft.state())
                .stopReason(draft.stopReason())
                .body(draft.body())
                .checks(Map.copyOf(draft.checks()))
                .composition(composition)
                .createdAt(preparedAt)
                .build();
        if (!removals.holdForAccount(draft.developerId(), Removals.AccountWrite.CONTENT))
            throw conflict("Recipient processing is suppressed.");
        if (existing.isPresent()) {
            if (!sameContent(
                    existing.get(),
                    row,
                    edges,
                    planned,
                    basis.findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(draft.workspaceId(), draft.id()),
                    copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(draft.workspaceId(), draft.id())))
                throw conflict("This feedback id already has different content.");
            return;
        }
        ledger.record(row, edges, planned, draft.model(), copied, preparedAt);
        policy.prepared(
                row,
                copyDeadline(review, preparedAt),
                edges.stream()
                        .map(edge -> Objects.requireNonNull(held.get(edge.getResultId())))
                        .toList());
        preparation.recorded(
                prepared,
                feedback.findByIdAndWorkspaceId(draft.id(), draft.workspaceId()).orElseThrow());
    }

    /** The copy deadline starts at preparation or at an earlier seal. */
    private static Instant copyDeadline(Review review, Instant preparedAt) {
        Instant sealedAt = review.getSealedAt();
        return OnWorkCopyDeadline.of(sealedAt != null && sealedAt.isBefore(preparedAt) ? sealedAt : preparedAt);
    }

    private FeedbackCopy planned(FeedbackDraft draft, FeedbackCopyInput input) {
        var reason = draft.state() == FeedbackState.WITHHELD ? draft.stopReason() : null;
        if (!input.id().equals(FeedbackIds.copy(draft.id(), input.kind(), input.position()))
                || !input.writeKey().equals(input.id().toString()))
            throw new IllegalArgumentException("Copy identity must match its prepared position.");
        if (input.kind() == FeedbackCopyKind.SUMMARY && input.body() != null)
            throw new IllegalArgumentException("The summary body belongs to the feedback.");
        boolean anchored = input.kind() == FeedbackCopyKind.LINE_NOTE || input.kind() == FeedbackCopyKind.FILE_NOTE;
        if (input.position() < 0
                || (anchored
                        && (input.body() == null
                                || input.body().isBlank()
                                || input.path() == null
                                || input.path().isBlank())))
            throw new IllegalArgumentException("An anchored copy needs its original words and path.");
        if (anchored != (input.path() != null)
                || (!anchored && (input.startLine() != null || input.endLine() != null || input.side() != null)))
            throw new IllegalArgumentException("Copy coordinates must match its form.");
        if ((input.startLine() != null
                        && (input.startLine() <= 0 || input.endLine() == null || input.endLine() < input.startLine()))
                || (input.startLine() == null && input.endLine() != null)
                || (input.kind() == FeedbackCopyKind.LINE_NOTE && input.startLine() == null))
            throw new IllegalArgumentException("Copy line range is invalid.");
        return FeedbackCopy.builder()
                .id(input.id())
                .workspaceId(draft.workspaceId())
                .feedbackId(draft.id())
                .kind(input.kind())
                .position(input.position())
                .body(input.body())
                .path(input.path())
                .startLine(input.startLine())
                .endLine(input.endLine())
                .side(input.side())
                .state(reason == null ? FeedbackCopyState.PLANNED : FeedbackCopyState.WITHHELD)
                .stopReason(reason)
                .writeKey(input.writeKey())
                .createdAt(clock.instant())
                .build();
    }

    private static ResponseStatusException conflict(String detail) {
        return new ResponseStatusException(HttpStatus.CONFLICT, detail);
    }

    private record BasisContent(UUID resultId, @Nullable UUID problemId, int ordinal) {}

    private record CopyContent(
            UUID id,
            int position,
            @Nullable String body,
            @Nullable String path,
            @Nullable Integer startLine,
            @Nullable Integer endLine,
            @Nullable CitationSide side,
            @Nullable String writeKey) {}

    private static List<BasisContent> basisContent(List<TextSource> edges) {
        return edges.stream()
                .sorted(Comparator.comparingInt(TextSource::getOrdinal)
                        .thenComparing(edge -> edge.getId().toString()))
                .map(edge -> new BasisContent(edge.getResultId(), edge.getProblemId(), edge.getOrdinal()))
                .toList();
    }

    private static List<CopyContent> copyContent(List<FeedbackCopy> copies) {
        return copies.stream()
                .sorted(Comparator.comparingInt(FeedbackCopy::getPosition))
                .map(copy -> new CopyContent(
                        copy.getId(),
                        copy.getPosition(),
                        copy.getBody(),
                        copy.getPath(),
                        copy.getStartLine(),
                        copy.getEndLine(),
                        copy.getSide(),
                        copy.getWriteKey()))
                .toList();
    }

    private static boolean sameContent(
            Feedback stored,
            Feedback incoming,
            List<TextSource> incomingBasis,
            List<FeedbackCopy> incomingCopies,
            List<TextSource> storedBasis,
            List<FeedbackCopy> storedCopies) {
        return stored.getWorkspaceId() == incoming.getWorkspaceId()
                && stored.getReviewId().equals(incoming.getReviewId())
                && Objects.equals(stored.getItemId(), incoming.getItemId())
                && stored.getDeveloperId() == incoming.getDeveloperId()
                && stored.getDestination() == incoming.getDestination()
                && Objects.equals(stored.getBody(), incoming.getBody())
                && basisContent(incomingBasis).equals(basisContent(storedBasis))
                && copyContent(incomingCopies).equals(copyContent(storedCopies));
    }
}
