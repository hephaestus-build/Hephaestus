package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.platform.evaluation.ConditionalOnEvaluation;
import de.tum.cit.aet.hephaestus.platform.evaluation.EvaluationWork;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnEvaluation
@RequiredArgsConstructor
class EvaluationConnectionGuard implements SmartInitializingSingleton {

    private final ConnectionRepository connections;

    private final EvaluationWork.Workspaces scope;
    private final OrganizationJobs organizations;

    @Override
    public void afterSingletonsInstantiated() {
        if (organizations.all().stream()
                .anyMatch(organization -> organization.bind().call(this::holdsCredentials))) {
            throw new IllegalStateException("Controlled clock cannot run with stored integration credentials");
        }
    }

    private boolean holdsCredentials() {
        var workspaceIds = scope.ids();
        return !workspaceIds.isEmpty()
                && connections.existsByWorkspaceIdInAndCredentialsEncryptedIsNotNull(workspaceIds);
    }
}
