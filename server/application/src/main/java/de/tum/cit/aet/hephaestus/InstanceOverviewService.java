package de.tum.cit.aet.hephaestus;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.IdentityProviderCatalog;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.ResearchParticipationQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.web.AuthAuditController;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelService;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelService.SharedAdminModelDTO;
import de.tum.cit.aet.hephaestus.aimodels.usage.AdminLlmUsageReportDTO;
import de.tum.cit.aet.hephaestus.aimodels.usage.AdminWorkspaceLlmUsageDTO;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmBudgetChoice;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmBudgetVerdict;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageAdminService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionCatalog;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionCatalog.AdminIntegrationHealthDTO;
import de.tum.cit.aet.hephaestus.connections.provider.github.installation.GitHubInstallationAdoptionService;
import de.tum.cit.aet.hephaestus.connections.provider.github.installation.GitHubInstallationWait;
import de.tum.cit.aet.hephaestus.delivery.notification.email.EmailAdminController;
import de.tum.cit.aet.hephaestus.operations.configuration.ConfigurationReadinessEvaluator;
import de.tum.cit.aet.hephaestus.operations.productfeedback.ProductFeedbackDestinationsController;
import de.tum.cit.aet.hephaestus.operations.release.ReleaseCheckService;
import de.tum.cit.aet.hephaestus.operations.research.ResearchDisclosureService;
import de.tum.cit.aet.hephaestus.platform.counts.ShownCount;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.catalog.CatalogEntryState;
import de.tum.cit.aet.hephaestus.practices.catalog.CatalogService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace.WorkspaceStatus;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceAdminService;
import de.tum.cit.aet.hephaestus.workspaces.dto.AdminWorkspaceViewDTO;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

@ConditionalOnServerRole
@Service
@RequiredArgsConstructor
@Slf4j
class InstanceOverviewService {
    private final ConfigurationReadinessEvaluator configuration;
    private final IdentityProviderCatalog signIn;
    private final AuthAuditController authAudit;
    private final ReleaseCheckService release;
    private final EmailAdminController email;
    private final WorkspaceAdminService workspaces;
    private final ConnectionCatalog connections;
    private final GitHubInstallationAdoptionService installations;
    private final LlmUsageAdminService usage;
    private final LlmModelService models;
    private final CatalogService catalog;
    private final ProductFeedbackDestinationsController feedback;
    private final ResearchParticipationQuery participation;
    private final ResearchDisclosureService research;
    private final Clock clock;

    InstanceOverviewDTO overview() {
        var spaces = check("workspaces", workspaces::listAll);
        var refused = spaces == null ? null : check("integrations", () -> refusedWorkspaceIds(spaces));
        var spend = check("model_usage", this::usage);
        var shared = check("shared_models", models::enabledSharedModels);
        var reports = check("product_feedback", feedback::attentionCounts);
        return new InstanceOverviewDTO(
                clock.instant(),
                check("release", release::status),
                check("configuration", () -> configuration.evaluateReadiness(signIn.hasEnabledPrimarySignInProvider())),
                check("email", email::status),
                spaces == null ? null : (long) spaces.size(),
                spaces == null
                        ? null
                        : spaces.stream()
                                .filter(space -> space.status() == WorkspaceStatus.ACTIVE)
                                .count(),
                spaces == null
                        ? null
                        : spaces.stream()
                                .map(AdminWorkspaceViewDTO::memberCount)
                                .filter(Objects::nonNull)
                                .mapToLong(ShownCount::people)
                                .sum(),
                spaces == null ? null : spaces.stream().anyMatch(space -> space.memberCount() == null),
                refused == null ? null : (long) refused.size(),
                spaces == null || spend == null
                        ? null
                        : (long) withoutBudget(spaces, spend).size(),
                check(
                        "installations",
                        () -> installations.list().stream()
                                .filter(installation -> installation.waitsFor() == GitHubInstallationWait.APPROVAL)
                                .count()),
                check("catalog", this::catalogUpdates),
                reports == null ? null : reports.toRetry(),
                reports == null ? null : reports.toCleanUp(),
                shared == null ? null : modelOverview(shared, spend),
                check("recent_account_activity", authAudit::recentActivity));
    }

    InstanceOverviewDTO.AdminWorkspaceHealthDTO workspaceHealth() {
        var spaces = workspaces.listAll();
        return new InstanceOverviewDTO.AdminWorkspaceHealthDTO(
                refusedWorkspaceIds(spaces), withoutBudget(spaces, usage()));
    }

    boolean hasResearch() {
        return participation.researchOrganization().isPresent() || research.hasOpen();
    }

    private AdminLlmUsageReportDTO usage() {
        return usage.getReport(YearMonth.now(clock.withZone(ZoneOffset.UTC)));
    }

    private List<Long> refusedWorkspaceIds(List<AdminWorkspaceViewDTO> spaces) {
        var ids = spaces.stream().map(AdminWorkspaceViewDTO::id).toList();
        return connections.adminHealth(ids).entrySet().stream()
                .filter(row -> row.getValue().stream().anyMatch(AdminIntegrationHealthDTO::refused))
                .map(Map.Entry::getKey)
                .toList();
    }

    private static List<Long> withoutBudget(List<AdminWorkspaceViewDTO> spaces, AdminLlmUsageReportDTO spend) {
        var bySlug = spend.workspaces().stream()
                .collect(Collectors.toMap(
                        AdminWorkspaceLlmUsageDTO::workspaceSlug, AdminWorkspaceLlmUsageDTO::instanceBudgetChoice));
        return spaces.stream()
                .filter(space -> space.status() == WorkspaceStatus.ACTIVE)
                .filter(space -> {
                    var choice = bySlug.get(space.workspaceSlug());
                    return choice == LlmBudgetChoice.NOT_CHOSEN
                            || choice == LlmBudgetChoice.NO_LIMIT_NOT_CHOSEN_BY_PERSON;
                })
                .map(AdminWorkspaceViewDTO::id)
                .toList();
    }

    private long catalogUpdates() {
        var effective = catalog.effectiveCatalog();
        return effective.practices().stream()
                        .filter(entry -> entry.state() == CatalogEntryState.UPDATE_WAITING)
                        .count()
                + effective.groups().stream()
                        .filter(entry -> entry.state() == CatalogEntryState.UPDATE_WAITING)
                        .count();
    }

    private static InstanceOverviewDTO.SharedModelOverviewDTO modelOverview(
            List<SharedAdminModelDTO> models, @Nullable AdminLlmUsageReportDTO usage) {
        return new InstanceOverviewDTO.SharedModelOverviewDTO(
                models.size(),
                models.stream().filter(model -> model.refusedAt() != null).toList(),
                usage == null
                        ? null
                        : usage.workspaces().stream()
                                .map(AdminWorkspaceLlmUsageDTO::instanceTotalCostUsd)
                                .reduce(usage.installation().confirmedCostUsd(), BigDecimal::add),
                usage == null
                        ? null
                        : usage.installation().unknown()
                                || usage.workspaces().stream()
                                        .anyMatch(row -> row.instanceBudgetVerdict() == LlmBudgetVerdict.UNVERIFIABLE));
    }

    private static <T> @Nullable T check(String part, Supplier<T> read) {
        try {
            return read.get();
        } catch (RuntimeException failure) {
            log.warn("Could not check the server overview part {}", part, failure);
            return null;
        }
    }
}
