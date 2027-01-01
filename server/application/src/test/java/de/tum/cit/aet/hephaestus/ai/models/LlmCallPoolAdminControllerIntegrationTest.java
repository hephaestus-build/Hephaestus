package de.tum.cit.aet.hephaestus.ai.models;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.ai.usage.UsageFundingSource;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

class LlmCallPoolAdminControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String ADMIN_TOKEN = "mock-jwt-token-for-admin-user";
    private static final String MENTOR_TOKEN = "mock-jwt-token-for-mentor-user";

    @Autowired
    private WebTestClient webTestClient;

    @BeforeEach
    void setUpAdminIdentity() {
        persistUser("admin");
    }

    @Autowired
    private LlmConnectionRepository connections;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private LlmCallPoolRepository pools;

    @Autowired
    private LlmModelRepository instanceModels;

    @Autowired
    private LlmModelResolver resolver;

    @Autowired
    private WorkspaceLlmConnectionRepository workspaceConnections;

    @Autowired
    private WorkspaceLlmModelRepository workspaceModels;

    @Test
    @WithAdminUser
    void shouldShowASharedPoolToTheAdminAndToTheWorkspaceOfItsModel() {
        Workspace workspace = workspace("pool-share");
        LlmModel instanceModel = instanceModel();
        WorkspaceLlmModel workspaceModel = workspaceModel(workspace);
        long poolId = sharedPool(8);
        jdbc.update("UPDATE llm_model SET call_pool_id = ? WHERE id = ?", poolId, instanceModel.getId());
        jdbc.update("UPDATE workspace_llm_model SET call_pool_id = ? WHERE id = ?", poolId, workspaceModel.getId());
        String poolSlug = pools.findById(poolId).orElseThrow().getSlug();

        List<LlmCallPoolModelDTO> models = models();

        LlmCallPoolModelDTO listedWorkspaceModel = find(models, UsageFundingSource.WORKSPACE, workspaceModel.getId());
        assertThat(listedWorkspaceModel.callPoolId()).isEqualTo(poolId);
        assertThat(listedWorkspaceModel.workspaceSlug()).isEqualTo(workspace.getWorkspaceSlug());
        assertThat(listedWorkspaceModel.host()).isEqualTo("8.8.8.8");
        assertThat(find(models, UsageFundingSource.INSTANCE, instanceModel.getId())
                        .callPoolId())
                .isEqualTo(poolId);
        webTestClient
                .get()
                .uri("/admin/llm/call-pools")
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[?(@.id == %d)].slug".formatted(poolId))
                .isEqualTo(poolSlug)
                .jsonPath("$[?(@.id == %d)].maxConcurrentCalls".formatted(poolId))
                .isEqualTo(8);
        webTestClient
                .get()
                .uri("/workspaces/{slug}/llm/models", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[?(@.id == %d)].callPool.slug".formatted(workspaceModel.getId()))
                .isEqualTo(poolSlug)
                .jsonPath("$[?(@.id == %d)].callPool.maxConcurrentCalls".formatted(workspaceModel.getId()))
                .isEqualTo(8)
                .jsonPath("$[?(@.id == %d)].callPool.learnedLimit".formatted(workspaceModel.getId()))
                .doesNotExist()
                .jsonPath("$[?(@.id == %d)].callPool.noCallBefore".formatted(workspaceModel.getId()))
                .doesNotExist();
    }

    @Test
    @WithAdminUser
    void shouldGiveEveryModelItsOwnPoolWithNoAdminAndEndItWithTheModel() {
        Workspace workspace = workspace("pool-own");
        LlmModel instance = instanceModel();
        WorkspaceLlmModel own = workspaceModel(workspace);
        long instancePool = instance.getCallPoolId();
        long workspacePool = own.getCallPoolId();

        var row = pools.findById(workspacePool).orElseThrow();
        assertThat(row.isDedicated()).isTrue();
        assertThat(row.getMaxConcurrentCalls()).isNull();
        assertThat(row.getLearnedLimit()).isEqualTo(4);
        assertThat(row.getSlug()).isEqualTo("own-workspace-model-" + own.getId());
        assertThat(pools.findById(instancePool).orElseThrow().getSlug()).isEqualTo("own-model-" + instance.getId());

        instanceModels.delete(instance);
        workspaceModels.delete(own);

        assertThat(pools.findById(instancePool)).isEmpty();
        assertThat(pools.findById(workspacePool)).isEmpty();
    }

    @Test
    @WithAdminUser
    void shouldResolveWorkspaceMembershipOnlyForItsWorkspaceAndConnection() {
        var owner = workspace("pool-owner");
        var other = workspace("pool-other");
        var model = workspaceModel(owner);
        long connectionId = model.getConnection().getId();
        var scope = UsageFundingSource.WORKSPACE;
        assertThat(resolver.resolveCallPool(
                        new LlmModelResolver.ConnectionRef(scope, connectionId, model.getId(), owner.getId())))
                .isEqualTo(model.getCallPoolId());
        assertThat(resolver.resolveCallPool(
                        new LlmModelResolver.ConnectionRef(scope, connectionId, model.getId(), other.getId())))
                .isNull();
        assertThat(resolver.resolveCallPool(
                        new LlmModelResolver.ConnectionRef(scope, Long.MAX_VALUE, model.getId(), owner.getId())))
                .isNull();
    }

    @Test
    void shouldRefuseAnyoneButTheInstanceAdmin() {
        persistUser("mentor");
        for (String path : List.of("/admin/llm/call-pools", "/admin/llm/call-pools/models")) {
            webTestClient
                    .get()
                    .uri(path)
                    .headers(h -> h.setBearerAuth(MENTOR_TOKEN))
                    .exchange()
                    .expectStatus()
                    .isForbidden()
                    .expectBody(Void.class);
        }
    }

    private static String slug(String name) {
        return name + "-" + System.nanoTime();
    }

    private Workspace workspace(String slug) {
        ProviderUser owner = persistUser(slug + "-owner");
        Workspace workspace = createWorkspace(slug, "Workspace " + slug, slug + "-org", AccountType.ORG, owner);
        ensureAdminMembership(workspace);
        return workspace;
    }

    private LlmModel instanceModel() {
        LlmConnection connection =
                connections.save(LlmCatalogTestFixtures.connection("pool-conn-" + System.nanoTime()));
        return instanceModels.save(
                LlmCatalogTestFixtures.model(connection, "pool-model-" + System.nanoTime(), "gpt-5"));
    }

    private WorkspaceLlmModel workspaceModel(Workspace workspace) {
        WorkspaceLlmConnection connection = new WorkspaceLlmConnection();
        connection.setWorkspaceId(workspace.getId());
        connection.setSlug("pool-ws-conn-" + System.nanoTime());
        connection.setDisplayName("Course gateway");
        connection.setBaseUrl(LlmCatalogTestFixtures.PUBLIC_BASE_URL);
        connection.setApiProtocol(LlmApiProtocol.OPENAI_COMPLETIONS);
        connection.setEnabled(true);
        connection = workspaceConnections.save(connection);
        WorkspaceLlmModel model = new WorkspaceLlmModel();
        model.setWorkspaceId(workspace.getId());
        model.setConnection(connection);
        model.setSlug("pool-ws-model-" + System.nanoTime());
        model.setDisplayName("Course model");
        model.setUpstreamModelId("course-model-" + System.nanoTime());
        return workspaceModels.save(model);
    }

    private long sharedPool(int maxConcurrentCalls) {
        var pool = new LlmCallPool();
        pool.setSlug(slug("gpu"));
        pool.setDisplayName("Shared GPU");
        pool.setMaxConcurrentCalls(maxConcurrentCalls);
        return pools.save(pool).getId();
    }

    private List<LlmCallPoolModelDTO> models() {
        return Objects.requireNonNull(webTestClient
                .get()
                .uri("/admin/llm/call-pools/models")
                .headers(h -> h.setBearerAuth(ADMIN_TOKEN))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<List<LlmCallPoolModelDTO>>() {})
                .returnResult()
                .getResponseBody());
    }

    private static LlmCallPoolModelDTO find(List<LlmCallPoolModelDTO> models, UsageFundingSource scope, Long id) {
        return models.stream()
                .filter(model -> model.scope() == scope && model.modelId().equals(id))
                .findFirst()
                .orElseThrow();
    }
}
