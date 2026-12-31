package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaAnnotation;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.properties.HasAnnotations;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.WorkspacePurgeAdmission;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.stereotype.Component;

/**
 * Pins the {@code hephaestus.runtime.*} gates: every role defaults to on, a bean gates through the
 * composed role annotations, and the beans each role must or must not load carry the right gate.
 * See ADR 0005.
 */
class RuntimeRoleBoundaryTest extends HephaestusArchitectureTest {

    /** Beans whose server-role gate is load-bearing. */
    private static final Map<String, String> EXPECTED_GATES = Map.ofEntries(
            Map.entry(
                    "de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry("de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventReceiver", RuntimeRole.SERVER_PROPERTY),
            Map.entry("de.tum.cit.aet.hephaestus.connections.inbox.InboxArrivals", RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.mentor.integrations.slack.webhook.SlackMessageAdmission",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.mentor.integrations.slack.interactivity.SlackInteractivityHandler",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry("de.tum.cit.aet.hephaestus.platform.runtime.ServerSchedulingConfig", RuntimeRole.SERVER_PROPERTY),
            Map.entry("de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventConsumer", RuntimeRole.SERVER_PROPERTY),
            Map.entry("de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventClaimers", RuntimeRole.SERVER_PROPERTY),
            Map.entry("de.tum.cit.aet.hephaestus.workspaces.WorkspaceStartupListener", RuntimeRole.SERVER_PROPERTY),
            // Admin surfaces and the services behind them are server-only: a context without the server role does
            // not load accounts.auth, so an admin controller mapped there is a route with no authentication layer under
            // it.
            Map.entry(
                    "de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionAdminController",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry("de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionService", RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelAdminController", RuntimeRole.SERVER_PROPERTY),
            Map.entry("de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelService", RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.aimodels.catalog.InstanceLlmSettingsController",
                    RuntimeRole.SERVER_PROPERTY),
            // NOT listed: InstanceLlmSettingsService. It is deliberately ungated — the workspace-scoped
            // read of the instance policy goes through it too, and the gate belongs on the admin surface.
            Map.entry("de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageAdminController", RuntimeRole.SERVER_PROPERTY),
            // This fetcher is the only egress the display-currency feature has.
            Map.entry("de.tum.cit.aet.hephaestus.aimodels.usage.fx.FxRateFetchScheduler", RuntimeRole.SERVER_PROPERTY),
            // Email leaves the instance from the server role only: the adapter, the listeners that feed the outbox,
            // the redelivery sweep and the admin verification surface all boot with it.
            Map.entry("de.tum.cit.aet.hephaestus.actions.notification.email.EmailAdapter", RuntimeRole.SERVER_PROPERTY),
            Map.entry("de.tum.cit.aet.hephaestus.actions.notification.email.Emails", RuntimeRole.SERVER_PROPERTY),
            // The outbox executor runs on every server replica and nowhere else.
            Map.entry("de.tum.cit.aet.hephaestus.actions.action.ActionExecutor", RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.actions.notification.email.EmailAdminController",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.actions.notification.NotificationRedeliveryJob",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.actions.notification.NotificationPublicationConfiguration",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.actions.notification.AccountSecurityEmailListener",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.actions.notification.email.EmailUnsubscribeController",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.actions.notification.email.EmailRateLimiter",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.actions.notification.preferences.NotificationSubscriptionService",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.actions.notification.preferences.NotificationPreferencesController",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.actions.notification.ProductFeedbackEmailPreparation",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.actions.notification.ProductFeedbackEmailListener",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.actions.notification.WorkspaceAlertEmailListener",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.actions.notification.WorkspaceAlertEmailPreparation",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.actions.notification.preferences.NotificationPreferencesControllerAdvice",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.actions.notification.preferences.NotificationPreferencesExportAdapter",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.actions.notification.preferences.NotificationAccountErasureAdapter",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.operations.productfeedback.ProductFeedbackNotificationQueryService",
                    RuntimeRole.SERVER_PROPERTY),
            // ServerSchedulingConfig silences the @Scheduled tick off-server, but an ungated BEAN still
            // registers its gauges — permanent zeros in agent.run.* / conversation.in_flight.* from pods that
            // never sample. Gate the bean, not just the tick.
            Map.entry("de.tum.cit.aet.hephaestus.agentruns.run.AgentRunSampler", RuntimeRole.SERVER_PROPERTY),
            Map.entry("de.tum.cit.aet.hephaestus.platform.persistence.WalArchiveMonitor", RuntimeRole.SERVER_PROPERTY),
            Map.entry("de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRetentionService", RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.work.integrations.github.lifecycle.GitHubInstallationLifecycle",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.connections.integrations.github.installation.GitHubInstallationReconciler",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry("de.tum.cit.aet.hephaestus.connections.connection.ActivationChecks", RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.connections.integrations.github.installation.GitHubInstallationRecheck",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.connections.integrations.github.installation.GitHubPendingInstallationJob",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.mentor.integrations.slack.retention.SlackDataEraser",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.mentor.integrations.slack.retention.SlackRetentionPurger",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.mentor.integrations.slack.retention.SlackPurgeContributor",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.work.integrations.github.installation.GitHubInstallationTargetEventHandler",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.work.integrations.github.installation.GitHubInstallationRepositoriesEventHandler",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.connections.integrations.github.installation.GitHubInstallationEventHandler",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.work.integrations.github.repository.GitHubRepositoryEventHandler",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.reviews.review.PracticeReviewCoverageService",
                    RuntimeRole.SERVER_PROPERTY),
            // Product feedback is a member- and admin-facing web surface.
            Map.entry(
                    "de.tum.cit.aet.hephaestus.operations.productfeedback.FeedbackController",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.operations.productfeedback.InstanceFeedbackController",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.operations.productfeedback.FeedbackAdminController",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.operations.productfeedback.FeedbackService",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnQueueSampler",
                    RuntimeRole.SERVER_PROPERTY),
            // The config-audit viewer and retention sweep are server-only; the recorder deliberately is
            // not, because every role writes to the trail.
            Map.entry(
                    "de.tum.cit.aet.hephaestus.accounts.auditlog.internal.ConfigAuditRetentionJob",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.connections.connection.audit.ConnectionAuditRetentionJob",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.accounts.auditlog.internal.web.AdminConfigAuditController",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.mentor.integrations.slack.sync.status.SlackIntegrationSyncRunner",
                    RuntimeRole.SERVER_PROPERTY),
            // WorkspaceContextFilter lives outside accounts.auth, so allAuthStereotypeBeansAreServerGated()
            // doesn't cover it — pin it here. (The accounts.auth beans are covered by that structural test.)
            Map.entry(
                    "de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextFilter", RuntimeRole.SERVER_PROPERTY),
            // Connection-management OAuth surface — server-only.
            Map.entry(
                    "de.tum.cit.aet.hephaestus.connections.connection.oauth.HmacOAuthStateService",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.connections.connection.oauth.OAuthStateNonceStore",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.connections.connection.oauth.OAuthStateNonceCleanupJob",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.connections.connection.oauth.OAuthCallbackController",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.connections.connection.ConnectionController",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.connections.connection.ConnectionAdminService",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubConnectionStrategy",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabConnectionStrategy",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.connections.integrations.slack.connection.SlackConnectionStrategy",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.connections.integrations.slack.connection.SlackOAuthClient",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.mentor.integrations.slack.channel.SlackChannelAdminController",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.mentor.integrations.slack.channel.ConnectionChannelController",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.mentor.integrations.slack.channel.ConnectionReadersNoticeController",
                    RuntimeRole.SERVER_PROPERTY),
            // Outline admin/connect surface — server-only, mirroring the Slack entries above.
            Map.entry(
                    "de.tum.cit.aet.hephaestus.connections.integrations.outline.connection.OutlineConnectionStrategy",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.connections.integrations.outline.connection.OutlineStoredTokenCheck",
                    RuntimeRole.SERVER_PROPERTY),
            Map.entry(
                    "de.tum.cit.aet.hephaestus.work.integrations.outline.collection.ConnectionCollectionController",
                    RuntimeRole.SERVER_PROPERTY));

    /**
     * The agent runtime: the sandboxes, their gateway, the LLM proxy (ADR 0006: it runs beside the sandboxes, on the
     * server, and only there) and the conversation turns that every server hands to the conversation loop. Each runs
     * only on a server with agent jobs on.
     */
    private static final List<String> EXPECTED_AGENT_RUNTIME = List.of(
            "de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxDispatchConfiguration",
            "de.tum.cit.aet.hephaestus.agentruns.sandbox.kubernetes.KubernetesSandboxConfiguration",
            "de.tum.cit.aet.hephaestus.agentruns.sandbox.SandboxRuntimeConfiguration",
            "de.tum.cit.aet.hephaestus.mentor.conversation.host.ConversationTurnConfiguration",
            "de.tum.cit.aet.hephaestus.mentor.conversation.host.TurnSandboxRunKind",
            "de.tum.cit.aet.hephaestus.mentor.conversation.host.TurnContextController",
            "de.tum.cit.aet.hephaestus.mentor.conversation.host.ConversationTurnController",
            "de.tum.cit.aet.hephaestus.mentor.conversation.host.ConversationTurnContexts",
            "de.tum.cit.aet.hephaestus.agentruns.attempt.AttemptTokenConfiguration",
            "de.tum.cit.aet.hephaestus.aimodels.proxy.LlmProxyController",
            "de.tum.cit.aet.hephaestus.aimodels.proxy.LlmProxySecurityConfig",
            "de.tum.cit.aet.hephaestus.aimodels.proxy.ProxyAccounting",
            "de.tum.cit.aet.hephaestus.aimodels.proxy.ProxyCallLedger");

    @Test
    void expectedAgentRuntimeGatesArePresent() {
        AllowlistEntries.assertEachNamesAClass("EXPECTED_AGENT_RUNTIME", EXPECTED_AGENT_RUNTIME, classes);
        List<String> ungated = classes.stream()
                .filter(c -> EXPECTED_AGENT_RUNTIME.contains(c.getFullName()))
                .filter(c -> !c.isAnnotatedWith(ConditionalOnAgentRuntime.class))
                .map(JavaClass::getFullName)
                .toList();
        assertThat(ungated).as("must be gated by @ConditionalOnAgentRuntime").isEmpty();
    }

    /**
     * Beans that must wire <em>unconditionally</em> (no {@code @ConditionalOnProperty}): Hephaestus is
     * offered to every member of an active workspace, and whether it can answer is the workspace's
     * conversation model binding in the DB, not a capability flag.
     */
    private static final List<String> UNCONDITIONAL_CONVERSATION_BEANS = List.of(
            "de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationAdmission",
            "de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnCompletion",
            "de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnStarter",
            "de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnService");

    @Test
    void shouldNameOnlyExistingClassesInUnconditionalConversationBeans() {
        AllowlistEntries.assertEachNamesAClass(
                "UNCONDITIONAL_CONVERSATION_BEANS", UNCONDITIONAL_CONVERSATION_BEANS, classes);
    }

    @Test
    void runtimeGatesAreMatchIfMissingTrue() {
        List<String> violations = classes.stream()
                .flatMap(clazz -> conditionalOnPropertyAnnotations(clazz).map(ann -> new ConditionalRef(clazz, ann)))
                .filter(ConditionalRef::targetsRuntimeRoleProperty)
                .filter(ConditionalRef::missingMatchIfMissingTrue)
                .map(ConditionalRef::describe)
                .collect(Collectors.toList());

        assertThat(violations)
                .as("Classes with hephaestus.runtime.* gates that don't set matchIfMissing=true")
                .isEmpty();
    }

    /**
     * A role gate is written once, as {@code @ConditionalOnServerRole} or {@code @ConditionalOnAgentRuntime}, so its default cannot be dropped on one bean. A further condition sits
     * beside the composed annotation, since Boot requires every property condition on an element to match. The
     * exceptions are the composed annotations themselves. Each exception must still carry an inline gate, so one that
     * no longer needs exempting fails here.
     */
    @Test
    void runtimeRoleGatesUseTheComposedAnnotations() {
        Set<String> exceptions =
                Set.of(ConditionalOnServerRole.class.getName(), ConditionalOnAgentRuntime.class.getName());
        List<String> gated = classes.stream()
                .filter(c -> c.getFullName().startsWith("de.tum.cit.aet.hephaestus."))
                .flatMap(c -> Stream.concat(
                        Stream.of(c)
                                .filter(RuntimeRoleBoundaryTest::hasInlineRoleGate)
                                .map(JavaClass::getFullName),
                        c.getMethods().stream()
                                .filter(RuntimeRoleBoundaryTest::hasInlineRoleGate)
                                .map(JavaMethod::getFullName)))
                .toList();

        assertThat(gated)
                .as("Every exemption still carries an inline role gate; remove one that no longer does")
                .containsAll(exceptions);
        assertThat(gated.stream().filter(element -> !exceptions.contains(element)))
                .as("Gate on @ConditionalOnServerRole or @ConditionalOnAgentRuntime, not on "
                        + "a property condition or expression naming a RuntimeRole property")
                .isEmpty();
    }

    @Test
    void enableSchedulingLivesOnlyOnServerSchedulingConfig() {
        List<String> hosts = classes.stream()
                .filter(c -> c.getFullName().startsWith("de.tum.cit.aet.hephaestus."))
                .filter(c -> c.isAnnotatedWith(EnableScheduling.class) || c.isMetaAnnotatedWith(EnableScheduling.class))
                .map(JavaClass::getFullName)
                .collect(Collectors.toList());

        assertThat(hosts)
                .as("@EnableScheduling (direct or meta-annotated) must appear on exactly one class"
                        + " (ServerSchedulingConfig), so a context without the server role runs no @Scheduled method.")
                .containsExactly("de.tum.cit.aet.hephaestus.platform.runtime.ServerSchedulingConfig");
    }

    /**
     * Every ungated bean that injects a server-gated bean fails a context without the server role at refresh. Full role-context tests must resolve those dependencies with
     * {@code hephaestus.runtime.server.enabled=false}. {@link java.time.Clock} is injected by beans that
     * must load on every role — the config-audit recorder among them — so gating its provider breaks both
     * pods with the whole suite green.
     */
    @Test
    void clockBeanIsAvailableToEveryRuntimeRole() {
        Set<JavaClass> providers = classes.stream()
                .filter(c -> c.isAnnotatedWith(Configuration.class))
                .filter(c -> c.getMethods().stream()
                        .anyMatch(m -> m.isAnnotatedWith(Bean.class)
                                && m.getRawReturnType().isAssignableTo(Clock.class)))
                .collect(Collectors.toSet());

        assertThat(providers)
                .as("exactly one @Bean Clock provider; two would make injection ambiguous")
                .hasSize(1);
        JavaClass provider = providers.iterator().next();
        assertThat(conditionalOnPropertyAnnotations(provider).findAny())
                .as(
                        "%s provides the Clock bean and must NOT be runtime-role gated — ungated beans on every "
                                + "context inject it, and gating it fails a context without the server role",
                        provider.getName())
                .isEmpty();
    }

    @Test
    void expectedRuntimeGatesArePresent() {
        EXPECTED_GATES.forEach((fqn, expectedProperty) -> {
            JavaClass clazz = classes.stream()
                    .filter(c -> c.getFullName().equals(fqn))
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("Expected class not found in ArchUnit scan: " + fqn));
            boolean matched = conditionalOnPropertyAnnotations(clazz)
                    .map(ann -> new ConditionalRef(clazz, ann))
                    .anyMatch(ref -> ref.propertyNames().anyMatch(name -> name.equals(expectedProperty)));
            assertThat(matched)
                    .as("%s must be gated by @ConditionalOnProperty('%s')", fqn, expectedProperty)
                    .isTrue();
        });
    }

    /**
     * Every role needs account lookups for connections, workspaces, practices and feedback.
     * Workspace lifecycle also requires purge admission when the server role is disabled.
     */
    private static final List<String> CROSS_ROLE_AUTH_SPI_IMPLS = List.of(
            "de.tum.cit.aet.hephaestus.accounts.auth.AccountIdentityQueryService",
            // Capture reads account choices and status through this neutral data-access port.
            "de.tum.cit.aet.hephaestus.accounts.auth.AccountDirectoryService",
            "de.tum.cit.aet.hephaestus.accounts.auth.AccountSummaryQueryService",
            "de.tum.cit.aet.hephaestus.accounts.auth.adapter.RowSweepAdmission");

    @Test
    void workspaceLifecycleRequiresPurgeAdmissionOnEveryRole() {
        var lifecycle = classes.get(WorkspaceLifecycleService.class);
        var purge = classes.get("de.tum.cit.aet.hephaestus.workspaces.WorkspaceDataPurge");
        assertThat(lifecycle.getConstructors())
                .singleElement()
                .satisfies(constructor ->
                        assertThat(constructor.getRawParameterTypes()).contains(purge));
        assertThat(purge.getConstructors())
                .singleElement()
                .satisfies(constructor -> assertThat(constructor.getRawParameterTypes())
                        .contains(classes.get(WorkspacePurgeAdmission.class)));
        var providers = classes.stream()
                .filter(type -> type.isAssignableTo(WorkspacePurgeAdmission.class))
                .filter(type -> type.isMetaAnnotatedWith(Component.class) || type.isAnnotatedWith(Component.class))
                .toList();
        assertThat(providers).singleElement().satisfies(provider -> {
            assertThat(CROSS_ROLE_AUTH_SPI_IMPLS).contains(provider.getName());
            for (var bean : List.of(lifecycle, purge, provider)) {
                assertThat(conditionalOnPropertyAnnotations(bean).findAny())
                        .as("%s must be available on every role", bean.getName())
                        .isEmpty();
                assertThat(hasInlineRoleGate(bean)).isFalse();
            }
        });
    }

    @Test
    void shouldNameOnlyExistingClassesInCrossRoleAuthSpiImpls() {
        AllowlistEntries.assertEachNamesAClass("CROSS_ROLE_AUTH_SPI_IMPLS", CROSS_ROLE_AUTH_SPI_IMPLS, classes);
    }

    @Test
    void allAuthStereotypeBeansAreServerGated() {
        // The whole accounts.auth module is the user-facing web/auth surface — server-role only, EXCEPT the
        // cross-role SPI implementations (see CROSS_ROLE_AUTH_SPI_IMPLS). This is the real drift guard: any new
        // auth stereotype bean added without @ConditionalOnServerRole would break a context with
        // server.enabled=false. Repositories (interfaces, JPA-only) and @ConfigurationProperties
        // records are not stereotypes.
        List<String> ungated = classes.stream()
                .filter(c -> c.getPackageName().startsWith("de.tum.cit.aet.hephaestus.accounts.auth"))
                .filter(c -> !c.isInterface())
                .filter(c -> !CROSS_ROLE_AUTH_SPI_IMPLS.contains(c.getFullName()))
                .filter(c -> c.isMetaAnnotatedWith(Component.class))
                .filter(clazz -> conditionalOnPropertyAnnotations(clazz)
                        .map(ann -> new ConditionalRef(clazz, ann))
                        .noneMatch(
                                ref -> ref.propertyNames().anyMatch(name -> name.equals(RuntimeRole.SERVER_PROPERTY))))
                .map(JavaClass::getFullName)
                .collect(Collectors.toList());

        assertThat(ungated)
                .as("Every accounts.auth stereotype bean must carry @ConditionalOnServerRole — the auth web/auth"
                        + " surface is server-role only")
                .isEmpty();
    }

    @Test
    void conversationBeansHaveNoCapabilityGate() {
        List<String> stillGated = UNCONDITIONAL_CONVERSATION_BEANS.stream()
                .map(fqn -> classes.stream()
                        .filter(c -> c.getFullName().equals(fqn))
                        .findFirst()
                        .orElseThrow(() -> new AssertionError("Expected class not found in ArchUnit scan: " + fqn)))
                .filter(clazz -> conditionalOnPropertyAnnotations(clazz)
                        .flatMap(ConditionalRef::propertyNames)
                        .anyMatch(name -> !isRoleProperty(name)))
                .map(JavaClass::getFullName)
                .collect(Collectors.toList());

        assertThat(stillGated)
                .as("Conversation availability uses the workspace model binding. Runtime roles control deployment; "
                        + "a capability flag must not remove conversation support.")
                .isEmpty();
    }

    /*
     * There is deliberately no blanket "every @Scheduled class carries a runtime-role gate" rule.
     * @EnableScheduling lives on the SERVER-gated ServerSchedulingConfig, so off-server no @Scheduled
     * method fires, gated or not; the gate protects bean-construction side effects (meter
     * registration), not the tick. Every formulation of the rule needs an exemption list as long as
     * EXPECTED_GATES: @Bean-built sandbox classes that Spring never evaluates @ConditionalOnProperty on,
     * @Service classes whose schedule is secondary to their API (gating those deletes the service from
     * pods that call its other methods), and the rate-limit trackers, which must observe limits on
     * whichever role makes the API call.
     */

    @Test
    void noBeanIsGatedOnTheRetiredSandboxEnabledFlag() {
        // The Kubernetes sandbox is the agent runtime and Hephaestus is always offered, so no capability flag may
        // gate either, through @ConditionalOnProperty or @ConditionalOnExpression.
        List<String> violations = classes.stream()
                .filter(c -> c.getFullName().startsWith("de.tum.cit.aet.hephaestus."))
                .filter(clazz -> referencesRetiredSandboxFlag(clazz))
                .map(JavaClass::getFullName)
                .collect(Collectors.toList());

        assertThat(violations)
                .as("No bean may be gated on the retired hephaestus.sandbox.enabled flag")
                .isEmpty();
    }

    private static boolean referencesRetiredSandboxFlag(JavaClass clazz) {
        boolean viaProperty = conditionalOnPropertyAnnotations(clazz)
                .map(ann -> new ConditionalRef(clazz, ann))
                .anyMatch(ref -> ref.propertyNames().anyMatch(name -> name.equals("hephaestus.sandbox.enabled")));
        if (viaProperty) {
            return true;
        }
        return expressions(clazz).anyMatch(expr -> expr.contains("hephaestus.sandbox.enabled"));
    }

    private static boolean hasInlineRoleGate(HasAnnotations<?> element) {
        return expressions(element).anyMatch(expr -> expr.contains(RuntimeRole.PROPERTY_PREFIX))
                || element.getAnnotations().stream()
                        .flatMap(RuntimeRoleBoundaryTest::propertyConditions)
                        .anyMatch(ann ->
                                ConditionalRef.propertyNames(ann).anyMatch(RuntimeRoleBoundaryTest::isRoleProperty));
    }

    /** SpEL is opaque to the annotation model, so an expression is matched as text. */
    private static Stream<String> expressions(HasAnnotations<?> element) {
        return element.getAnnotations().stream()
                .filter(ann -> ann.getRawType().isEquivalentTo(ConditionalOnExpression.class))
                .map(ann -> String.valueOf(ann.getProperties().get("value")));
    }

    private static boolean isRoleProperty(String name) {
        return name.startsWith(RuntimeRole.PROPERTY_PREFIX);
    }

    /**
     * The property conditions on a class, including those a composed annotation such as
     * {@code @ConditionalOnServerRole} carries, which ArchUnit reports only as the composed annotation.
     */
    private static Stream<JavaAnnotation<?>> conditionalOnPropertyAnnotations(JavaClass clazz) {
        return clazz.getAnnotations().stream()
                .flatMap(ann -> Stream.concat(
                        propertyConditions(ann),
                        ann.getRawType().getAnnotations().stream()
                                .flatMap(RuntimeRoleBoundaryTest::propertyConditions)));
    }

    /** A property condition itself, or the entries of the container a repeated one compiles into. */
    private static Stream<JavaAnnotation<?>> propertyConditions(JavaAnnotation<?> ann) {
        if (ann.getRawType().isEquivalentTo(ConditionalOnProperty.class)
                || ann.getRawType().isEquivalentTo(ConditionalOnBooleanProperty.class)) {
            return Stream.of(ann);
        }
        if ((ann.getRawType().isEquivalentTo(ConditionalOnProperties.class)
                        || ann.getRawType().isEquivalentTo(ConditionalOnBooleanProperties.class))
                && ann.getProperties().get("value") instanceof Object[] entries) {
            return Stream.of(entries).filter(JavaAnnotation.class::isInstance).map(entry -> (JavaAnnotation<?>) entry);
        }
        return Stream.empty();
    }

    private record ConditionalRef(JavaClass owner, JavaAnnotation<?> annotation) {
        boolean targetsRuntimeRoleProperty() {
            return propertyNames().anyMatch(RuntimeRoleBoundaryTest::isRoleProperty);
        }

        boolean missingMatchIfMissingTrue() {
            return !Boolean.TRUE.equals(annotation.getProperties().get("matchIfMissing"));
        }

        String describe() {
            return owner.getFullName() + " — " + propertyNames().collect(Collectors.joining(", "));
        }

        Stream<String> propertyNames() {
            return propertyNames(annotation);
        }

        /** {@code name} and its alias {@code value}, each under {@code prefix} as Boot resolves them. */
        static Stream<String> propertyNames(JavaAnnotation<?> annotation) {
            Map<String, Object> properties = annotation.getProperties();
            String prefix = String.valueOf(properties.getOrDefault("prefix", ""));
            String qualifier = prefix.isEmpty() || prefix.endsWith(".") ? prefix : prefix + ".";
            return Stream.of("name", "value")
                    .map(properties::get)
                    .filter(Object[].class::isInstance)
                    .flatMap(names -> Stream.of((Object[]) names))
                    .map(name -> qualifier + name);
        }
    }
}
