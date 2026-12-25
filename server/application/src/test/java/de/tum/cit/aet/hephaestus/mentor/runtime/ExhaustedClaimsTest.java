package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.model.ProviderOutage;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelUsage;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ExhaustedClaimsTest extends BaseUnitTest {
    private final RunModelUsage usage = mock(RunModelUsage.class);
    private final ExhaustedClaims exhausted = new ExhaustedClaims(usage);

    /** Only an outage of the last claim names the provider. */
    @Test
    void shouldNameTheProviderOnlyForAnOutageOfTheLastClaim() {
        UUID failed = UUID.randomUUID();
        UUID recovered = UUID.randomUUID();
        var claimsRanOut = MentorRequest.EndReason.ATTEMPTS_EXHAUSTED;
        when(usage.latestMentorAttemptOutage(7, failed, 3)).thenReturn(ProviderOutage.UNREACHABLE);
        when(usage.latestMentorAttemptOutage(7, recovered, 1)).thenReturn(ProviderOutage.UNREACHABLE);

        assertThat(exhausted.reason(claimsRanOut, 7L, failed, 3L))
                .as("the last claim met the outage")
                .isEqualTo(MentorRequest.EndReason.PROVIDER_UNAVAILABLE);
        assertThat(exhausted.reason(claimsRanOut, 7L, recovered, 3L))
                .as("the last claim made no call, or was answered")
                .isEqualTo(claimsRanOut);
        assertThat(exhausted.reason(MentorRequest.EndReason.DEADLINE_PASSED, 7L, failed, 3L))
                .as("the deadline passed after an outage of the last claim")
                .isEqualTo(MentorRequest.EndReason.PROVIDER_UNAVAILABLE);
        assertThat(exhausted.reason(claimsRanOut, null, failed, 3L))
                .as("no workspace pays the calls")
                .isEqualTo(claimsRanOut);
        assertThat(exhausted.reason(claimsRanOut, 7L, null, null))
                .as("no attempt")
                .isEqualTo(claimsRanOut);
    }
}
