package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.agentruns.config.ModelAssignmentLimits;
import de.tum.cit.aet.hephaestus.agentruns.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.agentruns.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.aimodels.catalog.DataHandlingFacts;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnection;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmDataOperator;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModel;
import de.tum.cit.aet.hephaestus.aimodels.catalog.ModelVisibility;
import de.tum.cit.aet.hephaestus.aimodels.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignment;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmPriceJson;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmPriceSnapshot;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLlmConfig;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.math.BigDecimal;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Object-mother for the instance LLM catalog entities. Both factories return <b>unsaved</b> entities
 * with only the fields the catalog requires — persist them through the repository the test already
 * has, and set anything else on the returned instance (both entities are fully mutable).
 */
public final class LlmCatalogTestFixtures {

    /**
     * A syntactically valid, deliberately non-resolvable host. {@code .example} is reserved by
     * RFC 2606, so a fixture connection can never accidentally egress to a real provider.
     */
    public static final String BASE_URL = "https://api.openai.example/v1";

    /** Public IP literal for URL-validation tests: no DNS lookup or HTTP request is needed. */
    public static final String PUBLIC_BASE_URL = "https://8.8.8.8/v1";

    /**
     * The lock of whether a workspace may have connections of its own. A class that changes it holds the lock and leaves
     * it allowed. A test that adds a connection of a workspace reads it.
     */
    public static final String INSTANCE_SETTINGS = "the AI settings of the instance";

    /**
     * The lock of the models and the budgets for personal conversations, and of the personal calls of this month, which
     * all count in one purse. A class that sets the models or the budgets holds the lock. A class that only stores
     * personal calls reads it.
     */
    public static final String PERSONAL_PURSE = "the personal purse of the instance";

    private LlmCatalogTestFixtures() {}

    /** Changes only this setting: the budgets in the same row are of the holder of {@link #PERSONAL_PURSE}. */
    public static void allowWorkspaceConnections(JdbcTemplate jdbc, boolean allowed) {
        jdbc.update("""
                INSERT INTO instance_llm_settings (id, allow_workspace_connections) VALUES (1, ?)
                ON CONFLICT (id) DO UPDATE SET allow_workspace_connections = EXCLUDED.allow_workspace_connections
                """, allowed);
    }

    public static LlmConnection connection(String slug) {
        LlmConnection connection = new LlmConnection();
        connection.setSlug(slug);
        connection.setDisplayName("Connection " + slug);
        connection.setBaseUrl(BASE_URL);
        connection.setApiProtocol(LlmApiProtocol.OPENAI_COMPLETIONS);
        connection.setEnabled(true);
        return connection;
    }

    /** An enabled Hephaestus binding of {@code model} in {@code workspace}, so Hephaestus accepts questions there. */
    public static WorkspaceModelAssignment conversationBinding(Workspace workspace, LlmModel model) {
        WorkspaceModelAssignment binding = new WorkspaceModelAssignment();
        binding.setWorkspaceId(workspace.getId());
        binding.setPurpose(ModelPurpose.CONVERSATION);
        binding.setInstanceModel(model);
        binding.setDataHandlingTier(model.getDataHandlingTier());
        binding.setEnabled(true);
        return binding;
    }

    /** A model of an outside provider, which serves a person who chose Cloud. */
    public static LlmModel cloudModel(LlmConnection connection, String slug, String upstreamModelId) {
        LlmModel model = model(connection, slug, upstreamModelId);
        model.setDataHandling(DataHandlingFacts.of(LlmDataOperator.PROVIDER, null));
        return model;
    }

    public static LlmModel model(LlmConnection connection, String slug, String upstreamModelId) {
        return model(connection, slug, upstreamModelId, ModelVisibility.PUBLIC, true);
    }

    public static LlmModel model(
            LlmConnection connection,
            String slug,
            String upstreamModelId,
            ModelVisibility visibility,
            boolean enabled) {
        LlmModel model = new LlmModel();
        model.setConnection(connection);
        model.setSlug(slug);
        model.setDisplayName("Model " + slug);
        model.setUpstreamModelId(upstreamModelId);
        model.setVisibility(visibility);
        model.setEnabled(enabled);
        return model;
    }

    /**
     * Input alone is priced, at $10 per million tokens, so a turn's expected cost reads directly off
     * its input-token count. There is deliberately no unpriced variant: admission refuses to start a
     * turn without a price snapshot, so one would let tests exercise an unreachable state.
     */
    public static ConversationLlmConfig admittedConversationConfig() {
        return new ConversationLlmConfig(
                "openai-responses",
                BASE_URL,
                "test-model",
                null,
                null,
                null,
                UsageFundingSource.INSTANCE,
                1L,
                1L,
                null,
                LlmPriceJson.write(new LlmPriceSnapshot(
                        UsageFundingSource.INSTANCE,
                        UsagePricingState.PRICED,
                        12L,
                        null,
                        new BigDecimal("10"),
                        BigDecimal.ZERO,
                        BigDecimal.ZERO,
                        BigDecimal.ZERO)),
                ModelAssignmentLimits.MAX_CONVERSATION_TURN_SECONDS);
    }
}
