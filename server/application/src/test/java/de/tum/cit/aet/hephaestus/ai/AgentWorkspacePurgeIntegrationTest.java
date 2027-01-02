package de.tum.cit.aet.hephaestus.ai;

import static de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspacePurgeFixture.purgeIdle;
import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.ai.models.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.ai.models.LlmConnection;
import de.tum.cit.aet.hephaestus.ai.models.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmModel;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelRepository;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelWorkspaceGrant;
import de.tum.cit.aet.hephaestus.ai.models.LlmModelWorkspaceGrantRepository;
import de.tum.cit.aet.hephaestus.ai.models.UsageFundingSource;
import de.tum.cit.aet.hephaestus.ai.models.WorkspaceLlmConnection;
import de.tum.cit.aet.hephaestus.ai.models.WorkspaceLlmConnectionRepository;
import de.tum.cit.aet.hephaestus.ai.models.WorkspaceLlmModel;
import de.tum.cit.aet.hephaestus.ai.models.WorkspaceLlmModelRepository;
import de.tum.cit.aet.hephaestus.ai.models.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.ai.models.config.WorkspaceModelAssignment;
import de.tum.cit.aet.hephaestus.ai.models.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.ai.models.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageEvent;
import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageEventRepository;
import de.tum.cit.aet.hephaestus.ai.usage.UsageSourceType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class AgentWorkspacePurgeIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private SystemSecrets systemSecrets;

    @Autowired
    private WorkspaceLifecycleService lifecycleService;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private LlmConnectionRepository instanceConnectionRepository;

    @Autowired
    private LlmModelRepository instanceModelRepository;

    @Autowired
    private LlmModelWorkspaceGrantRepository grantRepository;

    @Autowired
    private WorkspaceLlmConnectionRepository connectionRepository;

    @Autowired
    private WorkspaceLlmModelRepository modelRepository;

    @Autowired
    private WorkspaceModelAssignmentRepository bindingRepository;

    @Autowired
    private LlmUsageEventRepository usageRepository;

    private LlmModel sharedModel;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        LlmConnection connection = instanceConnectionRepository.save(LlmCatalogTestFixtures.connection("purge-shared"));
        sharedModel =
                instanceModelRepository.save(LlmCatalogTestFixtures.model(connection, "purge-shared", "shared-model"));
    }

    @Test
    void shouldEraseWorkspaceAgentContentAndCredentialsButRetainAccounting() {
        Workspace purgedWorkspace = workspaceRepository.save(TestEntities.activeWorkspace("agent-purge"));
        Workspace otherWorkspace = workspaceRepository.save(TestEntities.activeWorkspace("agent-keep"));
        UUID purgedUsage = seedAgentData(purgedWorkspace, "purge");
        UUID otherUsage = seedAgentData(otherWorkspace, "keep");

        purgeIdle(lifecycleService, purgedWorkspace.getWorkspaceSlug());

        assertThat(bindingRepository.findByWorkspaceId(purgedWorkspace.getId())).isEmpty();
        assertThat(modelRepository.findByWorkspaceId(purgedWorkspace.getId())).isEmpty();
        assertThat(connectionRepository.findByWorkspaceId(purgedWorkspace.getId()))
                .isEmpty();
        assertThat(grantRepository.existsByIdModelIdAndIdWorkspaceId(sharedModel.getId(), purgedWorkspace.getId()))
                .isFalse();

        assertThat(bindingRepository.findByWorkspaceId(otherWorkspace.getId())).hasSize(1);
        assertThat(modelRepository.findByWorkspaceId(otherWorkspace.getId())).hasSize(1);
        assertThat(connectionRepository.findByWorkspaceId(otherWorkspace.getId()))
                .hasSize(1);
        assertThat(grantRepository.existsByIdModelIdAndIdWorkspaceId(sharedModel.getId(), otherWorkspace.getId()))
                .isTrue();

        assertThat(usageRepository.findById(purgedUsage)).isPresent();
        assertThat(usageRepository.findById(otherUsage)).isPresent();
        assertThat(instanceModelRepository.findById(sharedModel.getId())).isPresent();
    }

    private UUID seedAgentData(Workspace workspace, String suffix) {
        WorkspaceLlmConnection connection = new WorkspaceLlmConnection();
        connection.setWorkspaceId(workspace.getId());
        connection.setSlug("connection-" + suffix);
        connection.setDisplayName("Connection " + suffix);
        connection.setBaseUrl(LlmCatalogTestFixtures.BASE_URL);
        connection.setApiProtocol(LlmApiProtocol.OPENAI_COMPLETIONS);
        connection.replaceApiKey("secret-" + suffix, systemSecrets);
        connection.setEnabled(true);
        connection = connectionRepository.save(connection);

        WorkspaceLlmModel model = new WorkspaceLlmModel();
        model.setWorkspaceId(workspace.getId());
        model.setConnection(connection);
        model.setSlug("model-" + suffix);
        model.setDisplayName("Model " + suffix);
        model.setUpstreamModelId("upstream-" + suffix);
        model.setEnabled(true);
        model = modelRepository.save(model);

        WorkspaceModelAssignment binding = new WorkspaceModelAssignment();
        binding.setWorkspaceId(workspace.getId());
        binding.setPurpose(ModelPurpose.PRACTICE_REVIEW);
        binding.setWorkspaceModel(model);
        bindingRepository.save(binding);

        LlmModelWorkspaceGrant grant = new LlmModelWorkspaceGrant(sharedModel.getId(), workspace.getId());
        grant.setGrantedAt(Instant.now());
        grantRepository.save(grant);

        LlmUsageEvent usage = new LlmUsageEvent();
        usage.setId(UUID.randomUUID());
        usage.setWorkspaceId(workspace.getId());
        usage.setJobType("PULL_REQUEST_REVIEW");
        usage.setSourceType(UsageSourceType.REVIEW_JOB);
        usage.setSourceId(UUID.randomUUID());
        usage.setOccurredAt(Instant.now());
        usage.setStartedAt(usage.getOccurredAt());
        usage.setPricingState(UsagePricingState.UNPRICED);
        usage.setFundingSource(UsageFundingSource.WORKSPACE);
        usageRepository.save(usage);

        return usage.getId();
    }
}
