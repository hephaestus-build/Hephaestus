package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.testmode.ConditionalOnEvaluation;
import de.tum.cit.aet.hephaestus.platform.testmode.EvaluationWork;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnEvaluation
@RequiredArgsConstructor
class EvaluationConnectionGuard implements SmartInitializingSingleton {

    private final ConnectionRepository connections;
    private final ConnectionsOfOrganization visits;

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
        return visits.collect(
                        scope.ids(),
                        workspace ->
                                List.of(connections.existsByWorkspaceIdAndCredentialsEncryptedIsNotNull(workspace)))
                .contains(true);
    }
}
