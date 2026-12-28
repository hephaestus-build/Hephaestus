package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.CaptureExpiryRuns;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConnectionErasureRuns;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.SavedCaseExpiryRuns;
import de.tum.cit.aet.hephaestus.platform.metrics.CoreMetrics;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/**
 * The single owner of the two privacy-job meters. Micrometer registers a meter once per name and tag
 * set, so a second registration site would decide the description by whichever job scraped first;
 * the enums below are also the only thing keeping the tag values bounded.
 *
 * <p>Lives in the {@code core} base package rather than beside the auth jobs because the jobs that
 * publish these meters sit in two application modules, and a module reaches {@code accounts.auth} only
 * through its {@code auth-spi} named interface.
 */
@ConditionalOnServerRole
@Component
public class PrivacyJobMetrics implements ConnectionErasureRuns, CaptureExpiryRuns, SavedCaseExpiryRuns {

    public enum Job {
        ACCOUNT_ERASURE("account_erasure"),
        AUTH_EVENT_RETENTION("auth_event_retention"),
        SAVED_CASE_RETENTION("saved_case_retention"),
        CAPTURED_WORK_EXPIRY("captured_work_expiry"),
        CONNECTION_ERASURE("connection_erasure"),
        CONVERSATION_RETENTION("conversation_retention"),
        CONVERSATION_COPY_RETENTION("conversation_copy_retention"),
        EXPORT_GENERATION("export_generation"),
        EXPORT_RETENTION("export_retention"),
        LLM_USAGE_RETENTION("llm_usage_retention"),
        SUPPORT_SHARE_RETENTION("support_share_retention"),
        TEAM_VERSION_EXPIRY("team_version_expiry"),
        TEAM_RESULT_CLEANUP("team_result_cleanup");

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

    public PrivacyJobMetrics(MeterRegistry registry) {
        this.registry = registry;
        // An alert sees a job that never ran only in a series that stays at zero.
        for (Job job : Job.values()) for (Outcome outcome : Outcome.values()) completed(job, outcome);
    }

    @Override
    public void ended(long erased, boolean complete) {
        record(Job.CONNECTION_ERASURE, complete ? Outcome.SUCCESS : Outcome.FAILURE);
        recordAffected(Job.CONNECTION_ERASURE, erased);
    }

    @Override
    public void captureExpiryEnded(long deleted, boolean complete) {
        record(Job.CAPTURED_WORK_EXPIRY, complete ? Outcome.SUCCESS : Outcome.INCOMPLETE);
        recordAffected(Job.CAPTURED_WORK_EXPIRY, deleted);
    }

    @Override
    public void captureExpiryFailed(long deleted) {
        recordAffected(Job.CAPTURED_WORK_EXPIRY, deleted);
        record(Job.CAPTURED_WORK_EXPIRY, Outcome.FAILURE);
    }

    @Override
    public void savedCaseExpiryEnded(long deleted, boolean complete) {
        recordAffected(Job.SAVED_CASE_RETENTION, deleted);
        record(Job.SAVED_CASE_RETENTION, complete ? Outcome.SUCCESS : Outcome.INCOMPLETE);
    }

    @Override
    public void savedCaseExpiryFailed(long deleted) {
        recordAffected(Job.SAVED_CASE_RETENTION, deleted);
        record(Job.SAVED_CASE_RETENTION, Outcome.FAILURE);
    }

    public void record(Job job, Outcome outcome) {
        completed(job, outcome).increment();
    }

    private Counter completed(Job job, Outcome outcome) {
        return Counter.builder(CoreMetrics.PRIVACY_JOB_COMPLETED)
                .description("Terminal privacy-job executions, tagged by bounded job and outcome values.")
                .tag("job", job.tag)
                .tag("outcome", outcome.tag)
                .register(registry);
    }

    public void recordAffected(Job job, long affected) {
        Counter.builder(CoreMetrics.PRIVACY_JOB_AFFECTED)
                .description("Rows or subjects affected by privacy-job executions.")
                .tag("job", job.tag)
                .register(registry)
                .increment((double) affected);
    }
}
