package de.tum.cit.aet.hephaestus.practices.review;

import de.tum.cit.aet.hephaestus.core.auth.spi.WorkspaceAdminAssurance;
import de.tum.cit.aet.hephaestus.core.exception.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.evidence.ElementAnchor;
import de.tum.cit.aet.hephaestus.integration.core.framework.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemRef;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.practices.PracticeDrafts;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.review.dto.StartTrialRequestDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.TrialCitationDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.TrialDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.TrialOutcomeDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.TrialProblemDTO;
import de.tum.cit.aet.hephaestus.practices.review.report.TrialReport;
import de.tum.cit.aet.hephaestus.practices.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.practices.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewItemState;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewService;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewVersionKind;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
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
    private final PracticeDrafts drafts;
    private final PracticeVersionRepository versions;
    private final ReviewService reviews;
    private final ReviewRepository reviewRows;
    private final ReviewPracticeRepository assignments;
    private final ReviewItemRepository memberships;
    private final WorkspaceAdminAssurance adminAssurance;
    private final ItemDescriptorRegistry descriptors;
    private final TrialRunReader runs;
    private final TrialReaders readers;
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
        boolean team = item.kind().isTeamWork();
        // Before any version check, so a refused admin learns nothing about the team's versions.
        if (team) readers.requireTeamReader(workspaceId, item, accountId);
        // ADR 0118 decision 8, as ADR 0165 amended it on 2026-12-06: a trial reads GitHub and GitLab work, or one
        // pinned submitted version of team work. A kind without roles, such as a repository, has nobody to review, so
        // it is refused before its pin fetches anything.
        if (team && request.itemVersion() == null)
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.ITEM_INELIGIBLE,
                    "A trial of team work names the submitted version that it reviews.");
        if (!team && request.itemVersion() != null)
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.ITEM_INELIGIBLE, "Only a trial of team work names a version.");
        if (!team
                && (!item.kind().value().startsWith("scm.")
                        || descriptors
                                .descriptorFor(item.kind())
                                .map(d -> d.roles().isEmpty())
                                .orElse(true)))
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.ITEM_INELIGIBLE,
                    "A trial can read a GitHub or GitLab pull request, merge request or issue, or a submitted version"
                            + " of team work.");
        var trial = ReviewRequest.builder()
                .workspaceId(workspaceId)
                .itemId(item.itemId())
                .kind(ReviewKind.ITEM)
                .origin(ReviewOrigin.TRIAL)
                .requestedById(accountId)
                .practiceIds(List.of(practice.getId()))
                .practiceVersionId(
                        request.practiceVersionId() == null ? null : Long.parseLong(request.practiceVersionId()))
                // The exact version: a version that is gone refuses the trial, never the latest in its place.
                .version(team ? new ItemVersion(Objects.requireNonNull(request.itemVersion()), null) : null)
                .build();
        try {
            return reviews.request(trial);
        } catch (ItemCaptureException unavailable) {
            if (!team || unavailable.code() != ItemCaptureCode.ITEM_REMOVED) throw unavailable;
            var refusal = new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.ITEM_INELIGIBLE,
                    "This submitted version is no longer available. A trial reviews only the version that it names.",
                    null,
                    unavailable);
            refusal.getBody().setProperty("withheldReason", ItemCaptureCode.ITEM_REMOVED.name());
            throw refusal;
        }
    }

    private ItemRef item(long workspaceId, StartTrialRequestDTO request) {
        var url = request.itemUrl();
        if (url != null)
            return items.atUrl(workspaceId, url)
                    .orElseThrow(() -> new ReviewRequestRejected(
                            ReviewRequestRejected.Reason.ITEM_INELIGIBLE,
                            "No pull request, merge request or issue of this workspace has this address."));
        return items.require(workspaceId, Long.parseLong(Objects.requireNonNull(request.itemId())));
    }

    /**
     * The trial and what it found. A trial of team work quotes its version, so only a reader of the team's work reads
     * it (ADR 0165, amendments of 2026-12-06).
     */
    @Transactional(readOnly = true)
    public TrialDTO get(long workspaceId, UUID trialId, long accountId) {
        var review = reviewRows
                .findByIdAndWorkspaceId(trialId, workspaceId)
                .filter(found -> found.getOrigin() == ReviewOrigin.TRIAL)
                .orElseThrow(() -> new EntityNotFoundException("Trial", trialId.toString()));
        var tried = items.find(workspaceId, review.getItemId()).orElse(null);
        // A team trial reads a submitted version; one whose item is gone still refuses an outsider.
        if (tried == null
                ? review.getVersionKind() == ReviewVersionKind.SUBMITTED_VERSION
                : tried.kind().isTeamWork()) readers.requireTeamReader(workspaceId, tried, accountId);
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
        var report = review.getReport() == null ? null : json.treeToValue(review.getReport(), TrialReport.class);
        var candidate = report == null || report.candidates().isEmpty()
                ? null
                : report.candidates().getFirst();
        boolean outcomeRemoved = report == null
                && review.getStatus().isTerminal()
                && (member == null || member.getState() == ReviewItemState.TRIED);
        return new TrialDTO(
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
                member == null ? null : member.getReason(),
                candidate == null ? null : outcome(candidate),
                outcomeRemoved,
                runs.run(workspaceId, review, tried),
                runs.cost(workspaceId, review));
    }

    /** Whether the admin may read what the trial found through an MCP client (ADR 0110, update of 2026-11-16). */
    public boolean mayReadDetail(long workspaceId, UUID trialId, long accountId) {
        return readers.mayReadDetail(workspaceId, trialId, accountId);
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

    private static List<TrialCitationDTO> citations(List<EvidenceCitation> citations) {
        return citations.stream()
                .map(citation -> {
                    @Nullable ElementAnchor anchor = citation.anchor();
                    return new TrialCitationDTO(
                            citation.sourceKind().value(),
                            citation.path(),
                            citation.startLine(),
                            citation.endLine(),
                            citation.quote(),
                            anchor == null ? null : anchor.elementId(),
                            anchor == null ? null : anchor.labelAtCapture());
                })
                .toList();
    }
}
