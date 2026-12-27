package de.tum.cit.aet.hephaestus.platform.async;

import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.task.TaskExecutionAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.support.ContextPropagatingTaskDecorator;
import org.springframework.core.task.support.TaskExecutorAdapter;
import org.springframework.scheduling.annotation.AsyncConfigurer;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * {@code @Async} advice is ordered outside the transaction advisor (so an {@code @Async @Transactional}
 * method opens its transaction on the pool thread, not the caller thread) and inside
 * {@code WorkspaceAgnosticAspect} at {@code HIGHEST_PRECEDENCE}. Both otherwise default to
 * {@code LOWEST_PRECEDENCE}, hence the explicit {@code HIGHEST_PRECEDENCE + 1}; many
 * {@code @Async @Transactional} listeners depend on it.
 *
 * <p>{@link #getAsyncExecutor()} pins the default executor to the bounded
 * {@link #applicationTaskExecutor}; with a second {@link AsyncTaskExecutor} bean present, type
 * resolution is ambiguous and Spring would otherwise fall back to an unbounded
 * {@code SimpleAsyncTaskExecutor}.
 */
@Configuration
@EnableAsync(order = Ordered.HIGHEST_PRECEDENCE + 1)
@Profile("!test")
@Slf4j
public class SpringAsyncConfig implements AsyncConfigurer {

    @Bean(name = TaskExecutionAutoConfiguration.APPLICATION_TASK_EXECUTOR_BEAN_NAME)
    public ThreadPoolTaskExecutor applicationTaskExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(10);
        // The datasource pool is 20 connections unless it is set, and the pool size that the chart derives does not
        // count these threads. An async burst can therefore take up to 16 connections, most of the default pool.
        executor.setMaxPoolSize(16);
        executor.setQueueCapacity(500);
        executor.setThreadNamePrefix("async-");
        executor.setTaskDecorator(new ContextPropagatingTaskDecorator());
        // Let in-flight async DB work finish before the EntityManagerFactory closes on shutdown.
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);
        return executor;
    }

    /** Adds the authors of commits to Activity once they are known. When it is full, the producer runs the task itself. */
    @Bean(name = "activityExecutor")
    public ThreadPoolTaskExecutor activityExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(500);
        executor.setThreadNamePrefix("activity-");
        executor.setRejectedExecutionHandler((task, pool) -> {
            if (pool.isShutdown()) {
                log.error("Activity recording rejected during executor shutdown");
                throw new RejectedExecutionException("Activity executor is shut down");
            }
            task.run();
        });
        executor.setTaskDecorator(new ContextPropagatingTaskDecorator());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(30);
        return executor;
    }

    /** Long-running provider reconciliations must not queue behind or starve ordinary async work. */
    @Bean(name = "syncJobExecutor")
    public AsyncTaskExecutor syncJobExecutor() {
        return syncExecutor("sync-job-", 4);
    }

    /** The jobs that continue after a restart. Their scheduled reads must not refuse a manual sync of another tool. */
    @Bean(name = "syncRunExecutor")
    public AsyncTaskExecutor syncRunExecutor() {
        // SyncRuns admits two runs for each of GitHub, GitLab, Slack and Outline.
        return syncExecutor("sync-run-", 8);
    }

    private static AsyncTaskExecutor syncExecutor(String threadNamePrefix, int threads) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(threads);
        executor.setMaxPoolSize(threads);
        executor.setQueueCapacity(0);
        executor.setThreadNamePrefix(threadNamePrefix);
        executor.setTaskDecorator(new ContextPropagatingTaskDecorator());
        // SyncJobService (a lifecycle phase above) records cooperative cancellation first; runners
        // observe it and unwind on their own. shutdownNow is the backstop that bounds context close
        // rather than leaking this non-daemon pool — it must never be the primary mechanism, since an
        // interrupt is ignored by a pgjdbc socket read here and destroys one on a virtual thread.
        executor.setWaitForTasksToCompleteOnShutdown(false);
        executor.setAwaitTerminationSeconds(30);
        return executor;
    }

    @Override
    public Executor getAsyncExecutor() {
        return applicationTaskExecutor();
    }

    /** Virtual-thread executor for blocking-I/O monitoring tasks. No graceful shutdown — use
     * {@link #applicationTaskExecutor} for DB work. */
    @Bean(name = "monitoringExecutor")
    @ConditionalOnMissingBean(name = "monitoringExecutor")
    public AsyncTaskExecutor monitoringExecutor() {
        TaskExecutorAdapter executor = new TaskExecutorAdapter(Executors.newVirtualThreadPerTaskExecutor());
        executor.setTaskDecorator(new ContextPropagatingTaskDecorator());
        return executor;
    }
}
