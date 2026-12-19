package de.tum.cit.aet.hephaestus.calibration.practices.review;

import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.WorkspaceAdminAssurance;
import de.tum.cit.aet.hephaestus.calibration.practices.review.dto.StartTrialRequestDTO;
import de.tum.cit.aet.hephaestus.calibration.practices.review.dto.TrialAnswerCitationDTO;
import de.tum.cit.aet.hephaestus.calibration.practices.review.dto.TrialCitationDTO;
import de.tum.cit.aet.hephaestus.calibration.practices.review.dto.TrialDTO;
import de.tum.cit.aet.hephaestus.calibration.practices.review.dto.TrialOutcomeDTO;
import de.tum.cit.aet.hephaestus.calibration.practices.review.dto.TrialProblemDTO;
import de.tum.cit.aet.hephaestus.calibration.practices.review.dto.TrialQuestionAnswerDTO;
import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.PracticeDrafts;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.reviews.integration.core.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewRefusal;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.practices.review.admission.QuestionAnswer;
import de.tum.cit.aet.hephaestus.reviews.practices.review.report.TrialReport;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemRef;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberAiPreferences;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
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
    /** The stored reasons of an admission refusal: the only withheld reasons that a team trial treats as a result. */
    private static final Set<String> CANDIDATE_REFUSALS = Arrays.stream(CandidateRefusal.values())
            .map(CandidateRefusal::wireValue)
            .collect(Collectors.toUnmodifiableSet());

    private final ProductItemQuery items;
    private final PracticeDrafts drafts;
    private final PracticeVersionRepository versions;
    private final ReviewService reviews;
    private final ReviewRepository reviewRows;
    private final ReviewPracticeRepository assignments;
    private final ReviewItemRepository memberships;
    private final WorkspaceAdminAssurance adminAssurance;
    private final TrialTargets targets;
    private final MemberAiPreferences preferences;
    private final PersonProcessingSuppression suppression;
    private final JsonMapper json;

    /**
     * Requests the trial. It runs with no transaction, as a review request does: the pin and source reads fetch from
     * the provider. The caller is a workspace admin; a trial reads someone else's work, so it needs the admin
     * passkey proof that such a request needs.
     */
    public UUID start(long workspaceId, StartTrialRequestDTO request, long accountId) {
        adminAssurance.require(true);
        // A draft practice exists to be tried, so the trial reads drafts too.
        var practice = drafts.find(workspaceId, request.practiceSlug())
                .orElseThrow(() -> new EntityNotFoundException("Practice", request.practiceSlug()));
        var item = item(workspaceId, request);
        var trial = ReviewRequest.builder()
                .workspaceId(workspaceId)
                .itemId(item.itemId())
                .kind(ReviewKind.ITEM)
                .origin(ReviewOrigin.TRIAL)
                .requestedById(accountId)
                .practiceIds(List.of(practice.getId()))
                .practiceVersionId(
                        request.practiceVersionId() == null ? null : Long.parseLong(request.practiceVersionId()));
        boolean submitted = targets.target(workspaceId, accountId, item, request.versionId(), trial);
        try {
            return reviews.request(trial.build());
        } catch (ItemCaptureException unavailable) {
            // The submitted version ended after the check: the team item source's pin refuses it.
            if (submitted && unavailable.code() == ItemCaptureCode.ITEM_REMOVED) throw TrialTargets.ended(unavailable);
            throw unavailable;
        }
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
        var review = reviewRows
                .findByIdAndWorkspaceId(trialId, workspaceId)
                .filter(found -> found.getOrigin() == ReviewOrigin.TRIAL)
                .filter(found -> Objects.equals(found.getRequestedById(), accountId))
                .orElseThrow(() -> new EntityNotFoundException("Trial", trialId.toString()));
        var assignment = assignments
                .findByWorkspaceIdAndReviewIdOrderByPracticeIdAsc(workspaceId, trialId)
                .getFirst();
        var version = versions.findByIdAndWorkspaceId(
                        Objects.requireNonNull(assignment.getPracticeVersionId()), workspaceId)
                .orElseThrow();
        // Person erasure can remove the membership; the trial then reads as one whose report was cleared.
        var member =
                memberships.findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(workspaceId, trialId).stream()
                        .findFirst()
                        .orElse(null);
        // A trial of a version that ended shows nothing it found, as the results of a team review of it go.
        boolean teamWork = review.getAudience() == ReviewAudience.TEAM;
        boolean mayReadTeam = !teamWork || targets.mayReadTeamDetail(workspaceId, review, accountId);
        boolean removed = review.getReport() == null || targets.readEndedVersion(workspaceId, review);
        var reason = member == null ? null : ReviewWithholdings.shownToStaff(member.getReason());
        var report = removed ? null : json.treeToValue(Objects.requireNonNull(review.getReport()), TrialReport.class);
        var candidate = report == null || report.candidates().isEmpty()
                ? null
                : report.candidates().getFirst();
        boolean outcomeRemoved = removed
                && review.getStatus().isTerminal()
                && (member == null || member.getState() == ReviewItemState.TRIED);
        var trial = new TrialDTO(
                review.getId(),
                review.getStatus(),
                review.getStopReason(),
                version.getPractice().getSlug(),
                String.valueOf(version.getId()),
                version.getNumber(),
                version.getPractice().getState(),
                Objects.equals(
                        version.getId(),
                        version.getPractice().getCurrentVersion().getId()),
                String.valueOf(review.getItemId()),
                review.getItemVersion(),
                review.getCreatedAt(),
                review.getCompletedAt(),
                reason,
                candidate == null ? null : outcome(candidate),
                outcomeRemoved,
                report == null
                        ? List.of()
                        : answers(
                                report.answersOf(assignment.getPracticeId(), review.getItemId()),
                                version.getDefinition()));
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
        boolean teamWork = reviewRows
                .findByIdAndWorkspaceId(loaded.id(), workspaceId)
                .map(review -> review.getAudience() == ReviewAudience.TEAM)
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
        boolean refused = trial.withheldReason() != null && CANDIDATE_REFUSALS.contains(trial.withheldReason());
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
     * Whether the admin may read what the trial found through an MCP client, which sends what it reads to the admin's
     * own model (ADR 0110, update of 2026-11-16): the admin started the trial, and every person whose work it read
     * chose Cloud and is not suppressed. On one person's work, only that person reads it (ADR 0110, update of
     * 2026-12-15). For a team's submitted work, the requester must still belong to the team and the team AI
     * rule must permit it (ADR 0118, amendment of 2026-12-09). The people are those the review attributes the item to, as model routing
     * reads them. Work attributed to nobody, or to an account that is gone, has no one who chose Cloud. It runs with no
     * transaction: a preference read that finds no account must not mark a surrounding one rollback-only.
     */
    public boolean mayReadDetail(long workspaceId, UUID trialId, long accountId) {
        var review = reviewRows
                .findByIdAndWorkspaceId(trialId, workspaceId)
                .filter(found -> found.getOrigin() == ReviewOrigin.TRIAL)
                .orElse(null);
        if (review == null || !Objects.equals(review.getRequestedById(), accountId)) return false;
        var item = items.find(workspaceId, review.getItemId()).orElse(null);
        if (item == null
                || (item.sourceId() != null
                        && suppression.isSourceSuppressed(
                                workspaceId, item.kind().value(), item.sourceId()))) return false;
        // A team's submitted work is the team's shared work: the team AI rule governs it, not each member's choice.
        if (review.getAudience() == ReviewAudience.TEAM || item.kind().isTeamWork())
            return targets.mayReadTeamDetail(workspaceId, review, accountId);
        var people = new HashSet<Long>();
        for (var member : memberships.findByWorkspaceIdAndReviewIdOrderByPracticeIdAscItemIdAsc(workspaceId, trialId)) {
            var developer =
                    member.getDetail() == null ? null : member.getDetail().get("developerId");
            if (developer == null || !developer.isIntegralNumber()) return false;
            people.add(developer.longValue());
        }
        if (people.isEmpty()) return false;
        // On one person's work, the answer would tell the caller that person's AI choice, which no staff path may
        // show (ADR 0125 decision 1). Only that person reads it.
        if (people.size() == 1 && !people.contains(accountId)) return false;
        return people.stream().allMatch(this::chosenCloud);
    }

    private boolean chosenCloud(long developerId) {
        if (suppression.isAccountSuppressed(developerId)) return false;
        try {
            return preferences.forDeveloper(developerId).choice() == AiChoice.CLOUD;
        } catch (EntityNotFoundException gone) {
            return false;
        }
    }

    private static TrialOutcomeDTO outcome(ResultCandidate candidate) {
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
                citations(candidate.evidence().citations()));
    }

    private static List<TrialQuestionAnswerDTO> answers(List<QuestionAnswer> answers, JsonNode definition) {
        return answers.stream()
                .map(answer -> new TrialQuestionAnswerDTO(
                        answer.key(),
                        questionText(definition, answer.key()),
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

    private static @Nullable String questionText(JsonNode definition, String key) {
        for (var question : definition.path("questions"))
            if (key.equals(question.path("key").asString())
                    && question.path("text").isString())
                return question.path("text").asString();
        return null;
    }

    private static List<TrialCitationDTO> citations(List<EvidenceCitation> citations) {
        return citations.stream()
                .map(citation -> new TrialCitationDTO(
                        citation.sourceKind().value(),
                        citation.path(),
                        citation.startLine(),
                        citation.endLine(),
                        citation.quote()))
                .toList();
    }
}
