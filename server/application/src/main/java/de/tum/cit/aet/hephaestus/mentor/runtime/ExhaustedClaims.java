package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorCount;
import de.tum.cit.aet.hephaestus.mentor.metrics.MentorCounts;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Why a request failed whose last claim lapsed, in the same way for a person, a work place and a team. The control pass
 * knows only that no claim is left; the ledger knows whether the AI provider failed the last call.
 */
@Component
@ConditionalOnServerRole
class ExhaustedClaims {
    private final RunModelUsage usage;
    private final MentorCounts counts;

    ExhaustedClaims(RunModelUsage usage, MeterRegistry meters) {
        this.usage = usage;
        this.counts = new MentorCounts(meters);
    }

    /**
     * The end reason of a request that the overdue rule {@code rule} ends. Claims that ran out end as {@code
     * PROVIDER_UNAVAILABLE} only when the last call of the last claim shows an outage. A claim that made no call, or
     * whose call the provider answered, was lost for another reason and stays {@code ATTEMPTS_EXHAUSTED}.
     *
     * @param workspace the workspace that pays the attempt's calls; null when the request answers no review
     * @param epoch the lease epoch of the attempt's last claim, which its calls carry as their attempt number
     */
    MentorRequest.EndReason reason(
            MentorRequest.EndReason rule, @Nullable Long workspace, @Nullable UUID attempt, @Nullable Long epoch) {
        if (rule != MentorRequest.EndReason.ATTEMPTS_EXHAUSTED
                || workspace == null
                || attempt == null
                || epoch == null
                || usage.latestMentorAttemptOutage(workspace, attempt, Math.toIntExact(epoch)) == null) return rule;
        return MentorRequest.EndReason.PROVIDER_UNAVAILABLE;
    }

    /** Counts a request that the provider's outage ended, once the control pass's transaction commits. */
    void ended(ReviewScope owner, MentorRequest.EndReason reason) {
        if (reason != MentorRequest.EndReason.PROVIDER_UNAVAILABLE) return;
        var count = switch (owner) {
            case ReviewScope.Personal _ -> MentorCount.PROVIDER_UNAVAILABLE_PERSON;
            case ReviewScope.WorkPlace _ -> MentorCount.PROVIDER_UNAVAILABLE_WORK_PLACE;
            case ReviewScope.Team _ -> MentorCount.PROVIDER_UNAVAILABLE_TEAM;
        };
        // A missing transaction must fail here. Counting immediately could report a request that never ended.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                counts.increment(count);
            }
        });
    }
}
