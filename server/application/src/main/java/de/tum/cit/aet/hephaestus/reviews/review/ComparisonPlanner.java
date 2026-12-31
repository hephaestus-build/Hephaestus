package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmModelUnavailableException;
import de.tum.cit.aet.hephaestus.agentruns.run.model.AdmittedRunModel;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelStarts;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.context.CaseFiles;
import de.tum.cit.aet.hephaestus.reviews.review.CaseAccess.Capture;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCapture;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries.ReviewWorkspace;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Plans each version on the stored work, with the rights that its owner has now. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ComparisonPlanner {
    private final WorkspaceQueries workspaces;
    private final CaseFiles files;
    private final CaseRows cases;
    private final ReviewPlanner planner;
    private final ReviewSourceReads reads;
    private final RunModelRoutes routes;
    private final RunModelStarts prices;
    private final ReviewRuntimeQuery runtime;
    private final ReviewRepository reviews;

    record Selection(
            ReviewRequest request,
            ReviewWorkspace workspace,
            ItemSnapshot pinned,
            ReviewPlanner.Plan plan,
            Set<SourceKind> sources,
            AdmittedRunModel model) {}

    /** No source outside the saved set may be requested. */
    List<Selection> select(Capture capture, List<Long> versions) {
        long ws = capture.workspace();
        var workspace = workspaces.findById(ws).orElseThrow(AvailableCases::unknown);
        var material = cases.material(capture);
        ItemSnapshot pinned;
        Set<SourceKind> saved;
        if (material.isPresent()) {
            pinned = material.orElseThrow().snapshot();
            saved = material.orElseThrow().sources();
        } else {
            var source = files.read(ws, capture.account(), capture.id(), capture.digest())
                    .source();
            pinned = source.snapshot();
            saved = source.manifest().sources().stream()
                    .map(SourceCapture::kind)
                    .collect(Collectors.toSet());
        }
        if (!pinned.version().value().equals(capture.version())
                || pinned.item().workspaceId() != ws
                || pinned.item().itemId() != capture.item()) throw CaseFiles.incomplete();
        var selections = new ArrayList<Selection>();
        for (long version : versions) {
            var request = ReviewRequest.builder()
                    .kind(ReviewKind.TRIAL)
                    .origin(ReviewOrigin.TRIAL)
                    .workspaceId(ws)
                    .requestedById(capture.account())
                    .itemId(capture.item())
                    .version(pinned.version())
                    .practiceIds(List.of(capture.dependencies().practiceId()))
                    .practiceVersionId(version)
                    .build();
            var plan = planner.savedTrial(request, workspace, pinned);
            var sources = reads.readKinds(pinned, plan.gatedDefinitions());
            if (!saved.containsAll(sources))
                throw new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.ITEM_INELIGIBLE, ReviewRefusal.CASE_SOURCE_MISSING);
            var model = model(ws, plan.planned().getFirst().roles());
            selections.add(new Selection(request, workspace, pinned, plan, sources, model));
        }
        return selections;
    }

    /** What the tests would cost at the current prices. It reserves nothing, and nothing depends on it later. */
    ComparisonPlanDTO estimate(Capture capture, List<Long> versions) {
        var shown = new ArrayList<ComparisonPlanDTO.Version>();
        BigDecimal total = BigDecimal.ZERO;
        for (var selection : select(capture, versions)) {
            var version = selection.plan().planned().getFirst().version();
            var model = selection.model();
            var scope =
                    selection.sources().stream().map(SourceKind::value).sorted().collect(Collectors.joining(", "));
            shown.add(new ComparisonPlanDTO.Version(
                    Long.toString(version.id()),
                    version.number(),
                    scope.isEmpty() ? capture.dependencies().kind() : scope,
                    model.upstreamModelId()));
            var cost = reviews.lastTrialForEstimate(capture.workspace(), capture.account(), version.id())
                    .map(id -> runtime.usage(capture.workspace(), id))
                    .filter(usage -> usage.calls() > 0 && !usage.includesUpperBound())
                    .flatMap(usage -> prices.cost(model.price(), usage.inputTokens(), usage.outputTokens()));
            total = total == null || cost.isEmpty() ? null : total.add(cost.get());
        }
        return new ComparisonPlanDTO(total, "USD", shown, capture.dependencies().limitations());
    }

    private AdmittedRunModel model(long ws, List<Long> roles) {
        var route = routes.routeForPeople(
                        ws,
                        RunModelUse.PRACTICE_REVIEW,
                        Collections.singletonList(roles.size() == 1 ? roles.getFirst() : null))
                .orElseThrow(ReviewRequestRejected::modelUnavailable);
        try {
            return prices.admit(route);
        } catch (LlmModelUnavailableException unavailable) {
            throw ReviewRequestRejected.modelUnavailable(unavailable);
        }
    }
}
