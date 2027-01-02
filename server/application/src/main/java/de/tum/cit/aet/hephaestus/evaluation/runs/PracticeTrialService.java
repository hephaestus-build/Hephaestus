package de.tum.cit.aet.hephaestus.evaluation.runs;

import de.tum.cit.aet.hephaestus.accounts.signin.spi.WorkspaceAdminAssurance;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.OpenWork;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.SaveCaseRequestDTO;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.StartTrialRequestDTO;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.TrialCitationDTO;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.TrialDTO;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.TrialOutcomeDTO;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.TrialProblemDTO;
import de.tum.cit.aet.hephaestus.learning.contract.Practices;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeState;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckCandidate;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRefusal;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.runs.SavedCaseDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.SavedCases;
import de.tum.cit.aet.hephaestus.reviews.runs.TrialReviews;
import de.tum.cit.aet.hephaestus.reviews.runs.TrialReviews.DetailWithheldReason;
import de.tum.cit.aet.hephaestus.reviews.runs.report.TrialReport;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewService;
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
import tools.jackson.databind.json.JsonMapper;

/**
 * Starts and reads trials: a workspace admin runs one practice on one item through capture, the runner and admission,
 * and reads what it found, while no check records it (ADR 0118 decisions 8 to 10).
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

    private ReviewRequest.ReviewRequestBuilder trialRequest(
            long workspaceId, StartTrialRequestDTO request, long accountId) {
        // A draft practice exists to be tried, so the trial reads drafts too.
        long practice = practices.bySlug(workspaceId, request.practiceSlug(), null).stream()
                .findFirst()
                .orElseThrow(() -> new EntityNotFoundException("Practice", request.practiceSlug()));
        var item = item(workspaceId, request);
        // The trial shows the admin lines of this work, so to an admin who cannot open it, the work is not there.
        if (!work.opens(workspaceId, PersonAct.fromPrincipal(), item.itemId())) {
            var url = request.itemUrl();
            if (url == null) throw new EntityNotFoundException("Item", String.valueOf(request.itemId()));
            items.requireToolAnswers(workspaceId, url);
            throw unknownAddress();
        }
        if (item.kind().isCapturedWork() || !descriptors.require(item.kind()).reviewable())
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
        var item = items.find(workspaceId, trial.itemId()).orElse(null);
        var reason = trial.detailWithheldReason();
        if (item == null) reason = DetailWithheldReason.SOURCE_REMOVED;
        else if (!opens && reason == null) reason = DetailWithheldReason.ACCESS_REQUIRED;
        return new ClientTrial(
                dto(workspaceId, trial, reason),
                reason == null && item != null && mayReadDetail(workspaceId, trial, item));
    }

    private <T> T inTransaction(Supplier<T> unit) {
        return Objects.requireNonNull(transactions.execute(status -> unit.get()));
    }

    private TrialReviews.Trial requireTrial(long workspaceId, UUID trialId, long accountId) {
        return trials.find(workspaceId, trialId, accountId)
                .orElseThrow(() -> new EntityNotFoundException("Trial", trialId.toString()));
    }

    private TrialDTO dto(long workspaceId, TrialReviews.Trial review, @Nullable DetailWithheldReason detailReason) {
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
                candidate == null ? null : outcome(candidate, assignment.notRead(), detailReason),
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
    private boolean mayReadDetail(long workspaceId, TrialReviews.Trial trial, ItemRef item) {
        var trialId = trial.id();
        // The source of removed work can be gone, and then only the erasure's own selection names whom it quoted.
        if (removals.held(Removals.Held.TRIAL, Set.of(trialId)).contains(trialId)) return false;
        if (sourceSuppressions.cause(item).suppressed()) return false;
        var developers = Set.copyOf(trials.people(workspaceId, trialId));
        return removals.removedAccounts(developers).isEmpty();
    }

    private static TrialOutcomeDTO outcome(
            CheckCandidate candidate, @Nullable String notRead, @Nullable DetailWithheldReason detailReason) {
        // The web contract requires strings and lists. Only the outcome code can leave the report.
        if (detailReason != null)
            return new TrialOutcomeDTO(candidate.outcome(), "", "", List.of(), List.of(), null, detailReason);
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
                notRead,
                null);
    }

    private static List<TrialCitationDTO> citations(List<EvidenceCitation> citations) {
        return citations.stream().map(TrialCitationDTO::of).toList();
    }
}
