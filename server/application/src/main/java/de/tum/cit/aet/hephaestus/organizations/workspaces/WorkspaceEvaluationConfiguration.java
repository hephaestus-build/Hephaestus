package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.platform.testmode.ConditionalOnEvaluation;
import de.tum.cit.aet.hephaestus.platform.testmode.EvaluationWork;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnEvaluation
class WorkspaceEvaluationConfiguration {

    @Bean
    EvaluationWork.Workspaces evaluationWorkspaces(WorkspaceRepository repository) {
        return repository::findIds;
    }
}
