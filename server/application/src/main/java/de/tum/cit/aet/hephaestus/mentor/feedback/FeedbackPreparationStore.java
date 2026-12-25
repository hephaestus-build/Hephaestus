package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackAnchor;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyInput;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.OnWorkCopyDeadline;
import de.tum.cit.aet.hephaestus.mentor.feedback.decision.FeedbackContentDigest;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.FeedbackPreparationService;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackBasisInput;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCompositionTrace;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStore.ChecksFull;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStore.PageAnswerWindow;
import de.tum.cit.aet.hephaestus.mentor.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.mentor.spi.PreparedFeedback;
import de.tum.cit.aet.hephaestus.mentor.spi.PreparedPackage;
import de.tum.cit.aet.hephaestus.mentor.spi.PreparedReviewOnWork;
import de.tum.cit.aet.hephaestus.mentor.spi.PreparedReviewQuery;
import de.tum.cit.aet.hephaestus.mentor.spi.PrivateFeedbackProgress;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackProducer;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.Results;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

@Service
@Transactional
@RequiredArgsConstructor
@ConditionalOnServerRole
public class FeedbackPreparationStore implements PreparedReviewQuery {
    private static final String PREPARATION_RECEIPTS = "feedbackPreparationReceipts";
    private static final int MAX_REVIEW_CHECK_BYTES = 65_536;
    private static final DateTimeFormatter RECEIPT_TIME =
            new DateTimeFormatterBuilder().appendInstant(6).toFormatter();
    // A package digest has 64 hexadecimal characters. This key stands in for a new receipt during check.
    private static final String CHECK_RECEIPT_KEY = "_".repeat(64);
    private final FeedbackRepository feedback;
    private final FeedbackBasisRepository basis;
    private final FeedbackCopyRepository copies;
    private final ResultRepository results;
    private final ProblemRepository problems;
    private final ReviewRepository reviews;
    private final Clock clock;
    private final Removals removals;
    private final FeedbackPreparationService preparation;
    private final FeedbackLedgerRecorder ledger;
    private final FeedbackCopiedIdentities identities;
    private final FeedbackContentDigest digests;
    private final FeedbackDeliveryPolicy policy;

    @Transactional(readOnly = true)
    public void checkPackage(
            long workspaceId, UUID reviewId, List<FeedbackDraft> drafts, @Nullable PageAnswerWindow window) {
        check(workspaceId, reviewId, drafts, false, window);
    }

    @Transactional(readOnly = true)
    public void checkRepair(long workspaceId, UUID reviewId, FeedbackDraft draft) {
        check(workspaceId, reviewId, List.of(draft), true, null);
    }

    private void check(
            long workspaceId,
            UUID reviewId,
            List<FeedbackDraft> drafts,
            boolean repair,
            @Nullable PageAnswerWindow window) {
        validateBatch(workspaceId, reviewId, drafts);
        var review = reviews.findByIdAndWorkspaceId(reviewId, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Review", reviewId.toString()));
        if (review.getKind() != ReviewKind.ITEM) throw conflict("A scan cannot publish developer feedback.");
        var checks = (ObjectNode) review.getChecks().deepCopy();
        var existingDigests = new ArrayList<String>();
        for (var draft : drafts) {
            var existing = feedback.findByIdAndWorkspaceId(draft.id(), workspaceId);
            if (!repair && review.getStatus() != ReviewStatus.RUNNING && existing.isEmpty())
                throw conflict("This review is no longer running.");
            appendComposition(checks, draft);
            if (existing.isPresent()) existingDigests.add(digests.current(workspaceId, draft.id()));
            // Builds and discards the rows that publication would write, so a check refuses what publication refuses.
            draft.copies().forEach(input -> planned(draft, input));
            var checked = preparation.prepare(draft, existing, repair, window);
            if (draft.state() != FeedbackState.WITHHELD && checked.draft().state() == FeedbackState.WITHHELD)
                throw conflict("This package is no longer publishable: "
                        + StaffStopReasons.shown(checked.draft().stopReason()));
        }
        String key = existingDigests.size() == drafts.size()
                ? digests.orderedPackageDigest(existingDigests)
                : CHECK_RECEIPT_KEY;
        appendReceipt(checks, key, clock.instant(), repair ? Mode.REPAIR : Mode.RUNNING, review.getStatus());
    }

    private static void validateBatch(long workspaceId, UUID reviewId, List<FeedbackDraft> drafts) {
        // Server withholdings are bounded by the review's eligible results. They share the composer's transaction.
        var authored = drafts.stream()
                .filter(draft -> draft.state() != FeedbackState.WITHHELD
                        || draft.stopReason() == FeedbackStopReason.COMPOSER_WITHHELD)
                .count();
        if (workspaceId <= 0
                || authored > OnWorkFeedback.MAX_DRAFTS
                || drafts.stream()
                        .anyMatch(draft -> draft.workspaceId() != workspaceId
                                || !draft.reviewId().equals(reviewId))
                || drafts.stream().map(FeedbackDraft::id).distinct().count() != drafts.size())
            throw new IllegalArgumentException("A package needs one workspace/review and distinct feedback ids.");
    }

    public PreparedPackage prepareAll(
            long workspaceId, UUID reviewId, List<FeedbackDraft> drafts, @Nullable PageAnswerWindow window) {
        return prepare(workspaceId, reviewId, drafts, Mode.RUNNING, window);
    }

    public PreparedPackage prepareRepair(long workspaceId, UUID reviewId, FeedbackDraft draft) {
        var mode = draft.edit() == null ? Mode.REPAIR : Mode.SEALED_REPAIR;
        return prepare(workspaceId, reviewId, List.of(draft), mode, null);
    }

    /**
     * The mentor's package for a review that its seal closed (ADR 0160): the review must be an item review pinned to the
     * mentor or to its work place, whose decision the mentor also makes, sealed, and complete or partial, and not {@link #superseded}. Everything else is as
     * for a running review, the copy deadline counted from the seal included. The same package replays its receipt.
     */
    public PreparedPackage prepareSealed(long workspaceId, UUID reviewId, List<FeedbackDraft> drafts) {
        // The cards of one package come from one read of the support.
        var window = drafts.stream()
                .flatMap(draft -> Stream.ofNullable(draft.page()))
                .findFirst()
                .map(page -> new PageAnswerWindow(page.occurrences()))
                .orElse(null);
        return prepare(workspaceId, reviewId, drafts, Mode.SEALED, window);
    }

    /** Whether newer sealed reviews of the review's item, not trials, measured each of its practices (RV3 V6). */
    public boolean superseded(long workspaceId, UUID reviewId) {
        return reviews.existNewerSealedReviewsOfEveryPractice(workspaceId, reviewId);
    }

    /** The review's status, read without a lock; empty when the review is gone. */
    public Optional<ReviewStatus> status(long workspaceId, UUID reviewId) {
        return reviews.findStatus(workspaceId, reviewId).map(ReviewStatus::valueOf);
    }

    /** Holds the review as preparation holds it, so a caller can take it before rows that preparation must follow. */
    public boolean hold(long workspaceId, UUID reviewId) {
        return reviews.lockByIdAndWorkspaceId(reviewId, workspaceId).isPresent();
    }

    private PreparedPackage prepare(
            long workspaceId, UUID reviewId, List<FeedbackDraft> drafts, Mode mode, @Nullable PageAnswerWindow window) {
        boolean repair = mode == Mode.REPAIR || mode == Mode.SEALED_REPAIR;
        boolean sealed = mode == Mode.SEALED || mode == Mode.SEALED_REPAIR;
        validateBatch(workspaceId, reviewId, drafts);
        var review = reviews.lockByIdAndWorkspaceId(reviewId, workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Review", reviewId.toString()));
        if (review.getKind() != ReviewKind.ITEM) throw conflict("A scan cannot prepare developer feedback.");
        if (sealed && !sealedForMentor(review))
            throw new FeedbackPreparationRefusal(
                    FeedbackPreparationRefusal.Reason.NOT_SEALED,
                    "Only a sealed review that the mentor decides takes this package.");
        if (sealed && superseded(workspaceId, reviewId))
            throw new FeedbackPreparationRefusal(
                    FeedbackPreparationRefusal.Reason.SUPERSEDED,
                    "Newer reviews of this work have sealed with each of its practices.");
        if (mode == Mode.RUNNING
                && review.getStatus() != ReviewStatus.RUNNING
                && drafts.stream()
                        .anyMatch(draft -> feedback.findByIdAndWorkspaceId(draft.id(), workspaceId)
                                .isEmpty())) throw conflict("This review is no longer running.");
        var proposals = drafts.stream()
                .map(draft -> preparation.proposal(
                        draft,
                        feedback.findByIdAndWorkspaceId(draft.id(), workspaceId).isPresent()))
                .toList();
        // An eraser locks the review, then the results in id order, then their feedback. This composer meets it at the
        // review or at a result, before either side holds a feedback row that the other wants.
        var read = window == null ? null : window.sources();
        var resultIds = new HashSet<UUID>();
        if (read != null) {
            resultIds.addAll(read.results());
            if (!read.feedback().isEmpty())
                basis.findReadRows(workspaceId, read.feedback()).forEach(row -> resultIds.add(row.resultId()));
        }
        var held = preparation.hold(workspaceId, proposals, resultIds);
        Instant acceptedAt = clock.instant().truncatedTo(ChronoUnit.MICROS);
        // Before any piece holds the recipient's identity. All pieces of a private call share one read.
        var copied = read != null && !drafts.isEmpty()
                ? Collections.nCopies(
                        drafts.size(),
                        identities.privateCall(
                                workspaceId, reviewId, drafts.getFirst().developerId(), read, resultIds))
                : drafts.stream()
                        .map(draft -> ledger.copiedPeople(
                                draft.workspaceId(),
                                draft.reviewId(),
                                draft.copiedPeople(),
                                draft.basis().stream()
                                        .map(FeedbackBasisInput::resultId)
                                        .distinct()
                                        .toList()))
                        .toList();
        var pieces = IntStream.range(0, drafts.size())
                .mapToObj(index ->
                        preparePiece(review, proposals.get(index), held, copied.get(index), acceptedAt, repair, window))
                .toList();
        String packageDigest = digests.orderedPackageDigest(
                pieces.stream().map(PreparedFeedback::packageDigest).toList());
        var checks = (ObjectNode) review.getChecks().deepCopy();
        Instant preparedAt = appendReceipt(checks, packageDigest, acceptedAt, mode, review.getStatus());
        if (!checks.equals(review.getChecks())) {
            review.setChecks(checks);
            reviews.saveAndFlush(review);
        }
        // Last, after every feedback row and after the delivery policy, which can withhold a new row.
        ledger.recordForReview(workspaceId, reviewId, drafts);
        return new PreparedPackage(
                packageDigest,
                preparedAt,
                pieces.stream()
                        .map(piece -> new PreparedFeedback(piece.feedbackId(), piece.packageDigest(), preparedAt))
                        .toList());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<PreparedReviewOnWork> preparedReviewOnWork(long workspaceId, UUID reviewId) {
        var review = reviews.findByIdAndWorkspaceId(reviewId, workspaceId).orElse(null);
        if (review == null) return Optional.empty();
        JsonNode compositions = review.getChecks().path("feedbackComposition");
        var rows = feedback.findByWorkspaceIdAndReviewIdOrderByCreatedAtAscIdAsc(workspaceId, reviewId);
        var root = rows.stream()
                .filter(row -> row.getDestination() == FeedbackDestination.ON_WORK)
                .findFirst();
        String latest = root.map(row ->
                        row.getComposition().path("latest").asString(row.getId().toString()))
                .orElse("");
        return rows.stream()
                .filter(row -> row.getId().toString().equals(latest)
                        && compositions.path(row.getId().toString()).isObject())
                .findFirst()
                .map(row -> new PreparedReviewOnWork(
                        row.getId(),
                        row.getBody(),
                        copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspaceId, row.getId()).stream()
                                .filter(copy -> copy.getKind() == FeedbackCopyKind.LINE_NOTE)
                                .flatMap(copy -> note(copy).stream())
                                .toList(),
                        new JsonMapper()
                                .treeToValue(
                                        compositions.path(row.getId().toString()), FeedbackCompositionTrace.class)));
    }

    private static Optional<PreparedReviewOnWork.Note> note(FeedbackCopy copy) {
        String body = copy.getBody();
        String path = copy.getPath();
        if (body == null || path == null) return Optional.empty();
        return Optional.of(new PreparedReviewOnWork.Note(
                copy.getPosition(),
                body,
                new FeedbackAnchor(path, copy.getStartLine(), copy.getEndLine(), copy.getSide())));
    }

    /** What this review's prepared private pieces decide on the admitted results, and the room they were composed to use. */
    @Transactional(readOnly = true)
    public PrivateFeedbackProgress privateProgress(
            long workspaceId, UUID reviewId, long developerId, Collection<UUID> admittedResultIds) {
        if (admittedResultIds.isEmpty()) return PrivateFeedbackProgress.NONE;
        var decided = new HashSet<UUID>();
        var byDestination = new EnumMap<FeedbackDestination, Set<UUID>>(FeedbackDestination.class);
        var delivering = new HashMap<UUID, FeedbackDestination>();
        for (var row : basis.findPrivateDecisions(workspaceId, reviewId, developerId, admittedResultIds)) {
            decided.add(row.getResultId());
            byDestination
                    .computeIfAbsent(row.getDestination(), ignored -> new HashSet<>())
                    .add(row.getResultId());
            if (row.getDelivering()) delivering.put(row.getFeedbackId(), row.getDestination());
        }
        return new PrivateFeedbackProgress(
                decided,
                Collections.frequency(delivering.values(), FeedbackDestination.PRACTICE_PAGE),
                Collections.frequency(delivering.values(), FeedbackDestination.CONVERSATION),
                byDestination);
    }

    private static Instant appendReceipt(
            ObjectNode checks, String packageDigest, Instant acceptedAt, Mode mode, ReviewStatus status) {
        var recorded = checks.path(PREPARATION_RECEIPTS);
        if (!recorded.isMissingNode() && !recorded.isObject())
            throw conflict("Preparation receipt history is not an object.");
        var receipts =
                recorded.isMissingNode() ? JsonNodeFactory.instance.objectNode() : (ObjectNode) recorded.deepCopy();
        var existing = receipts.path(packageDigest);
        if (!existing.isMissingNode()) {
            if (!existing.isString()) throw conflict("The preparation receipt has no recorded timestamp.");
            return Instant.parse(existing.asString());
        }
        if (mode == Mode.RUNNING && status != ReviewStatus.RUNNING)
            throw conflict("This preparation was not accepted before closure.");
        receipts.put(packageDigest, RECEIPT_TIME.format(acceptedAt));
        checks.set(PREPARATION_RECEIPTS, receipts);
        if (checks.toString().getBytes(StandardCharsets.UTF_8).length > MAX_REVIEW_CHECK_BYTES) {
            String detail = "Preparation receipt history exceeds the review checks limit.";
            throw new ResponseStatusException(HttpStatus.CONFLICT, detail, new ChecksFull(detail));
        }
        return acceptedAt;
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
            throw new ResponseStatusException(HttpStatus.CONFLICT, detail, new ChecksFull(detail));
        }
    }

    private PreparedFeedback preparePiece(
            Review review,
            FeedbackPreparationService.Proposal selected,
            Map<UUID, Results.Held> held,
            FeedbackCopiedIdentities.CopiedPeople copied,
            Instant preparedAt,
            boolean repair,
            @Nullable PageAnswerWindow window) {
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
        if (proposal.destination() == FeedbackDestination.ON_WORK
                && !Objects.equals(proposal.itemId(), review.getItemId()))
            throw conflict("The feedback must address this review's item.");
        if (proposal.state() != FeedbackState.READY && proposal.state() != FeedbackState.WITHHELD)
            throw new IllegalArgumentException("Preparation cannot claim a provider write.");
        if (proposal.state() == FeedbackState.WITHHELD && proposal.stopReason() == null)
            throw new IllegalArgumentException("Withheld feedback needs a reason.");
        if (proposal.basis().isEmpty()) throw new IllegalArgumentException("Feedback needs an admitted result basis.");
        var prepared = preparation.prepare(selected, held, existing, repair, window);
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
        if (draft.destination() == FeedbackDestination.CONVERSATION
                && (planned.size() != 1 || planned.getFirst().getKind() != FeedbackCopyKind.CHAT_TURN))
            throw new IllegalArgumentException("Conversation feedback needs one chat-turn copy.");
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
        if (!prepared.omittedEvidenceOrdinals().isEmpty()) {
            var omitted = composition.putArray(FeedbackDisplayEvidence.OMITTED);
            prepared.omittedEvidenceOrdinals().forEach(ordinal -> omitted.add(Integer.toString(ordinal)));
        }
        var row = Feedback.builder()
                .id(draft.id())
                .workspaceId(draft.workspaceId())
                .reviewId(draft.reviewId())
                .itemId(draft.itemId())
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
            throw new FeedbackPreparationRefusal(
                    FeedbackPreparationRefusal.Reason.RECIPIENT_UNAVAILABLE, "Recipient processing is suppressed.");
        if (existing.isPresent()) {
            if (!sameContent(
                    existing.get(),
                    row,
                    edges,
                    planned,
                    basis.findByWorkspaceIdAndFeedbackIdOrderByOrdinalAscIdAsc(draft.workspaceId(), draft.id()),
                    copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(draft.workspaceId(), draft.id())))
                throw new FeedbackPreparationRefusal(
                        FeedbackPreparationRefusal.Reason.OTHER_CONTENT,
                        "This feedback id already has different content.");
            return preparedReceipt(existing.get(), preparedAt);
        }
        ledger.record(row, edges, planned, draft.model(), copied, preparedAt);
        var read = window == null ? null : window.sources();
        if (read != null && row.getState() != FeedbackState.WITHHELD)
            basis.bindComposition(
                    row.getWorkspaceId(),
                    row.getId(),
                    review.getItemId(),
                    review.getItemVersion(),
                    read.results().toArray(UUID[]::new),
                    read.feedback().toArray(UUID[]::new));
        // The repair service binds the original copies before the policy queues its one edit.
        if (!repair)
            policy.prepared(
                    row,
                    copyDeadline(review, preparedAt),
                    edges.stream()
                            .map(edge -> Objects.requireNonNull(held.get(edge.getResultId())))
                            .toList());
        preparation.recorded(
                prepared,
                feedback.findByIdAndWorkspaceId(draft.id(), draft.workspaceId()).orElseThrow());
        return preparedReceipt(row, preparedAt);
    }

    private static boolean sealedForMentor(Review review) {
        return (review.getFeedbackProducer() == FeedbackProducer.MENTOR
                        || review.getFeedbackProducer() == FeedbackProducer.WORK_PLACE)
                && review.getSealedAt() != null
                && (review.getStatus() == ReviewStatus.COMPLETE || review.getStatus() == ReviewStatus.PARTIAL);
    }

    /** Whose package preparation accepts: a running review's, a repair's, or a sealed mentor review's. */
    private enum Mode {
        RUNNING,
        REPAIR,
        SEALED_REPAIR,
        SEALED
    }

    /** Counted from the review's seal; a review prepares only after it sealed, so its preparation time bounds it. */
    private static Instant copyDeadline(Review review, Instant preparedAt) {
        Instant sealedAt = review.getSealedAt();
        return OnWorkCopyDeadline.of(sealedAt != null && sealedAt.isBefore(preparedAt) ? sealedAt : preparedAt);
    }

    private PreparedFeedback preparedReceipt(Feedback row, Instant preparedAt) {
        return new PreparedFeedback(row.getId(), digests.current(row.getWorkspaceId(), row.getId()), preparedAt);
    }

    private FeedbackCopy planned(FeedbackDraft draft, FeedbackCopyInput input) {
        var reason = draft.state() == FeedbackState.WITHHELD ? draft.stopReason() : null;
        if (!input.id().equals(FeedbackIds.copy(draft.id(), input.kind(), input.position()))
                || !input.writeKey().equals(input.id().toString()))
            throw new IllegalArgumentException("Copy identity must match its prepared position.");
        if (input.kind() == FeedbackCopyKind.CHAT_TURN && input.body() != null)
            throw new IllegalArgumentException("Chat copy words are recorded from the completed assistant message.");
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
                        copy.getKind() == FeedbackCopyKind.CHAT_TURN ? null : copy.getBody(),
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
