package de.tum.cit.aet.hephaestus.agent.handler;

import de.tum.cit.aet.hephaestus.agent.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.agent.handler.ResultAdmissionService.StaleAttemptException;
import de.tum.cit.aet.hephaestus.agent.job.ReviewJob;
import de.tum.cit.aet.hephaestus.agent.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.agent.job.ReviewRunKind;
import de.tum.cit.aet.hephaestus.agent.proxy.dto.AdmissionResponseDTO;
import de.tum.cit.aet.hephaestus.agent.run.AgentRun;
import de.tum.cit.aet.hephaestus.agent.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agent.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agent.run.StaleRunException;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDestination;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Component
@ConditionalOnServerRole
public class CompositionAdmissions {
    private final ResultAdmissionService admission;
    private final AgentRuns runs;
    private final ReviewJobRepository jobs;
    private final TransactionTemplate transactions;

    public CompositionAdmissions(
            ResultAdmissionService admission,
            AgentRuns runs,
            ReviewJobRepository jobs,
            PlatformTransactionManager manager) {
        this.admission = admission;
        this.runs = runs;
        this.jobs = jobs;
        this.transactions = new TransactionTemplate(manager);
    }

    /** Internal composition inputs and closing decisions, outside the seal's response contract. */
    public record CompositionAdmission(
            AdmissionResponseDTO response,
            Set<UUID> answeredProblems,
            Map<FeedbackDestination, List<UUID>> nothingNew) {}

    public CompositionAdmission compositionAdmission(ReviewJob job) {
        var run = runs.find(job.run()).orElseThrow(StaleAttemptException::new);
        return admission.answer(job, () -> {}, firstAdmission(run));
    }

    /** A server stop applies to the eligible destinations before any composition answer exclusion. */
    public CompositionAdmission beforeAnswers(ReviewJob job) {
        return admission.answer(job, () -> {}, null);
    }

    static Instant firstAdmission(AgentRun run) {
        // A plan's first admission is the composition run's first claim. A lost lease carries that time forward.
        return Objects.requireNonNullElse(run.getStartedAt(), run.getCreatedAt());
    }

    public void restartCompositionPlan(AdmissionIdentity identity) {
        transactions.executeWithoutResult(status -> {
            var job = admission.ownedJob(identity);
            try {
                runs.restartCompositionPlan(
                        new AgentRunFence(job.getRunId(), job.getWorkspaceId(), ReviewRunKind.epoch(job.getAttempt())));
            } catch (StaleRunException lost) {
                throw new StaleAttemptException(lost);
            }
        });
    }

    /** Records a terminal close whose decisions could not be written. */
    public void markCompositionUnrecorded(AdmissionIdentity identity) {
        transactions.executeWithoutResult(status -> {
            var job = admission.ownedJob(identity);
            job.markCompositionUnrecorded();
            jobs.saveAndFlush(job);
        });
    }
}
