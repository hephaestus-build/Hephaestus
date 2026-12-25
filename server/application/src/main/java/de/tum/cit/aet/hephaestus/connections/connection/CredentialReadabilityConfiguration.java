package de.tum.cit.aet.hephaestus.connections.connection;

import java.util.concurrent.ThreadPoolExecutor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.core.task.support.ContextPropagatingTaskDecorator;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/** The executor that records whether a stored credential can be read, and whether its provider accepts it. */
@Configuration(proxyBeanMethods = false)
@Profile("!test")
public class CredentialReadabilityConfiguration {
    /** A misspelled qualifier is no error: it selects the default executor, and the records lose their own lane. */
    public static final String EXECUTOR = "credentialReadabilityExecutor";

    /**
     * One worker and a shallow queue that discards: the record is best effort, a later read of the same credential makes
     * it again, and a stalled database must not turn a burst of failing reads into retained work or into a second pooled
     * connection per caller. It has its own lane, so it does not queue behind provider synchronization.
     *
     * <p>Waits only briefly on shutdown, so a record already in flight lands before the EntityManagerFactory closes
     * while a stalled one is abandoned like any other.
     */
    @Bean(name = EXECUTOR)
    AsyncTaskExecutor credentialReadabilityExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(64);
        executor.setThreadNamePrefix("credential-readability-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.DiscardPolicy());
        executor.setTaskDecorator(new ContextPropagatingTaskDecorator());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(2);
        return executor;
    }
}
