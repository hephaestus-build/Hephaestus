package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.CleanupRuns;
import de.tum.cit.aet.hephaestus.platform.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;

/** Micrometer merges counters with the same tags. Reject duplicate job names before two cleanups share a series. */
@ConditionalOnServerRole
@Component
public class PrivacyJobMetrics implements CleanupRuns {

    public enum Job {
        ACCOUNT_ERASURE("account_erasure"),
        AUTH_EVENT_RETENTION("auth_event_retention"),
        BOARD_RESULT_CLEANUP("board_result_cleanup"),
        EXPORT_GENERATION("export_generation"),
        EXPORT_RETENTION("export_retention"),
        SUPPORT_SHARE_RETENTION("support_share_retention");

        private final String tag;

        Job(String tag) {
            this.tag = tag;
        }
    }

    public enum Outcome {
        SUCCESS("success"),
        /**
         * The run finished without error but left work it was eligible to do — a bounded pass that ran
         * out of budget. Separate from {@link #SUCCESS} so an alert on the daily run cannot read a
         * permanently truncated job as healthy.
         */
        INCOMPLETE("incomplete"),
        FAILURE("failure");

        private final String tag;

        Outcome(String tag) {
            this.tag = tag;
        }
    }

    private final MeterRegistry registry;
    private final Set<String> names = ConcurrentHashMap.newKeySet();

    public PrivacyJobMetrics(MeterRegistry registry) {
        this.registry = registry;
        for (Job job : Job.values()) register(job.tag);
    }

    private void register(String name) {
        if (!names.add(name)) throw new IllegalStateException("Duplicate privacy job: " + name);
        for (Outcome outcome : Outcome.values()) completed(name, outcome);
    }

    @Override
    public Cleanup cleanup(String name) {
        register(name);
        return new Cleanup() {
            @Override
            public void ended(long removed, boolean complete) {
                completed(name, complete ? Outcome.SUCCESS : Outcome.INCOMPLETE).increment();
                recordAffected(name, removed);
            }

            @Override
            public void failed(long removed) {
                completed(name, Outcome.FAILURE).increment();
                recordAffected(name, removed);
            }
        };
    }

    public void record(Job job, Outcome outcome) {
        completed(job.tag, outcome).increment();
    }

    private Counter completed(String name, Outcome outcome) {
        return Counter.builder(CoreMetrics.PRIVACY_JOB_COMPLETED)
                .description("Terminal privacy-job executions, tagged by bounded job and outcome values.")
                .tag("job", name)
                .tag("outcome", outcome.tag)
                .register(registry);
    }

    public void recordAffected(Job job, long affected) {
        recordAffected(job.tag, affected);
    }

    private void recordAffected(String name, long affected) {
        Counter.builder(CoreMetrics.PRIVACY_JOB_AFFECTED)
                .description("Rows or subjects affected by privacy-job executions.")
                .tag("job", name)
                .register(registry)
                .increment((double) affected);
    }
}
