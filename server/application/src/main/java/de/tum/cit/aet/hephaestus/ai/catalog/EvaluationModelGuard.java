package de.tum.cit.aet.hephaestus.ai.catalog;

import de.tum.cit.aet.hephaestus.platform.evaluation.ConditionalOnEvaluation;
import de.tum.cit.aet.hephaestus.platform.evaluation.EvaluationWork;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnEvaluation
@RequiredArgsConstructor
class EvaluationModelGuard implements SmartInitializingSingleton {

    private final LlmConnectionRepository instance;
    private final WorkspaceLlmConnectionRepository workspaces;

    private final EvaluationWork.Workspaces scope;
    private final OrganizationJobs organizations;

    @Override
    public void afterSingletonsInstantiated() {
        if (instance.existsBySealedApiKeyIsNotNull()
                || organizations.all().stream()
                        .anyMatch(organization -> organization.bind().call(this::holdsKey))) {
            throw new IllegalStateException("Controlled clock cannot run with stored model credentials");
        }
    }

    private boolean holdsKey() {
        var workspaceIds = scope.ids();
        return !workspaceIds.isEmpty() && workspaces.existsByWorkspaceIdInAndSealedApiKeyIsNotNull(workspaceIds);
    }
}
