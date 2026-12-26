package de.tum.cit.aet.hephaestus.testconfig;

import static org.mockito.Mockito.RETURNS_DEFAULTS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capability;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelCalls;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelCapabilitiesDTO;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelCapabilityProbe;
import de.tum.cit.aet.hephaestus.aimodels.catalog.ToolChoiceTestError;
import de.tum.cit.aet.hephaestus.connections.provider.calls.ProviderReads;
import de.tum.cit.aet.hephaestus.connections.provider.calls.ProviderReadsFixture;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppUserAuthorizationClient;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.credential.GitLabTokenRotationClient;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookClient;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineContentClient;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineDeletionCheck;
import de.tum.cit.aet.hephaestus.connections.provider.outline.credential.OutlineApiKeyClient;
import de.tum.cit.aet.hephaestus.connections.provider.outline.webhook.OutlineWebhookClient;
import de.tum.cit.aet.hephaestus.connections.provider.slack.connection.SlackOAuthClient;
import de.tum.cit.aet.hephaestus.delivery.notification.email.CapturingJavaMailSender;
import de.tum.cit.aet.hephaestus.delivery.spi.ProductFeedbackIssueUpdates;
import de.tum.cit.aet.hephaestus.delivery.spi.ProductFeedbackIssues;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.practices.catalog.BundledPracticeCatalog;
import de.tum.cit.aet.hephaestus.practices.catalog.BundledPracticeCatalogLoader;
import de.tum.cit.aet.hephaestus.work.scm.privacy.RestrictedSweeps;
import de.tum.cit.aet.hephaestus.work.sync.push.SyncEventHub;
import de.tum.cit.aet.hephaestus.work.sync.push.SyncEventHubFixture;
import de.tum.cit.aet.hephaestus.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspacePurgeContributor;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

@TestConfiguration(proxyBeanMethods = false)
public class SharedTestDoubles {
    /** One practice for each kind of item, one with a script, and one that also scans files. */
    private static final Set<String> SMALL_CATALOG = Set.of(
            "scope-one-reviewable-change",
            "engaging-with-inline-review-comments",
            "handles-errors-instead-of-swallowing-them",
            "issue-points-to-relevant-context",
            "leaves-useful-specific-review-comments",
            "published-decisions-name-the-alternatives",
            "asks-answerable-questions");

    /**
     * Every save tests the model it saved, so an unstubbed probe answers as one without an agent runtime: the test does
     * not finish and stores nothing. The double of a test answers the same, so it stubs only the result it needs.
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

    @Bean
    static SqlStatementCounter sqlStatementCounter() {
        return new SqlStatementCounter();
    }

    @Bean
    static MeetingTransactions meetingTransactions() {
        return new MeetingTransactions();
    }

    @Bean
    static RestrictedSweeps.OneLock restrictedSweepsWithOneLock() {
        return new RestrictedSweeps.OneLock();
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

    /** A provider that a test stops is asked again at once, as often as the application asks. */
    @Bean
    @Primary
    ProviderReads providerReadsWithoutWaits() {
        return ProviderReadsFixture.withoutWaits();
    }

    /** Takes the place of the application's own hub, so that one hub holds every stream. */
    @Bean
    @ConditionalOnServerRole
    SyncEventHub syncEventHub(
            ObjectMapper objectMapper, MeterRegistry meterRegistry, StandingWorkspaceAccess standingAccess) {
        return SyncEventHubFixture.withShortWindow(objectMapper, meterRegistry, standingAccess);
    }

    /**
     * A new workspace gets a copy of each practice of this catalog, so it has only the practices that differ in what
     * they read. A test of all that a release ships injects the bean {@code bundledPracticeCatalogLoader}.
     */
    @Bean
    @Primary
    @ConditionalOnServerRole
    BundledPracticeCatalogLoader smallPracticeCatalog(
            @Qualifier("bundledPracticeCatalogLoader") BundledPracticeCatalogLoader shipped) {
        var practices = shipped.catalog().practices().stream()
                .filter(practice -> SMALL_CATALOG.contains(practice.slug()))
                .toList();
        if (practices.size() != SMALL_CATALOG.size())
            throw new IllegalStateException("The release no longer ships each practice of the small catalog");
        var groups = shipped.catalog().groups().stream()
                .filter(group -> practices.stream()
                        .anyMatch(practice ->
                                group.slug().equals(practice.definition().groupSlug())))
                .toList();
        // Every new workspace asks it, and a mock keeps each call unless it is stub-only.
        var loader = mock(BundledPracticeCatalogLoader.class, withSettings().stubOnly());
        when(loader.catalog()).thenReturn(new BundledPracticeCatalog(groups, practices));
        return loader;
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

    /** Stands in for the mail server: the test settings name none, so there is no other sender. */
    @Bean
    @Primary
    CapturingJavaMailSender capturingJavaMailSender() {
        return new CapturingJavaMailSender();
    }

    // One adapter implements both interfaces. Both are replaced, so that no call reaches the provider.
    @Bean
    @Primary
    ProductFeedbackIssues productFeedbackIssues() {
        return mock(ProductFeedbackIssues.class);
    }

    @Bean
    @Primary
    ProductFeedbackIssueUpdates productFeedbackIssueUpdates() {
        return mock(ProductFeedbackIssueUpdates.class);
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
