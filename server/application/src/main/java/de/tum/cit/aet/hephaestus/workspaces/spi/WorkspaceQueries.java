package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.settings.PracticeReviewPolicy;
import java.math.BigDecimal;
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

    /** The organization whose teams and members the workspace shows. */
    Optional<Long> organizationId(long workspaceId);

    record PublishedWorkspace(
            long id, String displayName, boolean contributorsWithoutAccount, boolean allowSearchEngines) {}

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
            WorkspaceContext context, boolean active, ReviewFeatures features, PracticeReviewPolicy reviewSettings) {
        public long id() {
            return context.id();
        }

        public String slug() {
            return context.slug();
        }

        /** The default mode that the workspace stored, or null when nobody chose one. */
        public @Nullable FeedbackMode defaultFeedbackMode() {
            String stored = reviewSettings.defaultFeedbackMode();
            return stored == null ? null : FeedbackMode.valueOf(stored);
        }

        /** The stored switch for the copy on the work. It counts only under a stored default mode. */
        public boolean workCopyEnabled() {
            return reviewSettings.workCopyEnabled();
        }

        public ReviewWorkspace withReviewSettings(PracticeReviewPolicy settings) {
            return new ReviewWorkspace(context, active, features, settings);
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
