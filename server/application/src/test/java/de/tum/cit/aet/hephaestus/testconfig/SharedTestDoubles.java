package de.tum.cit.aet.hephaestus.testconfig;

import static org.mockito.Mockito.RETURNS_DEFAULTS;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.ai.budgets.LlmModelCapabilityProbe;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelCapabilitiesDTO;
import de.tum.cit.aet.hephaestus.ai.models.ToolChoiceTestError;
import de.tum.cit.aet.hephaestus.ai.models.run.model.RunModelCalls;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations;
import de.tum.cit.aet.hephaestus.context.evidence.pin.InMemoryEvidenceObjects;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppUserAuthorizationClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabWebhookClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.credential.GitLabTokenRotationClient;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineWebhookClient;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.credential.OutlineApiKeyClient;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection.SlackOAuthClient;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeContributor;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewStarts;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.mockito.Answers;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.test.context.bean.override.mockito.MockReset;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.client.ResourceAccessException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

@TestConfiguration(proxyBeanMethods = false)
public class SharedTestDoubles {
    /**
     * The agent runtime of the test server. A test says what the runtime answers, until the test ends. Without that,
     * the runtime accepts text runs and session wakes. It knows no run that a caller stops or erases and refuses
     * other calls. A context that imports only this class has the runtime and no other double.
     */
    @TestConfiguration(proxyBeanMethods = false)
    public static class AgentRuntime {
        // The suite that runs against a real runtime sets the property and keeps the real client.
        @Bean
        @Primary
        @ConditionalOnProperty(name = "hephaestus.review.test", havingValue = "false", matchIfMissing = true)
        RuntimeClient scriptedRuntime() {
            return mock(RuntimeClient.class, MockReset.after().defaultAnswer(call -> switch (call.getMethod()
                    .getName()) {
                case "startText" -> runtimeState("queued");
                case "control", "eraseText" -> runtimeState("absent");
                default -> {
                    if (call.getMethod().getName().equals("post")
                            && "event".equals(call.getArgument(0))
                            && "system".equals(call.getArgument(3))
                            && call.getArgument(5) instanceof JsonNode envelope
                            && "wake".equals(envelope.at("/body/kind").asString(""))
                            && "event".equals(envelope.at("/cause/source").asString(""))
                            && envelope.at("/cause/id").asString("").equals(call.getArgument(4))
                            && ("session:" + envelope.path("to").asString("")).equals(call.getArgument(2))) {
                        var answer = JsonNodeFactory.instance.objectNode().put("ok", true);
                        answer.putObject("value").put("position", 1);
                        yield answer;
                    }
                    if (call.getMethod().getDeclaringClass() == RuntimeClient.class)
                        throw new ResourceAccessException("No test said what the runtime answers");
                    yield RETURNS_DEFAULTS.answer(call);
                }
            }));
        }
    }

    /** The answer of the runtime that took a request. */
    public static JsonNode runtimeState(String state) {
        var reply = JsonNodeFactory.instance.objectNode().put("ok", true);
        reply.putObject("value").put("state", state);
        return reply;
    }

    /** The answer of the runtime that refused a request. */
    public static JsonNode runtimeRefusal(String reason) {
        return JsonNodeFactory.instance.objectNode().put("ok", false).put("reason", reason);
    }

    @Bean
    @Primary
    @ConditionalOnProperty("hephaestus.review.test")
    SourceOperations reviewSources() {
        return mock(SourceOperations.class, MockReset.after());
    }

    @Bean
    @Primary
    @ConditionalOnProperty("hephaestus.review.test")
    InMemoryEvidenceObjects reviewObjects() {
        return new InMemoryEvidenceObjects();
    }

    /**
     * Every save tests the model it saved, so an unstubbed probe answers that the test did not finish, and nothing is
     * stored. A reset keeps this answer, so a test stubs only the result it needs.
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
     * Personal readiness needs a server that makes model calls in process. A test context stands in for one,
     * so a person can be ready there. A call through it fails the test: a test that sends a personal
     * call builds the gateway itself.
     */
    @Bean
    RunModelCalls runModelCallsWithoutAgentRuntime() {
        return mock(RunModelCalls.class, invocation -> {
            if (invocation.getMethod().getDeclaringClass() == RunModelCalls.class)
                throw new AssertionError("This test context has no agent runtime to make a model call");
            return RETURNS_DEFAULTS.answer(invocation);
        });
    }

    /** No review starts, although the test server has an agent runtime. A test that needs a start says so, until it ends. */
    @Bean
    @Primary
    ReviewStarts noReviewStarts() {
        return mock(ReviewStarts.class, MockReset.after());
    }

    @Bean
    static SqlStatementCounter sqlStatementCounter() {
        return new SqlStatementCounter();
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
    OutlineContent outlineContentClient() {
        return mock(OutlineContent.class, call -> switch (call.getMethod().getName()) {
            case "catalog" -> new OutlineContent.Entries(List.of());
            case "collectionDeleted" -> OutlineContent.Deletion.UNKNOWN;
            case "text" ->
                switch ((OutlineContent.Part) call.getArgument(1)) {
                    case ARCHIVE, DOCUMENTS -> new OutlineContent.Listing(List.of());
                    case TREE -> new OutlineContent.Text("[]");
                    case null, default -> OutlineContent.Absent.INSTANCE;
                };
            default -> Answers.RETURNS_DEFAULTS.answer(call);
        });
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

    /** An error that no code catches stands for the end of the server: nothing after it runs. */
    public static final class ServerStopped extends Error {
        private static final long serialVersionUID = 1L;
    }

    public static final class LateFailingWorkspacePurgeContributor implements WorkspacePurgeContributor {

        private final AtomicBoolean fail = new AtomicBoolean();
        private final AtomicBoolean serverStops = new AtomicBoolean();

        public void setFail(boolean fail) {
            this.fail.set(fail);
        }

        public void setServerStops(boolean serverStops) {
            this.serverStops.set(serverStops);
        }

        @Override
        public void deleteWorkspaceData(Long workspaceId) {
            if (fail.get()) {
                throw new IllegalStateException("late purge failure");
            }
            if (serverStops.get()) throw new ServerStopped();
        }

        @Override
        public int getOrder() {
            return Integer.MAX_VALUE;
        }
    }
}
