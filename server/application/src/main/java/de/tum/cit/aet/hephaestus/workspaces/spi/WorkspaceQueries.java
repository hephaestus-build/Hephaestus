package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.settings.PracticeReviewPolicy;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** Workspace-owned snapshots; no returned value is a managed entity. */
public interface WorkspaceQueries {
    Optional<ReviewWorkspace> findById(long workspaceId);

    Optional<ReviewWorkspace> findByIdForUpdate(long workspaceId);

    List<RepositorySettings> repositorySettings(long workspaceId);

    List<RepositoryTarget> reviewRepositoryTargets(long workspaceId);

    Optional<LlmBudgets> llmBudgets(long workspaceId);

    @Nullable
    IdentityProviderType scmProviderType(long workspaceId);

    Optional<PublishedWorkspace> publicActivityWorkspace(String slug);

    Optional<OrganizationScope> organizationScope(long workspaceId);

    record PublishedWorkspace(
            long id, String displayName, boolean contributorsWithoutAccount, boolean allowSearchEngines) {}

    record OrganizationScope(
            @Nullable Long organizationId, @Nullable String accountLogin) {}

    /**
     * The two monthly budgets of a workspace. A budget is an amount, or no limit when its amount is null and an origin
     * says who chose it. With neither, nobody chose yet.
     */
    record LlmBudgets(
            long workspaceId,
            @Nullable BigDecimal instanceBudgetUsd,
            @Nullable LlmBudgetOrigin instanceUnlimitedOrigin,
            @Nullable BigDecimal ownProviderBudgetUsd,
            @Nullable LlmBudgetOrigin ownProviderUnlimitedOrigin) {}

    record ReviewWorkspace(
            WorkspaceContext context,
            boolean active,
            ReviewFeatures features,
            PracticeReviewPolicy reviewSettings,
            @Nullable Instant practiceCatalogInstalledAt) {
        public long id() {
            return context.id();
        }

        public String slug() {
            return context.slug();
        }

        public ReviewWorkspace withReviewSettings(PracticeReviewPolicy settings) {
            return new ReviewWorkspace(context, active, features, settings, practiceCatalogInstalledAt);
        }
    }

    record ReviewFeatures(
            boolean practicesEnabled,
            boolean eventReviewsEnabled,
            boolean requestReviewsEnabled,
            boolean teamMentorEnabled) {}

    record RepositorySettings(long id, List<String> generatedPaths) {
        public RepositorySettings {
            generatedPaths = List.copyOf(generatedPaths);
        }
    }

    record RepositoryTarget(long repositoryMonitorId, List<String> baseBranches) {
        public RepositoryTarget {
            baseBranches = List.copyOf(baseBranches);
        }
    }
}
