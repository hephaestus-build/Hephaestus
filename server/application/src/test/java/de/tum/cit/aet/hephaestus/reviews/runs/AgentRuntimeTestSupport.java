package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.ai.models.CreateWorkspaceLlmConnectionRequestDTO;
import de.tum.cit.aet.hephaestus.ai.models.CreateWorkspaceLlmModelRequestDTO;
import de.tum.cit.aet.hephaestus.ai.models.InstanceLlmSettings;
import de.tum.cit.aet.hephaestus.ai.models.InstanceLlmSettingsRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.ai.models.LlmAuthMode;
import de.tum.cit.aet.hephaestus.ai.models.LlmPriceSnapshot;
import de.tum.cit.aet.hephaestus.ai.models.PricingMode;
import de.tum.cit.aet.hephaestus.ai.models.UsageFundingSource;
import de.tum.cit.aet.hephaestus.ai.models.WorkspaceLlmConnectionService;
import de.tum.cit.aet.hephaestus.ai.models.WorkspaceLlmModelService;
import de.tum.cit.aet.hephaestus.ai.models.config.ModelAssignmentRequestDTO;
import de.tum.cit.aet.hephaestus.ai.models.config.ModelAssignmentService;
import de.tum.cit.aet.hephaestus.ai.models.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.ai.models.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.test.context.TestComponent;

/** A priced review model on a stub provider, bound in a workspace. The provider lives as long as the context. */
@TestComponent
@RequiredArgsConstructor
public class AgentRuntimeTestSupport implements InitializingBean, DisposableBean {

    /** The review model's context window and output bound. */
    private static final int CONTEXT_WINDOW = 128_000;

    private static final int MAX_OUTPUT_TOKENS = 4_096;

    /** The prompt tokens that each stub answer reports. */
    private static final int PROMPT_TOKENS = 12;

    /** The review model's price per million tokens: input, output, cache read and cache write. */
    private static final LlmPriceSnapshot PRICE = new LlmPriceSnapshot(
            UsageFundingSource.WORKSPACE,
            UsagePricingState.PRICED,
            null,
            null,
            new BigDecimal("0.10"),
            new BigDecimal("0.40"),
            new BigDecimal("0.05"),
            new BigDecimal("0.10"));

    private final MockWebServer provider = new MockWebServer();
    private final InstanceLlmSettingsRepository instanceLlmSettings;
    private final WorkspaceLlmConnectionService connections;
    private final WorkspaceLlmModelService models;
    private final ModelAssignmentService bindings;

    @Override
    public void afterPropertiesSet() throws IOException {
        provider.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) {
                return json("""
                            {"id":"stub","object":"chat.completion","created":1,"model":"review",
                             "choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant","content":"MET"}}],
                             "usage":{"prompt_tokens":%d,"completion_tokens":3,"total_tokens":%d}}
                            """.formatted(PROMPT_TOKENS, PROMPT_TOKENS + 3));
            }
        });
        provider.start();
    }

    @Override
    public void destroy() {
        provider.close();
    }

    private static MockResponse json(String body) {
        return new MockResponse.Builder()
                .code(200)
                .addHeader("Content-Type", "application/json")
                .body(body)
                .build();
    }

    /**
     * Binds a priced review model on the stub provider to practice reviews in {@code workspace}, as its admin does. The
     * admin's workspace context stays set for the caller; the test clears it after each test.
     */
    public void bindReviewModel(Workspace workspace) {
        InstanceLlmSettings settings = instanceLlmSettings.findById((short) 1).orElseGet(() -> {
            InstanceLlmSettings created = new InstanceLlmSettings();
            created.setId((short) 1);
            return created;
        });
        settings.setAllowWorkspaceConnections(true);
        instanceLlmSettings.save(settings);
        WorkspaceContext context =
                WorkspaceContext.fromWorkspace(workspace, Set.of(Membership.WorkspaceRole.ADMIN), null);
        WorkspaceContextHolder.setContext(context);
        var connection = connections.create(
                context,
                new CreateWorkspaceLlmConnectionRequestDTO(
                        null,
                        "stub-provider",
                        provider.url("/v1").toString(),
                        LlmApiProtocol.OPENAI_COMPLETIONS,
                        LlmAuthMode.BEARER,
                        "stub-key",
                        true,
                        null));
        Long model = models.create(
                        context,
                        connection.getId(),
                        new CreateWorkspaceLlmModelRequestDTO(
                                null,
                                "review",
                                "review",
                                CONTEXT_WINDOW,
                                MAX_OUTPUT_TOKENS,
                                null,
                                null,
                                null,
                                true,
                                PricingMode.PRICED,
                                PRICE.per1mInputUsd(),
                                PRICE.per1mOutputUsd(),
                                PRICE.per1mCacheReadUsd(),
                                PRICE.per1mCacheWriteUsd(),
                                null,
                                null,
                                null))
                .getId();
        bindings.upsertBinding(
                context,
                ModelPurpose.PRACTICE_REVIEW,
                DataHandlingTier.UNDECLARED,
                new ModelAssignmentRequestDTO(null, model, null, true));
    }
}
