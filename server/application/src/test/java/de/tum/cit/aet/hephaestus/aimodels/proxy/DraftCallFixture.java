package de.tum.cit.aet.hephaestus.aimodels.proxy;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunFence;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.productfeedback.drafting.ProductFeedbackDrafts.Subject;
import de.tum.cit.aet.hephaestus.aimodels.proxy.drafting.ProductFeedbackDraftCalls;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmAdmissionService;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageRecorder;
import de.tum.cit.aet.hephaestus.aimodels.usage.UsageSourceType;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.UUID;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.ObjectMapper;

/** Opens the model call of a report draft as the proxy does, on a test server that runs no proxy. */
public final class DraftCallFixture {
    private DraftCallFixture() {}

    /** The ledger row of the call. The claim must hold the run of this draft. */
    public static UUID open(ApplicationContext beans, Subject draft, AgentRunFence claim, long modelId) {
        var ledger = new ProxyCallLedger(
                beans.getBean(LlmAdmissionService.class),
                beans.getBean(ProductFeedbackDraftCalls.class),
                beans.getBean(LlmUsageRecorder.class),
                beans.getBean(AgentRuns.class),
                CallOwnerFixtures.owners(),
                mock(ProxyBudgetGate.class),
                beans.getBean(ObjectMapper.class),
                new SimpleMeterRegistry(),
                mock(PersonalCallChecks.class),
                beans.getBean(PlatformTransactionManager.class));
        var route = new ProxyRouting(
                "draft",
                "openai-completions",
                "https://model.example",
                UsageFundingSource.INSTANCE,
                null,
                modelId,
                null,
                new ProxyRouting.BilledAttempt(
                        UsageSourceType.PRODUCT_FEEDBACK_DRAFT,
                        draft.feedbackId(),
                        draft.generation(),
                        claim.runId(),
                        null,
                        claim.epoch()),
                Instant.now().plusSeconds(30),
                100L);
        return ledger.open(route, new ProxyCallLedger.Bound(80, 100L), "draft-upstream", null);
    }
}
