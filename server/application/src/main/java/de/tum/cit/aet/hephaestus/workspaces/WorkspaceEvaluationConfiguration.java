package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.platform.evaluation.ConditionalOnEvaluation;
import de.tum.cit.aet.hephaestus.platform.evaluation.EvaluationWork;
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
