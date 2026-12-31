package de.tum.cit.aet.hephaestus.aimodels.productfeedback;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelAdmission;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPoolProperties;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPoolRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.productfeedback.drafting.ProductFeedbackDraftCalls;
import de.tum.cit.aet.hephaestus.aimodels.productfeedback.drafting.ProductFeedbackDrafts;
import de.tum.cit.aet.hephaestus.aimodels.runtime.ModelCallOutcomes;
import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimePayments;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmAdmissionService;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmBudgetService;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageEventRepository;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageRecorder;
import org.mockito.Mockito;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;

/** The production draft run on the test server, which has no runtime. A test plays the runtime. */
@TestConfiguration(proxyBeanMethods = false)
public class ReportDraftFixture {
    /** Holds the client apart from the bean types, so no other optional caller of the runtime finds it. */
    public record Transport(RuntimeClient client) {
        /** Forgets the calls of an earlier test, and answers as a runtime does. */
        public void reset() {
            Mockito.reset(client);
            doReturn(state("queued")).when(client).startText(anyString(), anyString(), anyString(), any());
            doReturn(state("absent")).when(client).eraseText(anyString());
        }
    }

    public static JsonNode state(String state) {
        var reply = JsonNodeFactory.instance.objectNode().put("ok", true);
        reply.putObject("value").put("state", state);
        return reply;
    }

    public static JsonNode refusal(String reason) {
        return JsonNodeFactory.instance.objectNode().put("ok", false).put("reason", reason);
    }

    @Bean
    Transport reportDraftTransport() {
        var transport = new Transport(mock(RuntimeClient.class));
        transport.reset();
        return transport;
    }

    // With a runtime, the test server has the production bean.
    @Bean
    @ConditionalOnProperty(name = "hephaestus.runtime.url", havingValue = "false", matchIfMissing = true)
    ReportDraftRuns reportDraftRunsForTest(
            Transport transport,
            ProductFeedbackDrafts drafts,
            ProductFeedbackDraftCalls calls,
            ApplicationEventPublisher events,
            TransactionTemplate transactions,
            ApplicationContext beans) {
        var payments = new RuntimePayments(
                beans.getBean(LlmUsageEventRepository.class),
                beans.getBean(LlmUsageRecorder.class),
                beans.getBean(LlmBudgetService.class),
                beans.getBean(LlmCallPoolRepository.class),
                beans.getBean(LlmCallPoolProperties.class),
                beans.getBean(RunModelAdmission.class),
                beans.getBean(LlmModelResolver.class),
                beans.getBean(LlmAdmissionService.class),
                beans.getBean(ModelCallOutcomes.class),
                beans.getBean(JsonMapper.class));
        return new ReportDraftRuns(drafts, calls, payments, transport.client(), events, transactions);
    }
}
