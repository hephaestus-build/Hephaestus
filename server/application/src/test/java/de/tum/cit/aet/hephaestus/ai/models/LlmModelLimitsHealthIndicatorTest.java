package de.tum.cit.aet.hephaestus.ai.models;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.InPlaceActorPlaces;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.health.contributor.Status;

class LlmModelLimitsHealthIndicatorTest extends BaseUnitTest {

    @Test
    void shouldNameEachEnabledModelThatCannotRunAndStayUp() {
        var connection = LlmCatalogTestFixtures.connection("vllm");
        connection.setDisplayName("Self-hosted");
        var unbounded = LlmCatalogTestFixtures.model(connection, "qwen", "Qwen/Qwen3.8-27B");
        unbounded.setDisplayName("Qwen");
        var discovered = LlmCatalogTestFixtures.model(connection, "oss", "openai/gpt-oss-120b");
        discovered.setDiscoveredContextWindow(131_072);
        var off = LlmCatalogTestFixtures.model(connection, "off", "off", ModelVisibility.PUBLIC, false);
        var models = mock(LlmModelRepository.class);
        var workspaceModels = mock(WorkspaceLlmModelRepository.class);
        when(models.findAllWithConnection()).thenReturn(List.of(unbounded, discovered, off));
        var own = new WorkspaceLlmModel();
        own.setUpstreamModelId("llama3.2");
        when(workspaceModels.findEnabledWithEnabledConnection(7L)).thenReturn(List.of(own));
        var grants = mock(LlmModelWorkspaceGrantRepository.class);
        // The function answers for the bound organization only.
        when(grants.findWorkspacesWithModels())
                .thenAnswer(_ -> OrganizationContext.current().orElseThrow().id() == 2 ? List.of(7L) : List.of());
        var organizations = mock(OrganizationJobs.class);
        when(organizations.active())
                .thenReturn(List.of(
                        new OrganizationContext(1, "one.example.test", true),
                        new OrganizationContext(2, "two.example.test", false)));

        var health = new LlmModelLimitsHealthIndicator(
                        models,
                        workspaceModels,
                        new ModelWorkspaces(grants, new InPlaceActorPlaces(mock()), mock()),
                        organizations)
                .health();

        assertThat(health.getStatus()).isEqualTo(Status.UP);
        assertThat(health.getDetails())
                .containsEntry("modelsWithoutOutputLimit", List.of("Self-hosted / Qwen"))
                .containsEntry("workspaceModelsWithoutOutputLimit", 1L)
                .containsEntry("fix", LlmModelLimitsHealthIndicator.FIX);
    }

    @Test
    void shouldNameNothingWhenEveryModelHasALimit() {
        var models = mock(LlmModelRepository.class);
        var workspaceModels = mock(WorkspaceLlmModelRepository.class);
        when(models.findAllWithConnection()).thenReturn(List.of());

        var health = new LlmModelLimitsHealthIndicator(models, workspaceModels, mock(), mock()).health();

        assertThat(health.getStatus()).isEqualTo(Status.UP);
        assertThat(health.getDetails()).doesNotContainKey("fix");
    }
}
