package de.tum.cit.aet.hephaestus.calibration.review;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.WorkspaceAdminAssurance;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.calibration.review.dto.SaveCaseRequestDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.StartTrialRequestDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.TrialCitationDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.TrialDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.TrialOutcomeDTO;
import de.tum.cit.aet.hephaestus.calibration.review.dto.TrialProblemDTO;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeState;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRefusal;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.review.SavedCaseDTO;
import de.tum.cit.aet.hephaestus.reviews.review.SavedCases;
import de.tum.cit.aet.hephaestus.reviews.review.TrialReviews;
import de.tum.cit.aet.hephaestus.reviews.review.report.TrialReport;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCaptureDecision;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.OpenWork;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppressions;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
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
    private final OpenWork work;
    private final TransactionOperations transactions;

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

    /** Whether only a scan reviews the kind, such as a file, for a practice of the item that holds it. */
    private boolean isReviewedOnlyByScans(ItemKind kind) {
        return descriptors
                .descriptorFor(kind)
                .map(descriptor ->
                        descriptor.reviewCapabilities().scanItemKinds().contains(kind))
                .orElse(false);
    }

    private ReviewRequest.ReviewRequestBuilder trialRequest(
            long workspaceId, StartTrialRequestDTO request, long accountId) {
        // A draft practice exists to be tried, so the trial reads drafts too.
        long practice = practices.bySlug(workspaceId, request.practiceSlug(), null).stream()
                .findFirst()
                .orElseThrow(() -> new EntityNotFoundException("Practice", request.practiceSlug()));
        var item = item(workspaceId, request);
        // The trial shows the admin lines of this work, so to an admin who cannot open it, the work is not there.
        if (!work.opens(workspaceId, PersonAct.fromPrincipal(), item.itemId())) {
            if (request.itemUrl() == null) throw new EntityNotFoundException("Item", String.valueOf(request.itemId()));
            throw unknownAddress();
        }
        if (item.kind().isCapturedWork() || isReviewedOnlyByScans(item.kind()))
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
        if (url != null) return items.atUrl(workspaceId, url).orElseThrow(PracticeTrialService::unknownAddress);
        return items.require(workspaceId, Long.parseLong(Objects.requireNonNull(request.itemId())));
    }

    private static ReviewRequestRejected unknownAddress() {
        return new ReviewRequestRejected(ReviewRequestRejected.Reason.ITEM_INELIGIBLE, ReviewRefusal.ADDRESS_UNKNOWN);
    }

    /** Who cannot open the work now, also the admin who started the trial, reads the outcome without its words. */
    @Transactional(propagation = Propagation.NEVER)
    public TrialDTO get(long workspaceId, UUID trialId, long accountId) {
        return read(workspaceId, trialId, accountId).trial();
    }

    /** The tool of the work is asked between two transactions, and the second one reads what is shown. */
    private ClientTrial read(long workspaceId, UUID trialId, long accountId) {
        var found = inTransaction(() -> {
            var trial = requireTrial(workspaceId, trialId, accountId);
            return new Found(trial, trial.report() == null ? client(workspaceId, trial, true) : null);
        });
        // A client asks again and again while the trial runs. There is nothing to withhold yet, so no tool is asked.
        if (found.withoutReport() != null) return found.withoutReport();
        boolean opens =
                work.opens(workspaceId, PersonAct.fromPrincipal(), found.trial().itemId());
        return inTransaction(() -> client(workspaceId, requireTrial(workspaceId, trialId, accountId), opens));
    }

    private record Found(TrialReviews.Trial trial, @Nullable ClientTrial withoutReport) {}

    private ClientTrial client(long workspaceId, TrialReviews.Trial trial, boolean opens) {
        return new ClientTrial(dto(workspaceId, trial, opens), opens && mayReadDetail(workspaceId, trial));
    }

    private <T> T inTransaction(Supplier<T> unit) {
        return Objects.requireNonNull(transactions.execute(status -> unit.get()));
    }

    private TrialReviews.Trial requireTrial(long workspaceId, UUID trialId, long accountId) {
        return trials.find(workspaceId, trialId, accountId)
                .orElseThrow(() -> new EntityNotFoundException("Trial", trialId.toString()));
    }

    private TrialDTO dto(long workspaceId, TrialReviews.Trial review, boolean opens) {
        var trialId = review.id();
        var assignment = trials.practices(workspaceId, trialId).getFirst();
        long versionId = Objects.requireNonNull(assignment.practiceVersionId());
        var version = Objects.requireNonNull(
                practices.versions(workspaceId, Set.of(versionId)).get(versionId));
        var practice = Objects.requireNonNull(
                practices.practices(workspaceId, Set.of(version.practiceId())).get(version.practiceId()));
        // Person erasure can remove the membership; the trial then reads as one whose report was cleared.
        var member = trials.items(workspaceId, trialId).stream().findFirst().orElse(null);
        var storedReport = review.report();
        boolean removed = storedReport == null;
        var reason = member == null ? null : member.reason();
        var report = removed ? null : json.treeToValue(Objects.requireNonNull(storedReport), TrialReport.class);
        var candidate = report == null || report.candidates().isEmpty()
                ? null
                : report.candidates().getFirst();
        boolean outcomeRemoved =
                removed && review.status().isTerminal() && (member == null || member.state() == ReviewItemState.TRIED);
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
                candidate == null
                        ? null
                        : outcome(candidate, assignment.captureDecision(), !opens || review.detailWithheld()),
                outcomeRemoved);
    }

    /** A loaded trial as an MCP client may read it, and whether the client also gets its problems and citations. */
    public record ClientTrial(TrialDTO trial, boolean mayReadDetail) {}

    /** Checks a loaded trial again as the response is built, because an erasure can start after the load. */
    @Transactional(propagation = Propagation.NEVER)
    public ClientTrial forClient(long workspaceId, TrialDTO loaded, long accountId) {
        return read(workspaceId, loaded.id(), accountId);
    }

    /**
     * The client needs current access to the source as on the web. It also checks for erasures that have started
     * but have yet to clear the report.
     */
    private boolean mayReadDetail(long workspaceId, TrialReviews.Trial trial) {
        if (trial.detailWithheld()) return false;
        var trialId = trial.id();
        // The source of removed work can be gone, and then only the erasure's own selection names whom it quoted.
        if (removals.held(Removals.Held.TRIAL, Set.of(trialId)).contains(trialId)) return false;
        // The report outlives the removal of the work that it read, on the web too.
        var item = items.findAlsoRemoved(workspaceId, trial.itemId()).orElse(null);
        if (item == null) return false;
        if (item.kind().isDocument()) {
            if (sourceSuppressions.document(item).suppressed()) return false;
        } else if (item.sourceId() != null
                && sourceSuppressions.isSuppressed(workspaceId, item.kind().value(), item.sourceId())) return false;
        var developers = Set.copyOf(trials.people(workspaceId, trialId));
        return removals.removedAccounts(developers).isEmpty();
    }

    private static TrialOutcomeDTO outcome(
            ResultCandidate candidate, @Nullable JsonNode captured, boolean detailWithheld) {
        // The web contract requires strings and lists. Only the outcome code can leave the report.
        if (detailWithheld) return new TrialOutcomeDTO(candidate.outcome(), "", "", List.of(), List.of(), null);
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
