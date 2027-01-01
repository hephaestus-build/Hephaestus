package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.ai.models.LlmModelUnavailableException;
import de.tum.cit.aet.hephaestus.ai.models.run.model.AdmittedRunModel;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelRoutes;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelStarts;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelUse;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.learning.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries.ReviewWorkspace;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.CaseAccess.SavedCase;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Plans each version on the stored work, with the rights that its owner has now. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ComparisonPlanner {
    private final WorkspaceQueries workspaces;
    private final CaseRows cases;
    private final ReviewPlanner planner;
    private final JsonMapper json;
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

    List<Selection> select(SavedCase savedCase, List<Long> versions) {
        long ws = savedCase.workspace();
        var workspace = workspaces.findById(ws).orElseThrow(AvailableCases::unknown);
        var pinned =
                cases.material(savedCase).orElseThrow(AvailableCases::unknown).snapshot();
        if (!pinned.version().value().equals(savedCase.version())
                || pinned.item().workspaceId() != ws
                || pinned.item().itemId() != savedCase.item()) throw AvailableCases.unknown();
        var selections = new ArrayList<Selection>();
        for (long version : versions) {
            var request = ReviewRequest.builder()
                    .kind(ReviewKind.TRIAL)
                    .origin(ReviewOrigin.TRIAL)
                    .workspaceId(ws)
                    .requestedById(savedCase.account())
                    .itemId(savedCase.item())
                    .version(pinned.version())
                    .practiceIds(List.of(savedCase.dependencies().practiceId()))
                    .practiceVersionId(version)
                    .build();
            var plan = planner.savedTrial(request, workspace, pinned);
            var sources = plan.gatedVersions().stream()
                    .map(versionFacts -> json.treeToValue(versionFacts.definition(), PracticeDefinition.class))
                    .flatMap(definition -> definition.reads().sources().stream())
                    .map(read -> read.source())
                    .collect(Collectors.toSet());
            var model = model(ws, plan.planned().getFirst().roles());
            selections.add(new Selection(request, workspace, pinned, plan, sources, model));
        }
        return selections;
    }

    /** What the tests would cost at the current prices. It reserves nothing, and nothing depends on it later. */
    ComparisonPlanDTO estimate(SavedCase savedCase, List<Long> versions) {
        var shown = new ArrayList<ComparisonPlanDTO.Version>();
        BigDecimal total = BigDecimal.ZERO;
        for (var selection : select(savedCase, versions)) {
            var version = selection.plan().planned().getFirst().version();
            var model = selection.model();
            var scope =
                    selection.sources().stream().map(SourceKind::value).sorted().collect(Collectors.joining(", "));
            shown.add(new ComparisonPlanDTO.Version(
                    Long.toString(version.id()),
                    version.number(),
                    scope.isEmpty() ? savedCase.dependencies().kind() : scope,
                    model.upstreamModelId()));
            var cost = reviews.lastTrialForEstimate(savedCase.workspace(), savedCase.account(), version.id())
                    .map(id -> runtime.usage(savedCase.workspace(), id))
                    .filter(usage -> usage.calls() > 0 && !usage.includesUpperBound())
                    .flatMap(usage -> prices.cost(model.price(), usage.inputTokens(), usage.outputTokens()));
            total = total == null || cost.isEmpty() ? null : total.add(cost.get());
        }
        return new ComparisonPlanDTO(
                total, "USD", shown, savedCase.dependencies().limitations());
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
