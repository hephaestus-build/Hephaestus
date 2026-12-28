package de.tum.cit.aet.hephaestus.calibration.review;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.WorkspaceAdminAssurance;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.calibration.review.dto.PracticeTestSummaryDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.SaveCaseRequestDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.StartTrialRequestDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.TrialAnswerCitationDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.TrialCitationDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.TrialDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.TrialOutcomeDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.TrialProblemDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.TrialQuestionAnswerDTO;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeVersions;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeState;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRefusal;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.review.SavedCaseDTO;
import de.tum.cit.aet.hephaestus.reviews.review.SavedCases;
import de.tum.cit.aet.hephaestus.reviews.review.TrialReviews;
import de.tum.cit.aet.hephaestus.reviews.review.admission.QuestionAnswer;
import de.tum.cit.aet.hephaestus.reviews.review.report.TrialReport;
import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCaptureDecision;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Starts and reads trials: a workspace admin runs one practice on one item through capture, the runner and admission,
 * and reads what it found, while no observation records it (ADR 0118 decisions 8 to 10).
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PracticeTrialService {
    private final ProductItemQuery items;
    private final PracticeVersions practices;
    private final ReviewService reviews;
    private final TrialReviews trials;
    private final WorkspaceAdminAssurance adminAssurance;
    private final TrialTargets targets;
    private final Removals removals;
    private final SourceSuppressions sourceSuppressions;
    private final JsonMapper json;
    private final SavedCases cases;
    private final ReviewRuntimeQuery runtime;

    @Transactional(readOnly = true)
    public OffsetPageDTO<PracticeTestSummaryDTO> history(long workspaceId, long practiceId, long accountId, int page) {
        if (!practices.practices(workspaceId, Set.of(practiceId)).containsKey(practiceId))
            throw new EntityNotFoundException("Practice", Long.toString(practiceId));
        var rows = trials.history(workspaceId, practiceId, PageRequest.of(page, 25));
        var versionFacts = practices.versions(
                workspaceId, rows.stream().map(TrialReviews.TrialRun::versionId).collect(Collectors.toSet()));
        var usage = runtime.usageByReview(
                workspaceId, rows.stream().map(TrialReviews.TrialRun::reviewId).collect(Collectors.toSet()));
        var summaries = rows.stream()
                .filter(row -> versionFacts.containsKey(row.versionId()))
                .map(row -> {
                    var cost = usage.get(row.reviewId());
                    return new PracticeTestSummaryDTO(
                            Objects.requireNonNull(versionFacts.get(row.versionId()))
                                    .number(),
                            row.status(),
                            row.createdAt(),
                            cost == null || cost.costUsd() == null
                                    ? null
                                    : cost.costUsd().toPlainString(),
                            Objects.equals(row.requestedById(), accountId) ? row.reviewId() : null);
                })
                .toList();
        return new OffsetPageDTO<>(
                summaries, rows.getNumber(), rows.getSize(), rows.getTotalElements(), rows.getTotalPages());
    }

    /** Capture the requested work under the same authority as a trial, without running a check. */
    public SavedCaseDTO saveCase(long workspaceId, SaveCaseRequestDTO body) {
        adminAssurance.require(true);
        var act = PersonAct.fromPrincipal();
        var request = trialRequest(workspaceId, body.trial(), act.requireSelf()).build();
        return cases.save(act, request, body.note());
    }

    /**
     * Requests the trial. It runs with no transaction, as a review request does: the pin and source reads fetch from
     * the provider. The caller is a workspace admin; a trial reads someone else's work, so it needs the admin
     * passkey proof that such a request needs.
     */
    public UUID start(long workspaceId, StartTrialRequestDTO request, long accountId, UUID key) {
        adminAssurance.require(true);
        // Resolve defaults only for a new trial. Both the current practice and the readable work can change.
        var digest = new CanonicalDigest()
                .add("trial")
                .add(Long.toString(accountId))
                .add(request.practiceSlug())
                .addNullable(request.practiceVersionId())
                .addNullable(request.itemId())
                .addNullable(request.itemUrl())
                .addNullable(Objects.toString(request.versionId(), null))
                .hex();
        var replay = trials.replay(workspaceId, key, digest);
        if (replay.isPresent()) return replay.orElseThrow();

        var trial = trialRequest(workspaceId, request, accountId)
                .requestKey(key)
                .requestDigest(digest)
                .build();
        try {
            return reviews.request(trial);
        } catch (ItemCaptureException unavailable) {
            // The submitted version ended after the check: the team item source's pin refuses it.
            if (trial.audience() == ReviewAudience.TEAM && unavailable.code() == ItemCaptureCode.ITEM_REMOVED)
                throw TrialTargets.ended(unavailable);
            throw unavailable;
        }
    }

    private ReviewRequest.ReviewRequestBuilder trialRequest(
            long workspaceId, StartTrialRequestDTO request, long accountId) {
        // A draft practice exists to be tried, so the trial reads drafts too.
        long practice = practices.matching(workspaceId, request.practiceSlug(), null).stream()
                .findFirst()
                .orElseThrow(() -> new EntityNotFoundException("Practice", request.practiceSlug()));
        var item = item(workspaceId, request);
        var trial = ReviewRequest.builder()
                .workspaceId(workspaceId)
                .itemId(item.itemId())
                .kind(ReviewKind.TRIAL)
                .origin(ReviewOrigin.TRIAL)
                .requestedById(accountId)
                .practiceIds(List.of(practice))
                .practiceVersionId(
                        request.practiceVersionId() == null ? null : Long.parseLong(request.practiceVersionId()));
        targets.target(workspaceId, accountId, item, request.versionId(), trial);
        return trial;
    }

    private ItemRef item(long workspaceId, StartTrialRequestDTO request) {
        var url = request.itemUrl();
        if (url != null)
            return items.atUrl(workspaceId, url)
                    .orElseThrow(() -> new ReviewRequestRejected(
                            ReviewRequestRejected.Reason.ITEM_INELIGIBLE, ReviewRefusal.ADDRESS_UNKNOWN));
        return items.require(workspaceId, Long.parseLong(Objects.requireNonNull(request.itemId())));
    }

    @Transactional(readOnly = true)
    public TrialDTO get(long workspaceId, UUID trialId, long accountId) {
        var review = trials.find(workspaceId, trialId)
                .filter(found -> found.origin() == ReviewOrigin.TRIAL)
                .filter(found -> Objects.equals(found.requestedById(), accountId))
                .orElseThrow(() -> new EntityNotFoundException("Trial", trialId.toString()));
        var assignment = trials.practices(workspaceId, trialId).getFirst();
        long versionId = Objects.requireNonNull(assignment.practiceVersionId());
        var version = Objects.requireNonNull(
                practices.versions(workspaceId, Set.of(versionId)).get(versionId));
        var practice = Objects.requireNonNull(
                practices.practices(workspaceId, Set.of(version.practiceId())).get(version.practiceId()));
        // Person erasure can remove the membership; the trial then reads as one whose report was cleared.
        var member = trials.items(workspaceId, trialId).stream().findFirst().orElse(null);
        // A trial of a version that ended shows nothing it found, as the results of a team review of it go.
        boolean teamWork = review.audience() == ReviewAudience.TEAM;
        boolean mayReadTeam = !teamWork || targets.mayReadTeamDetail(workspaceId, review, accountId);
        var storedReport = review.report();
        boolean removed = storedReport == null || targets.readEndedVersion(workspaceId, review);
        var reason = member == null ? null : ReviewWithholdings.shownToStaff(member.reason());
        var report = removed ? null : json.treeToValue(Objects.requireNonNull(storedReport), TrialReport.class);
        var candidate = report == null || report.candidates().isEmpty()
                ? null
                : report.candidates().getFirst();
        boolean outcomeRemoved =
                removed && review.status().isTerminal() && (member == null || member.state() == ReviewItemState.TRIED);
        var trial = new TrialDTO(
                review.id(),
                review.status(),
                review.stopReason(),
                version.practiceSlug(),
                String.valueOf(version.id()),
                version.number(),
                PracticeState.valueOf(practice.state()),
                practice.current().id() == version.id(),
                String.valueOf(review.itemId()),
                review.itemVersion(),
                review.createdAt(),
                review.completedAt(),
                reason,
                candidate == null ? null : outcome(candidate, assignment.captureDecision()),
                outcomeRemoved,
                report == null
                        ? List.of()
                        : answers(report.answersOf(assignment.practiceId(), review.itemId()), version.questions()));
        return withTeamRule(trial, teamWork, mayReadTeam);
    }

    /** A loaded trial as an MCP client may read it, and whether the client also gets its problems and citations. */
    public record ClientTrial(TrialDTO trial, boolean mayReadDetail) {}

    /**
     * Checks a loaded trial again as the response is built, because the requester can leave the team or the team mentor
     * can be turned off after the load. {@link #withTeamRule} decides what stays out.
     */
    public ClientTrial forClient(long workspaceId, TrialDTO loaded, long accountId) {
        boolean detail = mayReadDetail(workspaceId, loaded.id(), accountId);
        boolean teamWork = trials.find(workspaceId, loaded.id())
                .map(review -> review.audience() == ReviewAudience.TEAM)
                // A trial that is gone by now gives nothing it found.
                .orElse(true);
        return new ClientTrial(withTeamRule(loaded, teamWork, detail), detail);
    }

    /**
     * The one rule of the web read and the MCP read. For team work that the requester may not read, a trial that has an
     * outcome, a candidate refusal of admission, or an outcome that was removed goes out the same way, because each
     * field that differs between them would show which of these the trial was. Admission closes a refused trial as
     * PARTIAL with a stop reason, and a trial that found an outcome closes as COMPLETE with none. So such a trial that
     * ended as COMPLETE or PARTIAL goes out as {@code COMPLETE} with no stop reason, {@code RESULT_WITHHELD}, no
     * outcome and no removal flag: the run ended, and the requester cannot see what it found. Such a trial that has not
     * ended, or that failed or was cancelled, keeps its status and stop reason and shows no withheld reason, so it
     * never reads as complete.
     *
     * <p>Any other withheld reason belongs to the run, not to a result: a readiness refusal, too much evidence, the
     * team AI rule, a failure or no result. It says nothing about the work, so every trial that has one reads as it is.
     *
     * <p>The answers to a practice's questions go out only with an outcome that admission accepted and that the
     * requester may read. A run that stopped, or a result that admission refused, shows its reason and no answer: a
     * refused answer, or one that a refused result rests on, must never read as a claim about the work.
     */
    private static TrialDTO withTeamRule(TrialDTO trial, boolean teamWork, boolean mayRead) {
        // An admission refusal is the only withheld reason that a team trial treats as a result.
        boolean refused = CandidateRefusal.isWireValue(trial.withheldReason());
        boolean hasResult = trial.outcome() != null || refused || trial.outcomeRemoved();
        boolean answered = trial.outcome() != null && !refused;
        if (mayRead || !teamWork || !hasResult) return answered ? trial : withoutAnswers(trial);
        boolean ended = trial.status() == ReviewStatus.COMPLETE || trial.status() == ReviewStatus.PARTIAL;
        return new TrialDTO(
                trial.id(),
                ended ? ReviewStatus.COMPLETE : trial.status(),
                ended ? null : trial.stopReason(),
                trial.practiceSlug(),
                trial.practiceVersionId(),
                trial.practiceVersionNumber(),
                trial.practiceState(),
                trial.currentVersion(),
                trial.itemId(),
                trial.itemVersion(),
                trial.createdAt(),
                trial.completedAt(),
                ended ? ReviewStopReason.RESULT_WITHHELD.name() : null,
                null,
                false,
                // The answers say what the run found, so they stay out with the outcome.
                List.of());
    }

    private static TrialDTO withoutAnswers(TrialDTO trial) {
        return new TrialDTO(
                trial.id(),
                trial.status(),
                trial.stopReason(),
                trial.practiceSlug(),
                trial.practiceVersionId(),
                trial.practiceVersionNumber(),
                trial.practiceState(),
                trial.currentVersion(),
                trial.itemId(),
                trial.itemVersion(),
                trial.createdAt(),
                trial.completedAt(),
                trial.withheldReason(),
                trial.outcome(),
                trial.outcomeRemoved(),
                List.of());
    }

    /**
     * Whether the admin who started the trial may still read what it found through an MCP client. On a person's work,
     * the admin gets the full result, as on the web (ADR 0110, update of 2026-12-23). Only an erasure keeps it out,
     * until it clears the report: of a person whose work the trial read, whom the source of that work names, or whose
     * words the trial copied. For a team's submitted work, the requester must still belong to the team and the team AI
     * rule must permit it (ADR 0118, amendment of 2026-12-09).
     */
    public boolean mayReadDetail(long workspaceId, UUID trialId, long accountId) {
        var review = trials.find(workspaceId, trialId)
                .filter(found -> found.origin() == ReviewOrigin.TRIAL)
                .orElse(null);
        if (review == null || !Objects.equals(review.requestedById(), accountId)) return false;
        // The source of removed work can be gone, and then only the erasure's own selection names whom it quoted.
        if (removals.held(Removals.Held.TRIAL, Set.of(trialId)).contains(trialId)) return false;
        // The report outlives the removal of the work that it read, on the web too.
        var item = items.findAlsoRemoved(workspaceId, review.itemId()).orElse(null);
        if (item == null
                || (item.sourceId() != null
                        && sourceSuppressions.isSuppressed(
                                workspaceId, item.kind().value(), item.sourceId()))) return false;
        if (review.audience() == ReviewAudience.TEAM || item.kind().isTeamWork())
            return targets.mayReadTeamDetail(workspaceId, review, accountId);
        var developers = trials.items(workspaceId, trialId).stream()
                .map(TrialReviews.TrialItem::detail)
                .filter(Objects::nonNull)
                .map(detail -> detail.path("developerId"))
                .filter(JsonNode::isIntegralNumber)
                .map(JsonNode::longValue)
                .collect(Collectors.toSet());
        return removals.removedAccounts(developers).isEmpty();
    }

    private static TrialOutcomeDTO outcome(ResultCandidate candidate, @Nullable JsonNode captured) {
        return new TrialOutcomeDTO(
                candidate.outcome(),
                candidate.summary(),
                candidate.explanation(),
                candidate.problems().stream()
                        .map(problem -> new TrialProblemDTO(
                                problem.severity(),
                                problem.summary(),
                                problem.explanation(),
                                citations(problem.citations()),
                                problem.nextStep()))
                        .toList(),
                citations(candidate.evidence().citations()),
                ReviewCaptureDecision.notRead(captured, candidate.sourceKinds()));
    }

    private static List<TrialQuestionAnswerDTO> answers(List<QuestionAnswer> answers, Map<String, String> questions) {
        return answers.stream()
                .map(answer -> new TrialQuestionAnswerDTO(
                        answer.key(),
                        questions.get(answer.key()),
                        answer.answer(),
                        answer.summary(),
                        answer.nextStep(),
                        answer.citations().stream()
                                .map(line -> new TrialAnswerCitationDTO(
                                        line.path(), line.side(), line.startLine(), line.endLine()))
                                .toList(),
                        answer.corrected(),
                        answer.refused()))
                .toList();
    }

    private static List<TrialCitationDTO> citations(List<EvidenceCitation> citations) {
        return citations.stream()
                .map(citation -> new TrialCitationDTO(
                        citation.sourceKind().value(),
                        citation.path(),
                        citation.startLine(),
                        citation.endLine(),
                        citation.shownQuote()))
                .toList();
    }
}
