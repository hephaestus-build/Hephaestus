package de.tum.cit.aet.hephaestus.testconfig;

import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.RETURNS_DEFAULTS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capability;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelCalls;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelCapabilitiesDTO;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelCapabilityProbe;
import de.tum.cit.aet.hephaestus.aimodels.catalog.ToolChoiceTestError;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppUserAuthorizationClient;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.credential.GitLabTokenRotationClient;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookClient;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineContentClient;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineDeletionCheck;
import de.tum.cit.aet.hephaestus.connections.provider.outline.credential.OutlineApiKeyClient;
import de.tum.cit.aet.hephaestus.connections.provider.outline.webhook.OutlineWebhookClient;
import de.tum.cit.aet.hephaestus.connections.provider.slack.connection.SlackOAuthClient;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewStarts;
import de.tum.cit.aet.hephaestus.work.spi.RecipientWork;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspacePurgeContributor;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.test.context.bean.override.mockito.MockReset;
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

    /**
     * Personal readiness needs a server that makes model calls in process. A test context without the agent runtime
     * stands in for one, so a person can be ready there. A call through it fails the test: a test that sends a personal
     * call builds the gateway itself.
     */
    @Bean
    @ConditionalOnProperty(name = RuntimeRole.AGENT_ENABLED_PROPERTY, havingValue = "false")
    RunModelCalls runModelCallsWithoutAgentRuntime() {
        return mock(RunModelCalls.class, invocation -> {
            if (invocation.getMethod().getDeclaringClass() == RunModelCalls.class)
                throw new AssertionError("This test context has no agent runtime to make a model call");
            return RETURNS_DEFAULTS.answer(invocation);
        });
    }

    /** No review starts, as on a server with the agent off. A test that needs a start says so, until it ends. */
    @Bean
    @Primary
    @ConditionalOnProperty(name = RuntimeRole.AGENT_ENABLED_PROPERTY, havingValue = "false")
    ReviewStarts reviewStartsWithoutAgentRuntime() {
        return mock(ReviewStarts.class, MockReset.after());
    }

    @Bean
    static SqlStatementCounter sqlStatementCounter() {
        return new SqlStatementCounter();
    }

    /** Delivery fixtures without a provider repository can supply its answer. Other reads check the real proof. */
    @Bean
    @Primary
    @ConditionalOnServerRole
    RecipientWork testRecipientWork(@Qualifier("recipientWorkQuery") RecipientWork current) {
        return mock(RecipientWork.class, MockReset.after().defaultAnswer(delegatesTo(current)));
    }

    @Bean
    static MeetingTransactions meetingTransactions() {
        return new MeetingTransactions();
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
    OutlineDeletionCheck outlineDeletionCheck() {
        return mock(OutlineDeletionCheck.class);
    }

    @Bean
    @Primary
    OutlineApiKeyClient outlineTokenClient() {
        return mock(OutlineApiKeyClient.class);
    }

    @Bean
    @Primary
    OutlineWebhookClient outlineWebhookClient() {
        return mock(OutlineWebhookClient.class);
    }

    @Bean
    @Primary
    SlackMessageService slackMessageService() {
        var slack = mock(SlackMessageService.class);
        declareSlackMessaging(slack);
        return slack;
    }

    public static void declareSlackMessaging(SlackMessageService slack) {
        // The server's start matches the bean to Slack's declaration.
        when(slack.kind()).thenReturn(IntegrationKind.SLACK);
        when(slack.capability()).thenReturn(Capability.MESSAGING);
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

    /** Each new GitLab connection asks for its token at once. An unstubbed look is one without an answer. */
    @Bean
    @Primary
    @Profile("!live")
    @ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
    GitLabTokenRotationClient gitLabTokenRotationTransport() {
        return mock(GitLabTokenRotationClient.class);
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
