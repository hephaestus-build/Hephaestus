package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.accounts.auth.consent.OwnConsentGate;
import de.tum.cit.aet.hephaestus.accounts.auth.export.ExportBundleAssembler;
import de.tum.cit.aet.hephaestus.accounts.auth.metrics.AuthMetrics;
import de.tum.cit.aet.hephaestus.accounts.auth.ratelimit.AuthRateLimitFilter;
import de.tum.cit.aet.hephaestus.accounts.auth.ratelimit.AuthRateLimitProperties;
import de.tum.cit.aet.hephaestus.accounts.auth.ratelimit.BucketResolver;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountPersonalGoalExport;
import de.tum.cit.aet.hephaestus.accounts.auth.stepup.RecentSignInPolicy;
import de.tum.cit.aet.hephaestus.accounts.auth.webauthn.PasskeyAssurancePolicy;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustodyQuery;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelCapabilityProbe;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.connection.IntegrationCatalog;
import de.tum.cit.aet.hephaestus.connections.connection.oauth.OpenConnectAttempts;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventReceiver;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubAppUserAuthorizationClient;
import de.tum.cit.aet.hephaestus.connections.provider.github.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.connections.provider.github.installation.GitHubInstallations;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabInstance;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.client.GitLabClient;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabTokenCheck;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.credential.GitLabTokenRotationClient;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.webhook.GitLabWebhookClient;
import de.tum.cit.aet.hephaestus.connections.provider.outline.OutlineContentClient;
import de.tum.cit.aet.hephaestus.connections.provider.outline.credential.OutlineApiKeyClient;
import de.tum.cit.aet.hephaestus.connections.provider.outline.webhook.OutlineWebhookClient;
import de.tum.cit.aet.hephaestus.connections.provider.slack.connection.SlackOAuthClient;
import de.tum.cit.aet.hephaestus.delivery.spi.ProductFeedbackIssueUpdates;
import de.tum.cit.aet.hephaestus.delivery.spi.ProductFeedbackIssues;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamQuestionAnswers;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamQuestions;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackGate;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackHistoryQueryService;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackOutcomes;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackVisibilityService;
import de.tum.cit.aet.hephaestus.mentor.feedback.ReviewFeedbackRecords;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.PracticePageFeedbackRouter;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.mentor.spi.ConversationReadinessQuery;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewRouteAdmission;
import de.tum.cit.aet.hephaestus.platform.backup.BackupSchedules;
import de.tum.cit.aet.hephaestus.platform.web.RequestRoutes;
import de.tum.cit.aet.hephaestus.reviews.adapter.ReviewJobService;
import de.tum.cit.aet.hephaestus.reviews.context.CitedSourceAccess;
import de.tum.cit.aet.hephaestus.reviews.result.ResultCurrentness;
import de.tum.cit.aet.hephaestus.reviews.result.ResultSourceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.result.ResultVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAttemptGuard;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewBudget;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewModelBindings;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeQuery;
import de.tum.cit.aet.hephaestus.testconfig.TestAsyncConfiguration.NoOpAsyncTaskExecutor;
import de.tum.cit.aet.hephaestus.work.api.ItemEventService;
import de.tum.cit.aet.hephaestus.work.contract.Evidence;
import de.tum.cit.aet.hephaestus.work.registry.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmReviewHold;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmSourceFingerprints;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitCredentials;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.github.repository.GitHubRepositoryIdentityLookup;
import de.tum.cit.aet.hephaestus.work.scm.github.sync.GitHubDataSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.issuetype.GitLabIssueTypeSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.organization.GitLabGroupSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest.GitLabClosingIssueClient;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest.GitLabMergeRequestReadinessReader;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequestreviewcomment.GitLabDiscussionSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.repository.GitLabProjectSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.sync.GitLabDeletionSweepService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.sync.GitLabScopeSync;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.team.GitLabTeamSyncService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.workspace.GitLabInitializationService;
import de.tum.cit.aet.hephaestus.work.spi.ItemMergeTimeQuery;
import de.tum.cit.aet.hephaestus.work.spi.MirroredThreadStateQuery;
import de.tum.cit.aet.hephaestus.work.spi.MonitoredRepositoryQuery;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryCheckouts;
import de.tum.cit.aet.hephaestus.work.spi.SourceSuppressions;
import de.tum.cit.aet.hephaestus.work.sync.api.SyncStatusService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceActivationService;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceScopeFilter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.Collection;
import java.util.Objects;
import java.util.Set;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.jspecify.annotations.Nullable;
import org.mockito.Mockito;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.aop.Advisor;
import org.springframework.aop.framework.Advised;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.NameMatchMethodPointcut;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.beans.factory.config.DependencyDescriptor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.core.MethodParameter;
import org.springframework.core.Ordered;
import org.springframework.util.ClassUtils;
import org.springframework.util.ReflectionUtils;
import tools.jackson.databind.ObjectMapper;

/**
 * Replaces a bean for one test, while the tests beside it use the bean of the same application. The fields with {@link
 * OwnMock} and {@link OwnSpy} name the beans. A call reaches the double of the test that owns the workspace of its first
 * argument, else of the test that the thread works for, else the bean.
 */
@TestConfiguration(proxyBeanMethods = false)
public class OwnDoubles {

    private static final Set<Class<?>> REPLACEABLE = Set.of(
            AccountPersonalGoalExport.class,
            BackupSchedules.class,
            CitedSourceAccess.class,
            ConnectionQueries.class,
            ConversationReadinessQuery.class,
            CurrentDeveloperLookup.class,
            Evidence.class,
            EvidenceAuthorization.class,
            ExportBundleAssembler.class,
            FeedbackGate.class,
            FeedbackHistoryQueryService.class,
            FeedbackOutcomes.class,
            FeedbackVisibilityService.class,
            GitCredentials.class,
            GitHubAppTokenService.class,
            GitHubAppUserAuthorizationClient.class,
            GitHubDataSyncService.class,
            GitHubGraphQlClientProvider.class,
            GitHubInstallations.class,
            GitHubRepositoryIdentityLookup.class,
            GitLabClient.class,
            GitLabClosingIssueClient.class,
            GitLabDeletionSweepService.class,
            GitLabDiscussionSyncService.class,
            GitLabGraphQlClientProvider.class,
            GitLabGroupSyncService.class,
            GitLabInitializationService.class,
            GitLabIssueTypeSyncService.class,
            GitLabMergeRequestReadinessReader.class,
            GitLabProjectSyncService.class,
            GitLabScopeSync.class,
            GitLabTeamSyncService.class,
            GitLabTokenCheck.class,
            GitLabTokenRotationClient.class,
            GitLabUserService.class,
            GitLabWebhookClient.class,
            GitRepositoryManager.class,
            HistoryCustodyQuery.class,
            IdentityProviderLookup.class,
            IntegrationCatalog.class,
            ItemEventService.class,
            ItemMergeTimeQuery.class,
            LlmModelCapabilityProbe.class,
            MirroredThreadStateQuery.class,
            MonitoredRepositoryQuery.class,
            NoOpAsyncTaskExecutor.class,
            OpenConnectAttempts.class,
            OutlineApiKeyClient.class,
            OutlineContentClient.class,
            OutlineWebhookClient.class,
            OwnConsentGate.OpenGate.class,
            PasskeyAssurancePolicy.class,
            PersonIdentityResolver.class,
            Removals.class,
            PracticePageFeedbackRouter.class,
            ProductFeedbackIssues.class,
            ProductFeedbackIssueUpdates.class,
            ProductItemQuery.class,
            ProviderEventReceiver.class,
            RecentSignInPolicy.class,
            RegisteredItemLabels.class,
            RepositoryCheckouts.class,
            ResultCurrentness.class,
            ResultHistoryQuery.class,
            ResultSourceAuthorization.class,
            ResultVisibilityPolicy.class,
            ReviewAssignmentQuery.class,
            ReviewAttemptGuard.class,
            ReviewBudget.class,
            ReviewFeedbackRecords.class,
            ReviewJobService.class,
            ReviewModelBindings.class,
            ReviewRouteAdmission.class,
            ReviewRuntimeQuery.class,
            ScmItemAccess.class,
            ScmItemService.class,
            ScmItemSourceAccess.class,
            ScmReviewHold.class,
            ScmSourceFingerprints.class,
            SlackMessageService.class,
            SlackOAuthClient.class,
            SourceSuppressions.class,
            SyncStatusService.class,
            TeamQuestionAnswers.class,
            TeamQuestions.class,
            WorkspaceActivationService.class,
            WorkspaceScopeFilter.class);

    /** Classes that only their package sees. */
    private static final Set<String> REPLACEABLE_IN_ITS_PACKAGE = Set.of(
            "de.tum.cit.aet.hephaestus.accounts.privacy.PrivacyJournalShipping",
            "de.tum.cit.aet.hephaestus.reviews.review.ReviewOutcomeMeters");

    /**
     * The double that asks its bean now, so that the call reaches the bean. A mock asks it only in {@link #askBean}. What
     * else runs while a mock answers, such as the work that the application gave it, still reaches the mock.
     */
    private static final ThreadLocal<@Nullable Object> ANSWERING = new ThreadLocal<>();

    @Bean
    static Advisor ownDoublesOfTests() {
        var calls = new NameMatchMethodPointcut();
        calls.setMappedName("*");
        calls.setClassFilter(OwnDoubles::canStandForABeanOf);
        var advisor = new DefaultPointcutAdvisor(calls, new OwnDouble());
        advisor.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return advisor;
    }

    /** Whether a double can stand for a bean of {@code type}, or of a class that implements it. */
    public static boolean canStandForABeanOf(Class<?> type) {
        // No proxy can stand before a final class.
        if (Modifier.isFinal(type.getModifiers())) return false;
        return REPLACEABLE_IN_ITS_PACKAGE.contains(ClassUtils.getUserClass(type).getName())
                || REPLACEABLE.stream().anyMatch(named -> named.isAssignableFrom(type));
    }

    /** No proxy can stand before a final class, such as the clock of the system or the record of the GitLab instance. */
    @Bean
    static BeanPostProcessor ownFinalBeansOfTests(ApplicationContext application) {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String name) {
                if (bean instanceof Clock clock && name.equals("clock")) return new OwnClock(clock);
                if (bean instanceof GitLabInstance instance) return new OwnGitLabInstance(instance);
                if (bean instanceof AuthRateLimitFilter filter) return new OwnRateLimits(filter, application);
                return bean;
            }
        };
    }

    /** What the bean itself answers to {@code call}, which reached a double of {@link OwnSpy}. */
    public static @Nullable Object real(InvocationOnMock call) throws Throwable {
        return Mockito.mockingDetails(call.getMock())
                .getMockCreationSettings()
                .getDefaultAnswer()
                .answer(call);
    }

    /** {@code own} stands for {@code bean} until the running test ends, and may ask {@code bean} itself. */
    public static <T> void use(T bean, T own) {
        if (!canStandFor(bean))
            throw new IllegalStateException("No test can replace " + bean.getClass() + ": add its type to OwnDoubles");
        CurrentTest.use(AopUtils.getTargetClass(bean), own);
    }

    /**
     * {@link #use} with a second {@code bean} that has {@code settings} in place of the beans of their types, and the
     * advice of the first, such as its transactions. The application does not know the second one.
     */
    public static void useWith(ApplicationContext application, Object bean, Object... settings) {
        var beans = application.getAutowireCapableBeanFactory();
        var constructor = BeanUtils.getResolvableConstructor(AopUtils.getTargetClass(bean));
        Object own = BeanUtils.instantiateClass(
                constructor,
                Arrays.stream(constructor.getParameters())
                        .map(parameter -> Arrays.stream(settings)
                                .filter(parameter.getType()::isInstance)
                                .findFirst()
                                .orElseGet(() -> Objects.requireNonNull(beans.resolveDependency(
                                        new DependencyDescriptor(MethodParameter.forParameter(parameter), true),
                                        null))))
                        .toArray());
        beans.autowireBean(own);
        var advised = new ProxyFactory(own);
        advised.setProxyTargetClass(true);
        // Unlike a spy, it never asks the bean, so a listener that it calls still reaches it.
        advised.addAdvice((MethodInterceptor) call -> {
            ANSWERING.set(null);
            return call.proceed();
        });
        for (var advisor : ((Advised) bean).getAdvisors())
            if (!(advisor.getAdvice() instanceof OwnDouble)) advised.addAdvisor(advisor);
        use(bean, advised.getProxy());
    }

    /** Puts a double into each marked field of {@code test}. */
    static void prepare(Object test) {
        ReflectionUtils.doWithFields(test.getClass(), field -> {
            if (!isMarked(field)) return;
            boolean spy = field.isAnnotationPresent(OwnSpy.class);
            ReflectionUtils.makeAccessible(field);
            Object bean = Objects.requireNonNull(field.get(test));
            Class<?> type = AopUtils.getTargetClass(bean);
            Object own = spy ? Mockito.mock(type, call -> askBean(bean, call)) : mockLike(bean, type);
            use(bean, own);
            field.set(test, own);
        });
    }

    /** What a mock bean answers without a stub, its double answers too. */
    private static Object mockLike(Object bean, Class<?> type) {
        var details = Mockito.mockingDetails(bean);
        if (!details.isMock()) return Mockito.mock(type);
        var settings = details.getMockCreationSettings();
        // Its answer runs the real method on the fields that it copied, and a double has none.
        if (settings.getSpiedInstance() != null) return Mockito.mock(settings.getTypeToMock());
        return Mockito.mock(settings.getTypeToMock(), settings.getDefaultAnswer());
    }

    private static boolean isMarked(Field field) {
        return field.isAnnotationPresent(OwnSpy.class) || field.isAnnotationPresent(OwnMock.class);
    }

    private static @Nullable Object askBean(Object bean, InvocationOnMock call) throws Throwable {
        Object outer = ANSWERING.get();
        ANSWERING.set(call.getMock());
        try {
            return AopUtils.invokeJoinpointUsingReflection(bean, call.getMethod(), call.getRawArguments());
        } finally {
            ANSWERING.set(outer);
        }
    }

    /** Only the double itself counts, whatever it says that it equals. */
    @SuppressWarnings("ReferenceEquality")
    private static boolean answersNow(Object own) {
        return own == ANSWERING.get();
    }

    private static boolean canStandFor(Object bean) {
        return bean instanceof OwnClock
                || bean instanceof OwnGitLabInstance
                || bean instanceof OwnRateLimits
                || (bean instanceof Advised proxy
                        && Arrays.stream(proxy.getAdvisors())
                                .anyMatch(advisor -> advisor.getAdvice() instanceof OwnDouble));
    }

    private static final class OwnDouble implements MethodInterceptor {

        @Override
        public @Nullable Object invoke(MethodInvocation call) throws Throwable {
            Object bean = Objects.requireNonNull(call.getThis());
            Object own = CurrentTest.ownDouble(AopUtils.getTargetClass(bean), () -> workspace(call));
            if (own != null && answersNow(own)) own = null;
            Object outer = ANSWERING.get();
            if (own == null && outer == null) return call.proceed();
            ANSWERING.set(own != null && Mockito.mockingDetails(own).isMock() ? null : own);
            try {
                return own == null ? call.proceed() : answer(own, call);
            } finally {
                ANSWERING.set(outer);
            }
        }

        private static @Nullable Object answer(Object own, MethodInvocation call) throws Throwable {
            Method method = call.getMethod();
            // A double that shares only an interface with the bean has its own method of that interface.
            if (!method.getDeclaringClass().isInstance(own))
                method = Objects.requireNonNull(
                        ReflectionUtils.findMethod(own.getClass(), method.getName(), method.getParameterTypes()));
            return AopUtils.invokeJoinpointUsingReflection(own, method, call.getArguments());
        }

        private static @Nullable Long workspace(MethodInvocation call) {
            if (call.getArguments().length == 0) return null;
            Object first = call.getArguments()[0];
            if (first instanceof Collection<?> many)
                first = many.isEmpty() ? null : many.iterator().next();
            if (first == null) return null;
            if (first instanceof Long id)
                return call.getMethod().getParameters()[0].getName().equals("workspaceId") ? id : null;
            Method named = ReflectionUtils.findMethod(first.getClass(), "workspaceId");
            if (named == null) named = ReflectionUtils.findMethod(first.getClass(), "getWorkspaceId");
            if (named == null) return null;
            ReflectionUtils.makeAccessible(named);
            return ReflectionUtils.invokeMethod(named, first) instanceof Long id ? id : null;
        }
    }

    /** The double of the running test for the bean behind {@code wrapper}, else the bean. */
    private static <T> T ownElse(Class<? extends T> wrapper, Class<T> type, T bean) {
        Object own = CurrentTest.ownDouble(wrapper, () -> null);
        return own == null || answersNow(own) ? bean : Objects.requireNonNull(type.cast(own));
    }

    /**
     * The servlet container starts each filter with a final method, which no proxy and no mock answers, so this is a
     * filter of its own. It has the parts of the bean only because the constructor needs them.
     */
    private static final class OwnRateLimits extends AuthRateLimitFilter {

        private final AuthRateLimitFilter bean;

        OwnRateLimits(AuthRateLimitFilter bean, ApplicationContext application) {
            super(
                    application.getBean(AuthRateLimitProperties.class),
                    application.getBean(BucketResolver.class),
                    application.getBean(RequestRoutes.class),
                    application.getBean(ObjectMapper.class),
                    application.getBean(AuthMetrics.class));
            this.bean = bean;
        }

        @Override
        public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            ownElse(OwnRateLimits.class, AuthRateLimitFilter.class, bean).doFilter(request, response, chain);
        }
    }

    private record OwnGitLabInstance(GitLabInstance configured) implements GitLabInstance {
        @Override
        public String defaultServerUrl() {
            return ownElse(OwnGitLabInstance.class, GitLabInstance.class, configured)
                    .defaultServerUrl();
        }
    }

    /** Not final, because {@link OwnSpy} makes a subclass of the bean that it finds. */
    private static class OwnClock extends Clock {

        private final Clock system;

        OwnClock(Clock system) {
            this.system = system;
        }

        private Clock now() {
            return ownElse(OwnClock.class, Clock.class, system);
        }

        @Override
        public Instant instant() {
            return now().instant();
        }

        @Override
        public ZoneId getZone() {
            return system.getZone();
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return system.withZone(zone);
        }
    }
}
