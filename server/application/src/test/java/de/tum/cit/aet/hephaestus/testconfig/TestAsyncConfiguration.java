package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.connections.connection.CredentialReadabilityConfiguration;
import de.tum.cit.aet.hephaestus.delivery.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.platform.async.FeedbackLaneExecutor;
import java.util.Objects;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Future;
import org.aopalliance.intercept.MethodInterceptor;
import org.jspecify.annotations.Nullable;
import org.springframework.aop.Advisor;
import org.springframework.aop.interceptor.AsyncUncaughtExceptionHandler;
import org.springframework.aop.interceptor.SimpleAsyncUncaughtExceptionHandler;
import org.springframework.aop.support.DefaultPointcutAdvisor;
import org.springframework.aop.support.NameMatchMethodPointcut;
import org.springframework.boot.autoconfigure.task.TaskExecutionAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.core.task.support.TaskExecutorAdapter;
import org.springframework.scheduling.annotation.AsyncConfigurer;
import org.springframework.scheduling.annotation.EnableAsync;

/** Synchronous dispatch keeps event-listener database writes inside the test that triggered them. */
@Configuration
@EnableAsync(order = Ordered.HIGHEST_PRECEDENCE + 1)
@Profile("test")
public class TestAsyncConfiguration implements AsyncConfigurer {

    private final AsyncTaskExecutor syncExecutor = new TaskExecutorAdapter(new SyncTaskExecutor());

    /**
     * Manual outbox drains join scheduled calls without treating a readback lease as a running Java call. A run starts
     * its attempts on their own threads, so a test's run also waits for them to end.
     */
    @Bean
    public Advisor actionExecutorTestBarrier() {
        var calls = new NameMatchMethodPointcut();
        calls.setMappedName("runDue");
        calls.setClassFilter(ActionExecutor.class::isAssignableFrom);
        return new DefaultPointcutAdvisor(calls, (MethodInterceptor) invocation -> {
            var executor = (ActionExecutor) Objects.requireNonNull(invocation.getThis());
            synchronized (executor) {
                Object result = invocation.proceed();
                executor.awaitIdle(ActionExecutor.LEASE);
                return result;
            }
        });
    }

    @Override
    public Executor getAsyncExecutor() {
        return syncExecutor;
    }

    @Override
    public AsyncUncaughtExceptionHandler getAsyncUncaughtExceptionHandler() {
        return new SimpleAsyncUncaughtExceptionHandler();
    }

    @Bean(name = TaskExecutionAutoConfiguration.APPLICATION_TASK_EXECUTOR_BEAN_NAME)
    @Primary
    public AsyncTaskExecutor taskExecutor() {
        return syncExecutor;
    }

    @Bean(name = "syncJobExecutor")
    public AsyncTaskExecutor syncJobExecutor() {
        return syncExecutor;
    }

    @Bean(name = "activityExecutor")
    public AsyncTaskExecutor activityExecutor() {
        return syncExecutor;
    }

    // Qualified @Async methods resolve these executor bean names directly.
    @Bean(name = FeedbackLaneExecutor.BEAN_NAME)
    public AsyncTaskExecutor feedbackLaneExecutor() {
        return syncExecutor;
    }

    @Bean(name = CredentialReadabilityConfiguration.EXECUTOR)
    public AsyncTaskExecutor credentialReadabilityExecutor() {
        return syncExecutor;
    }

    // External synchronization is exercised explicitly by its integration tests, not during fixture setup.
    @Bean(name = "monitoringExecutor")
    public AsyncTaskExecutor monitoringExecutor() {
        return new NoOpAsyncTaskExecutor();
    }

    private static class NoOpAsyncTaskExecutor implements AsyncTaskExecutor {

        @Override
        public void execute(Runnable task) {}

        @Override
        public Future<?> submit(Runnable task) {
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public <T extends @Nullable Object> Future<T> submit(Callable<T> task) {
            CompletableFuture<T> future = new CompletableFuture<>();
            future.cancel(false);
            return future;
        }
    }
}
