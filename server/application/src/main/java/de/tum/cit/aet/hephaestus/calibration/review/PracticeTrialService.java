package de.tum.cit.aet.hephaestus.calibration.review;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.WorkspaceAdminAssurance;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.calibration.review.dto.ComparisonDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.ComparisonMatrixDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.PracticeTestSummaryDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.SaveCaseRequestDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.StartTrialRequestDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.TrialCitationDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.TrialDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.TrialOutcomeDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.TrialProblemDTO;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.practices.contract.PresentPractice;
import de.tum.cit.aet.hephaestus.practices.contract.VersionFacts;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeState;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRefusal;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.review.SavedCaseDTO;
import de.tum.cit.aet.hephaestus.reviews.review.SavedCases;
import de.tum.cit.aet.hephaestus.reviews.review.TrialComparisons;
import de.tum.cit.aet.hephaestus.reviews.review.TrialReviews;
import de.tum.cit.aet.hephaestus.reviews.review.report.TrialReport;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCaptureDecision;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppressions;
import java.util.List;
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
    private final Practices practices;
    private final ReviewService reviews;
    private final TrialReviews trials;
    private final WorkspaceAdminAssurance adminAssurance;
    private final ItemDescriptorRegistry descriptors;
    private final Removals removals;
    private final SourceSuppressions sourceSuppressions;
    private final JsonMapper json;
    private final SavedCases cases;
    private final ReviewRuntimeQuery runtime;

    @Transactional(readOnly = true)
    public OffsetPageDTO<PracticeTestSummaryDTO> history(long workspaceId, long practiceId, int page) {
        if (!practices.practices(workspaceId, Set.of(practiceId)).containsKey(practiceId))
            throw new EntityNotFoundException("Practice", Long.toString(practiceId));
        var rows = trials.history(workspaceId, practiceId, PageRequest.of(page, 25));
        var versionFacts = practices.versions(
                workspaceId,
                rows.stream().map(TrialReviews.HistoryEntry::versionId).collect(Collectors.toSet()));
        var usage = runtime.usageByReview(
                workspaceId,
                rows.stream().map(TrialReviews.HistoryEntry::reviewId).collect(Collectors.toSet()));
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
                            row.canOpenOwnTest() ? row.reviewId() : null);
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
                .hex();
        var replay = trials.replay(workspaceId, key, digest);
        if (replay.isPresent()) return replay.orElseThrow();

        var trial = trialRequest(workspaceId, request, accountId)
                .requestKey(key)
                .requestDigest(digest)
                .build();
        return reviews.request(trial);
    }

    private ReviewRequest.ReviewRequestBuilder trialRequest(
            long workspaceId, StartTrialRequestDTO request, long accountId) {
        // A draft practice exists to be tried, so the trial reads drafts too.
        long practice = practices.bySlug(workspaceId, request.practiceSlug(), null).stream()
                .findFirst()
                .orElseThrow(() -> new EntityNotFoundException("Practice", request.practiceSlug()));
        var item = item(workspaceId, request);
        if (!descriptors
                .descriptorFor(item.kind())
                .map(descriptor -> descriptor.reviewCapabilities().triable())
                .orElse(false))
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.ITEM_INELIGIBLE, ReviewRefusal.TRIAL_KIND_UNREADABLE);
        return ReviewRequest.builder()
                .workspaceId(workspaceId)
                .itemId(item.itemId())
                .kind(ReviewKind.TRIAL)
                .origin(ReviewOrigin.TRIAL)
                .requestedById(accountId)
                .practiceIds(List.of(practice))
                .practiceVersionId(
                        request.practiceVersionId() == null ? null : Long.parseLong(request.practiceVersionId()));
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
    public ComparisonMatrixDTO matrix(
            long workspaceId,
            long accountId,
            long practiceId,
            List<UUID> caseRefs,
            List<Long> versionIds,
            TrialComparisons.Matrix report) {
        var versions = practices.versions(workspaceId, Set.copyOf(versionIds));
        var practice = practices.practices(workspaceId, Set.of(practiceId)).get(practiceId);
        if (practice == null
                || versions.size() != versionIds.size()
                || versions.values().stream().anyMatch(version -> version.practiceId() != practiceId)) {
            throw new EntityNotFoundException("Practice", Long.toString(practiceId));
        }
        var byCase = report.tests().stream().collect(Collectors.groupingBy(TrialComparisons.SavedTest::caseRef));
        var rows = caseRefs.stream()
                .map(ref -> {
                    var tests = byCase.getOrDefault(ref, List.of()).stream()
                            .map(saved -> {
                                var review = saved.trial();
                                var version = versions.get(Objects.requireNonNull(
                                        saved.assignment().practiceVersionId()));
                                if (version == null || !ownTrial(review, accountId)) {
                                    throw new EntityNotFoundException(
                                            "Trial", review.id().toString());
                                }
                                var trial = dto(
                                        review,
                                        saved.assignment(),
                                        version,
                                        practice,
                                        saved.itemState(),
                                        saved.reason());
                                var usage = report.usage().get(review.id());
                                return ComparisonDTO.Test.of(
                                        trial,
                                        report.models().get(review.id()),
                                        usage == null || usage.includesUpperBound() ? null : usage.costUsd());
                            })
                            .toList();
                    return new ComparisonMatrixDTO.Row(ref, report.workTitles().get(ref), null, tests);
                })
                .toList();
        return ComparisonMatrixDTO.of(
                rows, versionIds.stream().map(Object::toString).toList());
    }

    private static boolean ownTrial(TrialReviews.Trial review, long accountId) {
        return review.origin() == ReviewOrigin.TRIAL && Objects.equals(review.requestedById(), accountId);
    }

    @Transactional(readOnly = true)
    public TrialDTO get(long workspaceId, UUID trialId, long accountId) {
        var review = trials.find(workspaceId, trialId)
                .filter(found -> found.origin() == ReviewOrigin.TRIAL)
                .filter(found -> trials.mayRead(workspaceId, found, accountId))
                .orElseThrow(() -> new EntityNotFoundException("Trial", trialId.toString()));
        var assignment = trials.practices(workspaceId, trialId).getFirst();
        long versionId = Objects.requireNonNull(assignment.practiceVersionId());
        var version = Objects.requireNonNull(
                practices.versions(workspaceId, Set.of(versionId)).get(versionId));
        var practice = Objects.requireNonNull(
                practices.practices(workspaceId, Set.of(version.practiceId())).get(version.practiceId()));
        // Person erasure can remove the membership; the trial then reads as one whose report was cleared.
        var member = trials.items(workspaceId, trialId).stream().findFirst().orElse(null);
        return dto(
                review,
                assignment,
                version,
                practice,
                member == null ? null : member.state(),
                member == null ? null : member.reason());
    }

    private TrialDTO dto(
            TrialReviews.Trial review,
            TrialReviews.TrialPractice assignment,
            VersionFacts version,
            PresentPractice practice,
            @Nullable ReviewItemState itemState,
            @Nullable String itemReason) {
        var storedReport = review.report();
        boolean removed = storedReport == null;
        var reason = ReviewWithholdings.shownToStaff(itemReason);
        var report = removed ? null : json.treeToValue(Objects.requireNonNull(storedReport), TrialReport.class);
        var candidate = report == null || report.candidates().isEmpty()
                ? null
                : report.candidates().getFirst();
        boolean outcomeRemoved =
                removed && review.status().isTerminal() && (itemState == null || itemState == ReviewItemState.TRIED);
        return new TrialDTO(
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
                outcomeRemoved);
    }

    /** A loaded trial as an MCP client may read it, and whether the client also gets its problems and citations. */
    public record ClientTrial(TrialDTO trial, boolean mayReadDetail) {}

    /** Checks a loaded trial again as the response is built, because an erasure can start after the load. */
    public ClientTrial forClient(long workspaceId, TrialDTO loaded, long accountId) {
        return new ClientTrial(loaded, mayReadDetail(workspaceId, loaded.id(), accountId));
    }

    /**
     * Whether an admin who may read the trial may still read what it found through an MCP client. On a person's work,
     * the admin gets the full result, as on the web (ADR 0110, update of 2026-12-23). Only an erasure keeps it out,
     * until it clears the report: of a person whose work the trial read, whom the source of that work names, or whose
     * words the trial copied.
     */
    public boolean mayReadDetail(long workspaceId, UUID trialId, long accountId) {
        var review = trials.find(workspaceId, trialId)
                .filter(found -> found.origin() == ReviewOrigin.TRIAL)
                .orElse(null);
        if (review == null || !trials.mayRead(workspaceId, review, accountId)) return false;
        // The source of removed work can be gone, and then only the erasure's own selection names whom it quoted.
        if (removals.held(Removals.Held.TRIAL, Set.of(trialId)).contains(trialId)) return false;
        // The report outlives the removal of the work that it read, on the web too.
        var item = items.findAlsoRemoved(workspaceId, review.itemId()).orElse(null);
        if (item == null
                || (item.sourceId() != null
                        && sourceSuppressions.isSuppressed(
                                workspaceId, item.kind().value(), item.sourceId()))) return false;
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
