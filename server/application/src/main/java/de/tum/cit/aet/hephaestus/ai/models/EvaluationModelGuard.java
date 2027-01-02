package de.tum.cit.aet.hephaestus.ai.models;

import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.testmode.ConditionalOnEvaluation;
import de.tum.cit.aet.hephaestus.platform.testmode.EvaluationWork;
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
        return scope.ids().stream()
                .anyMatch(workspaceId -> OrganizationJobs.workspace(workspaceId)
                        .call(() -> workspaces.existsByWorkspaceIdAndSealedApiKeyIsNotNull(workspaceId)));
    }
}
