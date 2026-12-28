package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Why the control pass ended a request, in the same way for a person, a work place and a board. The pass knows only that
 * no claim or no time is left; the ledger knows whether the AI provider failed the last call.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ExhaustedClaims {
    private final RunModelUsage usage;

    /**
     * The end reason of a request that the overdue rule {@code rule} ends: {@code PROVIDER_UNAVAILABLE} when the last
     * call of the last claim shows an outage. A claim that made no call, or whose call the provider answered, was lost
     * for another reason, so the rule stays the reason.
     *
     * @param workspace the workspace that pays the attempt's calls; null when the request answers no review
     * @param epoch the lease epoch of the attempt's last claim, which its calls carry as their attempt number
     */
    MentorRequest.EndReason reason(
            MentorRequest.EndReason rule, @Nullable Long workspace, @Nullable UUID attempt, @Nullable Long epoch) {
        if (workspace == null
                || attempt == null
                || epoch == null
                || usage.latestMentorAttemptOutage(workspace, attempt, Math.toIntExact(epoch)) == null) return rule;
        return MentorRequest.EndReason.PROVIDER_UNAVAILABLE;
    }
}
