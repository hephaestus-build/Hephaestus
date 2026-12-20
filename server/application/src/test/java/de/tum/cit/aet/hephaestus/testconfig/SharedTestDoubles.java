package de.tum.cit.aet.hephaestus.testconfig;

import static org.mockito.Mockito.RETURNS_DEFAULTS;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModelCapabilitiesDTO;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.LlmModelCapabilityProbe;
import de.tum.cit.aet.hephaestus.aimodels.agent.catalog.ToolChoiceTestError;
import de.tum.cit.aet.hephaestus.integration.outline.client.OutlineContentClient;
import de.tum.cit.aet.hephaestus.integration.outline.client.OutlineTokenClient;
import de.tum.cit.aet.hephaestus.integration.outline.client.OutlineWebhookClient;
import de.tum.cit.aet.hephaestus.integration.scm.github.app.GitHubAppUserAuthorizationClient;
import de.tum.cit.aet.hephaestus.integration.scm.gitlab.common.GitLabWebhookClient;
import de.tum.cit.aet.hephaestus.integration.slack.connect.SlackOAuthClient;
import de.tum.cit.aet.hephaestus.integration.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspacePurgeContributor;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.transaction.PlatformTransactionManager;

@TestConfiguration(proxyBeanMethods = false)
public class SharedTestDoubles {
    /**
     * Every save tests the model it saved, so an unstubbed probe answers as one without an agent runtime: the test does
     * not finish and stores nothing. A reset keeps this answer, so a test stubs only the result it needs.
     */
    @Bean
    @Primary
    LlmModelCapabilityProbe modelCapabilityProbe() {
        return mock(
                LlmModelCapabilityProbe.class,
                invocation -> invocation.getMethod().getReturnType() == LlmModelCapabilitiesDTO.class
                        ? LlmModelCapabilitiesDTO.notFinished(ToolChoiceTestError.PROBE_UNAVAILABLE)
                        : RETURNS_DEFAULTS.answer(invocation));
    }

    @Bean
    static SqlStatementCounter sqlStatementCounter() {
        return new SqlStatementCounter();
    }

    @Bean
    SqlReadMeasurement sqlReadMeasurement(SqlStatementCounter statements, PlatformTransactionManager manager) {
        return new SqlReadMeasurement(statements, manager);
    }

    @Bean
    SqlRequestTrace sqlRequestTrace(SqlStatementCounter statements) {
        return new SqlRequestTrace(statements);
    }

    @Bean
    QueryPlans queryPlans(Environment environment) {
        return new QueryPlans(environment);
    }

    @Bean
    @Primary
    OutlineContentClient outlineContentClient() {
        return mock(OutlineContentClient.class);
    }

    @Bean
    @Primary
    OutlineTokenClient outlineTokenClient() {
        return mock(OutlineTokenClient.class);
    }

    @Bean
    @Primary
    OutlineWebhookClient outlineWebhookClient() {
        return mock(OutlineWebhookClient.class);
    }

    @Bean
    @Primary
    SlackMessageService slackMessageService() {
        return mock(SlackMessageService.class);
    }

    @Bean
    @Primary
    SlackOAuthClient slackOAuthClient() {
        return mock(SlackOAuthClient.class);
    }

    @Bean
    @Primary
    GitHubAppUserAuthorizationClient gitHubAppUserAuthorizationClient() {
        return mock(GitHubAppUserAuthorizationClient.class);
    }

    @Bean
    @Primary
    @Profile("!live")
    @ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
    GitLabWebhookClient gitLabWebhookTransport() {
        return mock(GitLabWebhookClient.class);
    }

    @Bean
    LateFailingWorkspacePurgeContributor lateFailingWorkspacePurgeContributor() {
        return new LateFailingWorkspacePurgeContributor();
    }

    public static final class LateFailingWorkspacePurgeContributor implements WorkspacePurgeContributor {

        private final AtomicBoolean fail = new AtomicBoolean();

        public void setFail(boolean fail) {
            this.fail.set(fail);
        }

        @Override
        public void deleteWorkspaceData(Long workspaceId) {
            if (fail.get()) {
                throw new IllegalStateException("late purge failure");
            }
        }

        @Override
        public int getOrder() {
            return Integer.MAX_VALUE;
        }
    }
}
