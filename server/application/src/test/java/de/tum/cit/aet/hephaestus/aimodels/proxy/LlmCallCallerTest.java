package de.tum.cit.aet.hephaestus.aimodels.proxy;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunBand;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPermitRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPoolProperties;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPoolRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;

class LlmCallCallerTest extends BaseUnitTest {
    private final LlmCallPermits permits = new LlmCallPermits(
            mock(LlmCallPoolRepository.class),
            mock(LlmCallPermitRepository.class),
            mock(TransactionTemplate.class),
            new LlmCallPoolProperties(Duration.ofSeconds(20), Duration.ofSeconds(30)),
            LlmCallPermitsTestFixtures.PERMIT_AGING,
            LlmCallPermitsTestFixtures.RECOVERY_POLL,
            "caller-test",
            new SimpleMeterRegistry(),
            mock(LlmModelResolver.class));

    @Test
    void shouldRejectACallWithoutAWorkspaceWhenItIsInTheBatchBand() {
        var caller = new LlmCallPermits.Caller(null, UUID.randomUUID(), 0, null, null);
        assertThatThrownBy(() -> permits.acquire(1, AgentRunBand.BATCH, caller, () -> false, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage(
                        "A call without a workspace is an instance call in the background band, or a personal call");
    }
}
