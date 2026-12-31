package de.tum.cit.aet.hephaestus.aimodels.proxy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmModelUnavailableException;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.catalog.EgressPolicy;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmAuthMode;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmCallPoolRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelResolver;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmAdmissionService;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmBudgetService;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmPriceSnapshot;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageEventRepository;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageRecorder;
import de.tum.cit.aet.hephaestus.platform.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.EmergencyStops;
import io.netty.resolver.DefaultAddressResolverGroup;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.slf4j.MDC;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.reactive.function.client.WebClient;
import tools.jackson.databind.ObjectMapper;

class LlmModelProbeGatewayTest extends BaseUnitTest {
    private static final LlmModelResolver.ConnectionRef MODEL =
            new LlmModelResolver.ConnectionRef(UsageFundingSource.INSTANCE, 1L, 2L, null);

    @Mock
    private LlmModelResolver resolver;

    @Mock
    private EgressPolicy egress;

    @Mock
    private LlmAdmissionService admission;

    @Mock
    private LlmUsageRecorder recorder;

    @Mock
    private LlmBudgetService budgets;

    @Mock
    private LlmCallPoolRepository pools;

    @Mock
    private LlmUsageEventRepository ledger;

    private final ObjectMapper mapper = new ObjectMapper();
    private LlmModelProbeGateway gateway;

    @BeforeEach
    void setUp() {
        doReturn(DefaultAddressResolverGroup.INSTANCE).when(egress).resolverGroup();
        var transactions = mock(PlatformTransactionManager.class);
        lenient().when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        gateway = new LlmModelProbeGateway(
                resolver,
                egress,
                admission,
                recorder,
                budgets,
                pools,
                ledger,
                EmergencyStops.off(),
                WebClient.builder(),
                mapper,
                transactions);
    }

    @Test
    void shouldRefuseBeforeTheCallOpensWhenTheModelChangedAfterItsCredentialWasRead() {
        when(resolver.resolveProbeCredential(MODEL))
                .thenReturn(new LlmModelResolver.ProxyCredential(
                        "https://model.invalid/v1",
                        LlmApiProtocol.OPENAI_COMPLETIONS.wire(),
                        LlmAuthMode.BEARER,
                        "old-model",
                        null,
                        3L));
        when(admission.admitProbe(MODEL))
                .thenReturn(new LlmAdmissionService.ProbeCharge("new-model", LlmPriceSnapshot.unpricedInstance()));
        assertThatThrownBy(() -> gateway.call(
                        UUID.randomUUID(), MODEL, LlmApiProtocol.OPENAI_COMPLETIONS, mapper.createObjectNode()))
                .isInstanceOf(LlmModelUnavailableException.class);
        verify(recorder).lockInstallationBudget();
        verifyNoMoreInteractions(recorder);
        verifyNoInteractions(pools, ledger);
    }

    @Test
    void shouldRemoveRunCorrelationForAnInstanceProbeAndRestoreTheAdminContextWhenItFails() {
        var previous = MDC.getCopyOfContextMap();
        var caller = Map.of(
                StructuredLogKeys.RUN_ID,
                "previous-run",
                StructuredLogKeys.RUN_EPOCH,
                "2",
                StructuredLogKeys.SUBJECT_KEY,
                "previous-subject",
                StructuredLogKeys.REVIEW_ID,
                "previous-review",
                StructuredLogKeys.WORKSPACE_ID,
                "77",
                StructuredLogKeys.TRACE_ID,
                "admin-trace");
        try {
            MDC.setContextMap(caller);
            when(resolver.resolveProbeCredential(MODEL)).thenAnswer(invocation -> {
                assertThat(MDC.getCopyOfContextMap())
                        .containsExactlyInAnyOrderEntriesOf(Map.of(StructuredLogKeys.TRACE_ID, "admin-trace"));
                throw new IllegalStateException("synthetic failure");
            });
            assertThatThrownBy(() -> gateway.call(
                            UUID.randomUUID(), MODEL, LlmApiProtocol.OPENAI_COMPLETIONS, mapper.createObjectNode()))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(MDC.getCopyOfContextMap()).containsExactlyInAnyOrderEntriesOf(caller);
        } finally {
            if (previous == null) MDC.clear();
            else MDC.setContextMap(previous);
        }
    }
}
