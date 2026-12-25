package de.tum.cit.aet.hephaestus.mentor.composer;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.mentor.context.providers.PublicHistoryContentSource;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.ComposedFeedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.text.FeedbackTextRefusedException;
import de.tum.cit.aet.hephaestus.mentor.handler.AdmittedResultProjectionService;
import de.tum.cit.aet.hephaestus.mentor.handler.composition.FeedbackPackage;
import de.tum.cit.aet.hephaestus.mentor.handler.composition.PinnedInlineAnchorQuery;
import de.tum.cit.aet.hephaestus.mentor.job.WorkPlaceHandoffRepository;
import de.tum.cit.aet.hephaestus.mentor.job.WorkPlaceHandoffRow;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.mentor.spi.PlaceKind;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.adapter.EvidenceReceipts;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.handler.AdmissionConflictException;
import de.tum.cit.aet.hephaestus.reviews.handler.FeedbackProducerSelection;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The work place of a sealed review, as the mentor's work call reads it: the work-place composer's session over the
 * review's live handoff, and the check of the model's answer. Each read of public history or admitted results runs as
 * the legacy composer's late reads run: under the sealed job's copy admission, and indexed before the result returns on
 * the receipt of the attempt that captured the handoff's inputs. That is the admitted attempt, unless a later attempt
 * sealed what an earlier one staged without capturing anything itself. The admitted results are still read under the
 * admitted attempt.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class WorkPlaceCompositionsAdapter implements WorkPlaceCompositions {
    private final WorkPlaceHandoffRepository handoffs;
    private final ReviewJobRepository jobs;
    private final ReviewJobAssignments assignments;
    private final PublicHistoryContentSource history;
    private final AttemptCopyReceipts receipts;
    private final AdmittedResultQuery admitted;
    private final AdmittedResultProjectionService projection;
    private final WorkPlaceDrafts workDrafts;
    private final TransactionTemplate transactions;
    private final ObjectMapper mapper;
    private final Clock clock;

    @Override
    public Optional<WorkPlaceCompositions.Session> prompt(SealedReviewRef review) {
        var handoff = handoff(review);
        var job = job(review);
        if (handoff == null || job == null) return Optional.empty();
        var kept = WorkPlaceScope.receipts(handoff.getPayload(), handoff.getPayloadDigest());
        Opened opened;
        try {
            opened = receipts.indexLateRead(
                    identity(job, kept),
                    () -> Objects.requireNonNull(transactions.execute(status -> {
                        receipts.holdCopyAdmission();
                        requireVouched(job, kept);
                        var publicRead = history.publicSameItemFeedback(job, assignments.load(job));
                        // Database time, as an answer's own time is: the one cutoff of this session and its check.
                        Instant cutoff = jobs.databaseClock();
                        return new Opened(publicRead, cutoff, answered(job, cutoff));
                    })),
                    result -> new AttemptCopyReceipts.LateCopies(result.read().copies()));
        } catch (ResultAdmissionService.PublicHistoryRefusedException | EvidenceReceipts.CopyUnavailableException e) {
            return Optional.empty();
        }
        var read = opened.read();
        var scope = scope(handoff);
        // A newer review measured every practice with a problem again, so its feedback names what is left.
        if (WorkPlaceComposer.publicBasis(scope).isEmpty())
            return Optional.of(new WorkPlaceCompositions.Session.Quiet(List.of()));
        if (WorkPlaceComposer.allAnswered(scope, opened.answered()))
            return quiet(job, scope, kept, read.response().publicationContext(), read.people());
        var publicHistory = mapper.valueToTree(read.response());
        var session = WorkPlaceComposer.session(scope, publicHistory, opened.answered());
        var tool = session.tools().getFirst();
        return Optional.of(new WorkPlaceCompositions.Session.Open(new Prompt(
                session.system(),
                session.input(),
                tool.name(),
                tool.description(),
                tool.parameters().toString(),
                handoff.getPayloadDigest(),
                publicHistory.toString(),
                read.response().publicationContext(),
                read.people(),
                opened.cutoff())));
    }

    /**
     * Whether the item has a work place, then the seal's own rule ({@link WorkPlaceScope#saysNothing}) over the job's
     * admitted results, then whether a Not met
     * result stays private only for its missing linked author, or only for its practice's feedback mode or the work
     * copy setting. It reads only each result's outcome, author and public flag, so no text leaves and no copy is
     * indexed.
     */
    @Override
    public Optional<Silence> silence(SealedReviewRef review) {
        return Objects.requireNonNull(transactions.execute(status -> {
            var job = job(review);
            if (job == null) return Optional.<Silence>empty();
            if (!FeedbackProducerSelection.PULL_REQUEST.equals(
                    assignments.review(job).item().kind())) return Optional.of(Silence.NO_WORK_PLACE);
            var rows = admitted.forAttempt(
                    job.getWorkspaceId(), job.getReviewId(), job.getId(), ResultAdmissionService.citationAttempt(job));
            if (!WorkPlaceScope.saysNothing(projection.results(job, rows).stream()
                    .<JsonNode>map(mapper::valueToTree)
                    .toList())) return Optional.<Silence>empty();
            if (anyNotMet(rows, projection.unlinkedAuthorResultIds(job, rows)))
                return Optional.of(Silence.NO_LINKED_AUTHOR);
            if (anyNotMet(rows, projection.placeWithheldResultIds(job, rows))) return Optional.of(Silence.NOT_ENABLED);
            return Optional.of(Silence.NOTHING_TO_SAY);
        }));
    }

    private static boolean anyNotMet(List<AdmittedResultSnapshot> rows, Set<UUID> ids) {
        return rows.stream()
                .anyMatch(row -> ids.contains(row.id()) && row.candidate().outcome() == ResultOutcome.NOT_MET);
    }

    @Override
    public Check call(PlaceKind place, SealedReviewRef review, Prompt prompt, String tool, String arguments) {
        var unbound = PlaceTools.refusal(place, List.of(prompt.toolName()), tool);
        if (unbound != null) return new Check.Refused(CheckRefusal.TOOL_NOT_BOUND, List.of(unbound));
        var handoff = handoff(review);
        var job = job(review);
        if (handoff == null || job == null || !handoff.getPayloadDigest().equals(prompt.handoffDigest()))
            return new Check.Refused(CheckRefusal.PLACE_GONE, List.of("The review's work place is gone"));
        // The prompt's cutoff, so the check offers what the session offered.
        var answered = Objects.requireNonNull(transactions.execute(status -> answered(job, prompt.answerCutoff())));
        var scope = scope(handoff);
        var session = WorkPlaceComposer.session(scope, mapper.readTree(prompt.publicHistory()), answered);
        JsonNode answer;
        try {
            answer = mapper.readTree(arguments);
        } catch (JacksonException malformed) {
            return new Check.Refused(CheckRefusal.NOT_JSON, List.of("The answer is not JSON"));
        }
        // Jackson reads blank arguments as a missing node, not as an error.
        if (answer.isMissingNode()) return new Check.Refused(CheckRefusal.NOT_JSON, List.of("The answer is not JSON"));
        var checked = WorkPlaceComposer.check(session, answer);
        var composed = checked.draft();
        if (composed == null) return WorkPlaceComposer.refused(answer, CheckRefusal.DRAFT_INVALID, checked.errors());
        var request = CompositionPackages.review(
                answer(job, composed), prompt.publicationContext(), WorkPlaceComposer.publicBasis(scope));
        var kept = WorkPlaceScope.receipts(handoff.getPayload(), handoff.getPayloadDigest());
        try {
            var drafts = build(job, request, scope, kept, prompt.historyPeople());
            var refused = workDrafts.refusals(job, drafts, prompt.publicationContext());
            if (!refused.isEmpty())
                return new Check.Refused(
                        publicationRefusal(refused),
                        refused.stream().map(Enum::name).toList());
            if (answer.has("editOf"))
                return workDrafts.checkEdit(
                        request, drafts, UUID.fromString(answer.path("editOf").asString()));
            return new Check.Checked(
                    PlaceTools.draftId(
                            prompt.handoffDigest(),
                            prompt.publicHistory(),
                            prompt.publicationContext(),
                            tool,
                            arguments),
                    drafts,
                    advice(review.workspaceId(), session, composed, drafts));
        } catch (FeedbackTextRefusedException
                | AdmissionConflictException
                | EvidenceReceipts.CopyUnavailableException e) {
            return WorkPlaceComposer.refused(
                    answer,
                    preparationRefusal(e),
                    List.of(
                            e instanceof FeedbackTextRefusedException text
                                    ? text.correction()
                                    : Objects.requireNonNullElse(
                                            e.getMessage(), e.getClass().getSimpleName())));
        }
    }

    private List<String> advice(
            long workspaceId,
            WorkPlaceComposer.Session session,
            ReviewOnWork.ComposedReview composed,
            List<FeedbackDraft> drafts) {
        var advice = new ArrayList<>(WorkPlaceComposer.repeats(session, composed));
        if (workDrafts.repeatsLastSummary(workspaceId, drafts))
            advice.add("The summary has the words of your last one on this work, so the whole review would be withheld,"
                    + " also its line notes. Leave the summary out, or write only what is new.");
        return advice;
    }

    // When every action is on a line, the command still needs a reply. Give it the notes' own support before
    // preparation assigns copy ids, checks the package and records the words that may reach the work.
    ReviewOnWork.ComposedReview answer(ReviewJob job, ReviewOnWork.ComposedReview composed) {
        if (composed.summary() != null || composed.inline().isEmpty() || !assignments.requestedByComment(job))
            return composed;
        var support = composed.inline().stream()
                .flatMap(note -> note.basedOn().stream())
                .distinct()
                .toList();
        return new ReviewOnWork.ComposedReview(
                new ReviewOnWork.Summary(ComposedFeedback.NOTES_REPLY, support),
                composed.inline(),
                composed.withheld());
    }

    /** The step of the draft's preparation that refused the answer. */
    static CheckRefusal preparationRefusal(RuntimeException refused) {
        return switch (refused) {
            case FeedbackTextRefusedException _ -> CheckRefusal.TEXT_REFUSED;
            case AdmissionConflictException _ -> CheckRefusal.ADMISSION_CONFLICT;
            case EvidenceReceipts.CopyUnavailableException _ -> CheckRefusal.COPY_UNAVAILABLE;
            default -> throw new IllegalArgumentException("Not a preparation refusal: " + refused.getClass());
        };
    }

    /** A public piece whose delivery is unresolved outranks one whose history changed since the prompt read it. */
    static CheckRefusal publicationRefusal(List<FeedbackStopReason> refused) {
        return refused.contains(FeedbackStopReason.PUBLIC_DELIVERY_UNRESOLVED)
                ? CheckRefusal.PUBLIC_DELIVERY_UNRESOLVED
                : CheckRefusal.PUBLIC_HISTORY_CHANGED;
    }

    @Override
    public boolean vouches(SealedReviewRef review) {
        var handoff = handoff(review);
        if (handoff == null
                || jobs.admittedAttempt(
                                review.jobId(), review.workspaceId(), review.reviewId(), review.admissionDigest())
                        .isEmpty()) return false;
        WorkPlaceScope.Receipts kept;
        try {
            kept = WorkPlaceScope.receipts(handoff.getPayload(), handoff.getPayloadDigest());
        } catch (IllegalArgumentException unreadable) {
            return false;
        }
        return vouched(review.jobId(), review.workspaceId(), kept);
    }

    /**
     * Whether every receipt that the handoff's bytes came from still vouches for them, as the legacy composer checks the
     * custody of its retained inputs: held, complete, and naming no person erased since.
     */
    private boolean vouched(UUID jobId, long workspaceId, WorkPlaceScope.Receipts kept) {
        return kept.copies().stream()
                .allMatch(copy -> receipts.vouchesForOriginalCopy(copy.copyId(), jobId, workspaceId, copy.attempt()));
    }

    private void requireVouched(ReviewJob job, WorkPlaceScope.Receipts kept) {
        if (!vouched(job.getId(), job.getWorkspaceId(), kept))
            throw new EvidenceReceipts.CopyUnavailableException("The work place's captured inputs are no longer held");
    }

    /**
     * The quiet review of a work place whose every point the developer answered: the withheld draft of a quiet answer.
     * It rests on every public Not met result, as the legacy plan's quiet withholding rests on its public basis.
     */
    private Optional<WorkPlaceCompositions.Session> quiet(
            ReviewJob job,
            WorkPlaceHandoff scope,
            WorkPlaceScope.Receipts kept,
            @Nullable String publicationContext,
            @Nullable List<PersonCopyIdentity> historyPeople) {
        var request = CompositionPackages.review(
                new ReviewOnWork.ComposedReview(null, List.of(), List.of()),
                publicationContext,
                WorkPlaceComposer.publicBasis(scope));
        try {
            return Optional.of(
                    new WorkPlaceCompositions.Session.Quiet(build(job, request, scope, kept, historyPeople)));
        } catch (FeedbackTextRefusedException
                | AdmissionConflictException
                | EvidenceReceipts.CopyUnavailableException e) {
            return Optional.empty();
        }
    }

    /**
     * The drafts of a package, built from the sealed attempt's admitted results under its copy admission. The
     * handoff's change file pins the anchors that the session offered: the job removes its own composition inputs when
     * its attempt ends.
     */
    private List<FeedbackDraft> build(
            ReviewJob job,
            FeedbackPackage request,
            WorkPlaceHandoff scope,
            WorkPlaceScope.Receipts kept,
            @Nullable List<PersonCopyIdentity> historyPeople) {
        byte @Nullable [] change = scope.files().get(PinnedInlineAnchorQuery.CHANGE_PATH);
        return receipts.indexLateRead(
                identity(job, kept),
                () -> Objects.requireNonNull(transactions.execute(status -> {
                    receipts.holdCopyAdmission();
                    requireVouched(job, kept);
                    var rows = rows(job);
                    var anchors = projection.anchors(rows, change);
                    return workDrafts.build(
                            job, request, rows, WorkPlaceScope.resultIds(scope), anchors, historyPeople);
                })),
                built -> new AttemptCopyReceipts.LateCopies(List.of()));
    }

    /**
     * The problems of the sealed attempt whose earlier feedback the developer answered before {@code cutoff}: the same
     * read that the legacy plan narrows its admission with.
     */
    private Set<UUID> answered(ReviewJob job, Instant cutoff) {
        return projection.answeredProblems(job, rows(job), cutoff);
    }

    /**
     * What the handoff still offers. A result that ended after the seal leaves it: one of them in the draft's basis would
     * withhold the whole draft as stale. The check reads this again, so a draft that cites a result which ended while the
     * model wrote is asked for once more.
     */
    private WorkPlaceHandoff scope(WorkPlaceHandoffRow handoff) {
        var sealed = WorkPlaceScope.read(handoff.getPayload(), handoff.getPayloadDigest());
        return WorkPlaceScope.without(
                sealed, admitted.ended(handoff.getWorkspaceId(), WorkPlaceScope.resultIds(sealed)));
    }

    private List<AdmittedResultSnapshot> rows(ReviewJob job) {
        return admitted.forAttempt(
                job.getWorkspaceId(), job.getReviewId(), job.getId(), ResultAdmissionService.citationAttempt(job));
    }

    /** The review's live handoff, only when the job that the event names wrote it: a later job's is not this seal's. */
    private @Nullable WorkPlaceHandoffRow handoff(SealedReviewRef review) {
        return transactions.execute(status -> handoffs.findByWorkspaceIdAndReviewIdAndProducerAndExpiresAtAfter(
                        review.workspaceId(), review.reviewId(), WorkPlaceHandoffRow.Producer.COMPOSER, clock.instant())
                .filter(found -> found.getJobId().equals(review.jobId()))
                .orElse(null));
    }

    /** The job that sealed the review, while it still holds the admission that the event names. */
    private @Nullable ReviewJob job(SealedReviewRef review) {
        return transactions.execute(status -> jobs.findByIdAndWorkspaceId(review.jobId(), review.workspaceId())
                .filter(job -> job.getReviewId().equals(review.reviewId()))
                .filter(job -> review.admissionDigest().equals(job.getAdmissionDigest()))
                .orElse(null));
    }

    /**
     * A late read is indexed on the receipt of the attempt that captured the handoff's work record. A handoff sealed
     * before it named that receipt is read under the admitted attempt, as that release read it.
     */
    private static ResultAdmissionService.AdmissionIdentity identity(ReviewJob job, WorkPlaceScope.Receipts kept) {
        var capture = kept.capture();
        return new ResultAdmissionService.AdmissionIdentity(
                job.getId(),
                job.getWorkspaceId(),
                capture == null ? ResultAdmissionService.citationAttempt(job) : capture.attempt(),
                job.getRunId());
    }

    private record Opened(PublicHistoryContentSource.PublicHistoryRead read, Instant cutoff, Set<UUID> answered) {}
}
