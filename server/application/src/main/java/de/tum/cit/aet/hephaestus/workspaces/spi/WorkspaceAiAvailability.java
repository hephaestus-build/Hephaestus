package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.AiChoice;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Runtime-owned model readiness, without exposing catalog or credential internals to onboarding.
 */
public interface WorkspaceAiAvailability {
    List<Option> options(long workspaceId);

    /**
     * {@code models} answer the person's own questions under this choice today. {@code practiceReviewsReady} is the
     * workspace's: its review model serves every choice that permits AI.
     */
    record Option(AiChoice choice, boolean practiceReviewsReady, boolean conversationReady, List<Model> models) {}

    /** Visible model facts; platform and operator are independent declarations. */
    record Model(
            String name,
            @Nullable AiModelBrand brand,
            @Nullable LlmConnectionPlatform connectionPlatform,
            DataHandlingTier dataHandlingTier) {}
}
